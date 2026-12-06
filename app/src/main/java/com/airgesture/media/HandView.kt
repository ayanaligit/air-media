package com.airgesture.media

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Camera-style live panel: grid background, a status pill (top-left), a "Live" pill (top-right),
 * the palm dot with a trail and an arming ring, and a card at the bottom naming the last action.
 */
class HandView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private companion object { const val TRAIL_MS = 450f }
    // Smoothed on-screen dot, eased toward the latest hand position every display frame,
    // so motion looks fluid at 60–120 Hz even though the camera only reports ~15–30 times a second.
    private val trail = ArrayDeque<FloatArray>()   // x, y, time (ms)
    private var hasHand = false
    private var targetX = 0f
    private var targetY = 0f
    private var dotX = 0f
    private var dotY = 0f
    private var lastDrawAt = 0L
    private var open = false
    private var phase = Phase.IDLE
    private var progress = 0f
    private var running = false
    private var toastText: String? = null
    private var toastUntil = 0L
    private val dp = resources.displayMetrics.density

    private val cBg = context.getColor(R.color.cam_bg)
    private val cGrid = context.getColor(R.color.cam_grid)
    private val cBorder = context.getColor(R.color.cam_border)
    private val cPill = context.getColor(R.color.pill)
    private val cMuted = context.getColor(R.color.text_muted)
    private val cGreen = context.getColor(R.color.green)
    private val cGreenBg = context.getColor(R.color.green_bg)
    private val cGreenText = context.getColor(R.color.green_text)
    private val cBlue = context.getColor(R.color.accent)
    private val cDark = context.getColor(R.color.on_green)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dash = DashPathEffect(floatArrayOf(8 * dp, 6 * dp), 0f)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f * dp; strokeCap = Paint.Cap.ROUND; color = cBlue
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 3.5f * dp; strokeCap = Paint.Cap.ROUND; color = cGreen
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * dp; isFakeBoldText = true }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f * dp; isFakeBoldText = true }
    private val r = RectF()

    fun setRunning(on: Boolean) {
        running = on
        if (!on) { trail.clear(); hasHand = false; phase = Phase.IDLE; toastText = null }
        invalidate()
    }

    fun update(h: HandSample?, phase: Phase, armProgress: Float) {
        this.phase = phase
        this.progress = armProgress
        if (h == null) {
            hasHand = false
            trail.clear()
        } else {
            if (!hasHand) { dotX = h.x; dotY = h.y }
            hasHand = true
            targetX = h.x
            targetY = h.y
            open = h.openPalm
        }
        postInvalidateOnAnimation()
    }

    fun showAction(label: String) {
        toastText = label
        toastUntil = System.currentTimeMillis() + 1800
        invalidate()
        postDelayed({ invalidate() }, 1850)
    }

    private fun pill(canvas: Canvas, label: String, x: Float, y: Float, bg: Int, fg: Int, alignRight: Boolean = false) {
        val padH = 10 * dp
        val w = text.measureText(label) + padH * 2
        val h = 24 * dp
        val left = if (alignRight) x - w else x
        r.set(left, y, left + w, y + h)
        fill.color = bg
        canvas.drawRoundRect(r, h / 2, h / 2, fill)
        text.color = fg
        canvas.drawText(label, left + padH, y + h / 2 + text.textSize * 0.35f, text)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = 18 * dp

        // Panel + grid
        r.set(0f, 0f, w, h)
        fill.color = cBg
        canvas.drawRoundRect(r, radius, radius, fill)
        canvas.save()
        canvas.clipRect(2 * dp, 2 * dp, w - 2 * dp, h - 2 * dp)
        stroke.color = cGrid; stroke.strokeWidth = 1f; stroke.pathEffect = null
        val step = 24 * dp
        var gx = step
        while (gx < w) { canvas.drawLine(gx, 0f, gx, h, stroke); gx += step }
        var gy = step
        while (gy < h) { canvas.drawLine(0f, gy, w, gy, stroke); gy += step }
        canvas.restore()

        // Border reflects the phase
        val armed = running && phase == Phase.ARMED
        stroke.color = if (armed) cGreen else cBorder
        stroke.strokeWidth = (if (armed) 3f else 2f) * dp
        stroke.pathEffect = if (running && phase == Phase.COOLDOWN) dash else null
        val inset = stroke.strokeWidth / 2
        r.set(inset, inset, w - inset, h - inset)
        canvas.drawRoundRect(r, radius, radius, stroke)
        stroke.pathEffect = null

        // Pills
        val (label, bg, fg) = when {
            !running -> Triple("Off", cPill, cMuted)
            phase == Phase.ARMING -> Triple("Hold still…", cGreenBg, cGreenText)
            phase == Phase.ARMED && open -> Triple("Ready · keep palm still to pause", cGreen, cDark)
            phase == Phase.ARMED -> Triple("Ready", cGreen, cDark)
            phase == Phase.COOLDOWN -> Triple("Wait 1.5 s", cPill, cMuted)
            !hasHand -> Triple("No hand in view", cPill, cMuted)
            else -> Triple("Hold your hand still", cPill, cMuted)
        }
        pill(canvas, label, 10 * dp, 10 * dp, bg, fg)
        if (running) pill(canvas, "● Live", w - 10 * dp, 10 * dp, cPill, cMuted, alignRight = true)

        // Trail, dot and arming ring
        val now = android.os.SystemClock.uptimeMillis()
        val dt = (now - lastDrawAt).coerceIn(1L, 100L)
        lastDrawAt = now
        var animating = false
        if (running && hasHand) {
            val k = 1f - kotlin.math.exp(-dt / 45f)
            dotX += (targetX - dotX) * k
            dotY += (targetY - dotY) * k
            if (kotlin.math.abs(targetX - dotX) + kotlin.math.abs(targetY - dotY) > 0.001f) animating = true
            val last = trail.lastOrNull()
            if (last == null || kotlin.math.abs(last[0] - dotX) + kotlin.math.abs(last[1] - dotY) > 0.002f) {
                trail.addLast(floatArrayOf(dotX, dotY, now.toFloat()))
            }
        }
        while (trail.isNotEmpty() && now - trail.first()[2] > TRAIL_MS) trail.removeFirst()
        if (trail.size > 1) animating = true
        if (running && trail.isNotEmpty()) {
            for (i in 1 until trail.size) {
                val a = trail[i - 1]
                val b = trail[i]
                line.alpha = (200 * (1f - (now - b[2]) / TRAIL_MS)).toInt().coerceIn(0, 200)
                canvas.drawLine(a[0] * w, a[1] * h, b[0] * w, b[1] * h, line)
            }
        }
        if (running && hasHand) {
            val cx = dotX * w
            val cy = dotY * h
            fill.color = if (open) cGreen else cBlue
            canvas.drawCircle(cx, cy, 9 * dp, fill)
            val rr = 17 * dp
            r.set(cx - rr, cy - rr, cx + rr, cy + rr)
            when (phase) {
                Phase.ARMING -> canvas.drawArc(r, -90f, 360f * progress, false, ring)
                Phase.ARMED -> canvas.drawCircle(cx, cy, rr, ring)
                else -> {}
            }
        }
        if (animating) postInvalidateOnAnimation()

        // Action card
        val t = toastText
        if (t != null && System.currentTimeMillis() < toastUntil) {
            val ch = 40 * dp
            r.set(10 * dp, h - ch - 10 * dp, w - 10 * dp, h - 10 * dp)
            fill.color = cGreenBg
            canvas.drawRoundRect(r, 12 * dp, 12 * dp, fill)
            big.color = cGreenText
            canvas.drawText("✓  $t", r.left + 14 * dp, r.centerY() + big.textSize * 0.35f, big)
        }
    }
}
