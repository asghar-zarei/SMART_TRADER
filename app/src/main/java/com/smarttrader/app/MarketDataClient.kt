package com.smarttrader.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class MarketBar(val time: Long, val open: Double, val high: Double, val low: Double, val close: Double)


object MarketUniverse {
    // 7 majors + 21 liquid major crosses. Availability is verified at scan time.
    val forexPairs = listOf(
        "EURUSD", "GBPUSD", "USDJPY", "USDCHF", "USDCAD", "AUDUSD", "NZDUSD",
        "EURGBP", "EURJPY", "EURCHF", "EURCAD", "EURAUD", "EURNZD",
        "GBPJPY", "GBPCHF", "GBPCAD", "GBPAUD", "GBPNZD",
        "AUDJPY", "AUDCHF", "AUDCAD", "AUDNZD",
        "NZDJPY", "NZDCHF", "NZDCAD",
        "CADJPY", "CADCHF", "CHFJPY"
    )
}

object MarketDataClient {
    fun fetch(pair: String, interval: String): List<MarketBar> {
        if (pair.uppercase().endsWith("USDT")) return fetchBinanceSpot(pair.uppercase(), interval)
        val symbol = pair.uppercase() + "=X"
        val encoded = URLEncoder.encode(symbol, "UTF-8")
        val range = when (interval) { "1d" -> "6mo"; "60m" -> "30d"; else -> "5d" }
        val endpoint = "https://query1.finance.yahoo.com/v8/finance/chart/$encoded?range=$range&interval=$interval"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("User-Agent", "Mozilla/5.0 SMART-TRADER/1.0")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: error("پاسخ خالی از منبع قیمت")
            if (code !in 200..299) error("منبع قیمت HTTP $code")
            val root = JSONObject(body).getJSONObject("chart")
            val chartError = root.optJSONObject("error")
            if (chartError != null && !chartError.isNull("description")) kotlin.error(chartError.optString("description"))
            val result = root.getJSONArray("result").optJSONObject(0) ?: error("نماد در منبع داده پیدا نشد")
            val timestamps = result.getJSONArray("timestamp")
            val quote = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0)
            val opens = quote.getJSONArray("open")
            val highs = quote.getJSONArray("high")
            val lows = quote.getJSONArray("low")
            val closes = quote.getJSONArray("close")
            val bars = ArrayList<MarketBar>()
            for (i in 0 until timestamps.length()) {
                if (opens.isNull(i) || highs.isNull(i) || lows.isNull(i) || closes.isNull(i)) continue
                val o = opens.getDouble(i); val h = highs.getDouble(i)
                val l = lows.getDouble(i); val c = closes.getDouble(i)
                if (o > 0 && l > 0 && h >= maxOf(o, c) && l <= minOf(o, c) && h >= l) {
                    bars.add(MarketBar(timestamps.getLong(i), o, h, l, c))
                }
            }
            if (bars.size < 55) error("داده کافی دریافت نشد؛ تعداد کندل معتبر: ${bars.size}")
            return bars
        } finally {
            connection.disconnect()
        }
    }
    private fun fetchBinanceSpot(symbol: String, interval: String): List<MarketBar> {
        val binanceInterval = when (interval) {
            "1m", "5m", "15m", "30m", "1h", "4h", "1d" -> interval
            "60m" -> "1h"
            else -> error("تایم‌فریم $interval در فید بایننس پشتیبانی نمی‌شود")
        }
        val endpoint = "https://api.binance.com/api/v3/klines?symbol=$symbol&interval=$binanceInterval&limit=200"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 15000
            setRequestProperty("User-Agent", "SMART-TRADER/1.0")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: error("پاسخ خالی از Binance")
            if (code !in 200..299) error("Binance HTTP $code: $body")
            val rows = org.json.JSONArray(body)
            val bars = ArrayList<MarketBar>()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONArray(i) ?: continue
                if (row.length() < 5) continue
                val time = row.getLong(0) / 1000L
                val o = row.getString(1).toDoubleOrNull() ?: continue
                val h = row.getString(2).toDoubleOrNull() ?: continue
                val l = row.getString(3).toDoubleOrNull() ?: continue
                val c = row.getString(4).toDoubleOrNull() ?: continue
                if (o > 0 && l > 0 && h >= maxOf(o, c) && l <= minOf(o, c) && h >= l) {
                    bars.add(MarketBar(time, o, h, l, c))
                }
            }
            if (bars.size < 55) error("Binance داده کافی برنگرداند: ${bars.size} کندل")
            return bars
        } finally {
            connection.disconnect()
        }
    }

}
