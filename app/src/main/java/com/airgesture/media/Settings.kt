package com.airgesture.media

import android.content.Context
import android.content.SharedPreferences

object Settings {
    const val KEY_INVERT_X = "invert_x"
    const val KEY_SENSITIVITY = "sensitivity"   // 50..150 (%)
    const val KEY_HAPTICS = "haptics"
    const val KEY_PAUSE_SCREEN_OFF = "pause_screen_off"
    const val KEY_PAUSE_POCKET = "pause_pocket"
    const val KEY_THEME = "theme"               // system | light | dark
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"

    fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun invertX(p: SharedPreferences) = p.getBoolean(KEY_INVERT_X, false)
    fun sensitivityPercent(p: SharedPreferences) = p.getInt(KEY_SENSITIVITY, 100)
    fun sensitivity(p: SharedPreferences) = sensitivityPercent(p) / 100f
    fun haptics(p: SharedPreferences) = p.getBoolean(KEY_HAPTICS, true)
    fun pauseWhenScreenOff(p: SharedPreferences) = p.getBoolean(KEY_PAUSE_SCREEN_OFF, false)
    fun pauseInPocket(p: SharedPreferences) = p.getBoolean(KEY_PAUSE_POCKET, true)
    fun theme(p: SharedPreferences): String = p.getString(KEY_THEME, THEME_SYSTEM) ?: THEME_SYSTEM
}
