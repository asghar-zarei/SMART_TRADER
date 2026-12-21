package com.smarttrader.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class StrategyConfig(
    val id: String,
    val name: String,
    val emaPeriod: Int,
    val atrPeriod: Int,
    val stopAtrMultiplier: Double,
    val rewardRisk: Double,
    val assumedSpreadPips: Double,
    val assumedSlippagePips: Double = 0.2,
    val assumedCommissionPips: Double = 0.5
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(emaPeriod >= 5 && atrPeriod >= 2)
        require(stopAtrMultiplier.isFinite() && stopAtrMultiplier > 0.0)
        require(rewardRisk.isFinite() && rewardRisk > 0.0)
        require(assumedSpreadPips.isFinite() && assumedSpreadPips >= 0.0)
        require(assumedSlippagePips.isFinite() && assumedSlippagePips >= 0.0)
        require(assumedCommissionPips.isFinite() && assumedCommissionPips >= 0.0)
    }

    companion object {
        val BALANCED = StrategyConfig("balanced", "متعادل EMA50", 50, 14, 1.5, 1.5, 1.0, 0.2, 0.5)
        val CONSERVATIVE = StrategyConfig("conservative", "محافظ EMA100", 100, 21, 2.0, 1.5, 1.2, 0.2, 0.5)
        val FAST = StrategyConfig("fast", "سریع EMA20", 20, 10, 1.2, 2.0, 1.0, 0.3, 0.5)
        val ALL = listOf(BALANCED, CONSERVATIVE, FAST)

        fun byId(id: String?): StrategyConfig = ALL.firstOrNull { it.id == id } ?: BALANCED
    }
}

data class BacktestTrade(
    val side: String,
    val entry: Double,
    val exit: Double,
    val netPips: Double,
    val riskPips: Double,
    val exitReason: String
)

data class BacktestResult(
    val trades: List<BacktestTrade>,
    val wins: Int,
    val losses: Int,
    val netPips: Double,
    val grossProfitPips: Double,
    val grossLossPips: Double,
    val maxDrawdownPips: Double,
    val profitFactor: Double,
    val winRate: Double,
    val averageRPips: Double,
    val totalSpreadCostPips: Double,
    val totalSlippageCostPips: Double,
    val totalCommissionCostPips: Double
)

object BacktestEngine {
    private data class Position(
        val side: String,
        val entry: Double,
        val stop: Double,
        val target: Double,
        val riskPips: Double
    )

    fun run(bars: List<MarketBar>, pair: String, assumedSpreadPips: Double = 1.0): BacktestResult =
        run(bars, pair, StrategyConfig.BALANCED, assumedSpreadPips)

