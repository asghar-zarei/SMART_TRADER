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

type Candle = { time: number; open: number; high: number; low: number; close: number };
type Side = "BUY" | "SELL" | "HOLD";

function ema(values: number[], period: number): number {
  if (values.length < period) throw new Error("At least 50 closes are required");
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
    if (![b.time, b.open, b.high, b.low, b.close].every(Number.isFinite) ||
        b.time <= previous || b.open <= 0 || b.high <= 0 || b.low <= 0 || b.close <= 0 ||
        b.high < Math.max(b.open, b.close, b.low) ||
        b.low > Math.min(b.open, b.close, b.high)) {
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

async function optionalModelConsensus(symbol: string, timeframe: string, evidence: unknown) {
  const base = Deno.env.get("AI_PROVIDER_BASE_URL")?.replace(/\/$/, "");
  const key = Deno.env.get("AI_PROVIDER_API_KEY");
  const model = Deno.env.get("AI_MODEL");
  if (!base || !key || !model) return null;
  try {
    const response = await fetch(base + "/chat/completions", {
      method: "POST",
      headers: { Authorization: `Bearer ${key}`, "Content-Type": "application/json" },
      body: JSON.stringify({
        model,
        temperature: 0,
        response_format: { type: "json_object" },
        messages: [
          { role: "system", content: "Use only the supplied technical evidence. Return JSON: direction (BUY, SELL, HOLD), confidence (0..1), explanation. Research only; never claim certainty or request live execution." },
          { role: "user", content: JSON.stringify({ symbol, timeframe, evidence }) },
        ],
      }),
    });
    if (!response.ok) return null;
    const data = await response.json();
    const result = JSON.parse(data.choices?.[0]?.message?.content ?? "{}");
    if (!["BUY", "SELL", "HOLD"].includes(result.direction) ||
        !Number.isFinite(result.confidence) || result.confidence < 0 || result.confidence > 1) return null;
    return { side: result.direction as Side, confidence: result.confidence, explanation: String(result.explanation ?? "").slice(0, 1200) };
  } catch {
    return null;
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
      if (!/^[A-Z0-9._/-]{3,24}$/.test(symbol) || timeframe.length < 1 || timeframe.length > 8 ||
          !Number.isFinite(balance) || balance <= 0 || balance > 100_000_000 ||
          !Number.isFinite(riskPercent) || riskPercent <= 0 || riskPercent > 2) {
        return json({ error: "Invalid symbol, timeframe, balance, or risk percentage" }, 422);
      }
      const bars = body.candles as Candle[];
      validateCandles(bars);
      const closes = bars.map((b) => b.close);
      const last = bars[bars.length - 1];
      const ema50 = ema(closes, 50);
      const rsi14 = rsi(closes);
      const atr14 = atr(bars);
      const trend = last.close > ema50 ? 1 : -1;
      const momentum = rsi14 >= 52 && rsi14 <= 68 ? 1 : (rsi14 >= 32 && rsi14 <= 48 ? -1 : 0);
      const candle = last.close > last.open ? 1 : (last.close < last.open ? -1 : 0);
      const findings = [
        { agent: "Trend Agent", direction: trend > 0 ? "BUY" : "SELL", score: trend, rationale: `Close ${last.close} is ${trend > 0 ? "above" : "below"} EMA50 ${ema50}.` },
        { agent: "Momentum Agent", direction: momentum > 0 ? "BUY" : (momentum < 0 ? "SELL" : "HOLD"), score: momentum, rationale: `RSI14 is ${rsi14.toFixed(2)}.` },
        { agent: "Candle Agent", direction: candle > 0 ? "BUY" : (candle < 0 ? "SELL" : "HOLD"), score: candle, rationale: "Last candle body direction is a low-weight confirmation." },
      ];
      const total = trend + momentum + candle;
      const localSide: Side = total >= 2 ? "BUY" : (total <= -2 ? "SELL" : "HOLD");
      const evidence = { ema50, rsi14, atr14, scores: [trend, momentum, candle], local_consensus: localSide };
      const llm = await optionalModelConsensus(symbol, timeframe, evidence);
      const side: Side = llm?.side ?? localSide;
      const confidence = llm?.confidence ?? (side === "HOLD" ? 0 : Math.min(0.95, Math.abs(total) / 3));
      const explanation = llm?.explanation ?? `Local evidence consensus ${total >= 0 ? "+" : ""}${total}/3. EMA50=${ema50}; RSI14=${rsi14.toFixed(2)}; ATR14=${atr14}. No model provider is configured, so deterministic specialist agents supplied the consensus.`;
      const entry = last.close;
      let stop_loss: number | null = null;
      let take_profit: number | null = null;
      if (side === "BUY") { stop_loss = entry - 1.5 * atr14; take_profit = entry + 2.25 * atr14; }
      if (side === "SELL") { stop_loss = entry + 1.5 * atr14; take_profit = entry - 2.25 * atr14; }
      const riskAmount = balance * riskPercent / 100;
      const stopDistance = stop_loss === null ? 0 : Math.abs(entry - stop_loss);
      const levelsValid = side === "BUY" ? stop_loss! < entry && entry < take_profit! :
        (side === "SELL" ? take_profit! < entry && entry < stop_loss! : false);
      const riskPassed = side !== "HOLD" && levelsValid &&
        stop_loss !== null && take_profit !== null && stop_loss > 0 && take_profit > 0 &&
        stopDistance > 0 && Number.isFinite(riskAmount / stopDistance) &&
        (riskAmount / stopDistance) <= 1e12;
      const risk = {
        passed: riskPassed,
        risk_amount: riskAmount,
        stop_distance: stopDistance,
        quantity: riskPassed ? riskAmount / stopDistance : 0,
        reason: riskPassed ? "Risk limits passed for paper trading." : "No valid directional proposal or risk levels; no order is eligible.",
      };
      const finalSide: Side = riskPassed ? side : "HOLD";
      if (!riskPassed) { stop_loss = null; take_profit = null; }
      const result = {
        id: crypto.randomUUID(), user_id: auth.id, symbol, timeframe,
        created_at: new Date().toISOString(),
        mode: llm ? "llm_coordinator" : "local_consensus",
        findings, consensus: finalSide,
        confidence: riskPassed ? confidence : 0,
        entry, stop_loss, take_profit, risk,
        explanation: riskPassed ? explanation : explanation + " Risk validation failed; paper execution is disabled.",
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
      return json({ status: "ok", service: "ai-trader-agents", execution: "paper-only" });
    }
    return json({ error: "Route not found" }, 404);
  } catch (error) {
    return json({ error: error instanceof Error ? error.message : "Invalid request" }, 422);
  }
});
