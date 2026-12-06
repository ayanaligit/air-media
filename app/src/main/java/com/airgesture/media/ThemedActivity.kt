package com.airgesture.media

import android.app.Activity
import android.content.Context
import android.content.res.Configuration

/**
 * Applies the Appearance setting (follow system, light or dark) by overriding the night bit of
 * the activity's configuration, so values/ or values-night/ resources are picked accordingly.
 */
abstract class ThemedActivity : Activity() {
    private var appliedTheme: String? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        val mode = Settings.theme(Settings.prefs(newBase))
        appliedTheme = mode
        val night = when (mode) {
            Settings.THEME_LIGHT -> Configuration.UI_MODE_NIGHT_NO
            Settings.THEME_DARK -> Configuration.UI_MODE_NIGHT_YES
            else -> return
        }
        val config = Configuration(newBase.resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        applyOverrideConfiguration(config)
    }

    override fun onStart() {
        super.onStart()
        // Appearance was changed on another screen: rebuild this one with the new colours.
        if (appliedTheme != null && appliedTheme != Settings.theme(Settings.prefs(this))) recreate()
    }
}
