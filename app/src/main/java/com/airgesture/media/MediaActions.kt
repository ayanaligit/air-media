package com.airgesture.media

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent

/** Sends standard media-button events and volume changes, so it works with any media app. */
object MediaActions {

    fun perform(ctx: Context, g: Gesture) {
        val am = ctx.getSystemService(AudioManager::class.java)
        when (g) {
            Gesture.SWIPE_RIGHT -> key(am, KeyEvent.KEYCODE_MEDIA_NEXT)
            Gesture.SWIPE_LEFT -> key(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            Gesture.SWIPE_UP -> am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
            )
            Gesture.SWIPE_DOWN -> am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
            )
            Gesture.PALM_HOLD -> key(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    private fun key(am: AudioManager, code: Int) {
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    fun tick(ctx: Context, light: Boolean = false) {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        }
        val effect = if (light) VibrationEffect.EFFECT_TICK else VibrationEffect.EFFECT_HEAVY_CLICK
        vibrator?.vibrate(VibrationEffect.createPredefined(effect))
    }
}
