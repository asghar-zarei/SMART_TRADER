const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
};

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { ...cors, "Content-Type": "application/json" },
  });

type Candle = { time: number; open: number; high: number; low: number; close: number; volume?: number };
type Side = "BUY" | "SELL" | "HOLD";

const clamp = (value: number, min = 0, max = 100) => Math.min(max, Math.max(min, value));

function timeframeSeconds(value: string): number | null {
  const map: Record<string, number> = {
    M1: 60, M5: 300, M15: 900, M30: 1800,
    H1: 3600, H4: 14400, D1: 86400,
    "1m": 60, "5m": 300, "15m": 900, "30m": 1800,
    "1h": 3600, "4h": 14400, "1d": 86400,
  };
  return map[value] ?? null;
}

function ema(values: number[], period: number): number {
  if (values.length < period) throw new Error(`At least ${period} closes are required`);
  let current = values.slice(0, period).reduce((a, b) => a + b, 0) / period;
  const alpha = 2 / (period + 1);
  for (const value of values.slice(period)) current = alpha * value + (1 - alpha) * current;
  return current;
}

function rsi(values: number[], period = 14): number {
  const changes = values.slice(1).map((v, i) => v - values[i]);
  if (changes.length < period) throw new Error("Not enough candles for RSI");
  const gains = changes.map((x) => Math.max(x, 0));
  const losses = changes.map((x) => Math.max(-x, 0));
  let avgGain = gains.slice(0, period).reduce((a, b) => a + b, 0) / period;
  let avgLoss = losses.slice(0, period).reduce((a, b) => a + b, 0) / period;
  for (let i = period; i < gains.length; i++) {
    avgGain = (avgGain * (period - 1) + gains[i]) / period;
    avgLoss = (avgLoss * (period - 1) + losses[i]) / period;
  }
  if (avgLoss === 0) return avgGain === 0 ? 50 : 100;
  return 100 - 100 / (1 + avgGain / avgLoss);
}

function atr(bars: Candle[], period = 14): number {
  const trs = bars.slice(1).map((bar, i) => {
    const prev = bars[i].close;
    return Math.max(bar.high - bar.low, Math.abs(bar.high - prev), Math.abs(bar.low - prev));
  });
  if (trs.length < period) throw new Error("Not enough candles for ATR");
  let value = trs.slice(0, period).reduce((a, b) => a + b, 0) / period;
  for (const tr of trs.slice(period)) value = (value * (period - 1) + tr) / period;
  return value;
}

function validateCandles(bars: Candle[]) {
  if (!Array.isArray(bars) || bars.length < 55 || bars.length > 1000) {
    throw new Error("Provide between 55 and 1000 candles");
  }
  let previous = 0;
  for (const b of bars) {
    if (!b || ![b.time, b.open, b.high, b.low, b.close].every(Number.isFinite) ||
        b.time <= previous || b.open <= 0 || b.high <= 0 || b.low <= 0 || b.close <= 0 ||
        b.high < Math.max(b.open, b.close, b.low) ||
        b.low > Math.min(b.open, b.close, b.high) ||
        (b.volume !== undefined && (!Number.isFinite(b.volume) || b.volume < 0))) {
      throw new Error("Candles must have valid OHLC values and unique ascending timestamps");
    }
    previous = b.time;
  }
}

async function verifyUser(req: Request, base: string, apikey: string) {
  const authorization = req.headers.get("Authorization") ?? "";
  if (!authorization.toLowerCase().startsWith("bearer ")) return null;
  const response = await fetch(base + "/auth/v1/user", {
    headers: { apikey, Authorization: authorization },
  });
  if (!response.ok) return null;
  const user = await response.json();
  return user?.id ? { id: String(user.id), authorization } : null;
}

function headersFor(apikey: string, authorization: string, representation = false) {
  return {
    apikey,
    Authorization: authorization,
    "Content-Type": "application/json",
    ...(representation ? { Prefer: "return=representation" } : {}),
  };
}

