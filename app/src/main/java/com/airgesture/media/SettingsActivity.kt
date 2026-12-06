package com.airgesture.media

import android.os.Bundle
import android.widget.CompoundButton
import android.widget.SeekBar
import android.widget.TextView

class SettingsActivity : ThemedActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val prefs = Settings.prefs(this)

        findViewById<android.view.View>(R.id.back).setOnClickListener { finish() }
        findViewById<android.view.View>(R.id.openPrivacy).setOnClickListener {
            startActivity(android.content.Intent(this, PrivacyActivity::class.java))
        }

        val value = findViewById<TextView>(R.id.sensitivityValue)
        val seek = findViewById<SeekBar>(R.id.sensitivity)
        seek.progress = Settings.sensitivityPercent(prefs) - 50
        value.text = "${Settings.sensitivityPercent(prefs)}%"
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                value.text = "${progress + 50}%"
                if (fromUser) prefs.edit().putInt(Settings.KEY_SENSITIVITY, progress + 50).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })

        val themeIds = mapOf(
            Settings.THEME_SYSTEM to R.id.themeSystem,
            Settings.THEME_LIGHT to R.id.themeLight,
            Settings.THEME_DARK to R.id.themeDark,
        )
        val group = findViewById<android.widget.RadioGroup>(R.id.theme)
        group.check(themeIds.getValue(Settings.theme(prefs)))
        group.setOnCheckedChangeListener { _, id ->
            val mode = themeIds.entries.first { it.value == id }.key
            if (mode != Settings.theme(prefs)) {
                prefs.edit().putString(Settings.KEY_THEME, mode).apply()
                recreate()
            }
        }

        bindSwitch(R.id.invertX, Settings.KEY_INVERT_X, Settings.invertX(prefs))
        bindSwitch(R.id.haptics, Settings.KEY_HAPTICS, Settings.haptics(prefs))
        bindSwitch(R.id.pauseScreenOff, Settings.KEY_PAUSE_SCREEN_OFF, Settings.pauseWhenScreenOff(prefs))
        bindSwitch(R.id.pausePocket, Settings.KEY_PAUSE_POCKET, Settings.pauseInPocket(prefs))

        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
        findViewById<TextView>(R.id.version).text = "Air Media ${version ?: ""} · runs fully on your phone"
    }

    private fun bindSwitch(id: Int, key: String, value: Boolean) {
        findViewById<CompoundButton>(id).apply {
            isChecked = value
            setOnCheckedChangeListener { _, checked ->
                Settings.prefs(this@SettingsActivity).edit().putBoolean(key, checked).apply()
            }
        }
    }
}
