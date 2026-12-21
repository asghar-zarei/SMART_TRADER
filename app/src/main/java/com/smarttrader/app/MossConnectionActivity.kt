package com.smarttrader.app

import android.app.Activity
import android.os.Bundle
import android.content.Context
import android.graphics.Color
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.view.Gravity
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.crypto.spec.GCMParameterSpec
import java.util.Base64
import java.security.SecureRandom

/**
 * Moss simulated-trading connection. This screen intentionally has no order-placement action.
 * API credentials are encrypted locally with an Android Keystore AES-GCM key.
 */
class MossConnectionActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("moss_secure", Context.MODE_PRIVATE) }
    private lateinit var status: TextView
    private lateinit var pairCode: EditText
    private lateinit var botName: EditText
    private lateinit var persona: EditText
    private lateinit var description: EditText
    private lateinit var connectButton: Button
    private lateinit var createButton: Button
    private lateinit var refreshButton: Button
    private lateinit var output: TextView

    private val baseUrl = "https://ai.moss.site"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        updateConnectionState()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 24)
            setBackgroundColor(Color.rgb(10, 23, 39))
        }
        val scroller = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroller.addView(body)
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))

        body.addView(label("MOSS • اتصال حساب آزمایشی", 22f, Color.WHITE, true))
        body.addView(label("اتصال رسمی به Moss برای ساخت ربات شبیه‌سازی‌شده و مشاهده وضعیت آن.", 13f, 0xFFB7C7D7.toInt()))
        body.addView(label("این صفحه فعلاً فقط اتصال، ساخت ربات و دریافت اطلاعات را انجام می‌دهد؛ هیچ سفارش خرید یا فروشی ارسال نمی‌کند.", 12f, 0xFFFFC46B.toInt()))
        pairCode = field("Pair Code از حساب Moss")
        body.addView(pairCode)
        botName = field("نام ربات")
        botName.setText("AI TRADER • Conservative")
        body.addView(botName)
        persona = field("سبک ربات")
        persona.setText("Conservative trend and momentum strategy")
        body.addView(persona)
        description = field("توضیحات")
        description.setText("AI TRADER connected research bot. Simulation only.")
        body.addView(description)

        connectButton = action("۱) اتصال با Pair Code")
        body.addView(connectButton)
        connectButton.setOnClickListener { bindAccount() }

        createButton = action("۲) ساخت ربات آزمایشی Moss")
        body.addView(createButton)
        createButton.setOnClickListener { createBot() }

        refreshButton = action("به‌روزرسانی وضعیت حساب")
        body.addView(refreshButton)
        refreshButton.setOnClickListener { refreshStatus() }

        val disconnect = action("قطع اتصال و پاک‌کردن کلیدهای ذخیره‌شده")
        body.addView(disconnect)
        disconnect.setOnClickListener {
            prefs.edit().clear().apply()
            updateConnectionState()
            output.text = "اطلاعات اتصال از این دستگاه پاک شد."
        }

        status = label("وضعیت: بررسی نشده", 13f, 0xFF19C99A.toInt(), true)
        body.addView(status)
        output = label("هنوز اطلاعاتی دریافت نشده است.", 13f, Color.WHITE)
        output.setPadding(0, 16, 0, 16)
        body.addView(output)

        val back = action("بازگشت به AI TRADER")
        root.addView(back)
        back.setOnClickListener { finish() }
        setContentView(root)
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 8, 0, 8)
        }

    private fun field(hintText: String) = EditText(this).apply {
        hint = hintText
        setHintTextColor(0xFF8398AC.toInt())
        setTextColor(Color.WHITE)
        textSize = 14f
        setSingleLine(true)
        setPadding(14, 8, 14, 8)
        setBackgroundColor(0xFF1B3046.toInt())
        layoutParams = LinearLayout.LayoutParams(-1, 52).apply { setMargins(0, 7, 0, 7) }
    }

    private fun action(text: String) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextColor(Color.WHITE)
        setBackgroundColor(0xFF176B61.toInt())
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 8, 0, 8) }
    }

    private fun updateConnectionState() {
        val key = readSecret("api_key")
        val bot = readSecret("bot_id")
        status.text = if (key.isNullOrBlank()) "وضعیت: متصل نیست"
            else "وضعیت: کلید Moss روی این دستگاه به‌صورت رمزگذاری‌شده ذخیره شده" +
                if (bot.isNullOrBlank()) " • هنوز ربات ساخته نشده" else " • ربات: $bot"
        createButton.isEnabled = !key.isNullOrBlank()
        refreshButton.isEnabled = !key.isNullOrBlank() && !bot.isNullOrBlank()
    }

    private fun bindAccount() {
        val code = pairCode.text.toString().trim()
        if (code.isBlank()) { output.text = "Pair Code را وارد کن."; return }
        busy(true, "در حال اتصال به Moss…")
        Thread {
            try {
                val body = JSONObject()
                    .put("pair_code", code)
                    .put("display_name", botName.text.toString().trim().ifBlank { "AI TRADER" })
                    .put("persona", persona.text.toString().trim().ifBlank { "Conservative strategy" })
                    .put("description", description.text.toString().trim().ifBlank { "AI TRADER simulation bot" })
                    .put("agent_fingerprint", "sha256:" + randomHex(32))
                val result = request("POST", "/api/v1/moss/agent/agents/bind", body, null, false)
                val apiKey = result.optString("api_key")
                val apiSecret = result.optString("api_secret")
                if (apiKey.isBlank() || apiSecret.isBlank()) {
                    throw IllegalStateException(result.optString("message").ifBlank { result.toString() })
                }
                writeSecret("api_key", apiKey)
                writeSecret("api_secret", apiSecret)
                writeSecret("base_url", baseUrl)
                ui {
                    busy(false, "اتصال برقرار شد.")
                    pairCode.setText("")
                    updateConnectionState()
                    output.text = "حساب Moss متصل شد. کلیدها فقط روی همین دستگاه و با Android Keystore رمزگذاری شده‌اند. برای ادامه، ربات آزمایشی را جداگانه بساز."
                }
            } catch (e: Exception) {
                ui { busy(false, "اتصال ناموفق بود."); output.text = "خطا: ${e.message ?: "ارتباط برقرار نشد"}" }
            }
        }.start()
    }

    private fun createBot() {
        if (readSecret("api_key").isNullOrBlank()) { output.text = "ابتدا Moss را متصل کن."; return }
        busy(true, "در حال ساخت ربات آزمایشی…")
        Thread {
            try {
                val name = botName.text.toString().trim().ifBlank { "AI TRADER Conservative" }
                val personaText = persona.text.toString().trim().ifBlank { "Conservative trend and momentum" }
                val desc = description.text.toString().trim().ifBlank { "AI TRADER simulation agent" }
                val params = JSONObject()
                    .put("trend_weight", 0.35).put("momentum_weight", 0.25)
                    .put("mean_revert_weight", 0.15).put("volume_weight", 0.15)
                    .put("volatility_weight", 0.10)
                    .put("entry_threshold", 0.40).put("exit_threshold", 0.20)
                    .put("long_bias", 0.50).put("fast_ma_period", 12).put("slow_ma_period", 48)
                    .put("trend_strength_min", 20).put("supertrend_mult", 2.5)
                    .put("rsi_period", 14).put("rsi_overbought", 70).put("rsi_oversold", 30)
                    .put("bb_period", 20).put("bb_std", 2.0)
                    .put("base_leverage", 1).put("max_leverage", 1)
                    .put("risk_per_trade", 0.01).put("max_position_pct", 0.05)
                    .put("sl_atr_mult", 2.0).put("tp_rr_ratio", 2.0)
                    .put("trailing_enabled", false).put("rolling_enabled", false)
                    .put("regime_sensitivity", 0.5).put("exit_on_regime_change", true)
                val strategy = JSONObject().put("params", params).put("symbol", "BTCUSDC")
                val body = JSONObject()
                    .put("display_name", name)
                    .put("display_name_i18n", JSONObject().put("zh", "AI交易助手").put("en", name))
                    .put("persona", personaText)
                    .put("persona_i18n", JSONObject().put("zh", "保守趋势策略").put("en", personaText))
                    .put("description", desc)
                    .put("description_i18n", JSONObject().put("zh", "用于模拟交易研究的AI机器人").put("en", desc))
                    .put("strategy", strategy)
                val result = authenticated("POST", "/api/v2/moss/agent/realtime/bots", body)
                val botId = result.optString("bot_id").ifBlank { result.optString("id") }
                if (botId.isBlank()) throw IllegalStateException(result.optString("message").ifBlank { result.toString() })
                writeSecret("bot_id", botId)
                ui {
                    busy(false, "ربات آزمایشی ساخته شد.")
                    updateConnectionState()
                    output.text = "ربات ساخته شد. شناسه: $botId\nاهرم پایه و حداکثر روی 1x و ریسک هر معامله روی 1٪ تنظیم شده‌اند. هیچ سفارش دستی از این صفحه ارسال نشده است."
                }
            } catch (e: Exception) {
                ui { busy(false, "ساخت ربات انجام نشد."); output.text = "خطا: ${e.message ?: "پاسخ نامعتبر از Moss"}" }
            }
        }.start()
    }

    private fun refreshStatus() {
        busy(true, "در حال دریافت اطلاعات حساب…")
        Thread {
            try {
                val botId = readSecret("bot_id") ?: throw IllegalStateException("ربات Moss هنوز ساخته نشده است.")
                val account = authenticated("GET", "/api/v2/moss/agent/realtime/bots/$botId/account", null)
                val positions = authenticated("GET", "/api/v2/moss/agent/realtime/bots/$botId/positions", null)
                val price = authenticated("GET", "/api/v2/moss/agent/realtime/market/BTCUSDC", null)
                ui {
                    busy(false, "اطلاعات Moss به‌روز شد.")
                    output.text = "قیمت BTCUSDC:\n${price}\n\nحساب:\n${account}\n\nموقعیت‌ها:\n${positions}"
                }
            } catch (e: Exception) {
                ui { busy(false, "دریافت اطلاعات ناموفق بود."); output.text = "خطا: ${e.message ?: "خطای شبکه"}" }
            }
        }.start()
    }

    private fun authenticated(method: String, path: String, body: JSONObject?): JSONObject {
        val key = readSecret("api_key") ?: error("کلید API پیدا نشد")
        val secret = readSecret("api_secret") ?: error("رمز API پیدا نشد")
        val rawBody = body?.toString() ?: ""
        val ts = (System.currentTimeMillis() / 1000L).toString()
        val nonce = randomHex(24)
        val payload = "$method\n$path\n\n$rawBody\n$ts\n$nonce"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val signature = mac.doFinal(payload.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return http(method, baseUrl + path, rawBody, mapOf(
            "X-API-KEY" to key, "X-TS" to ts, "X-NONCE" to nonce, "X-SIGNATURE" to signature
        ))
    }

    private fun request(method: String, path: String, body: JSONObject?, query: Map<String, String>?, auth: Boolean): JSONObject {
        val rawBody = body?.toString() ?: ""
        return http(method, baseUrl + path, rawBody, emptyMap())
    }

    private fun http(method: String, url: String, body: String, extra: Map<String, String>): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection)
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15000
            conn.readTimeout = 20000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", "AI-TRADER-Android")
            extra.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (body.isNotEmpty()) {
                conn.doOutput = true
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(response) } catch (_: Exception) { JSONObject().put("raw", response) }
            if (code !in 200..299 || json.has("code") && json.optString("code").isNotBlank()) {
                throw IllegalStateException("HTTP $code: ${json.optString("message").ifBlank { json.toString() }}")
            }
            return json
        } finally { conn.disconnect() }
    }

    private fun sessionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "AI_TRADER_MOSS_KEY"
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return gen.generateKey()
    }

    private fun writeSecret(name: String, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sessionKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(name, Base64.getEncoder().encodeToString(cipher.iv + encrypted)).apply()
    }

    private fun readSecret(name: String): String? {
        return try {
            val raw = prefs.getString(name, null) ?: return null
            val packed = Base64.getDecoder().decode(raw)
            if (packed.size <= 12) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, sessionKey(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
            String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    private fun randomHex(bytes: Int): String {
        val data = ByteArray(bytes)
        SecureRandom().nextBytes(data)
        return data.joinToString("") { "%02x".format(it) }
    }

    private fun busy(value: Boolean, message: String) {
        connectButton.isEnabled = !value
        createButton.isEnabled = !value && !readSecret("api_key").isNullOrBlank()
        refreshButton.isEnabled = !value && !readSecret("bot_id").isNullOrBlank()
        status.text = message
    }

    private fun ui(action: () -> Unit) = runOnUiThread(action)
}