function classifyRegime(closes: number[], lastClose: number, ema20: number, ema50: number, atr14: number) {
  const priorEma50 = ema(closes.slice(0, -Math.min(10, closes.length - 50)), 50);
  const slopePct = priorEma50 > 0 ? (ema50 / priorEma50 - 1) * 100 : 0;
  const atrPct = atr14 / lastClose * 100;
  const trendThreshold = 0.035;
  let regime = "TRANSITION";
  if (atrPct >= 2.5) regime = "HIGH_VOLATILITY";
  else if (lastClose > ema50 && ema20 > ema50 && slopePct > trendThreshold) regime = "TREND_UP";
  else if (lastClose < ema50 && ema20 < ema50 && slopePct < -trendThreshold) regime = "TREND_DOWN";
  else if (Math.abs(slopePct) <= trendThreshold) regime = "RANGE";
  return { regime, slope_pct: slopePct, atr_pct: atrPct };
}


async function fetchJson(url: string, init?: RequestInit): Promise<any> {
  const response = await fetch(url, { ...init, signal: AbortSignal.timeout(8000) });
  if (!response.ok) throw new Error(\`HTTP \${response.status} from \${new URL(url).hostname}\`);
  return await response.json();
}

function numberOrNull(value: unknown): number | null {
  if (value === null || value === undefined || value === "") return null;
  const n = typeof value === "number" ? value : Number(value);
  return Number.isFinite(n) ? n : null;
}

async function fetchDerivatives(symbol: string): Promise<Record<string, any>> {
  try {
    let funding: number | null = null;
    let openInterest: number | null = null;
    let openInterestUsd: number | null = null;
    let basisPct: number | null = null;
    let markPrice: number | null = null;
    let provider = "";

    if (symbol.startsWith("HL:")) {
      const coin = symbol.slice(3);
      const payload = await fetchJson("https://api.hyperliquid.xyz/info", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ type: "metaAndAssetCtxs" }),
      });
      const universe = payload?.[0]?.universe;
      const contexts = payload?.[1];
      if (!Array.isArray(universe) || !Array.isArray(contexts)) throw new Error("Invalid Hyperliquid context response");
      const index = universe.findIndex((item: any) => String(item?.name ?? "").toUpperCase() === coin);
      if (index < 0 || !contexts[index]) throw new Error("Asset not listed in Hyperliquid perpetual universe");
      const ctx = contexts[index];
      funding = numberOrNull(ctx.funding);
      openInterest = numberOrNull(ctx.openInterest);
      markPrice = numberOrNull(ctx.markPx);
      const oracle = numberOrNull(ctx.oraclePx);
      if (markPrice !== null && oracle !== null && oracle > 0) basisPct = (markPrice / oracle - 1) * 100;
      if (openInterest !== null && markPrice !== null) openInterestUsd = openInterest * markPrice;
      provider = "Hyperliquid metaAndAssetCtxs";
    } else {
      const match = symbol.match(/^([A-Z0-9]{2,15})USDT$/);
      if (!match) throw new Error("No supported perpetual derivatives market for this symbol");
      const pair = symbol;
      const [premium, oi] = await Promise.all([
        fetchJson(\`https://fapi.binance.com/fapi/v1/premiumIndex?symbol=\${pair}\`),
        fetchJson(\`https://fapi.binance.com/fapi/v1/openInterest?symbol=\${pair}\`),
      ]);
      funding = numberOrNull(premium.lastFundingRate);
      markPrice = numberOrNull(premium.markPrice);
      const indexPrice = numberOrNull(premium.indexPrice);
      if (markPrice !== null && indexPrice !== null && indexPrice > 0) basisPct = (markPrice / indexPrice - 1) * 100;
      openInterest = numberOrNull(oi.openInterest);
      if (openInterest !== null && markPrice !== null) openInterestUsd = openInterest * markPrice;
      provider = "Binance USD-M public market data";
    }

    if (funding === null || openInterest === null || markPrice === null || markPrice <= 0) {
      throw new Error("Provider returned incomplete funding/open-interest data");
    }
    const fundingPct = funding * 100;
    const score = clamp(50 - clamp(funding * 100000, -25, 25) - (basisPct ?? 0) * 3);
    return {
      status: "ok", provider, fetched_at: new Date().toISOString(),
      funding_rate: funding, funding_pct: fundingPct,
      open_interest: openInterest, open_interest_usd: openInterestUsd,
      mark_price: markPrice, basis_pct: basisPct,
      score: Math.round(score),
      direction: score >= 60 ? "BUY" : (score <= 40 ? "SELL" : "HOLD"),
      rationale: \`Funding=\${funding}; mark/index basis=\${basisPct === null ? "unavailable" : basisPct.toFixed(5) + "%"}; open interest=\${openInterest}.\`,
      interpretation: "Contrarian crowding proxy only; not a liquidation signal or standalone entry trigger.",
    };
  } catch (error) {
    return {
      status: "unavailable", score: null, direction: "HOLD",
      limitations: [error instanceof Error ? error.message : "Derivatives provider unavailable"],
    };
  }
}

function xmlText(value: string): string {
  return value.replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, "$1")
    .replace(/<[^>]+>/g, " ")
    .replace(/&amp;/g, "&").replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">")
    .replace(/&#(\d+);/g, (_m, n) => String.fromCodePoint(Number(n)))
    .replace(/\s+/g, " ").trim();
}

function assetTerms(symbol: string): string[] {
  const base = symbol.startsWith("HL:") ? symbol.slice(3) :
    symbol.replace(/(USDT|USDC|USD|EUR|GBP|JPY|CHF|CAD|AUD|NZD|BTC|ETH)$/i, "");
  const names: Record<string, string[]> = {
    BTC: ["bitcoin"], ETH: ["ethereum", "ether"], SOL: ["solana"],
    XRP: ["ripple", "xrp"], BNB: ["binance coin", "bnb"],
    DOGE: ["dogecoin", "doge"], ADA: ["cardano"], AVAX: ["avalanche"],
    LINK: ["chainlink"], DOT: ["polkadot"], LTC: ["litecoin"],
    BCH: ["bitcoin cash"], TON: ["toncoin"], SUI: ["sui"],
    TRX: ["tron"], HYPE: ["hyperliquid"],
  };
  return [base.toLowerCase(), ...(names[base] ?? [])].filter((x) => x.length >= 2);
}

async function fetchSentiment(symbol: string): Promise<Record<string, any>> {
  if (!(symbol.startsWith("HL:") || symbol.endsWith("USDT") || symbol.endsWith("USDC"))) {
    return { status: "unavailable", score: null, direction: "HOLD", limitations: ["Asset-specific crypto RSS sentiment is not enabled for this market."] };
  }
  const terms = assetTerms(symbol);
  if (!terms.length) return { status: "unavailable", score: null, direction: "HOLD", limitations: ["No asset identifier for news matching."] };
  try {
    const feeds = await Promise.allSettled([
      fetch("https://www.coindesk.com/arc/outboundfeeds/rss/", { signal: AbortSignal.timeout(8000), headers: { "User-Agent": "SMART-TRADER/1.0", "Accept": "application/rss+xml, application/xml, text/xml" } }),
      fetch("https://cointelegraph.com/rss", { signal: AbortSignal.timeout(8000), headers: { "User-Agent": "SMART-TRADER/1.0", "Accept": "application/rss+xml, application/xml, text/xml" } }),
    ]);
    const now = Date.now();
    const stories: { title: string; link: string; published_at: string; source: string }[] = [];
    for (let i = 0; i < feeds.length; i++) {
      const item = feeds[i];
      if (item.status !== "fulfilled" || !item.value.ok) continue;
      const xml = await item.value.text();
      const source = i === 0 ? "CoinDesk" : "Cointelegraph";
      for (const match of xml.matchAll(/<item\b[^>]*>([\s\S]*?)<\/item>/gi)) {
        const block = match[1];
        const titleRaw = block.match(/<title[^>]*>([\s\S]*?)<\/title>/i)?.[1] ?? "";
        const linkRaw = block.match(/<link[^>]*>([\s\S]*?)<\/link>/i)?.[1] ?? "";
        const dateRaw = block.match(/<pubDate[^>]*>([\s\S]*?)<\/pubDate>/i)?.[1] ?? "";
        const title = xmlText(titleRaw);
        const link = xmlText(linkRaw);
        const date = new Date(xmlText(dateRaw));
        if (!title || !Number.isFinite(date.getTime()) || now - date.getTime() > 24 * 60 * 60 * 1000 || date.getTime() > now + 5 * 60 * 1000) continue;
        const lower = title.toLowerCase();
        if (!terms.some((term) => new RegExp(`\\b${term.replace(/[.*+?^${}()|[\\]\\\\]/g, "\\\\if (!terms.some((term) => lower.includes(term))) continue;")}\\b`, "i").test(lower))) continue;
        stories.push({ title, link, published_at: date.toISOString(), source });
      }
    }
    const unique = [...new Map(stories.map((story) => [story.title.toLowerCase(), story])).values()].slice(0, 12);
    if (!unique.length) return { status: "unavailable", score: null, direction: "HOLD", limitations: ["No matching asset-specific headlines in the connected RSS feeds during the last 24 hours."] };

    const positive = ["surge", "rally", "gain", " rises", "rise", "approval", "adoption", "inflow", "record high", "bullish", "breakout", "partnership", "launch", "upgrade", "growth"];
    const negative = ["crash", "fall", "falls", "drop", "plunge", "hack", "exploit", "lawsuit", "ban", "outflow", "bearish", "liquidation", "fraud", "probe", "breach", "bankruptcy", "attack"];
    let positiveCount = 0;
    let negativeCount = 0;
    for (const story of unique) {
      const title = story.title.toLowerCase();
      const p = positive.some((word) => title.includes(word));
      const n = negative.some((word) => title.includes(word));
      if (p && !n) positiveCount++;
      else if (n && !p) negativeCount++;
    }
    const polarity = positiveCount - negativeCount;
    const score = Math.round(clamp(50 + (polarity / unique.length) * 25));
    return {
      status: "ok", provider: "CoinDesk + Cointelegraph RSS", fetched_at: new Date().toISOString(),
      window_hours: 24, matched_headlines: unique.length, positive_headlines: positiveCount,
      negative_headlines: negativeCount, score,
      direction: score >= 60 ? "BUY" : (score <= 40 ? "SELL" : "HOLD"),
      headlines: unique.slice(0, 5),
      rationale: \`Matched \${unique.length} asset-related headlines in the last 24 hours; keyword polarity score=\${score}/100.\`,
      limitation: "Headline keyword scoring is a weak sentiment proxy; no social posts, analyst ratings, or verified causal interpretation.",
    };
  } catch (error) {
    return { status: "unavailable", score: null, direction: "HOLD", limitations: [error instanceof Error ? error.message : "News feed unavailable"] };
  }
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  const base = Deno.env.get("SUPABASE_URL");
  const apikey = req.headers.get("apikey");
  if (!base || !apikey) return json({ error: "Supabase runtime configuration is missing" }, 503);
  const auth = await verifyUser(req, base, apikey);
  if (!auth) return json({ error: "A valid Supabase access token is required" }, 401);

  const segments = new URL(req.url).pathname.split("/").filter(Boolean);
  const functionIndex = segments.indexOf("ai-trader-agents");
  const route = segments.slice(functionIndex + 1);
  const root = base.replace(/\/$/, "") + "/rest/v1";
  const dbHeaders = headersFor(apikey, auth.authorization);

  try {
    if (route.length === 1 && route[0] === "agent-runs" && req.method === "POST") {
      const body = await req.json();
      const symbol = String(body.symbol ?? "").toUpperCase();
      const timeframe = String(body.timeframe ?? "");
      const balance = Number(body.account_balance);
      const riskPercent = Number(body.risk_percent);
      if (!/^[A-Z0-9:._/-]{3,24}$/.test(symbol) || !timeframeSeconds(timeframe) ||
          !Number.isFinite(balance) || balance <= 0 || balance > 100_000_000 ||
          !Number.isFinite(riskPercent) || riskPercent <= 0 || riskPercent > 2) {
        return json({ error: "Invalid symbol, timeframe, balance, or risk percentage" }, 422);
      }
      const bars = body.candles as Candle[];
      validateCandles(bars);
      const [derivatives, sentiment] = await Promise.all([fetchDerivatives(symbol), fetchSentiment(symbol)]);
      const interval = timeframeSeconds(timeframe)!;
      const last = bars[bars.length - 1];
      const nowSeconds = Math.floor(Date.now() / 1000);
      const ageSeconds = nowSeconds - last.time;
      const maxAgeSeconds = Math.max(interval * 3, 600);
      const dataFresh = ageSeconds >= -60 && ageSeconds <= maxAgeSeconds;
      const closes = bars.map((b) => b.close);
      const ema20 = ema(closes, 20);
      const ema50 = ema(closes, 50);
      const rsi14 = rsi(closes);
      const atr14 = atr(bars);
      const regimeInfo = classifyRegime(closes, last.close, ema20, ema50, atr14);
      const cryptoLike = symbol.startsWith("HL:") || symbol.endsWith("USDT") || symbol.endsWith("USDC");
      const volatilityLimit = cryptoLike ? 2.5 : 1.2;
      const regime = regimeInfo.atr_pct >= volatilityLimit ? "HIGH_VOLATILITY" : regimeInfo.regime;

      const volumeReferenceIndex = bars.length - 2; // Use the last completed candle, not the potentially open candle.
      const referenceVolume = bars[volumeReferenceIndex]?.volume ?? 0;
      const priorVolumes = bars.slice(Math.max(0, volumeReferenceIndex - 20), volumeReferenceIndex)
        .map((bar) => bar.volume ?? 0).filter((value) => value > 0);
      const averageVolume = priorVolumes.length === 20
        ? priorVolumes.reduce((sum, value) => sum + value, 0) / priorVolumes.length : 0;
      const volumeRatio = averageVolume > 0 && referenceVolume > 0 ? referenceVolume / averageVolume : null;
      let volumeScore = 50;
      let volumeDirection: Side = "HOLD";
      if (volumeRatio !== null && volumeRatio >= 1.5) {
        if (bars[volumeReferenceIndex].close > bars[volumeReferenceIndex].open) {
          volumeScore = 70; volumeDirection = "BUY";
        } else if (bars[volumeReferenceIndex].close < bars[volumeReferenceIndex].open) {
          volumeScore = 30; volumeDirection = "SELL";
        }
      }
      let technicalScore = 50;
      if (last.close > ema50) technicalScore += 15;
      else if (last.close < ema50) technicalScore -= 15;
      if (ema20 > ema50) technicalScore += 10;
      else if (ema20 < ema50) technicalScore -= 10;
      if (rsi14 >= 55 && rsi14 <= 70) technicalScore += 10;
      else if (rsi14 <= 45 && rsi14 >= 30) technicalScore -= 10;
      if (last.close > last.open) technicalScore += 5;
      else if (last.close < last.open) technicalScore -= 5;
      if (volumeRatio !== null && volumeRatio >= 1.5) technicalScore += volumeDirection === "BUY" ? 8 : (volumeDirection === "SELL" ? -8 : 0);
      technicalScore = clamp(technicalScore);

      let regimeScore = 50;
      if (regime === "TREND_UP") regimeScore = 80;
      else if (regime === "TREND_DOWN") regimeScore = 20;
      else if (regime === "HIGH_VOLATILITY") regimeScore = 50;
      else if (regime === "RANGE") regimeScore = 50;
      else regimeScore = 50;

      // Thesis is a transparent synthesis of Technical and Regime, not an independent data feed.
      const thesisScore = clamp(technicalScore * 0.6 + regimeScore * 0.4);
      const derivativesAvailable = derivatives.status === "ok" && typeof derivatives.score === "number";
      const sentimentAvailable = sentiment.status === "ok" && typeof sentiment.score === "number";
      const availableWeight = 0.3 + 0.2 + (derivativesAvailable ? 0.2 : 0) + (sentimentAvailable ? 0.1 : 0) + 0.2;
      const weightedTotal = technicalScore * 0.3 + regimeScore * 0.2 +
        (derivativesAvailable ? derivatives.score * 0.2 : 0) +
        (sentimentAvailable ? sentiment.score * 0.1 : 0) + thesisScore * 0.2;
      const directionalScore = weightedTotal / availableWeight;
      let proposedSide: Side = directionalScore >= 65 ? "BUY" : (directionalScore <= 35 ? "SELL" : "HOLD");
      const dataWarnings: string[] = [];
      if (volumeRatio === null) dataWarnings.push("Usable candle volume is unavailable; volume confirmation was omitted.");
      if (!derivativesAvailable) dataWarnings.push("Derivatives data unavailable: " + (derivatives.limitations?.join("; ") ?? "provider returned no data"));
      if (!sentimentAvailable) dataWarnings.push("Asset-specific sentiment unavailable: " + (sentiment.limitations?.join("; ") ?? "no matching recent headlines"));
      dataWarnings.push("Thesis score is derived from Technical and Regime evidence and is not an independent observation.");
      dataWarnings.push("Directional score is an alignment score, not a probability of profit.");
      if (!dataFresh) {
        dataWarnings.push(`Last candle is stale or future-dated (age ${ageSeconds}s; allowed ${maxAgeSeconds}s).`);
        proposedSide = "HOLD";
      }

      const findings = [
        { agent: "Technical Agent", status: "ok", direction: technicalScore >= 60 ? "BUY" : (technicalScore <= 40 ? "SELL" : "HOLD"), score: Math.round(technicalScore), rationale: \`EMA20=\${ema20}; EMA50=\${ema50}; RSI14=\${rsi14.toFixed(2)}; ATR14=\${atr14}; completed-candle volume ratio=\${volumeRatio === null ? "unavailable" : volumeRatio.toFixed(2) + "x"}.\` },
        { agent: "Market Regime Agent", status: "ok", direction: regime === "TREND_UP" ? "BUY" : (regime === "TREND_DOWN" ? "SELL" : "HOLD"), score: Math.round(regimeScore), rationale: \`Regime=\${regime}; EMA50 slope=\${regimeInfo.slope_pct.toFixed(4)}%; ATR=\${regimeInfo.atr_pct.toFixed(4)}% of price.\` },
        { agent: "Derivatives Agent", status: derivatives.status, direction: derivatives.direction, score: derivatives.score, rationale: derivatives.rationale ?? derivatives.limitations?.join("; ") ?? "Unavailable" },
        { agent: "Sentiment Agent", status: sentiment.status, direction: sentiment.direction, score: sentiment.score, rationale: sentiment.rationale ?? sentiment.limitations?.join("; ") ?? "Unavailable" },
        { agent: "Thesis Synthesis Agent", status: "derived", direction: thesisScore >= 60 ? "BUY" : (thesisScore <= 40 ? "SELL" : "HOLD"), score: Math.round(thesisScore), rationale: "Derived only from Technical and Market Regime evidence; not an independent signal." },
      ];

      const entry = last.close;
      let stop_loss: number | null = null;
      let take_profit: number | null = null;
      if (proposedSide === "BUY") { stop_loss = entry - 1.5 * atr14; take_profit = entry + 2.25 * atr14; }
      if (proposedSide === "SELL") { stop_loss = entry + 1.5 * atr14; take_profit = entry - 2.25 * atr14; }

      const riskAmount = balance * riskPercent / 100;
      const stopDistance = stop_loss === null ? 0 : Math.abs(entry - stop_loss);
      const levelsValid = proposedSide === "BUY" ? stop_loss! > 0 && stop_loss! < entry && entry < take_profit! :
        (proposedSide === "SELL" ? take_profit! > 0 && take_profit! < entry && entry < stop_loss! : false);
      const maxNotional = balance * 0.25;
      const rawQuantity = stopDistance > 0 ? riskAmount / stopDistance : 0;
      const notionalCappedQuantity = entry > 0 ? Math.min(rawQuantity, maxNotional / entry) : 0;
      const estimatedLossAtStop = notionalCappedQuantity * stopDistance;
      const riskPassed = dataFresh && proposedSide !== "HOLD" && levelsValid &&
        Number.isFinite(notionalCappedQuantity) && notionalCappedQuantity > 0 &&
        Number.isFinite(estimatedLossAtStop) && estimatedLossAtStop <= riskAmount + 1e-8 &&
        notionalCappedQuantity * entry <= maxNotional + 1e-8;
      const vetoReasons: string[] = [];
      if (!dataFresh) vetoReasons.push("Market data is stale or future-dated.");
      if (proposedSide === "HOLD") vetoReasons.push("Directional alignment is below the entry threshold.");
      if (!levelsValid) vetoReasons.push("Entry, stop, or target levels are invalid.");
      if (!Number.isFinite(notionalCappedQuantity) || notionalCappedQuantity <= 0) vetoReasons.push("Position quantity is invalid.");
      if (notionalCappedQuantity * entry > maxNotional + 1e-8) vetoReasons.push("Position notional exceeds the 25% paper-equity cap.");

      const risk = {
        passed: riskPassed,
        status: riskPassed ? "passed" : "blocked",
        risk_amount: riskAmount,
        stop_distance: stopDistance,
        quantity: riskPassed ? notionalCappedQuantity : 0,
        max_notional: maxNotional,
        estimated_notional: riskPassed ? notionalCappedQuantity * entry : 0,
        estimated_loss_at_stop: riskPassed ? estimatedLossAtStop : 0,
        reason: riskPassed ? "Stop-distance sizing passed; notional capped at 25% of paper equity. Fees/slippage are not included." : vetoReasons.join(" "),
        veto_reasons: vetoReasons,
      };
      const finalSide: Side = riskPassed ? proposedSide : "HOLD";
      if (!riskPassed) { stop_loss = null; take_profit = null; }

      const result = {
        id: crypto.randomUUID(), user_id: auth.id, symbol, timeframe,
        created_at: new Date().toISOString(),
        mode: "technical_regime_volume_derivatives_sentiment_thesis",
        findings,
        agents: {
          technical: { status: "ok", score: Math.round(technicalScore), ema20, ema50, rsi14, atr14, volume: { status: volumeRatio === null ? "unavailable" : "ok", reference_time: bars[volumeReferenceIndex]?.time ?? null, last_completed_volume: referenceVolume, average_previous_20: averageVolume, ratio: volumeRatio, score: Math.round(volumeScore), direction: volumeDirection } },
          market_regime: { status: "ok", score: Math.round(regimeScore), regime, slope_pct: regimeInfo.slope_pct, atr_pct: regimeInfo.atr_pct },
          derivatives,
          sentiment,
          thesis: { status: "derived", score: Math.round(thesisScore), independent: false },
        },
        data_quality: { status: dataFresh ? "valid" : "stale", last_candle_age_seconds: ageSeconds, warnings: dataWarnings },
        composite: { status: "available", directional_score: Math.round(directionalScore), available_weight: availableWeight, coverage_pct: Math.round(availableWeight * 100), score_method: "renormalized", interpretation: "Alignment score only; not probability of profit." },
        consensus: finalSide,
        confidence: riskPassed ? Math.min(0.95, Math.abs(directionalScore - 50) / 50) : 0,
        entry,
        stop_loss,
        take_profit,
        risk,
        explanation: `Technical=${Math.round(technicalScore)}/100; Regime=${regime} (${Math.round(regimeScore)}/100); Derivatives=${derivatives.status}; Sentiment=${sentiment.status}; derived Thesis=${Math.round(thesisScore)}/100. ${risk.reason}`,
        paper_only: true,
      };
      const saved = await fetch(root + "/agent_runs", {
        method: "POST",
        headers: dbHeaders,
        body: JSON.stringify({ id: result.id, user_id: auth.id, symbol, timeframe, created_at: result.created_at, payload: result }),
      });
      if (!saved.ok) return json({ error: "Could not save agent run", detail: await saved.text() }, 502);
      return json(result, 201);
    }

    if (route.length === 2 && route[0] === "agent-runs" && req.method === "GET") {
      const runId = route[1];
      const query = new URLSearchParams({ id: `eq.${runId}`, user_id: `eq.${auth.id}`, select: "payload", limit: "1" });
      const response = await fetch(root + "/agent_runs?" + query, { headers: dbHeaders });
      if (!response.ok) return json({ error: "Could not read agent run" }, 502);
      const rows = await response.json();
      if (!rows.length) return json({ error: "Agent run not found" }, 404);
      return json(rows[0].payload);
    }

    if (route.length === 3 && route[0] === "agent-runs" && route[2] === "paper-order" && req.method === "POST") {
      const runId = route[1];
      const query = new URLSearchParams({ id: `eq.${runId}`, user_id: `eq.${auth.id}`, select: "payload", limit: "1" });
      const found = await fetch(root + "/agent_runs?" + query, { headers: dbHeaders });
      if (!found.ok) return json({ error: "Could not read agent run" }, 502);
      const rows = await found.json();
      if (!rows.length) return json({ error: "Agent run not found" }, 404);
      const run = rows[0].payload;
      if (!run.paper_only || run.consensus === "HOLD" || !run.risk?.passed ||
          !Number.isFinite(run.risk?.quantity) || run.risk.quantity <= 0 ||
          run.stop_loss == null || run.take_profit == null) {
        return json({ error: "This proposal is not eligible for paper execution" }, 409);
      }
      const orderRecord = {
        id: crypto.randomUUID(), run_id: runId, user_id: auth.id, symbol: run.symbol,
        side: run.consensus, quantity: run.risk.quantity, entry: run.entry,
        stop_loss: run.stop_loss, take_profit: run.take_profit,
        status: "OPEN_PAPER", created_at: new Date().toISOString(),
      };
      const created = await fetch(root + "/paper_orders", {
        method: "POST",
        headers: { ...dbHeaders, Prefer: "return=representation" },
        body: JSON.stringify(orderRecord),
      });
      if (created.status === 409) return json({ error: "A paper order already exists for this run" }, 409);
      if (!created.ok) return json({ error: "Could not create paper order", detail: await created.text() }, 502);
      return json({ ...orderRecord, paper_only: true }, 201);
    }

    if (route.length === 1 && route[0] === "health" && req.method === "GET") {
      return json({ status: "ok", service: "ai-trader-agents", execution: "paper-only", analysis: "technical-regime-risk" });
    }
    return json({ error: "Route not found" }, 404);
  } catch (error) {
    return json({ error: error instanceof Error ? error.message : "Invalid request" }, 422);
  }
});
