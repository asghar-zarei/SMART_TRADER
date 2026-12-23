package com.smarttrader.app

import android.app.Activity
import android.os.Bundle
import android.graphics.Typeface
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.view.View
import android.view.Gravity
import android.widget.*
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.BufferedReader
import java.io.InputStreamReader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import java.net.HttpURLConnection
import java.net.URL
import java.io.OutputStreamWriter
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore

data class Candle(val o: Double, val h: Double, val l: Double, val c: Double)


private class CandleChartView(context: Context) : View(context) {
    private var data: List<Candle> = emptyList()
    fun setCandles(values: List<Candle>) { data = values.toList(); invalidate() }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(43, 61, 82); strokeWidth = 1f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(177, 194, 211); textSize = 10f
    }
    private val upPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 210, 150); style = Paint.Style.FILL
    }
    private val downPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(245, 76, 91); style = Paint.Style.FILL
    }
    private val bgPaint = Paint().apply { color = Color.rgb(9, 20, 35) }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        val left = 12f
        val right = width - 48f
        val top = 18f
        val bottom = height - 24f
        val plotWidth = right - left
        val plotHeight = bottom - top
        if (plotWidth <= 0f || plotHeight <= 0f) return

        val visible = data.takeLast(60)
        if (visible.isEmpty()) {
            textPaint.textSize = 14f
            canvas.drawText("پس از ورود کندل‌ها، نمودار نمایش داده می‌شود", left + 8f, height / 2f, textPaint)
            return
        }

        val minPrice = visible.minOf { it.l }
        val maxPrice = visible.maxOf { it.h }
        val spread = (maxPrice - minPrice).takeIf { it > 0.0 } ?: 0.0001
        val low = minPrice - spread * 0.08
        val high = maxPrice + spread * 0.08
        fun y(price: Double) = (bottom - ((price - low) / (high - low) * plotHeight)).toFloat()

        for (i in 0..4) {
            val gy = top + plotHeight * i / 4f
            canvas.drawLine(left, gy, right, gy, gridPaint)
            val price = high - (high - low) * i / 4.0
            canvas.drawText(String.format(java.util.Locale.US, "%.5f", price), right + 4f, gy + 4f, textPaint)
        }

        val step = plotWidth / visible.size
        val bodyWidth = (step * 0.62f).coerceAtLeast(2f)
        visible.forEachIndexed { index, candle ->
            val x = left + step * (index + 0.5f)
            val paint = if (candle.c >= candle.o) upPaint else downPaint
            canvas.drawLine(x, y(candle.h), x, y(candle.l), paint)
            val bodyTop = minOf(y(candle.o), y(candle.c))
            val bodyBottom = maxOf(y(candle.o), y(candle.c))
            val bodyHeight = (bodyBottom - bodyTop).coerceAtLeast(2f)
            canvas.drawRect(x - bodyWidth / 2f, bodyTop, x + bodyWidth / 2f,
                bodyTop + bodyHeight, paint)
        }
        textPaint.textSize = 10f
        canvas.drawText("${visible.size} candles", left, height - 7f, textPaint)
    }
}

class MainActivity : Activity() {
    private val candles = mutableListOf<Candle>()
    private var chartInterval = "5"
    private var selectedPair = "EURUSD"
    private lateinit var pairTitle: TextView
    private lateinit var pairPicker: Button
    private lateinit var chartWebView: WebView
    private var balance = 10000.0
    private var trade: PaperTrade? = null
    private lateinit var status: TextView
    private lateinit var history: TextView
    private lateinit var balanceView: TextView
    private lateinit var openView: TextView
    private lateinit var oInput: EditText
    private lateinit var hInput: EditText
    private lateinit var lInput: EditText
    private lateinit var cInput: EditText
    private lateinit var userStatus: TextView
    private lateinit var marketDataStatus: TextView
    private lateinit var quotePriceView: TextView
    private lateinit var quoteChangeView: TextView
    private lateinit var quoteOhlcView: TextView
    private lateinit var analysisView: TextView
    private lateinit var aiAgentView: TextView
    private lateinit var aiAgentButton: Button
    private lateinit var aiPaperButton: Button
    private var aiRunId: String? = null
    private lateinit var scannerView: TextView
    private lateinit var backtestView: TextView
    private lateinit var buyButton: Button
    private lateinit var sellButton: Button
    private var marketBars: List<MarketBar> = emptyList()
    private var watchlistQuotes: Map<String, Pair<Double, Double>> = emptyMap()
    private var comparePair = "GBPUSD"
    private lateinit var watchlistView: TextView
    private lateinit var compareChartWebView: WebView
    private var marketLoadInProgress = false
    private var authToken: String? = null
    private var selectedStrategy: StrategyConfig = StrategyConfig.BALANCED
    private lateinit var strategyView: TextView
    private val prefs by lazy { getSharedPreferences("smart_trader", Context.MODE_PRIVATE) }
    private var openChartPage: (() -> Unit)? = null

    data class PaperTrade(val side: String, val entry: Double, val sl: Double, val tp: Double, val lots: Double)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadState()
        selectedPair = prefs.getString("selected_pair", "EURUSD") ?: "EURUSD"
        selectedStrategy = StrategyConfig.byId(prefs.getString("strategy_id", StrategyConfig.BALANCED.id))
        authToken = readSecureValue("access_token")
        buildUi()
        refresh()
        loadMarketData()
        handleAuthCallback(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthCallback(intent)
    }

