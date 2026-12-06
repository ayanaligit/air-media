package com.airgesture.media

import android.os.Bundle
import android.webkit.WebView
import android.widget.FrameLayout

/** Shows the bundled privacy policy (works offline; the same file is hosted for the Play Store). */
class PrivacyActivity : ThemedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val web = WebView(this).apply {
            setBackgroundColor(getColor(R.color.bg))
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            loadUrl("file:///android_asset/privacy.html")
        }
        setContentView(FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(getColor(R.color.bg))
            addView(web)
        })
    }
}