    fun run(
        bars: List<MarketBar>,
        pair: String,
        config: StrategyConfig,
        assumedSpreadPips: Double = config.assumedSpreadPips,
        assumedSlippagePips: Double = config.assumedSlippagePips,
        assumedCommissionPips: Double = config.assumedCommissionPips
    ): BacktestResult {
        require(bars.size >= maxOf(60, config.emaPeriod + 2, config.atrPeriod + 2)) {
            "برای این تنظیم استراتژی حداقل ${maxOf(60, config.emaPeriod + 2, config.atrPeriod + 2)} کندل لازم است."
        }
        require(assumedSpreadPips.isFinite() && assumedSpreadPips >= 0.0) {
            "اسپرد فرضی باید عددی معتبر و غیرمنفی باشد."
        }
        require(assumedSlippagePips.isFinite() && assumedSlippagePips >= 0.0) {
            "لغزش فرضی باید عددی معتبر و غیرمنفی باشد."
        }
        require(assumedCommissionPips.isFinite() && assumedCommissionPips >= 0.0) {
            "کمیسیون معادل پیپ باید عددی معتبر و غیرمنفی باشد."
        }
        require(pair.trim().isNotEmpty()) { "نماد معاملاتی مشخص نشده است." }
        for (i in bars.indices) {
            val bar = bars[i]
            require(bar.time > 0L && bar.open.isFinite() && bar.high.isFinite() &&
                bar.low.isFinite() && bar.close.isFinite()) {
                "داده کندل شماره ${i + 1} نامعتبر است."
            }
            require(bar.open > 0.0 && bar.high > 0.0 && bar.low > 0.0 && bar.close > 0.0 &&
                bar.high >= max(bar.open, bar.close) &&
                bar.low <= min(bar.open, bar.close) && bar.high >= bar.low) {
                "ساختار قیمت کندل شماره ${i + 1} نامعتبر است."
            }
            if (i > 0) {
                require(bar.time > bars[i - 1].time) {
                    "زمان کندل‌ها باید صعودی و بدون تکرار باشد."
                }
            }
        }
        val normalizedPair = pair.trim().uppercase().replace("/", "").replace("_", "")
        val pip = if (normalizedPair.endsWith("JPY")) 0.01 else 0.0001
        val completed = mutableListOf<BacktestTrade>()
        var position: Position? = null
        var equity = 0.0
        var peak = 0.0
        var maxDrawdown = 0.0
        var totalSpreadCost = 0.0
        var totalSlippageCost = 0.0
        var totalCommissionCost = 0.0

        fun finish(pos: Position, exit: Double, reason: String) {
            val direction = if (pos.side == "BUY") 1.0 else -1.0
            val gross = (exit - pos.entry) / pip * direction
            // Costs are round-turn estimates in pip-equivalent units, applied once per completed trade.
            totalSpreadCost += assumedSpreadPips
            totalSlippageCost += assumedSlippagePips
            totalCommissionCost += assumedCommissionPips
            val net = gross - assumedSpreadPips - assumedSlippagePips - assumedCommissionPips
            completed.add(BacktestTrade(pos.side, pos.entry, exit, net, pos.riskPips, reason))
            equity += net
            peak = max(peak, equity)
            maxDrawdown = max(maxDrawdown, peak - equity)
        }

        val warmup = maxOf(config.emaPeriod + 1, config.atrPeriod + 1)
        for (i in warmup until bars.size) {
            val candle = bars[i]
            val active = position
            if (active != null) {
                val stopHit = if (active.side == "BUY") candle.low <= active.stop else candle.high >= active.stop
                val targetHit = if (active.side == "BUY") candle.high >= active.target else candle.low <= active.target
                if (stopHit || targetHit) {
                    // Conservative intrabar assumption: if both levels are touched, stop is filled first.
                    val exit = if (stopHit) active.stop else active.target
                    finish(active, exit, if (stopHit) "SL" else "TP")
                    position = null
                }
            }

            if (position == null && i < bars.lastIndex) {
                val previous = bars[i - 1]
                val current = bars[i]
                val ema = emaAt(bars, i, config.emaPeriod)
                val atr = atrAt(bars, i, config.atrPeriod)
                if (atr > 0.0 && atr.isFinite()) {
                    val bullishEngulfing = previous.close < previous.open &&
                        current.close > current.open &&
                        current.close > previous.open && current.open < previous.close
                    val bearishEngulfing = previous.close > previous.open &&
                        current.close < current.open &&
                        current.close < previous.open && current.open > previous.close
                    val side = when {
                        bullishEngulfing && current.close > ema -> "BUY"
                        bearishEngulfing && current.close < ema -> "SELL"
                        else -> null
                    }
                    if (side != null) {
                        // Enter at the next candle open to avoid using the signal candle's closing price as a fill.
                        val entry = bars[i + 1].open
                        val distance = atr * config.stopAtrMultiplier
                        val stop = if (side == "BUY") entry - distance else entry + distance
                        val target = if (side == "BUY") entry + distance * config.rewardRisk else entry - distance * config.rewardRisk
                        position = Position(side, entry, stop, target, distance / pip)
                    }
                }
            }
        }

        position?.let { finish(it, bars.last().close, "END") }
        val wins = completed.count { it.netPips > 0.0 }
        val losses = completed.count { it.netPips < 0.0 }
        val profit = completed.filter { it.netPips > 0.0 }.sumOf { it.netPips }
        val loss = -completed.filter { it.netPips < 0.0 }.sumOf { it.netPips }
        val net = completed.sumOf { it.netPips }
        val pf = if (loss > 0.0) profit / loss else if (profit > 0.0) Double.POSITIVE_INFINITY else 0.0
        val avgR = completed.map { if (it.riskPips > 0.0) it.netPips / it.riskPips else 0.0 }.average()
            .takeIf { it.isFinite() } ?: 0.0
        return BacktestResult(
            trades = completed,
            wins = wins,
            losses = losses,
            netPips = net,
            grossProfitPips = profit,
            grossLossPips = loss,
            maxDrawdownPips = maxDrawdown,
            profitFactor = pf,
            winRate = if (completed.isEmpty()) 0.0 else wins * 100.0 / completed.size,
            averageRPips = avgR,
            totalSpreadCostPips = totalSpreadCost,
            totalSlippageCostPips = totalSlippageCost,
            totalCommissionCostPips = totalCommissionCost
        )
    }

    private fun emaAt(bars: List<MarketBar>, end: Int, period: Int): Double {
        val k = 2.0 / (period + 1.0)
        var value = bars.take(period).map { it.close }.average()
        for (i in period..end) value = bars[i].close * k + value * (1.0 - k)
        return value
    }

    private fun atrAt(bars: List<MarketBar>, end: Int, period: Int): Double {
        val start = max(1, end - period + 1)
        var total = 0.0
        var count = 0
        for (i in start..end) {
            val current = bars[i]
            val previousClose = bars[i - 1].close
            total += max(current.high - current.low,
                max(abs(current.high - previousClose), abs(current.low - previousClose)))
            count++
        }
        return if (count == 0) 0.0 else total / count
    }
}
