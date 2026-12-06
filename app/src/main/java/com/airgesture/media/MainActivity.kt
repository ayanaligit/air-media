package com.airgesture.media

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : ThemedActivity(), GestureBus.Listener {

    companion object {
        const val EXTRA_AUTOSTART = "autostart"
        private const val REQ_PERMS = 1
    }

    private lateinit var power: ImageButton
    private lateinit var status: TextView
    private lateinit var statusSub: TextView
    private lateinit var handView: HandView
    private var volumeValue: TextView? = null
    private var volumeBar: View? = null
    private var volumeTrack: View? = null
    private lateinit var audio: AudioManager

    private val dp by lazy { resources.displayMetrics.density }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        audio = getSystemService(AudioManager::class.java)
        power = findViewById(R.id.power)
        status = findViewById(R.id.status)
        statusSub = findViewById(R.id.statusSub)
        handView = findViewById(R.id.handView)

        power.setOnClickListener {
            if (GestureService.isRunning) GestureService.stop(this) else startWithPermissions()
        }
        findViewById<View>(R.id.openSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        buildTiles()
        handleAutostart(intent)
    }

    private fun buildTiles() {
        val row1 = findViewById<LinearLayout>(R.id.tileRow1)
        val row2 = findViewById<LinearLayout>(R.id.tileRow2)
        row1.addView(tile(R.drawable.ic_arrow_right, "Next", "Swipe right", Gesture.SWIPE_RIGHT))
        row1.addView(tile(R.drawable.ic_arrow_left, "Previous", "Swipe left", Gesture.SWIPE_LEFT))
        row1.addView(tile(R.drawable.ic_hand, "Play/pause", "Hold open palm", Gesture.PALM_HOLD))
        row2.addView(tile(R.drawable.ic_arrow_up, "Vol +", "Swipe up", Gesture.SWIPE_UP))
        row2.addView(tile(R.drawable.ic_arrow_down, "Vol −", "Swipe down", Gesture.SWIPE_DOWN))
        row2.addView(volumeTile())
    }

    private fun tileBase(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_tile)
        val p = (10 * dp).toInt()
        setPadding(p, (12 * dp).toInt(), p, (12 * dp).toInt())
        layoutParams = LinearLayout.LayoutParams(0, (96 * dp).toInt(), 1f).apply {
            marginStart = (4 * dp).toInt(); marginEnd = (4 * dp).toInt()
        }
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private fun tile(icon: Int, title: String, sub: String, g: Gesture): View = tileBase().apply {
        addView(ImageView(this@MainActivity).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(getColor(R.color.accent_soft))
            layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt())
        })
        addView(label(title, 14f, getColor(R.color.text), bold = true).apply { setPadding(0, (4 * dp).toInt(), 0, 0) })
        addView(label(sub, 11f, getColor(R.color.text_muted)))
        contentDescription = "$title: $sub. Tap to test."
        setOnClickListener {
            MediaActions.perform(this@MainActivity, g)
            handView.showAction(g.action)
            refreshVolume()
        }
    }

    private fun volumeTile(): View = tileBase().apply {
        isClickable = false
        addView(label("Volume", 11f, getColor(R.color.text_muted)))
        volumeValue = label("–", 20f, getColor(R.color.text), bold = true)
        addView(volumeValue)
        val track = LinearLayout(this@MainActivity).apply {
            setBackgroundColor(getColor(R.color.divider))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (4 * dp).toInt()).apply {
                topMargin = (6 * dp).toInt()
            }
        }
        val bar = View(this@MainActivity).apply {
            setBackgroundColor(getColor(R.color.accent))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        track.addView(bar)
        addView(track)
        volumeBar = bar
        volumeTrack = track
    }

    private fun refreshVolume() {
        val v = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volumeValue?.text = v.toString()
        val track = volumeTrack ?: return
        track.post {
            volumeBar?.layoutParams = (volumeBar?.layoutParams as LinearLayout.LayoutParams).apply {
                width = track.width * v / max
            }
            volumeBar?.requestLayout()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAutostart(intent)
    }

    private fun handleAutostart(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_AUTOSTART, false) == true && !GestureService.isRunning) {
            intent.removeExtra(EXTRA_AUTOSTART)
            startWithPermissions()
        }
    }

    override fun onStart() {
        super.onStart()
        GestureBus.add(this)
        onRunning(GestureService.isRunning)
        refreshVolume()
    }

    override fun onStop() {
        GestureBus.remove(this)
        super.onStop()
    }

    private fun startWithPermissions() {
        val needed = buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

        if (needed.isEmpty()) GestureService.start(this)
        else requestPermissions(needed.toTypedArray(), REQ_PERMS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            GestureService.start(this)
        } else {
            Toast.makeText(this, "Camera access is needed to see your hand", Toast.LENGTH_LONG).show()
        }
    }

    override fun onRunning(running: Boolean) {
        power.backgroundTintList = ColorStateList.valueOf(getColor(if (running) R.color.green else R.color.off))
        power.imageTintList = ColorStateList.valueOf(getColor(if (running) R.color.on_green else R.color.off_icon))
        status.text = if (running) "Listening" else "Off"
        statusSub.text = if (running) "Front camera · tap to turn off" else "Tap to start"
        handView.setRunning(running)
    }

    override fun onStatus(text: String) {
        if (GestureService.isRunning) statusSub.text = text
    }

    override fun onHand(hand: HandSample?, phase: Phase, armProgress: Float) =
        handView.update(hand, phase, armProgress)

    override fun onGesture(g: Gesture) {
        handView.showAction(g.action)
        if (g == Gesture.SWIPE_UP || g == Gesture.SWIPE_DOWN) refreshVolume()
    }
}
