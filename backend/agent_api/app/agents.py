from __future__ import annotations
import json
import math
from datetime import datetime, timezone
from uuid import uuid4
import httpx

from .config import settings
from .risk import validate_risk
from .schemas import AgentFinding, AgentRunRequest, AgentRunResponse, Side


def ema(values: list[float], period: int) -> float:
    if len(values) < period:
        raise ValueError(f"At least {period} closes are required")
    current = sum(values[:period]) / period
    alpha = 2.0 / (period + 1)
    for value in values[period:]:
        current = alpha * value + (1 - alpha) * current
    return current


def rsi(values: list[float], period: int = 14) -> float:
    if len(values) <= period:
        raise ValueError("Not enough candles for RSI")
    changes = [values[i] - values[i - 1] for i in range(1, len(values))]
    gains = [max(x, 0.0) for x in changes]
    losses = [max(-x, 0.0) for x in changes]
    avg_gain = sum(gains[:period]) / period
    avg_loss = sum(losses[:period]) / period
    for i in range(period, len(gains)):
        avg_gain = (avg_gain * (period - 1) + gains[i]) / period
        avg_loss = (avg_loss * (period - 1) + losses[i]) / period
    if avg_loss == 0:
        return 100.0 if avg_gain else 50.0
    return 100.0 - (100.0 / (1.0 + avg_gain / avg_loss))


def atr(request: AgentRunRequest, period: int = 14) -> float:
    bars = request.candles
    trs = []
    for i in range(1, len(bars)):
        prev = bars[i - 1].close
        bar = bars[i]
        trs.append(max(bar.high - bar.low, abs(bar.high - prev), abs(bar.low - prev)))
    if len(trs) < period:
        raise ValueError("Not enough candles for ATR")
    value = sum(trs[:period]) / period
    for tr in trs[period:]:
        value = (value * (period - 1) + tr) / period
    return value


def validate_candles(request: AgentRunRequest) -> None:
    bars = request.candles
    times = [b.time for b in bars]
    if times != sorted(set(times)):
        raise ValueError("Candle timestamps must be unique and ascending")
    for bar in bars:
        if bar.high < max(bar.open, bar.close, bar.low):
            raise ValueError("Candle high is inconsistent")
        if bar.low > min(bar.open, bar.close, bar.high):
            raise ValueError("Candle low is inconsistent")


async def _llm_consensus(symbol: str, timeframe: str, evidence: dict) -> tuple[Side, float, str] | None:
    base = settings.ai_provider_base_url.rstrip("/")
    key = settings.ai_provider_api_key.get_secret_value()
    if not (base and key and settings.ai_model):
        return None
    payload = {
        "model": settings.ai_model,
        "temperature": 0,
        "response_format": {"type": "json_object"},
        "messages": [
            {"role": "system", "content": (
                "You are a cautious market-analysis coordinator. Analyze only the supplied "
                "technical evidence. Do not invent market facts. Return JSON with keys "
                "direction (BUY, SELL, HOLD), confidence (0..1), explanation. This is "
                "research only, not an instruction to place a live trade."
            )},
            {"role": "user", "content": json.dumps(
                {"symbol": symbol, "timeframe": timeframe, "evidence": evidence},
                separators=(",", ":")
            )},
        ],
    }
    try:
        async with httpx.AsyncClient(timeout=settings.request_timeout_seconds) as client:
            response = await client.post(
                base + "/chat/completions",
                headers={"Authorization": f"Bearer {key}"},
                json=payload,
            )
            response.raise_for_status()
            raw = response.json()["choices"][0]["message"]["content"]
            parsed = json.loads(raw)
            direction = Side(parsed["direction"])
            confidence = float(parsed["confidence"])
            explanation = str(parsed["explanation"])[:1200]
            if not math.isfinite(confidence) or not 0 <= confidence <= 1:
                return None
            return direction, confidence, explanation
    except (httpx.HTTPError, KeyError, ValueError, TypeError, IndexError, json.JSONDecodeError):
        return None


async def run_agents(request: AgentRunRequest, user_id: str) -> AgentRunResponse:
    validate_candles(request)
    closes = [bar.close for bar in request.candles]
    last = request.candles[-1]
    ema50 = ema(closes, 50)
    rsi14 = rsi(closes)
    atr14 = atr(request)
    entry = last.close

    trend_score = 1 if entry > ema50 else -1
    momentum_score = 1 if 52 <= rsi14 <= 68 else (-1 if 32 <= rsi14 <= 48 else 0)
    candle_score = 1 if last.close > last.open else (-1 if last.close < last.open else 0)
    findings = [
        AgentFinding(agent="Trend Agent", direction=Side.BUY if trend_score > 0 else Side.SELL,
                     score=trend_score, rationale=f"Close {entry:.8g} is {'above' if trend_score > 0 else 'below'} EMA50 {ema50:.8g}."),
        AgentFinding(agent="Momentum Agent", direction=Side.BUY if momentum_score > 0 else (Side.SELL if momentum_score < 0 else Side.HOLD),
                     score=momentum_score, rationale=f"RSI14 is {rsi14:.2f}; neutral/outside confirmation bands are not forced into a direction."),
        AgentFinding(agent="Candle Agent", direction=Side.BUY if candle_score > 0 else (Side.SELL if candle_score < 0 else Side.HOLD),
                     score=candle_score, rationale="Last candle body direction is used as a low-weight confirmation only."),
    ]
    total = trend_score + momentum_score + candle_score
    local_side = Side.BUY if total >= 2 else (Side.SELL if total <= -2 else Side.HOLD)
    evidence = {"ema50": ema50, "rsi14": rsi14, "atr14": atr14, "scores": [trend_score, momentum_score, candle_score], "local_consensus": local_side.value}
    llm = await _llm_consensus(request.symbol, request.timeframe, evidence)
    if llm:
        side, confidence, explanation = llm
        mode = "llm_coordinator"
    else:
        side = local_side
        confidence = min(0.95, abs(total) / 3.0) if side != Side.HOLD else 0.0
        explanation = (
            f"Transparent local consensus: {total:+d}/3. EMA50={ema50:.8g}, "
            f"RSI14={rsi14:.2f}, ATR14={atr14:.8g}. "
            "No external language-model provider is configured; this is a rule-based fallback."
        )
        mode = "local_consensus"
    stop = target = None
    if side == Side.BUY:
        stop, target = entry - 1.5 * atr14, entry + 2.25 * atr14
    elif side == Side.SELL:
        stop, target = entry + 1.5 * atr14, entry - 2.25 * atr14
    risk = validate_risk(side=side, entry=entry, stop_loss=stop, take_profit=target,
                         balance=request.account_balance, risk_percent=request.risk_percent)
    if not risk.passed:
        side, stop, target = Side.HOLD, None, None
        confidence = 0.0
    return AgentRunResponse(
        id=str(uuid4()), user_id=user_id, symbol=request.symbol.upper(),
        timeframe=request.timeframe, created_at=datetime.now(timezone.utc),
        mode=mode, findings=findings, consensus=side, confidence=confidence,
        entry=entry, stop_loss=stop, take_profit=target, risk=risk,
        explanation=explanation, paper_only=True,
    )
