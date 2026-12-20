package com.smarttrader.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView

/**
 * OpenCharts visual prototype.
 *
 * This screen embeds the upstream public demo for evaluation only. Its demo
 * adapter is crypto-focused and must not be presented as SMART TRADER live
 * Forex data or as a connected broker.
 */
class OpenChartsPreviewActivity : Activity() {
    private lateinit var terminal: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(8, 19, 33))
        }

        val header = TextView(this).apply {
            text = "OPENCHARTS  •  PREVIEW"
            textSize = 16f
            setTextColor(Color.WHITE)
            setPadding(16, 16, 16, 12)
            setBackgroundColor(Color.rgb(13, 27, 43))
        }
        root.addView(header)

        val notice = TextView(this).apply {
            text = "نمونه نمایشی خارجی است؛ داده‌ها و معاملات آن متعلق به دمو OpenCharts هستند، نه حساب فارکس SMART TRADER."
            textSize = 12f
            setTextColor(Color.rgb(255, 205, 120))
            setPadding(14, 10, 14, 10)
            setBackgroundColor(Color.rgb(48, 38, 24))
        }
        root.addView(notice)

        terminal = WebView(this).apply {
            setBackgroundColor(Color.rgb(11, 14, 20))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
        }
        root.addView(terminal, LinearLayout.LayoutParams(-1, 0, 1f))

        val footer = TextView(this).apply {
            text = "بازگشت به SMART TRADER"
            gravity = Gravity.CENTER
            textSize = 13f
            setTextColor(Color.WHITE)
            setPadding(12, 12, 12, 12)
            setBackgroundColor(Color.rgb(20, 38, 58))
            setOnClickListener { finish() }
        }
        root.addView(footer)

        setContentView(root)
        terminal.loadUrl("https://dylanpersonguy.github.io/OpenCharts/")
    }

    override fun onDestroy() {
        if (::terminal.isInitialized) {
            terminal.stopLoading()
            terminal.loadUrl("about:blank")
            terminal.destroy()
        }
        super.onDestroy()
    }
}
