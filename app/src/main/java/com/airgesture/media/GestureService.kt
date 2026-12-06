package com.airgesture.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Process
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Range
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Foreground service: front camera → MediaPipe hand tracking → gesture recognizer → media controls. */
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
class GestureService : LifecycleService() {

    companion object {
        private const val TAG = "AirMedia"
        const val ACTION_STOP = "com.airgesture.media.STOP"
        private const val CHANNEL = "gestures"
        private const val NOTIF_ID = 1

        /** Full speed while a hand is around (~30 fps) … */
        private const val ACTIVE_INTERVAL_MS = 33L
        /** … and ~5 fps when nobody is there, which is most of the time. */
        private const val IDLE_INTERVAL_MS = 200L
        /** Stay at full speed this long after the last hand sighting. */
        private const val ACTIVE_HOLD_MS = 2500L
        /** Proximity sensor must stay covered this long before the camera pauses. */
        private const val POCKET_DELAY_MS = 1000L

        @Volatile var isRunning = false
            private set

        fun start(ctx: Context) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, GestureService::class.java))

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, GestureService::class.java))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private lateinit var analysisExecutor: ExecutorService
    private val recognizer = GestureRecognizer()
    private val smoother = HandSmoother()

    @Volatile private var landmarker: HandLandmarker? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraBound = false

    // Camera capture rate: slow while nobody is around, fast once a hand shows up.
    private var camera: Camera? = null
    private var idleFps: Range<Int>? = null
    private var activeFps: Range<Int>? = null
    @Volatile private var cameraFast = true
    @Volatile private var invertX = false
    @Volatile private var aspect = 0.75f
    @Volatile private var lastHandAt = 0L
    private var lastPhase = Phase.IDLE
    private var lastFrameAt = 0L
    private var receiverRegistered = false

    // Reasons the camera is paused even though the service is on.
    private var pausedScreenOff = false
    private var pausedPocket = false

    private var sensorManager: SensorManager? = null
    private val pocketRunnable = Runnable { pausedPocket = true; applyCameraState() }

    private val proximityListener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            val near = e.values[0] < minOf(5f, e.sensor.maximumRange)
            main.removeCallbacks(pocketRunnable)
            if (near) {
                main.postDelayed(pocketRunnable, POCKET_DELAY_MS)
            } else if (pausedPocket) {
                pausedPocket = false
                applyCameraState()
            }
        }
        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        loadPrefs()
        if (key == Settings.KEY_PAUSE_POCKET) updatePocketSensor()
    }

    /** Pocket pause uses the proximity sensor; it can be switched off for phones with odd sensors. */
    private fun updatePocketSensor() {
        val sm = sensorManager ?: return
        sm.unregisterListener(proximityListener)
        main.removeCallbacks(pocketRunnable)
        if (pausedPocket) { pausedPocket = false; applyCameraState() }
        if (!Settings.pauseInPocket(prefs)) return
        sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
            sm.registerListener(proximityListener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> pausedScreenOff = Settings.pauseWhenScreenOff(prefs)
                Intent.ACTION_SCREEN_ON -> pausedScreenOff = false
            }
            applyCameraState()
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Settings.prefs(this)
        loadPrefs()
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        createChannel()

        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } catch (e: Exception) {
            Log.e(TAG, "Could not start foreground service", e)
            GestureBus.postStatus("Couldn't start. Open the app and tap Start.")
            stopSelf()
            return
        }

        isRunning = true
        GestureBus.postRunning(true)

        // Low priority so hand tracking never competes with drawing the screen.
        analysisExecutor = Executors.newSingleThreadExecutor { r ->
            Thread({ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "hand-tracking")
        }
        analysisExecutor.execute {
            try {
                setupLandmarker()
                main.post { applyCameraState() }
            } catch (e: Exception) {
                Log.e(TAG, "Hand model failed to load", e)
                GestureBus.postStatus("Hand model failed to load")
                main.post { stopSelf() }
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true

        val pm = getSystemService(PowerManager::class.java)
        pausedScreenOff = !pm.isInteractive && Settings.pauseWhenScreenOff(prefs)

        sensorManager = getSystemService(SensorManager::class.java)
        updatePocketSensor()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) stopSelf()
        // Not sticky: Android won't let a restarted background service open the camera anyway.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        GestureBus.postRunning(false)
        GestureBus.postHand(null, Phase.IDLE, 0f)
        main.removeCallbacks(pocketRunnable)
        sensorManager?.unregisterListener(proximityListener)
        if (receiverRegistered) runCatching { unregisterReceiver(screenReceiver) }
        if (::prefs.isInitialized) prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        cameraProvider?.unbindAll()
        cameraBound = false
        if (::analysisExecutor.isInitialized) {
            analysisExecutor.execute {
                landmarker?.close()
                landmarker = null
            }
            analysisExecutor.shutdown()
        }
        super.onDestroy()
    }

    private fun loadPrefs() {
        invertX = Settings.invertX(prefs)
        recognizer.sensitivity = Settings.sensitivity(prefs)
    }

    private fun setupLandmarker() {
        // CPU on purpose: the GPU path shares the graphics chip with the screen, which makes the
        // whole UI stutter on many phones (e.g. Samsung), and its drivers vary a lot by device.
        landmarker = createLandmarker(Delegate.CPU)
    }

    private fun createLandmarker(delegate: Delegate): HandLandmarker {
        val base = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .setDelegate(delegate)
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.6f)
            .setMinHandPresenceConfidence(0.6f)
            .setMinTrackingConfidence(0.6f)
            .setResultListener { result, _ -> onResult(result) }
            .setErrorListener { e -> Log.e(TAG, "MediaPipe error", e) }
            .build()
        return HandLandmarker.createFromOptions(this, options)
    }

    /** Camera runs only while the service is on and nothing asks it to pause. */
    private fun applyCameraState() {
        if (!isRunning) return
        when {
            pausedPocket -> unbindCamera("Paused: phone covered")
            pausedScreenOff -> unbindCamera("Paused while the screen is off")
            else -> bindCamera()
        }
    }

    private fun bindCamera() {
        if (cameraBound || !isRunning || landmarker == null) return
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!isRunning || cameraBound || pausedPocket || pausedScreenOff) return@addListener
            try {
                val provider = future.get()
                cameraProvider = provider
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                // The hand model works at ~192 px; bigger frames only cost time.
                                ResolutionStrategy(
                                    Size(480, 360),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                                )
                            ).build()
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                analysis.setAnalyzer(analysisExecutor) { analyze(it) }
                if (!provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    GestureBus.postStatus("This phone has no front camera")
                    return@addListener
                }
                provider.unbindAll()
                val cam = provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                camera = cam
                cam.cameraInfo.cameraState.observe(this) { state ->
                    val err = state.error ?: return@observe
                    GestureBus.postStatus(
                        when (err.code) {
                            CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE ->
                                "Camera is busy in another app. Waiting…"
                            CameraState.ERROR_CAMERA_DISABLED -> "Camera is blocked in your phone settings"
                            else -> "Camera problem. Retrying…"
                        }
                    )
                }
                pickFpsRanges(cam)
                cameraFast = true
                setCameraFast(false)   // start slow; speeds up when a hand appears
                cameraBound = true
                GestureBus.postStatus("Front camera · tap to turn off")
            } catch (e: Exception) {
                Log.e(TAG, "Camera bind failed", e)
                GestureBus.postStatus("Front camera unavailable")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Slowest supported range for idle, fastest for active (front camera here: 15 and 15–30 fps). */
    private fun pickFpsRanges(cam: Camera) {
        val ranges = runCatching {
            Camera2CameraInfo.from(cam.cameraInfo)
                .getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        }.getOrNull()?.toList().orEmpty()
        idleFps = ranges.filter { it.upper >= 5 }.minWithOrNull(compareBy({ it.upper }, { it.lower }))
        activeFps = ranges.filter { it.upper <= 30 }.maxWithOrNull(compareBy({ it.upper }, { -it.lower }))
        Log.i(TAG, "Camera fps ranges $ranges → idle $idleFps, active $activeFps")
    }

    /** Changes the camera's capture rate in place, without restarting the stream. Main thread. */
    private fun setCameraFast(fast: Boolean) {
        if (fast == cameraFast) return
        val cam = camera ?: return
        val range = (if (fast) activeFps else idleFps) ?: return
        cameraFast = fast
        runCatching {
            Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(
                CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)
                    .build()
            )
        }.onFailure { Log.w(TAG, "Could not set camera fps", it) }
    }

    private fun unbindCamera(reason: String) {
        camera?.cameraInfo?.cameraState?.removeObservers(this)
        if (cameraBound) cameraProvider?.unbindAll()
        cameraBound = false
        camera = null
        recognizer.reset()
        GestureBus.postHand(null, Phase.IDLE, 0f)
        GestureBus.postStatus(reason)
    }

    private fun analyze(proxy: ImageProxy) {
        val lm = landmarker
        val now = SystemClock.uptimeMillis()
        val active = now - lastHandAt < ACTIVE_HOLD_MS || recognizer.phase != Phase.IDLE
        if (active != cameraFast) main.post { setCameraFast(active) }
        val interval = if (active) ACTIVE_INTERVAL_MS else IDLE_INTERVAL_MS
        if (lm == null || now - lastFrameAt < interval) {
            proxy.close()
            return
        }
        lastFrameAt = now
        val upright = try {
            uprightFrame(proxy)
        } catch (e: Exception) {
            Log.w(TAG, "Frame conversion failed", e)
            null
        } finally {
            proxy.close()
        } ?: return
        aspect = upright.width.toFloat() / upright.height
        try {
            lm.detectAsync(BitmapImageBuilder(upright).build(), now)
        } catch (e: Exception) {
            Log.w(TAG, "detectAsync failed", e)
        }
    }

    // Reused frame buffers: allocating new bitmaps for every frame caused garbage-collection
    // pauses that made the screen stutter. Two output buffers alternate for the async model.
    private var srcBitmap: Bitmap? = null
    private val outBitmaps = arrayOfNulls<Bitmap>(2)
    private var outIndex = 0
    private val frameMatrix = Matrix()
    private val framePaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Copies the RGBA frame, rotates it upright and mirrors it (selfie view). Analysis thread. */
    private fun uprightFrame(proxy: ImageProxy): Bitmap {
        val w = proxy.width
        val h = proxy.height
        val plane = proxy.planes[0]
        val rowPx = plane.rowStride / plane.pixelStride
        var src = srcBitmap
        if (src == null || src.width != rowPx || src.height != h) {
            src = Bitmap.createBitmap(rowPx, h, Bitmap.Config.ARGB_8888)
            srcBitmap = src
        }
        val buf = plane.buffer.apply { rewind() }
        if (buf.remaining() >= src.byteCount) {
            src.copyPixelsFromBuffer(buf)
        } else {
            // Unusual buffer layout: let CameraX convert it.
            src = proxy.toBitmap()
        }

        val rotation = proxy.imageInfo.rotationDegrees
        val outW = if (rotation % 180 == 0) w else h
        val outH = if (rotation % 180 == 0) h else w
        outIndex = (outIndex + 1) % outBitmaps.size
        var out = outBitmaps[outIndex]
        if (out == null || out.width != outW || out.height != outH) {
            out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            outBitmaps[outIndex] = out
        }
        frameMatrix.reset()
        frameMatrix.postTranslate(-w / 2f, -h / 2f)
        frameMatrix.postRotate(rotation.toFloat())
        frameMatrix.postScale(-1f, 1f)
        frameMatrix.postTranslate(outW / 2f, outH / 2f)
        Canvas(out).drawBitmap(src, frameMatrix, framePaint)
        return out
    }

    private fun onResult(result: HandLandmarkerResult) {
        val t = result.timestampMs()
        val landmarks = result.landmarks().firstOrNull()
        if (landmarks != null) lastHandAt = SystemClock.uptimeMillis()
        val score = result.handedness().firstOrNull()?.firstOrNull()?.score() ?: 1f
        val hand = smoother.apply(t, landmarks?.let { toSample(it, score) })

        val g = recognizer.onFrame(t, hand)
        val phase = recognizer.phase
        GestureBus.postHand(hand, phase, recognizer.armProgress)
        if (phase == Phase.ARMED && lastPhase != Phase.ARMED && Settings.haptics(prefs)) {
            main.post { MediaActions.tick(this, light = true) }
        }
        lastPhase = phase
        if (g != null) main.post { onGesture(g) }
    }

    private fun toSample(lms: List<NormalizedLandmark>, score: Float): HandSample? {
        val n = lms.size
        val xs = FloatArray(n) { if (invertX) 1f - lms[it].x() else lms[it].x() }
        val ys = FloatArray(n) { lms[it].y() }
        return HandFeatures.extract(xs, ys, aspect, score)
    }

    private fun onGesture(g: Gesture) {
        Log.i(TAG, "Gesture: $g")
        MediaActions.perform(this, g)
        if (Settings.haptics(prefs)) MediaActions.tick(this)
        GestureBus.postGesture(g)
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Air gestures", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while air gestures are listening"
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, GestureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_hand)
            .setContentTitle("Air gestures on")
            .setContentText("Swipe ← → tracks · ↑ ↓ volume · open palm play/pause")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}