    private fun handleAuthCallback(callbackIntent: Intent?) {
        val uri = callbackIntent?.data ?: return
        if (uri.scheme != "smarttrader" || uri.host != "auth-callback") return
        val fragment = uri.fragment.orEmpty()
        val params = Uri.parse("https://callback.invalid/?$fragment")
        val access = params.getQueryParameter("access_token")
        val refresh = params.getQueryParameter("refresh_token")
        val error = params.getQueryParameter("error_description")
            ?: params.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            val message = Uri.decode(error.replace("+", "%2B"))
            if (::status.isInitialized) status.text = "تأیید ایمیل ناموفق بود: $message"
            Toast.makeText(this, "تأیید ایمیل ناموفق بود: $message", Toast.LENGTH_LONG).show()
            return
        }
        if (access.isNullOrBlank()) {
            val code = uri.getQueryParameter("code")
            val message = if (!code.isNullOrBlank())
                "لینک تأیید دریافت شد، اما تبادل کد PKCE در این نسخه پشتیبانی نمی‌شود."
            else "لینک بازگشت دریافت شد اما توکن نشست در آن وجود ندارد."
            if (::status.isInitialized) status.text = message
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            return
        }
        authToken = access
        writeSecureValue("access_token", access)
        if (!refresh.isNullOrBlank()) writeSecureValue("refresh_token", refresh)
        val message = "ایمیل تأیید شد؛ ورود به حساب با موفقیت انجام شد."
        if (::status.isInitialized) status.text = message
        if (::userStatus.isInitialized) userStatus.text = "وضعیت کاربر: ایمیل تأیید و نشست امن ذخیره شد"
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun buildUi() {
        val bg = 0xFF081321.toInt()
        val panel = 0xFF122235.toInt()
        val muted = 0xFF91A4B8.toInt()
        val accent = 0xFF19C99A.toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        fun txt(value: String, size: Float, color: Int, bold: Boolean = false) =
            TextView(this).apply {
                text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(null, Typeface.BOLD)
                setPadding(dp(5), dp(5), dp(5), dp(5))
            }
        fun card(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(panel); cornerRadius = dp(12).toFloat()
            }
        }
        fun actionButton(title: String, color: Int): Button = Button(this).apply {
            text = title
            textSize = 13f
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(color); cornerRadius = dp(8).toFloat()
            }
            isAllCaps = false
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
            minimumHeight = dp(66)
            setBackgroundColor(0xFF0D1B2B.toInt())
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(txt("AI TRADER", 20f, Color.WHITE, true))
        brand.addView(txt("AI MARKET WORKSPACE", 9f, muted, true))
        val brandLogo = ImageView(this).apply {
            setImageResource(R.drawable.ai_trader_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "AI TRADER"
        }
        val demoTag = txt("●  DEMO", 11f, accent, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF123A3B.toInt())
                cornerRadius = dp(18).toFloat()
            }
        }
        header.addView(brandLogo, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(demoTag)
        root.addView(header)

        // Each destination owns its own scroll container. Header and bottom navigation stay fixed.
        val content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        fun page(title: String, subtitle: String): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
            addView(txt(title, 21f, Color.WHITE, true))
            addView(txt(subtitle, 11f, muted))
        }
        val homePage = page("بازار", "واچ‌لیست و وضعیت حساب آزمایشی")
        val chartPage = page("نمودار", "قیمت بازار و ابزارهای تحلیل")
        val aiPage = page("AI Desk", "تحلیل چندعاملی و تصمیم‌یار هوشمند")
        val signalsPage = page("سیگنال‌ها", "اسکن بازار و فرصت‌های معاملاتی")
        val tradePage = page("معاملات", "مدیریت سفارش‌ها و ریسک در حساب آزمایشی")
        val backtestPage = page("بک‌تست", "ارزیابی تاریخی استراتژی‌ها")
        val connectionsPage = page("اتصالات", "حساب کاربری و اتصال بروکرها")
        val accountPage = page("حساب کاربری", "پروفایل و تنظیمات حساب")
        val pages = listOf(homePage, chartPage, aiPage, signalsPage, tradePage, backtestPage, connectionsPage, accountPage)
        val pageScrolls = pages.mapIndexed { index, pageView ->
            ScrollView(this).apply {
                isFillViewport = true
                visibility = if (index == 0) View.VISIBLE else View.GONE
                clipToPadding = false
                setPadding(0, 0, 0, dp(12))
                addView(pageView, android.view.ViewGroup.LayoutParams(-1, -2))
                content.addView(this, FrameLayout.LayoutParams(-1, -1))
            }
        }
        val navViews = mutableListOf<TextView>()
        fun showPage(target: Int, selectedNav: Int) {
            if (target !in pageScrolls.indices) return
            pageScrolls.forEachIndexed { pageIndex, pageView ->
                pageView.visibility = if (pageIndex == target) View.VISIBLE else View.GONE
            }
            navViews.forEachIndexed { navIndex, navView ->
                navView.setTextColor(if (navIndex == selectedNav) accent else muted)
                navView.background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (navIndex == selectedNav) 0xFF173B46.toInt() else Color.TRANSPARENT)
                    cornerRadius = dp(9).toFloat()
                }
            }
            pageScrolls[target].scrollTo(0, 0)
        }
        fun openPage(target: Int) {
            val selected = when (target) {
                0 -> 0
                3 -> 1
                1, 2 -> 2
                4 -> 3
                else -> 4
            }
            showPage(target, selected)
        }
        openChartPage = { openPage(1) }
        val welcomeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF122B3B.toInt())
                cornerRadius = dp(14).toFloat()
            }
        }
        welcomeCard.addView(txt("AI TRADER", 20f, Color.WHITE, true))
        welcomeCard.addView(txt("فضای کاری یکپارچه برای پایش بازار، تحلیل تکنیکال و معاملات آزمایشی.", 13f, 0xFFB7C7D7.toInt()))
        welcomeCard.addView(txt("حالت فعلی: DEMO  •  اجرای سفارش واقعی غیرفعال", 11f, 0xFF19C99A.toInt(), true))
        val homeAnalysisButton = Button(this).apply { text = "مرکز تحلیل"; isAllCaps = false }
        welcomeCard.addView(homeAnalysisButton, LinearLayout.LayoutParams(-1, dp(46)))
        homePage.addView(welcomeCard)

        val watchlistPanel = card()
        watchlistPanel.addView(txt("واچ‌لیست بازار", 16f, Color.WHITE, true))
        watchlistPanel.addView(txt("جفت‌ارزهای منتخب؛ لمس هر نماد برای باز کردن نمودار", 11f, muted))
        watchlistView = txt("برای دریافت قیمت‌ها، اسکن بازار را اجرا کنید.", 12f, muted)
        watchlistPanel.addView(watchlistView)
        val watchlistSymbols = MarketUniverse.forexPairs
        watchlistSymbols.chunked(2).forEach { rowSymbols ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowSymbols.forEach { symbol ->
                val quoteButton = actionButton(symbol, 0xFF1A344A.toInt()).apply {
                    textSize = 11f
                    setOnClickListener {
                        selectedPair = symbol
                        prefs.edit().putString("selected_pair", symbol).apply()
                        pairTitle.text = symbol
                        loadTradingViewChart(chartWebView, chartInterval, symbol)
                        loadMarketData()
                        openPage(1)
                    }
                }
                row.addView(quoteButton, LinearLayout.LayoutParams(0, dp(42), 1f).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                })
            }
            if (rowSymbols.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, dp(42), 1f))
            watchlistPanel.addView(row)
        }
        val scanWatchlistButton = actionButton("به‌روزرسانی واچ‌لیست", 0xFF246A9B.toInt())
        scanWatchlistButton.setOnClickListener { runMajorPairScanner() }
        watchlistPanel.addView(scanWatchlistButton)
        homePage.addView(watchlistPanel)

        val marketOverview = card()
        marketOverview.addView(txt("نمای کلی حساب", 15f, Color.WHITE, true))
        marketOverview.addView(txt("سرمایه مجازی آغازین: 10,000 USD  •  نوع حساب: DEMO", 12f, muted))
        marketOverview.addView(txt("وضعیت اتصال بروکر: متصل نیست؛ داده قیمت عمومی است.", 11f, 0xFFFFC46B.toInt()))
        homePage.addView(marketOverview)

        homeAnalysisButton.setOnClickListener {
            openPage(2)
        }

        val marketCard = card()
        val marketTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val marketName = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pairTitle = txt(selectedPair, 20f, Color.WHITE, true)
        marketName.addView(pairTitle)
        marketName.addView(txt("Forex • جفت‌ارز انتخاب‌شده", 11f, muted))
        marketTop.addView(marketName, LinearLayout.LayoutParams(0, -2, 1f))
        pairPicker = actionButton("انتخاب جفت‌ارز ▾", 0xFF176B61.toInt())
        marketTop.addView(pairPicker)
        pairPicker.setOnClickListener { showPairPicker() }
        marketCard.addView(marketTop)
        marketCard.addView(txt("نمودار بازار و فید تحلیلی مستقل؛ معاملات فعلاً آزمایشی هستند", 11f, muted))
        marketDataStatus = txt("در انتظار دریافت دادهٔ قیمت...", 10f, 0xFFFFC46B.toInt())
        marketCard.addView(marketDataStatus)
        val quoteStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF0B1928.toInt())
                cornerRadius = dp(9).toFloat()
            }
        }
        val quoteTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quotePriceView = txt("—", 23f, Color.WHITE, true)
        quoteTop.addView(quotePriceView, LinearLayout.LayoutParams(0, -2, 1f))
        quoteChangeView = txt("منتظر قیمت", 12f, 0xFF91A4B8.toInt(), true)
        quoteTop.addView(quoteChangeView)
        quoteStrip.addView(quoteTop)
        quoteOhlcView = txt("O —    H —    L —    C —", 10f, muted)
        quoteStrip.addView(quoteOhlcView)
        marketCard.addView(quoteStrip)
        val refreshMarket = actionButton("به‌روزرسانی قیمت و کندل‌ها", 0xFF176B61.toInt())
        refreshMarket.setOnClickListener { loadMarketData() }
        marketCard.addView(refreshMarket)
        chartPage.addView(marketCard)

                val timeframeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(5), dp(4), dp(5))
            setBackgroundColor(0xFF0D1B2B.toInt())
        }
        val timeframeButtons = mutableMapOf<String, Button>()
        listOf("1" to "M1", "5" to "M5", "15" to "M15", "30" to "M30",
            "60" to "H1", "240" to "H4", "D" to "D1").forEach { (interval, label) ->
            val button = Button(this).apply {
                text = label
                textSize = 10f
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(3), 0, dp(3), 0)
                isAllCaps = false
                setTextColor(if (interval == chartInterval) Color.WHITE else muted)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (interval == chartInterval) 0xFF176B61.toInt() else 0xFF14263A.toInt())
                    cornerRadius = dp(6).toFloat()
                }
                setOnClickListener {
                    chartInterval = interval
                    timeframeButtons.forEach { (key, item) ->
                        item.setTextColor(if (key == chartInterval) Color.WHITE else muted)
                        item.background = android.graphics.drawable.GradientDrawable().apply {
                            setColor(if (key == chartInterval) 0xFF176B61.toInt() else 0xFF14263A.toInt())
                            cornerRadius = dp(6).toFloat()
                        }
                    }
                    loadTradingViewChart(chartWebView, chartInterval, selectedPair)
                    if (::compareChartWebView.isInitialized && compareChartWebView.visibility == View.VISIBLE) {
                        loadTradingViewChart(compareChartWebView, chartInterval, comparePair)
                    }
                    loadMarketData()
                }
            }
            timeframeButtons[interval] = button
            timeframeBar.addView(button, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        chartPage.addView(timeframeBar)
        chartWebView = WebView(this).apply {
            setBackgroundColor(0xFF0B1524.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.allowContentAccess = false
            webViewClient = WebViewClient()
        }
        loadTradingViewChart(chartWebView, chartInterval, selectedPair)
        chartPage.addView(chartWebView, LinearLayout.LayoutParams(-1, dp(470)).apply {
            topMargin = dp(2); bottomMargin = dp(10)
        })

        val comparePanel = card()
        val compareHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val compareTitle = txt("چیدمان چندنموداری", 15f, Color.WHITE, true)
        compareHeader.addView(compareTitle, LinearLayout.LayoutParams(0, -2, 1f))
        val comparePicker = actionButton("نماد دوم: $comparePair ▾", 0xFF176B61.toInt())
        compareHeader.addView(comparePicker)
        comparePanel.addView(compareHeader)
        val compareHint = txt("برای مقایسه دو نماد، نمودار دوم را فعال کنید.", 11f, muted)
        comparePanel.addView(compareHint)
        compareChartWebView = WebView(this).apply {
            setBackgroundColor(0xFF0B1524.toInt())
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.allowContentAccess = false
            webViewClient = WebViewClient()
            visibility = View.GONE
        }
        comparePanel.addView(compareChartWebView, LinearLayout.LayoutParams(-1, dp(230)))
        val toggleCompare = actionButton("فعال‌سازی نمودار دوم", 0xFF246A9B.toInt())
        comparePanel.addView(toggleCompare)
        comparePicker.setOnClickListener {
            val options = arrayOf("EURUSD", "GBPUSD", "USDJPY", "USDCHF", "USDCAD", "AUDUSD", "NZDUSD")
            android.app.AlertDialog.Builder(this).setTitle("انتخاب نماد دوم")
                .setItems(options) { _, which ->
                    comparePair = options[which]
                    comparePicker.text = "نماد دوم: $comparePair ▾"
                    if (compareChartWebView.visibility == View.VISIBLE) {
                        loadTradingViewChart(compareChartWebView, chartInterval, comparePair)
                    }
                }.show()
        }
        toggleCompare.setOnClickListener {
            val showing = compareChartWebView.visibility != View.VISIBLE
            compareChartWebView.visibility = if (showing) View.VISIBLE else View.GONE
            toggleCompare.text = if (showing) "بستن نمودار دوم" else "فعال‌سازی نمودار دوم"
            compareHint.text = if (showing) "نمودار اول: $selectedPair  •  نمودار دوم: $comparePair" else "برای مقایسه دو نماد، نمودار دوم را فعال کنید."
            if (showing) loadTradingViewChart(compareChartWebView, chartInterval, comparePair)
        }
        chartPage.addView(comparePanel)

        val account = card()
        account.addView(txt("حساب آزمایشی", 13f, muted, true))
        balanceView = txt("", 23f, Color.WHITE, true)
        account.addView(balanceView)
        openView = txt("", 12f, muted)
        account.addView(openView)
        val riskButton = actionButton("ماشین‌حساب مدیریت ریسک", 0xFF246A9B.toInt())
        account.addView(riskButton)
        riskButton.setOnClickListener { showRiskCalculator() }
        accountPage.addView(account)

        val indicatorPanel = card()
        indicatorPanel.addView(txt("شاخص‌های تکنیکال", 16f, Color.WHITE, true))
        indicatorPanel.addView(txt("خلاصه روند و مومنتوم نماد انتخاب‌شده", 11f, muted))
        analysisView = txt("EMA50  •  RSI14  •  ATR14\nپس از دریافت داده بازار محاسبه می‌شوند.", 13f, Color.WHITE)
        indicatorPanel.addView(analysisView)
        chartPage.addView(indicatorPanel)

        val aiDeskPanel = card()
        aiDeskPanel.addView(txt("AI DESK • تحلیل چندعاملی", 16f, Color.WHITE, true))
        aiDeskPanel.addView(txt("تحلیل تکنیکال، رژیم بازار و جمع‌بندی سناریوها؛ مشتقات و احساسات بازار تا اتصال منبع معتبر غیرفعال‌اند. خروجی فقط آزمایشی است.", 11f, muted))
        aiAgentView = txt("برای شروع تحلیل، وارد حساب شوید و داده بازار را دریافت کنید.", 12f, Color.WHITE)
        aiDeskPanel.addView(aiAgentView)
        aiAgentButton = actionButton("اجرای تحلیل AI", 0xFF315C87.toInt())
        aiAgentButton.setOnClickListener { runAiAgentAnalysis() }
        aiDeskPanel.addView(aiAgentButton)
        aiPaperButton = actionButton("تأیید سفارش آزمایشی در Supabase", 0xFF087F65.toInt())
        aiPaperButton.isEnabled = false
        aiPaperButton.alpha = 0.5f
        aiPaperButton.setOnClickListener { approveAiPaperOrder() }
        aiDeskPanel.addView(aiPaperButton)
        aiPage.addView(aiDeskPanel)

        val scannerPanel = card()
        scannerPanel.addView(txt("اسکنر بازار و قدرت ارزها", 16f, Color.WHITE, true))
        scannerPanel.addView(txt("مقایسه تغییرات تقریبی جفت‌ارزهای اصلی بر اساس کندل‌های یک‌ساعته", 11f, muted))
        val scanButton = actionButton("شروع اسکن بازار", 0xFF246A9B.toInt())
        scanButton.setOnClickListener { runMajorPairScanner() }
        scannerPanel.addView(scanButton)
        scannerView = txt("اسکن بازار هنوز اجرا نشده است.", 12f, muted)
        scannerPanel.addView(scannerView)
        signalsPage.addView(scannerPanel)

        val backtestPanel = card()
        backtestPanel.addView(txt("آزمایش استراتژی", 16f, Color.WHITE, true))
        backtestPanel.addView(txt("پروفایل‌های قابل تنظیم EMA، ATR، حدضرر و نسبت سود به زیان؛ الهام‌گرفته از ساختار استراتژی Freqtrade.", 11f, muted))
        strategyView = txt("", 12f, Color.WHITE, true)
        backtestPanel.addView(strategyView)
        val chooseStrategy = actionButton("انتخاب پروفایل استراتژی", 0xFF315C87.toInt())
        chooseStrategy.setOnClickListener { showStrategyPicker() }
        backtestPanel.addView(chooseStrategy)
        val backtestButton = actionButton("اجرای بک‌تست", 0xFF8056A8.toInt())
        backtestButton.setOnClickListener { runHistoricalBacktest() }
        backtestPanel.addView(backtestButton)
        backtestView = txt("بک‌تست هنوز اجرا نشده است. ابتدا داده بازار را دریافت کنید.", 12f, muted)
        backtestPanel.addView(backtestView)
        updateStrategyLabel()
        backtestPage.addView(backtestPanel)

        val tradePanel = card()
        tradePanel.addView(txt("پنل معامله سریع", 16f, Color.WHITE, true))
        tradePanel.addView(txt("حالت آزمایشی؛ سفارش واقعی به بروکر ارسال نمی‌شود.", 11f, muted))
        val tradeButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buyButton = actionButton("BUY  •  خرید آزمایشی", 0xFF087F65.toInt())
        sellButton = actionButton("SELL  •  فروش آزمایشی", 0xFFB63D50.toInt())
        val buy = buyButton
        val sell = sellButton
        tradeButtons.addView(buy, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(6), dp(3), dp(3)) })
        tradeButtons.addView(sell, LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(3), dp(6), dp(3), dp(3)) })
        tradePanel.addView(tradeButtons)
        buy.isEnabled = false
        sell.isEnabled = false
        buy.alpha = 0.55f
        sell.alpha = 0.55f
        buy.setOnClickListener { openManualTrade("BUY") }
        sell.setOnClickListener { openManualTrade("SELL") }
        tradePage.addView(tradePanel)

        val accountPanel = card()
        accountPanel.addView(txt("حساب AI TRADER", 16f, Color.WHITE, true))
        accountPanel.addView(txt("وضعیت ورود و مشخصات حساب کاربری", 11f, muted))
        userStatus = txt(if (authToken.isNullOrBlank()) "وضعیت کاربر: مهمان / ورود انجام نشده" else "وضعیت کاربر: نشست ذخیره‌شده؛ اعتبارسنجی سرور لازم است", 12f, 0xFFFFC46B.toInt(), true)
        accountPanel.addView(userStatus)
        val authButton = actionButton("ثبت‌نام / ورود / خروج", 0xFF246A9B.toInt())
        accountPanel.addView(authButton)
        authButton.setOnClickListener { showAuthDialog() }
        accountPage.addView(accountPanel)

        val platformPanel = card()
        platformPanel.addView(txt("اتصال حساب‌های معاملاتی", 16f, Color.WHITE, true))
        platformPanel.addView(txt("اتصال آزمایشی Moss برای ساخت ربات و مشاهده حساب، قیمت و موقعیت‌ها.", 11f, muted))
        platformPanel.addView(txt("MOSS  •  اتصال امن با Pair Code", 12f, 0xFF19C99A.toInt(), true))
        platformPanel.addView(txt("MT4 / MT5  •  هنوز متصل نیستند", 12f, muted))
        val brokerButton = actionButton("اتصال به Moss", 0xFF176B61.toInt())
        platformPanel.addView(brokerButton)
        brokerButton.setOnClickListener {
            startActivity(Intent(this, MossConnectionActivity::class.java))
        }
        connectionsPage.addView(platformPanel)

        val openChartsPreview = actionButton("پیش‌نمایش OpenCharts ↗", 0xFF315C87.toInt())
        openChartsPreview.setOnClickListener { startActivity(Intent(this, OpenChartsPreviewActivity::class.java)) }
        chartPage.addView(openChartsPreview)

        status = txt("قیمت مستقل از Yahoo Finance دریافت می‌شود؛ سفارش‌ها فقط در حساب مجازی ثبت می‌شوند.", 11f, accent)
        chartPage.addView(status)

        val historyPanel = card()
        historyPanel.addView(txt("تاریخچه معاملات آزمایشی", 16f, Color.WHITE, true))
        history = txt("هنوز معامله‌ای ثبت نشده است.", 12f, muted)
        historyPanel.addView(history)
        val reset = actionButton("پاک‌کردن داده‌های آزمایشی", 0xFF344B63.toInt())
        historyPanel.addView(reset)
        reset.setOnClickListener {
            candles.clear(); trade = null; balance = 10000.0
            prefs.edit().clear().apply(); refresh()
            status.text = "داده‌های آزمایشی پاک شد."
        }
        tradePage.addView(historyPanel)

        val bottomWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0D1B2B.toInt())
        }
        bottomWrap.addView(View(this).apply { setBackgroundColor(0xFF203449.toInt()) },
            LinearLayout.LayoutParams(-1, dp(1)))
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(5), dp(8), dp(5))
            setBackgroundColor(0xFF0D1B2B.toInt())
        }
        val navItems = listOf(
            "▦\nبازار",
            "↗\nسیگنال‌ها",
            "⌁\nتحلیل",
            "◷\nتاریخچه",
            "⚙\nتنظیمات"
        )
        val navPageIndexes = listOf(0, 3, 1, 4, 7)
        navItems.forEachIndexed { index, title ->
            val item = txt(title, 10f, if (index == 0) accent else muted, true).apply {
                gravity = Gravity.CENTER
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(dp(2), dp(5), dp(2), dp(5))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (index == 0) 0xFF123A3B.toInt() else Color.TRANSPARENT)
                    cornerRadius = dp(12).toFloat()
                }
                setOnClickListener {
                    showPage(navPageIndexes[index], index)
                }
            }
            navViews.add(item)
            bottom.addView(item, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        bottomWrap.addView(bottom)
        root.addView(bottomWrap)
        // Reserve system-bar space so Android icons never overlap the app header or navigation.
        window.statusBarColor = 0xFF0D1B2B.toInt()
        window.navigationBarColor = 0xFF0D1B2B.toInt()
        root.fitsSystemWindows = true
        setContentView(root)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val topInset = insets.systemWindowInsetTop
            val bottomInset = insets.systemWindowInsetBottom
            view.setPadding(view.paddingLeft, topInset, view.paddingRight, bottomInset)
            insets
        }
        root.requestApplyInsets()
    }


    private fun showAuthDialog() {
        if (BuildConfig.SUPABASE_URL.isBlank() || BuildConfig.SUPABASE_ANON_KEY.isBlank()) {
            android.app.AlertDialog.Builder(this)
                .setTitle("راه‌اندازی سرویس حساب کاربری")
                .setMessage("اتصال احراز هویت هنوز پیکربندی نشده است. ابتدا یک پروژه Supabase بسازید، فایل backend/supabase/schema.sql را در SQL Editor اجرا کنید و مقادیر SUPABASE_URL و SUPABASE_ANON_KEY را در تنظیمات ساخت امن پروژه قرار دهید. کلید service_role را هرگز در اپ قرار ندهید.")
                .setPositiveButton("متوجه شدم", null).show()
            return
        }
        val choices = arrayOf("ثبت‌نام", "ورود", "خروج از حساب")
        android.app.AlertDialog.Builder(this).setTitle("حساب AI TRADER")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> showCredentialsDialog(true)
                    1 -> showCredentialsDialog(false)
                    2 -> {
                        authToken = null
                        aiRunId = null
                        aiPaperButton.isEnabled = false
                        aiPaperButton.alpha = 0.5f
                        clearSecureSession()
                        userStatus.text = "وضعیت کاربر: مهمان"
                        status.text = "از حساب خارج شدید."
                    }
                }
            }.show()
    }

    private fun showCredentialsDialog(register: Boolean) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val email = EditText(this).apply {
            hint = "ایمیل"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }
        val password = EditText(this).apply {
            hint = "رمز عبور (حداقل ۶ کاراکتر)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        box.addView(email)
        box.addView(password)
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(if (register) "ایجاد حساب" else "ورود به حساب")
            .setView(box)
            .setNegativeButton("لغو", null)
            .setPositiveButton(if (register) "ثبت‌نام" else "ورود", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val e = email.text.toString().trim()
                val p = password.text.toString()
                if (!android.util.Patterns.EMAIL_ADDRESS.matcher(e).matches() || p.length < 6) {
                    Toast.makeText(this, "ایمیل معتبر و رمز حداقل ۶ کاراکتری وارد کنید.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                dialog.getButton(-1).isEnabled = false
                performAuth(e, p, register) { ok, message, loggedIn ->
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        if (ok) dialog.dismiss() else dialog.getButton(-1).isEnabled = true
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        status.text = message
                        userStatus.text = when {
                            loggedIn -> "وضعیت کاربر: وارد شده و نشست امن ذخیره شد"
                            ok && register -> "وضعیت کاربر: ثبت‌نام انجام شد؛ تأیید ایمیل در انتظار است"
                            else -> userStatus.text
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun performAuth(email: String, password: String, register: Boolean, done: (Boolean, String, Boolean) -> Unit) {
        Thread {
            var connection: HttpURLConnection? = null
            try {
                val base = BuildConfig.SUPABASE_URL.trimEnd('/')
                require(base.startsWith("https://")) { "آدرس Supabase معتبر نیست." }
                require(BuildConfig.SUPABASE_ANON_KEY.isNotBlank()) { "کلید عمومی Supabase تنظیم نشده است." }
                val redirect = Uri.encode("smarttrader://auth-callback")
                val endpoint = if (register) "$base/auth/v1/signup?redirect_to=$redirect" else "$base/auth/v1/token?grant_type=password"
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                }
                val payload = JSONObject().put("email", email).put("password", password).toString()
                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(payload) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                val json = JSONObject(body)
                if (code in 200..299) {
                    val token = json.optString("access_token").takeIf { it.isNotBlank() && it != "null" }
                    val refresh = json.optString("refresh_token").takeIf { it.isNotBlank() && it != "null" }
                    if (token != null) {
                        authToken = token
                        writeSecureValue("access_token", token)
                        if (refresh != null) writeSecureValue("refresh_token", refresh)
                        done(true, if (register) "حساب با موفقیت ایجاد شد و وارد شدید." else "ورود موفق بود.", true)
                    } else if (register) {
                        // Supabase GoTrue may return the user object at the JSON root or under "user".
                        val user = json.optJSONObject("user") ?: json
                        val userId = user.optString("id").takeIf { it.isNotBlank() && it != "null" }
                        val identities = user.optJSONArray("identities")
                        if (userId != null && identities != null && identities.length() == 0) {
                            done(false, "این ایمیل از قبل ثبت شده است. از گزینه «ورود» استفاده کنید.", false)
                        } else if (userId != null) {
                            done(true, "ثبت‌نام انجام شد. لینک تأیید را از ایمیل باز کنید؛ سپس با همین ایمیل وارد شوید.", false)
                        } else {
                            val responseKeys = json.keys().asSequence().take(6).joinToString(", ")
                            done(false, "پاسخ ثبت‌نام قابل تشخیص نبود (HTTP $code؛ فیلدها: " + responseKeys.ifBlank { "خالی" } + ").", false)
                        }
                    } else {
                        done(false, "ورود توکن معتبر برنگرداند؛ ایمیل را تأیید کنید یا دوباره تلاش کنید.", false)
                    }
                } else {
                    val detail = sequenceOf("msg", "message", "error_description", "error", "hint", "code")
                        .mapNotNull { key -> json.optString(key).takeIf { it.isNotBlank() && it != "null" } }
                        .firstOrNull()
                    val friendly = when {
                        code == 429 -> "تعداد درخواست‌ها زیاد است؛ چند دقیقه بعد دوباره تلاش کنید."
                        code == 422 -> "اطلاعات ثبت‌نام پذیرفته نشد؛ ایمیل یا سیاست رمز عبور را بررسی کنید."
                        else -> detail ?: "خطای سرویس احراز هویت (HTTP $code)."
                    }
                    done(false, friendly, false)
                }
            } catch (e: Exception) {
                done(false, "ارتباط با سرویس حساب کاربری برقرار نشد: ${e.message ?: "خطای شبکه"}", false)
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun sessionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "SMART_TRADER_SESSION_KEY"
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

    private fun writeSecureValue(name: String, value: String) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, sessionKey())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val packed = cipher.iv + encrypted
            prefs.edit().putString("secure_$name", Base64.getEncoder().encodeToString(packed)).apply()
        } catch (_: Exception) { status.text = "ذخیره امن نشست ممکن نشد؛ دوباره وارد شوید." }
    }

    private fun readSecureValue(name: String): String? {
        return try {
            val raw = prefs.getString("secure_$name", null) ?: return null
            val packed = Base64.getDecoder().decode(raw)
            if (packed.size <= 12) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, sessionKey(),
                javax.crypto.spec.GCMParameterSpec(128, packed.copyOfRange(0, 12)))
            String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    private fun clearSecureSession() {
        prefs.edit().remove("secure_access_token").remove("secure_refresh_token").apply()
    }

    private fun loadMarketData() {
        if (marketLoadInProgress) return
        marketLoadInProgress = true
        marketDataStatus.text = "در حال دریافت کندل‌های $selectedPair از فید بازار..."
        Thread {
            try {
                val requestedPair = selectedPair
                val requestedTimeframe = chartInterval
                val interval = when (requestedTimeframe) { "1" -> "1m"; "5" -> "5m"; "15" -> "15m"; "30" -> "30m"; "60" -> if (requestedPair.startsWith("HL:")) "1h" else "60m"; "240" -> if (requestedPair.endsWith("USDT") || requestedPair.startsWith("HL:")) "4h" else "60m"; else -> "1d" }
                val rawBars = MarketDataClient.fetch(requestedPair, interval)
                val fetched = if (requestedTimeframe == "240" && !requestedPair.endsWith("USDT") && !requestedPair.startsWith("HL:")) rawBars.chunked(4).filter { it.size == 4 }.map { group ->
                    MarketBar(group.last().time, group.first().open, group.maxOf { it.high }, group.minOf { it.low }, group.last().close)
                } else rawBars
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (selectedPair != requestedPair || chartInterval != requestedTimeframe) {
                        marketLoadInProgress = false
                        loadMarketData()
                        return@runOnUiThread
                    }
                    marketBars = fetched
                    val lastBar = fetched.last()
                    val firstClose = fetched.first().close
                    val changePct = if (firstClose != 0.0) (lastBar.close - firstClose) / firstClose * 100.0 else 0.0
                    val digits = if (requestedPair.contains("JPY")) 3 else if (requestedPair.endsWith("USDT")) 2 else 5
                    quotePriceView.text = String.format(java.util.Locale.US, "%.${digits}f", lastBar.close)
                    quoteChangeView.text = String.format(java.util.Locale.US, "%+.2f%%", changePct)
                    quoteChangeView.setTextColor(if (changePct >= 0) 0xFF19C99A.toInt() else 0xFFFF6675.toInt())
                    quoteOhlcView.text = "O ${fmt(lastBar.open)}    H ${fmt(lastBar.high)}    L ${fmt(lastBar.low)}    C ${fmt(lastBar.close)}"
                    renderLightweightChart(chartWebView, requestedPair, fetched)
                    candles.clear()
                    fetched.forEach { candles.add(Candle(it.open, it.high, it.low, it.close)) }
                    while (candles.size > 300) candles.removeAt(0)
                    saveState()
                    updateMarketAnalytics()
                    marketDataStatus.text = "${when { requestedPair.startsWith("HL:") -> "Hyperliquid Perpetual"; requestedPair.endsWith("USDT") -> "Binance Spot"; else -> "فید عمومی فارکس" }} • $selectedPair • ${fetched.size} کندل • آخرین قیمت: ${fmt(fetched.last().close)} • زمان: ${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(fetched.last().time * 1000))}"
                    buyButton.isEnabled = candles.size >= 15
                    sellButton.isEnabled = candles.size >= 15
                    buyButton.alpha = if (buyButton.isEnabled) 1f else 0.55f
                    sellButton.alpha = if (sellButton.isEnabled) 1f else 0.55f
                    status.text = "دادهٔ بازار دریافت شد. معاملات همچنان مجازی هستند و قیمت بروکر متصل نیست."
                    refresh()
                    marketLoadInProgress = false
                }
            } catch (e: Exception) {
                runOnUiThread {
                    marketDataStatus.text = "دریافت قیمت ناموفق: ${e.message ?: "خطای شبکه"}"
                    quotePriceView.text = "—"
                    quoteChangeView.text = "داده در دسترس نیست"
                    quoteOhlcView.text = "O —    H —    L —    C —"
                    analysisView.text = "تحلیل قابل اتکا در دسترس نیست؛ فید قیمت دریافت نشد."
                    buyButton.isEnabled = false; sellButton.isEnabled = false
                    buyButton.alpha = 0.55f; sellButton.alpha = 0.55f
                    marketLoadInProgress = false
                }
            }
        }.start()
    }

    private fun runAiAgentAnalysis() {
        val token = authToken
        if (token.isNullOrBlank()) {
            Toast.makeText(this, "برای استفاده از AI Desk ابتدا وارد حساب شوید.", Toast.LENGTH_LONG).show()
            return
        }
        val bars = marketBars.takeLast(200)
        if (bars.size < 55) {
            aiAgentView.text = "حداقل ۵۵ کندل معتبر برای تحلیل لازم است."
            return
        }
        val pair = selectedPair
        val interval = chartInterval
        aiAgentButton.isEnabled = false
        aiPaperButton.isEnabled = false
        aiPaperButton.alpha = 0.5f
        aiAgentView.text = "در حال تحلیل تکنیکال، رژیم بازار و کنترل ریسک..."
        Thread {
            var connection: HttpURLConnection? = null
            try {
                val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/ai-trader-agents/agent-runs"
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    setRequestProperty("Authorization", "Bearer $token")
                }
                val candleArray = JSONArray()
                bars.forEach { bar ->
                    candleArray.put(JSONObject()
                        .put("time", bar.time)
                        .put("open", bar.open)
                        .put("high", bar.high)
                        .put("low", bar.low)
                        .put("close", bar.close)
                        .put("volume", bar.volume))
                }
                val timeframe = when (interval) {
                    "1" -> "M1"; "5" -> "M5"; "15" -> "M15"; "30" -> "M30"
                    "60" -> "H1"; "240" -> "H4"; else -> "D1"
                }
                val payload = JSONObject()
                    .put("symbol", pair)
                    .put("timeframe", timeframe)
                    .put("account_balance", balance)
                    .put("risk_percent", 0.5)
                    .put("candles", candleArray)
                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                if (code !in 200..299) throw IllegalStateException("AI API HTTP $code: $body")
                val result = JSONObject(body)
                val runId = result.optString("id")
                val side = result.optString("consensus", "HOLD")
                val risk = result.optJSONObject("risk") ?: JSONObject()
                val riskPassed = risk.optBoolean("passed", false)
                val findings = result.optJSONArray("findings") ?: JSONArray()
                val findingText = (0 until findings.length()).joinToString("\n") { index ->
                    val item = findings.optJSONObject(index) ?: JSONObject()
                    "• ${item.optString("agent")}: ${item.optString("direction")} — ${item.optString("rationale")}"
                }
                val digits = if (pair.contains("JPY")) 3 else if (pair.endsWith("USDT")) 2 else 5
                val entry = result.optDouble("entry", 0.0)
                val stop = if (result.isNull("stop_loss")) "—" else String.format(java.util.Locale.US, "%.${digits}f", result.optDouble("stop_loss"))
                val target = if (result.isNull("take_profit")) "—" else String.format(java.util.Locale.US, "%.${digits}f", result.optDouble("take_profit"))
                val composite = result.optJSONObject("composite") ?: JSONObject()
                val dataQuality = result.optJSONObject("data_quality") ?: JSONObject()
                val warnings = dataQuality.optJSONArray("warnings") ?: JSONArray()
                val warningText = (0 until warnings.length()).joinToString("\n") { "⚠ " + warnings.optString(it) }
                val agents = result.optJSONObject("agents") ?: JSONObject()
                val technical = agents.optJSONObject("technical") ?: JSONObject()
                val volume = technical.optJSONObject("volume") ?: JSONObject()
                val derivatives = agents.optJSONObject("derivatives") ?: JSONObject()
                val sentiment = agents.optJSONObject("sentiment") ?: JSONObject()
                val volumeText = if (volume.optString("status") == "ok") String.format(java.util.Locale.US, "%.2fx", volume.optDouble("ratio")) else "ناموجود"
                val derivativesText = if (derivatives.optString("status") == "ok") {
                    "Funding: ${String.format(java.util.Locale.US, "%.4f", derivatives.optDouble("funding_pct"))}% | OI: ${String.format(java.util.Locale.US, "%.0f", derivatives.optDouble("open_interest_usd"))} USD | Basis: ${String.format(java.util.Locale.US, "%.4f", derivatives.optDouble("basis_pct"))}%"
                } else "مشتقات: ناموجود"
                val headlines = sentiment.optJSONArray("headlines") ?: JSONArray()
                val headlineText = (0 until minOf(2, headlines.length())).joinToString("\n") { index ->
                    val item = headlines.optJSONObject(index) ?: JSONObject()
                    "• ${item.optString("source")}: ${item.optString("title")}"
                }
                val message = "نتیجه: $side  •  هم‌سویی: ${String.format(java.util.Locale.US, "%.0f", composite.optDouble("directional_score", 0.0))}/100\n" +
                    "پوشش داده: ${composite.optInt("coverage_pct", 0)}%  •  کیفیت داده: ${dataQuality.optString("status", "نامشخص")}\n" +
                    "ورود: ${String.format(java.util.Locale.US, "%.${digits}f", entry)}  •  حدضرر: $stop  •  هدف: $target\n" +
                    "ریسک هدف: ${String.format(java.util.Locale.US, "%.2f", risk.optDouble("risk_amount"))} USD\n" +
                    "ریسک برآوردی تا حدضرر: ${String.format(java.util.Locale.US, "%.2f", risk.optDouble("estimated_loss_at_stop"))} USD\n" +
                    "تأیید حجم: $volumeText | $derivativesText\n" +
                    "$findingText\nاخبار مرتبط ۲۴ ساعت اخیر:\n$headlineText\n${result.optString("explanation")}\n$warningText\nحالت: ${result.optString("mode")} • فقط آزمایشی"
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    aiRunId = runId.takeIf { it.isNotBlank() }
                    aiAgentView.text = message
                    aiAgentButton.isEnabled = true
                    aiPaperButton.isEnabled = riskPassed && side != "HOLD" && aiRunId != null
                    aiPaperButton.alpha = if (aiPaperButton.isEnabled) 1f else 0.5f
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    aiAgentView.text = "تحلیل AI ناموفق بود: ${e.message ?: "خطای شبکه"}"
                    aiAgentButton.isEnabled = true
                    aiPaperButton.isEnabled = false
                    aiPaperButton.alpha = 0.5f
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun approveAiPaperOrder() {
        val token = authToken
        val runId = aiRunId
        if (token.isNullOrBlank() || runId.isNullOrBlank()) {
            Toast.makeText(this, "ابتدا تحلیل معتبر اجرا کنید.", Toast.LENGTH_LONG).show()
            return
        }
        aiPaperButton.isEnabled = false
        aiAgentView.text = aiAgentView.text.toString() + "\nدر حال ثبت سفارش آزمایشی..."
        Thread {
            var connection: HttpURLConnection? = null
            try {
                val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') +
                    "/functions/v1/ai-trader-agents/agent-runs/$runId/paper-order"
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 20000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    setRequestProperty("Authorization", "Bearer $token")
                }
                connection.outputStream.use { }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
                if (code !in 200..299) throw IllegalStateException("Paper order HTTP $code: $body")
                val order = JSONObject(body)
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    aiAgentView.text = aiAgentView.text.toString() +
                        "\nسفارش آزمایشی در Supabase ثبت شد: ${order.optString("side")} ${order.optString("symbol")} • حجم ${order.optDouble("quantity")}"
                    aiRunId = null
                    aiPaperButton.isEnabled = false
                    aiPaperButton.alpha = 0.5f
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    aiAgentView.text = aiAgentView.text.toString() + "\nثبت سفارش ناموفق: ${e.message ?: "خطای شبکه"}"
                    aiPaperButton.isEnabled = true
                    aiPaperButton.alpha = 1f
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun runMajorPairScanner() {
        scannerView.text = "در حال دریافت فهرست قراردادهای فعال و آماده‌سازی اسکن بازار..."
        Thread {
            val forexPairs = MarketUniverse.forexPairs
            val hyperliquidPairs = try { MarketDataClient.fetchHyperliquidMarkets() } catch (_: Exception) { emptyList() }
            val allPairs = (forexPairs + hyperliquidPairs).distinct()
            val changes = java.util.concurrent.ConcurrentHashMap<String, Double>()
            val latestPrices = java.util.concurrent.ConcurrentHashMap<String, Double>()
            val errors = java.util.Collections.synchronizedList(mutableListOf<String>())
            val executor = java.util.concurrent.Executors.newFixedThreadPool(4)
            try {
                val jobs = allPairs.map { pair ->
                    executor.submit {
                        try {
                            val isHyperliquid = pair.startsWith("HL:")
                            val bars = MarketDataClient.fetch(pair, if (isHyperliquid) "1h" else "60m")
                            if (bars.size < 25) error("داده ناکافی")
                            val first = bars[bars.size - 25].close
                            val last = bars.last().close
                            if (first <= 0.0 || !first.isFinite() || !last.isFinite()) error("قیمت نامعتبر")
                            changes[pair] = (last / first - 1.0) * 100.0
                            latestPrices[pair] = last
                        } catch (_: Exception) {
                            errors.add(pair)
                        }
                    }
                }
                jobs.forEach { job ->
                    try { job.get(45, java.util.concurrent.TimeUnit.SECONDS) }
                    catch (_: Exception) { job.cancel(true) }
                }
            } finally {
                executor.shutdownNow()
            }

            val forexChanges = changes.filterKeys { !it.startsWith("HL:") }
            val strength = mutableMapOf<String, MutableList<Double>>()
            forexChanges.forEach { (pair, change) ->
                if (pair.length >= 6) {
                    val base = pair.substring(0, 3)
                    val quote = pair.substring(3, 6)
                    strength.getOrPut(base) { mutableListOf() }.add(change)
                    strength.getOrPut(quote) { mutableListOf() }.add(-change)
                }
            }
            val rankedStrength = strength.mapValues { (_, values) -> values.average() }
                .entries.sortedByDescending { it.value }
            val rankedMarkets = changes.entries.sortedByDescending { kotlin.math.abs(it.value) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                watchlistQuotes = latestPrices.mapValues { (pair, price) -> price to (changes[pair] ?: 0.0) }
                watchlistView.text = rankedMarkets.take(60).joinToString("\n") { entry ->
                    val prefix = if (entry.key.startsWith("HL:")) "HL " else ""
                    "$prefix${entry.key.removePrefix("HL:")}   ${fmt(latestPrices[entry.key] ?: 0.0)}   ${String.format(java.util.Locale.US, "%+.2f", entry.value)}%"
                }.ifBlank { "هیچ نمادی داده معتبر دریافت نکرد." }
                val marketLines = rankedMarkets.take(40).joinToString("\n") {
                    "${it.key}: ${String.format(java.util.Locale.US, "%+.2f", it.value)}%"
                }.ifBlank { "بازار قابل رتبه‌بندی نیست." }
                val strengthLine = rankedStrength.joinToString("  •  ") {
                    "${it.key} ${String.format(java.util.Locale.US, "%+.2f", it.value)}%"
                }.ifBlank { "قدرت نسبی ارزهای فارکس قابل محاسبه نیست." }
                scannerView.text = "اسکن پویای بازار • تغییر تقریبی ۲۴ ساعت اخیر بر اساس ۲۵ کندل یک‌ساعته\n" +
                    "قراردادهای فعال Hyperliquid: ${hyperliquidPairs.size} | جفت‌ارزهای فارکس: ${forexPairs.size}\n" +
                    "داده معتبر: ${changes.size} از ${allPairs.size} نماد\n\n" +
                    "برترین تغییرات بازار (حداکثر ۴۰ مورد):\n$marketLines\n\n" +
                    "قدرت نسبی ارزهای فارکس: $strengthLine" +
                    if (errors.isNotEmpty()) "\n\nداده دریافت نشد/مهلت تمام شد (${errors.size}): ${errors.take(25).sorted().joinToString()}"+(if(errors.size>25) " ..." else "") else ""
            }
        }.start()
    }

    private fun updateStrategyLabel() {
        strategyView.text = "${selectedStrategy.name} • EMA ${selectedStrategy.emaPeriod} • ATR ${selectedStrategy.atrPeriod} • SL ${selectedStrategy.stopAtrMultiplier}×ATR • RR 1:${selectedStrategy.rewardRisk} • هزینه: اسپرد ${selectedStrategy.assumedSpreadPips} + لغزش ${selectedStrategy.assumedSlippagePips} + کمیسیون ${selectedStrategy.assumedCommissionPips} پیپ"
    }

    private fun showStrategyPicker() {
        val options = StrategyConfig.ALL.map { it.name }.toTypedArray()
        android.app.AlertDialog.Builder(this).setTitle("پروفایل استراتژی")
            .setItems(options) { _, which ->
                selectedStrategy = StrategyConfig.ALL[which]
                prefs.edit().putString("strategy_id", selectedStrategy.id).apply()
                updateStrategyLabel()
                backtestView.text = "پروفایل تغییر کرد؛ برای نتیجه جدید بک‌تست را دوباره اجرا کنید."
            }.setNegativeButton("لغو", null).show()
    }

    private fun runHistoricalBacktest() {
        val bars = marketBars.toList()
        val pair = selectedPair
        val config = selectedStrategy
        val requiredBars = maxOf(60, config.emaPeriod + 2, config.atrPeriod + 2)
        if (bars.size < requiredBars) {
            backtestView.text = "داده کافی نیست؛ برای پروفایل انتخاب‌شده حداقل $requiredBars کندل لازم است."
            return
        }
        backtestView.text = "در حال اجرای بک‌تست روی ${bars.size} کندل $pair..."
        Thread {
            try {
                val result = BacktestEngine.run(bars, pair, config)
                val pf = if (result.profitFactor.isInfinite()) "∞" else String.format(java.util.Locale.US, "%.2f", result.profitFactor)
                val recent = result.trades.takeLast(5).asReversed().joinToString("\n") {
                    "${it.side} • ${String.format(java.util.Locale.US, "%+.1f", it.netPips)} پیپ • ${it.exitReason}"
                }.ifBlank { "معامله‌ای تولید نشد." }
                val report = "گزارش بک‌تست $pair • ${config.name}\n" +
                    "تعداد معاملات: ${result.trades.size} | برد: ${result.wins} | باخت: ${result.losses}\n" +
                    "نرخ برد: ${String.format(java.util.Locale.US, "%.1f", result.winRate)}%\n" +
                    "خالص نتیجه: ${String.format(java.util.Locale.US, "%+.1f", result.netPips)} پیپ\n" +
                    "Profit Factor: $pf\n" +
                    "هزینه کل برآوردی: ${String.format(java.util.Locale.US, "%.1f", result.totalSpreadCostPips + result.totalSlippageCostPips + result.totalCommissionCostPips)} پیپ (اسپرد ${String.format(java.util.Locale.US, "%.1f", result.totalSpreadCostPips)}، لغزش ${String.format(java.util.Locale.US, "%.1f", result.totalSlippageCostPips)}، کمیسیون ${String.format(java.util.Locale.US, "%.1f", result.totalCommissionCostPips)})\n" +
                    "بیشترین افت سرمایه: ${String.format(java.util.Locale.US, "%.1f", result.maxDrawdownPips)} پیپ\n" +
                    "میانگین R: ${String.format(java.util.Locale.US, "%+.2f", result.averageRPips)}\n" +
                    "۵ معامله آخر:\n$recent\n" +
                    "تنظیمات: EMA ${config.emaPeriod}، ATR ${config.atrPeriod}، حدضرر ${config.stopAtrMultiplier}×ATR، نسبت سود به زیان 1:${config.rewardRisk}؛ هزینه‌های رفت‌وبرگشت فرضی: اسپرد ${config.assumedSpreadPips}، لغزش ${config.assumedSlippagePips} و کمیسیون معادل ${config.assumedCommissionPips} پیپ. ورود در بازشدن کندل بعدی؛ در برخورد هم‌زمان SL اولویت دارد. گپ و لغزش وابسته به نوسان/ساعت بازار مدل نشده‌اند؛ هزینه‌ها تخمینی‌اند و باید با بروکر جایگزین شوند."
                runOnUiThread {
                    if (!isFinishing && pair == selectedPair) backtestView.text = report
                }
            } catch (e: Exception) {
                runOnUiThread { if (!isFinishing) backtestView.text = "خطای بک‌تست: ${e.message ?: "نامشخص"}" }
            }
        }.start()
    }

    private fun updateMarketAnalytics() {
        if (candles.size < 55) { analysisView.text = "برای EMA50 حداقل ۵۵ کندل معتبر لازم است."; return }
        val ema = ema(50)
        val rsi = calculateRsi(14)
        val atrValue = atr(14)
        val last = candles.last().c
        val trend = if (last > ema) "صعودی" else if (last < ema) "نزولی" else "خنثی"
        val momentum = when { rsi >= 70 -> "اشباع خرید"; rsi <= 30 -> "اشباع فروش"; rsi > 55 -> "مومنتوم مثبت"; rsi < 45 -> "مومنتوم منفی"; else -> "خنثی" }
        val signal = when {
            last > ema && rsi in 50.0..69.9 -> "تمایل صعودی؛ تأیید ورود لازم است"
            last < ema && rsi in 30.1..50.0 -> "تمایل نزولی؛ تأیید ورود لازم است"
            else -> "بدون سیگنال قطعی"
        }
        analysisView.text = "روند نسبت به EMA50: $trend\nEMA50: ${fmt(ema)}\nRSI14: ${String.format(java.util.Locale.US, "%.1f", rsi)} • $momentum\nATR14: ${fmt(atrValue)}\nارزیابی: $signal\nاین خروجی تحلیل کمکی است، نه توصیه یا تضمین معامله."
    }

    private fun calculateRsi(period: Int): Double {
        val closes = candles.map { it.c }
        if (closes.size <= period) return 50.0
        var gains = 0.0; var losses = 0.0
        for (i in closes.size - period until closes.size) {
            val change = closes[i] - closes[i - 1]
            if (change > 0) gains += change else losses -= change
        }
        if (losses == 0.0) return 100.0
        val rs = (gains / period) / (losses / period)
        return 100.0 - (100.0 / (1.0 + rs))
    }

    private fun openManualTrade(side: String) {
        if (trade != null) {
            status.text = "ابتدا معامله باز فعلی را ببندید یا منتظر رسیدن به SL/TP بمانید."
            return
        }
        val price = candles.lastOrNull()?.c
        if (price == null || candles.size < 15) {
            status.text = "برای سفارش آزمایشی ابتدا حداقل ۱۵ کندل OHLC وارد کنید."
            return
        }
        val distance = atr(14) * 1.5
        if (!distance.isFinite() || distance <= 0.0) {
            status.text = "برای تعیین حد ضرر، داده ATR معتبر نیست."
            return
        }
        val sl = if (side == "BUY") price - distance else price + distance
        val tp = if (side == "BUY") price + distance * 1.5 else price - distance * 1.5
        trade = PaperTrade(side, price, sl, tp, 0.01)
        saveState()
        refresh()
        status.text = "معامله $side آزمایشی با حجم 0.01 لات ثبت شد."
    }

    private fun showRiskCalculator() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        fun numberField(label: String, value: String): EditText {
            box.addView(TextView(this).apply {
                text = label
                textSize = 12f
                setTextColor(0xFF91A4B8.toInt())
                setPadding(0, dp(7), 0, dp(2))
            })
            return EditText(this).apply {
                setSingleLine(true)
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                    android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText(value)
            }.also { box.addView(it) }
        }
        val balanceField = numberField("موجودی حساب (دلار)", String.format(java.util.Locale.US, "%.2f", balance))
        val riskField = numberField("ریسک هر معامله (درصد)", "1")
        val stopField = numberField("فاصله حد ضرر (پیپ)", "20")
        val pipField = numberField("ارزش هر پیپ برای یک لات (دلار)", "10")
        val result = TextView(this).apply {
            text = "حجم معامله پس از محاسبه نمایش داده می‌شود."
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, dp(12), 0, dp(8))
        }
        box.addView(result)
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("ماشین‌حساب مدیریت ریسک")
            .setView(box)
            .setNegativeButton("بستن", null)
            .setPositiveButton("محاسبه", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val capital = balanceField.text.toString().toDouble()
                    val riskPct = riskField.text.toString().toDouble()
                    val stopPips = stopField.text.toString().toDouble()
                    val pipValue = pipField.text.toString().toDouble()
                    require(capital > 0 && riskPct > 0 && riskPct <= 100 && stopPips > 0 && pipValue > 0)
                    val riskCash = capital * riskPct / 100.0
                    val rawLots = riskCash / (stopPips * pipValue)
                    val lots = (kotlin.math.floor(rawLots * 100.0) / 100.0).coerceAtMost(100.0)
                    val actualRisk = lots * stopPips * pipValue
                    result.text = "حجم پیشنهادی: %.2f لات\nحداکثر زیان برآوردی: \$%.2f\nریسک هدف: \$%.2f".format(
                        java.util.Locale.US, lots, actualRisk, riskCash
                    ) + "\n\nارزش پیپ را متناسب با نماد و ارز حساب تنظیم کنید. کارمزد، لغزش و گپ در این محاسبه نیست."
                } catch (_: Exception) {
                    result.text = "مقادیر معتبر و بزرگ‌تر از صفر وارد کنید؛ درصد ریسک باید حداکثر ۱۰۰ باشد."
                }
            }
        }
        dialog.show()
    }


    private fun showPairPicker() {
        val basePairs = listOf(
            "EURUSD","GBPUSD","USDJPY","USDCHF","USDCAD","AUDUSD","NZDUSD",
            "EURGBP","EURJPY","EURCHF","EURCAD","EURAUD","EURNZD","GBPJPY","GBPCHF",
            "GBPCAD","GBPAUD","GBPNZD","AUDJPY","AUDCHF","AUDCAD","AUDNZD","NZDJPY",
            "NZDCHF","NZDCAD","CADJPY","CADCHF","CHFJPY","USDSGD","USDHKD","USDCNH",
            "USDTRY","USDMXN","USDZAR","USDSEK","USDNOK","USDDKK","USDPLN","USDCZK",
            "USDHUF","USDILS","USDKRW","USDINR","USDBRL","USDRUB","USDTHB","EURSEK",
            "EURNOK","EURDKK","EURPLN","EURHUF","EURCZK","EURTRY","EURZAR","EURSGD",
            "EURHKD","GBPSEK","GBPNOK","GBPDKK","GBPPLN","GBPSGD","GBPZAR","AUDSGD",
            "AUDHKD","NZDSGD","NZDHKD","CADSGD","CHFSGD","SGDJPY","HKDJPY","NOKJPY",
            "SEKJPY","TRYJPY","ZARJPY","BTCUSDT","ETHUSDT","BNBUSDT","SOLUSDT","XRPUSDT",
            "ADAUSDT","DOGEUSDT"
        )
        val loading = android.app.AlertDialog.Builder(this)
            .setTitle("دریافت بازارها")
            .setMessage("در حال دریافت فهرست قراردادهای دائمی فعال Hyperliquid...")
            .setNegativeButton("لغو", null).create()
        loading.show()
        Thread {
            val hyperliquid = try { MarketDataClient.fetchHyperliquidMarkets() } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                loading.dismiss()
                showPairPickerWithPairs((basePairs + hyperliquid).distinct(), hyperliquid.size)
            }
        }.start()
    }

    private fun showPairPickerWithPairs(pairs: List<String>, hyperliquidCount: Int) {
        val search = EditText(this).apply {
            hint = "جست‌وجوی نماد؛ مثل HL:BTC یا GBPJPY"
            isSingleLine = true
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val list = ListView(this)
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, pairs)
        list.adapter = adapter
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(search, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, dp(360)))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("انتخاب نماد • $hyperliquidCount قرارداد Hyperliquid")
            .setView(container).setNegativeButton("بستن", null).create()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { adapter.filter.filter(s) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        list.setOnItemClickListener { _, _, position, _ ->
            selectedPair = adapter.getItem(position) ?: return@setOnItemClickListener
            prefs.edit().putString("selected_pair", selectedPair).apply()
            pairTitle.text = selectedPair
            loadTradingViewChart(chartWebView, chartInterval, selectedPair)
            loadMarketData()
            openChartPage?.invoke()
            status.text = "نماد $selectedPair انتخاب شد؛ نمودار و داده‌های بازار در حال بارگذاری است."
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun renderLightweightChart(view: WebView, pair: String, bars: List<MarketBar>) {
        if (bars.isEmpty()) return
        val rows = JSONArray()
        bars.forEach { bar ->
            rows.put(JSONObject().put("time", bar.time).put("open", bar.open)
                .put("high", bar.high).put("low", bar.low).put("close", bar.close))
        }
        val html = """
            <!doctype html><html lang="fa" dir="rtl"><head>
            <meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <script src="https://unpkg.com/lightweight-charts@4.1.0/dist/lightweight-charts.standalone.production.js"></script>
            <style>
              *{box-sizing:border-box}html,body{margin:0;width:100%;height:100%;overflow:hidden;background:#131722;color:#d1d4dc;font-family:sans-serif}
              #top{height:38px;display:flex;align-items:center;padding:0 10px;gap:8px;background:#1e222d;font-size:12px}
              #symbol{color:#fff;font-weight:700;direction:ltr}#price{margin-right:auto;direction:ltr;color:#26a69a;font-weight:700}
              #ohlc{color:#9aa4b2;direction:ltr;font-size:10px}#chart{width:100%;height:calc(100% - 38px)}
            </style></head><body>
            <div id="top"><span id="symbol">$pair</span><span id="ohlc"></span><span id="price">—</span></div>
            <div id="chart"></div>
            <script>
              const bars = $rows;
              const host = document.getElementById('chart');
              const chart = LightweightCharts.createChart(host,{
                layout:{background:{color:'#131722'},textColor:'#d1d4dc'},
                grid:{vertLines:{color:'#1e222d'},horzLines:{color:'#1e222d'}},
                crosshair:{mode:LightweightCharts.CrosshairMode.Normal},
                rightPriceScale:{borderColor:'#2a2e39'},
                timeScale:{borderColor:'#2a2e39',timeVisible:true,secondsVisible:false}
              });
              const series = chart.addCandlestickSeries({
                upColor:'#26a69a',downColor:'#ef5350',borderUpColor:'#26a69a',
                borderDownColor:'#ef5350',wickUpColor:'#26a69a',wickDownColor:'#ef5350'
              });
              const data=bars.map(b=>({time:Number(b.time),open:b.open,high:b.high,low:b.low,close:b.close}));
              series.setData(data);
              const last=data[data.length-1], digits=('$pair'.includes('JPY')?3:5);
              document.getElementById('price').textContent=last.close.toFixed(digits);
              document.getElementById('ohlc').textContent='O '+last.open.toFixed(digits)+' H '+last.high.toFixed(digits)+' L '+last.low.toFixed(digits)+' C '+last.close.toFixed(digits);
              chart.timeScale().fitContent();
              new ResizeObserver(()=>chart.applyOptions({width:host.clientWidth,height:host.clientHeight})).observe(host);
            </script></body></html>
        """.trimIndent()
        view.loadDataWithBaseURL("https://unpkg.com/", html, "text/html", "UTF-8", null)
    }

    private fun loadTradingViewChart(view: WebView, interval: String, pair: String) {
        val html = """
            <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
            <style>html,body,#tv_chart{margin:0;width:100%;height:100%;background:#0b1524;overflow:hidden}</style>
            </head><body><div id="tv_chart">
            <div class="tradingview-widget-container" style="height:100%;width:100%">
              <div class="tradingview-widget-container__widget" style="height:calc(100% - 24px);width:100%"></div>
              <div class="tradingview-widget-copyright" style="font-size:9px;text-align:center;color:#91a4b8">
                <a href="https://www.tradingview.com/symbols/$pair/" target="_blank">$pair</a> · TradingView
              </div>
              <script type="text/javascript" src="https://s3.tradingview.com/external-embedding/embed-widget-advanced-chart.js" async>
              {
                "autosize": true, "symbol": "FX_IDC:$pair", "interval": "$interval",
                "timezone": "Etc/UTC", "theme": "dark", "style": "1",
                "locale": "en", "allow_symbol_change": false,
                "hide_side_toolbar": false, "withdateranges": true,
                "hide_volume": true, "support_host": "https://www.tradingview.com"
              }
              </script>
            </div></div></body></html>
        """.trimIndent()
        view.loadDataWithBaseURL("https://www.tradingview.com", html, "text/html", "UTF-8", null)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun weight() = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(4, 4, 4, 4) }
    private fun label(s: String, size: Int, bold: Boolean) = TextView(this).apply {
        text = s; textSize = size.toFloat(); setTextColor(0xFF17212B.toInt())
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(4, 10, 4, 10)
    }
    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText; textSize = 16f; inputType = 8194
        setSingleLine(true)
    }


    @Deprecated("Legacy activity result API kept for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 4101 || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        try {
            var imported = 0
            var skipped = 0
            contentResolver.openInputStream(uri)?.use { stream ->
                BufferedReader(InputStreamReader(stream)).useLines { lines ->
                    lines.forEach { raw ->
                        val line = raw.trim()
                        if (line.isBlank() || line.startsWith("timestamp", true)) return@forEach
                        val p = line.split(",")
                        try {
                            // Dukascopy CSV: timestamp,open,high,low,close[,volume]
                            val offset = if (p.size >= 5) 1 else 0
                            val o = p[offset].trim().toDouble()
                            val h = p[offset + 1].trim().toDouble()
                            val l = p[offset + 2].trim().toDouble()
                            val c = p[offset + 3].trim().toDouble()
                            if (!o.isFinite() || !h.isFinite() || !l.isFinite() || !c.isFinite() ||
                                l <= 0 || h < max(o, c) || l > minOf(o, c) || h < l) {
                                skipped++
                            } else {
                                val candle = Candle(o, h, l, c)
                                candles.add(candle)
                                if (candles.size > 300) candles.removeAt(0)
                                manageTrade(candle)
                                if (trade == null && candles.size >= 51) evaluateSignal()
                                imported++
                            }
                        } catch (_: Exception) { skipped++ }
                    }
                }
            } ?: run { status.text = "فایل قابل خواندن نیست."; return }
            saveState()
            refresh()
            status.text = "ورود CSV تمام شد: $imported کندل وارد شد؛ $skipped ردیف رد شد. مجموع داده‌های نگهداری‌شده: ${candles.size}"
        } catch (e: Exception) {
            status.text = "خطا در خواندن CSV: ${e.message ?: "نامشخص"}"
        }
    }

    private fun addCandle() {
        try {
            val candle = Candle(
                oInput.text.toString().toDouble(),
                hInput.text.toString().toDouble(),
                lInput.text.toString().toDouble(),
                cInput.text.toString().toDouble()
            )
            if (candle.l <= 0 || candle.h < max(candle.o, candle.c) ||
                candle.l > minOf(candle.o, candle.c) || candle.h < candle.l) {
                status.text = "مقادیر کندل معتبر نیستند."; return
            }
            candles.add(candle)
            if (candles.size > 300) candles.removeAt(0)
            manageTrade(candle)
            if (trade == null && candles.size >= 51) evaluateSignal()
            saveState(); refresh()
            oInput.text.clear(); hInput.text.clear(); lInput.text.clear(); cInput.text.clear()
            status.text = "کندل ثبت شد. تعداد داده‌ها: ${candles.size}"
        } catch (_: Exception) { status.text = "چهار مقدار عددی معتبر وارد کنید." }
    }

    private fun ema(period: Int): Double {
        val values = candles.map { it.c }
        val k = 2.0 / (period + 1)
        var e = values.take(period).average()
        for (v in values.drop(period)) e = v * k + e * (1 - k)
        return e
    }

    private fun atr(period: Int = 14): Double {
        val trs = candles.zipWithNext().map { (p, x) ->
            max(x.h - x.l, max(abs(x.h - p.c), abs(x.l - p.c)))
        }
        return trs.takeLast(period).average()
    }

    private fun evaluateSignal() {
        if (selectedPair.endsWith("USDT")) return
        val config = selectedStrategy
        val a = atr(config.atrPeriod)
        if (a <= 0 || candles.size < maxOf(51, config.emaPeriod + 1)) return
        val prev = candles[candles.lastIndex - 1]
        val cur = candles.last()
        val trend = ema(config.emaPeriod)
        val bull = prev.c < prev.o && cur.c > cur.o && cur.c > prev.o && cur.o < prev.c
        val bear = prev.c > prev.o && cur.c < cur.o && cur.c < prev.o && cur.o > prev.c
        val side = when {
            bull && cur.c > trend -> "BUY"
            bear && cur.c < trend -> "SELL"
            else -> return
        }
        val riskDistance = a * config.stopAtrMultiplier
        val entry = cur.c
        val sl = if (side == "BUY") entry - riskDistance else entry + riskDistance
        val tp = if (side == "BUY") entry + riskDistance * config.rewardRisk else entry - riskDistance * config.rewardRisk
        // USD-account approximation: $10 per pip per 1.00 lot; pip = 0.0001.
        val lots = ((balance * 0.0025) / (riskDistance / 0.0001 * 10.0))
            .coerceIn(0.01, 100.0)
        trade = PaperTrade(side, entry, sl, tp, lots)
        status.text = "سیگنال آزمایشی $side ایجاد شد."
    }

    private fun manageTrade(c: Candle) {
        val t = trade ?: return
        val slHit = if (t.side == "BUY") c.l <= t.sl else c.h >= t.sl
        val tpHit = if (t.side == "BUY") c.h >= t.tp else c.l <= t.tp
        if (!slHit && !tpHit) return
        // Conservative rule: if both levels are touched in one candle, count SL first.
        val exit = if (slHit) t.sl else t.tp
        val direction = if (t.side == "BUY") 1 else -1
        val pnl = (exit - t.entry) * direction / 0.0001 * 10.0 * t.lots
        balance += pnl
        val line = "${t.side} | Entry ${fmt(t.entry)} | Exit ${fmt(exit)} | P/L ${fmt(pnl)} USD"
        val old = prefs.getString("history", "") ?: ""
        prefs.edit().putString("history", (line + "\n" + old).take(5000)).apply()
        trade = null
    }

    private fun fmt(v: Double) = String.format(java.util.Locale.US, "%.5f", v)

    private fun refresh() {
        balanceView.text = "موجودی مجازی: $" + String.format(java.util.Locale.US, "%.2f", balance)
        openView.text = trade?.let { "معامله باز: ${it.side} | SL ${fmt(it.sl)} | TP ${fmt(it.tp)}" }
            ?: "معامله باز: ندارد"
        history.text = prefs.getString("history", "")?.ifBlank { "هنوز معامله‌ای بسته نشده است." }
            ?: "هنوز معامله‌ای بسته نشده است."
    }

    private fun saveState() {
        val arr = JSONArray()
        candles.forEach { arr.put(JSONObject().put("o",it.o).put("h",it.h).put("l",it.l).put("c",it.c)) }
        val ed = prefs.edit().putString("candles", arr.toString()).putFloat("balance", balance.toFloat())
            .putBoolean("hasTrade", trade != null)
        trade?.let { ed.putString("trade", JSONObject().put("side",it.side).put("entry",it.entry)
            .put("sl",it.sl).put("tp",it.tp).put("lots",it.lots).toString()) }
        ed.apply()
    }

    private fun loadState() {
        balance = prefs.getFloat("balance", 10000f).toDouble()
        try {
            val arr = JSONArray(prefs.getString("candles", "[]"))
            for (i in 0 until arr.length()) {
                val x = arr.getJSONObject(i)
                candles.add(Candle(x.getDouble("o"),x.getDouble("h"),x.getDouble("l"),x.getDouble("c")))
            }
            if (prefs.getBoolean("hasTrade", false)) {
                val x = JSONObject(prefs.getString("trade", "{}") ?: "{}")
                trade = PaperTrade(x.getString("side"),x.getDouble("entry"),x.getDouble("sl"),
                    x.getDouble("tp"),x.getDouble("lots"))
            }
        } catch (_: Exception) { candles.clear(); trade = null }
    }
}