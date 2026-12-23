# AI TRADER — Crypto Multi-Agent Analysis Specification

**Version:** 1.0  
**Status:** Design baseline; paper-trading only  
**Target:** Android AI TRADER + Supabase Edge Function + public market data  
**Purpose:** Adapt the five-agent pattern from `ai-trading-claude` to liquid crypto markets without importing stock-only assumptions or enabling live execution.

## 1. Product and safety boundaries

1. The system is an analysis and paper-trading assistant, not an execution authority.
2. No live orders, API trading credentials, or broker secrets are accepted by this analysis pipeline.
3. Every analysis is tied to a symbol, venue, timeframe, data window, and UTC timestamp.
4. Missing, stale, contradictory, or low-quality inputs must be reported as unavailable; they must never be silently replaced with fabricated values.
5. The system may return `NO_TRADE` even when directional agents are bullish or bearish.
6. LLM-generated commentary cannot override deterministic risk limits, data validation, or paper-only mode.
7. No score or confidence value is a proven probability of profit. Calibration requires out-of-sample evaluation.

## 2. Agent architecture

The stock-oriented Fundamental agent is not copied. P/E, ROE, debt/equity, SEC 13F and Form 4 are not general-purpose crypto trading inputs. Use the following market-native agents instead.

| Agent | Weight in directional score | Responsibilities |
|---|---:|---|
| Technical | 30% | Trend, momentum, volatility context, volume and price structure |
| Market Regime | 20% | Trending/ranging state, volatility regime, market-wide context |
| Derivatives | 20% | Funding, open interest, basis and liquidation context when reliable data exists |
| Sentiment | 10% | Timestamped news and social signals with source-quality checks |
| Thesis Synthesis | 20% | Bull/base/bear scenarios, invalidation, entry/exit plan and disagreement summary |
| Risk Manager | Gate, not weighted | Stop distance, position sizing, liquidity, exposure and hard vetoes |

The Risk Manager is deliberately not another weighted vote. Risk is a constraint on whether and how a setup may be paper-traded, not a directional opinion that can be averaged away.

## 3. Shared input contract

Each agent receives the same immutable analysis context:

- `symbol`: canonical symbol, e.g. `BTC` or `ETH`.
- `venue`: e.g. `hyperliquid` or `binance_spot`.
- `timeframe`: explicit interval such as `15m`, `1h`, or `4h`.
- `as_of`: UTC ISO-8601 timestamp.
- `candles`: OHLCV bars with UTC timestamps, sorted ascending.
- `market_snapshot`: mark/last price, bid/ask or spread when available, 24h volume and source timestamp.
- `derivatives_snapshot`: funding, open interest, basis and liquidation data only when supplied by a trusted source.
- `news_items`: title, publisher, URL, published_at, retrieved_at and extracted summary where available.
- `portfolio_context`: paper balance, existing paper exposure and configured risk limits only.

All timestamps must be UTC. All price and volume fields must be numeric and finite. Validate OHLC invariants, duplicate timestamps, ordering, gaps, stale snapshots and symbol/venue identity before invoking agents.

## 4. Agent responsibilities and scoring

### 4.1 Technical agent — 0 to 100

Evaluate five independently evidenced components (0–20 each):

1. Trend structure: price relative to EMA 20/50/200 and slope/sequence.
2. Momentum: RSI and MACD or equivalent; do not treat overbought/oversold alone as a reversal.
3. Volatility: ATR percentage and realized volatility relative to the instrument's own history.
4. Volume/participation: relative volume and directional confirmation; do not infer spot buying from derivatives volume.
5. Price structure: objectively identified swing levels, breakout/retest or range boundaries.

Output at least two support and resistance levels only when the candle data supports them. State the calculation method and lookback. No SPY comparison by default; use BTC or a clearly identified crypto benchmark when relative strength is needed.

### 4.2 Market Regime agent — 0 to 100

Classify the current state as `TREND_UP`, `TREND_DOWN`, `RANGE`, `HIGH_VOLATILITY`, `TRANSITION`, or `UNKNOWN`.

Report:
- regime and timeframe;
- trend strength and volatility percentile, with lookback;
- whether the instrument agrees with broader market context;
- strategy conditions likely to be unfavorable.

A regime label must be based on supplied market data, not a narrative guess. `UNKNOWN` is valid.

### 4.3 Derivatives agent — 0 to 100

Use only fields actually supplied by the venue/provider. Examine:
- funding level and recent change;
- open-interest level and change alongside price change;
- basis/premium where available;
- liquidation clusters or liquidation events only when a reliable feed is supplied.

Explain whether each observation is bullish, bearish, crowded, or inconclusive. Funding or open interest alone is not a trade signal. If data is absent, return `status: "unavailable"`; do not manufacture a score.

### 4.4 Sentiment agent — 0 to 100

Use timestamped, attributable sources. Separate:
- verified news/event facts;
- publisher interpretation;
- social-media tone;
- unverified claims.

Deduplicate syndicated headlines, discount stale items, and flag possible coordinated promotion or panic. Include publisher, URL and publication time for each material item. Do not invent analyst targets, institutional flows or insider transactions. If no dependable sentiment feed exists, mark the agent unavailable.

### 4.5 Thesis Synthesis agent — 0 to 100

Synthesize the other agents without inventing evidence. It must include:
- bull, base and bear cases;
- explicit assumptions and invalidation conditions;
- scenario probabilities that total 100% (or clearly mark them unavailable);
- proposed entry trigger, stop, targets and time stop;
- reward/risk computed from the proposed entry, stop and target;
- strongest disagreement between agents;
- what new observation would change the conclusion.

The thesis agent cannot raise the risk limit, bypass a risk veto, or treat its own confidence as an empirical win probability.

### 4.6 Risk Manager — hard gate

Required checks:
- valid entry and stop prices, with stop on the loss side of entry;
- position notional and quantity within configured limits;
- estimated loss at stop within the paper-account risk budget;
- liquidity/spread constraints satisfied when those fields exist;
- aggregate exposure and correlated exposure within limits;
- stale or incomplete data checks passed;
- no unresolved position-state or duplicate-order condition.

For a linear position, initial quantity is based on:

`risk_budget = paper_equity × risk_fraction`

`quantity = risk_budget / abs(entry_price - stop_price)`

Then cap quantity by notional, liquidity, instrument and portfolio limits. Include fees, spread and slippage in the estimated loss where data/configuration exists. For inverse or nonlinear contracts, do not use this linear formula; require a venue-specific validated contract calculator. Leverage changes margin requirements and liquidation exposure; it does not reduce the loss implied by the stop distance.

If a required input is missing, return `BLOCKED` rather than guessing.

## 5. Composite score and missing-data policy

Directional score:

`directional_score = 0.30 × technical + 0.20 × regime + 0.20 × derivatives + 0.10 × sentiment + 0.20 × thesis`

This formula is applied only to available, valid agent scores. Also report:
- `available_weight`: sum of original weights for available agents;
- `coverage_pct`: `available_weight × 100`;
- `score_method`: `full_weight` or `renormalized`.

Do not renormalize if coverage is below 70%, or if Technical or Market Regime is unavailable. In those cases return `INSUFFICIENT_DATA`. If coverage is at least 70% and the required agents are available, renormalize available weights to sum to 1 and disclose that fact. Sentiment absence must not automatically count as neutral.

Directional interpretation is a research label only:
- 80–100: strong directional alignment;
- 65–79: moderate alignment;
- 45–64: mixed/unclear;
- 25–44: weak/opposing alignment;
- 0–24: strong opposite-direction alignment.

The score is not a probability and must not be presented as one. A `BUY` or `SELL` label is not sufficient to create a paper order; the Risk Manager and strategy entry trigger must also pass.

## 6. Canonical output JSON

Return one JSON object per analysis. Preserve nulls and explicit statuses instead of fabricating values.

```json
{
  "schema_version": "1.0",
  "analysis_id": "uuid",
  "symbol": "BTC",
  "venue": "hyperliquid",
  "timeframe": "15m",
  "as_of": "2026-12-23T10:00:00Z",
  "data_quality": {
    "status": "valid",
    "coverage_pct": 100,
    "stale_sources": [],
    "warnings": []
  },
  "agents": {
    "technical": {
      "status": "ok",
      "score": 72,
      "sub_scores": {},
      "signal": "BULLISH",
      "evidence": [],
      "limitations": []
    },
    "market_regime": {
      "status": "ok",
      "score": 65,
      "regime": "TREND_UP",
      "evidence": [],
      "limitations": []
    },
    "derivatives": {
      "status": "unavailable",
      "score": null,
      "evidence": [],
      "limitations": ["No trusted derivatives snapshot supplied"]
    },
    "sentiment": {
      "status": "unavailable",
      "score": null,
      "sources": [],
      "limitations": []
    },
    "thesis": {
      "status": "ok",
      "score": 60,
      "bull_case": {},
      "base_case": {},
      "bear_case": {},
      "entry_plan": {},
      "invalidation": [],
      "disagreements": []
    }
  },
  "composite": {
    "status": "insufficient_data",
    "directional_score": null,
    "available_weight": 0.7,
    "coverage_pct": 70,
    "score_method": "renormalized",
    "interpretation": "Research score only; not probability of profit"
  },
  "risk": {
    "status": "blocked",
    "risk_budget": null,
    "entry": null,
    "stop": null,
    "quantity": null,
    "estimated_loss_at_stop": null,
    "veto_reasons": []
  },
  "decision": "NO_TRADE",
  "decision_reasons": [],
  "disclaimer": "Research and paper-trading only. Not financial advice."
}
```

The example values above illustrate shape only. Production output must be generated from actual inputs; never copy example numbers.

## 7. Persistence and observability

Persist each run with:
- analysis ID, symbol, venue, timeframe and UTC timestamp;
- data-source identifiers and source timestamps;
- normalized agent outputs and errors;
- composite calculation inputs and result;
- risk gate outcome and veto reasons;
- paper decision and subsequent paper-trade outcome.

Do not store exchange secrets or privileged Supabase keys in agent inputs or outputs. Supabase service-role credentials remain server-side only. User-facing reads/writes must continue to respect authenticated ownership and existing RLS policies.

## 8. Implementation plan

### Phase A — specification and contract
- Adopt this schema and validation rules.
- Keep the existing app and Edge Function behavior unchanged until the contract is reviewed.
- Add unit tests for missing data, stale data, invalid candles, score coverage, probability totals and risk vetoes.

### Phase B — deterministic agents
- Implement Technical and Market Regime from validated OHLCV first.
- Implement Risk Manager as deterministic code, not LLM prose.
- Add Derivatives only after a real provider response and field mapping are verified.
- Add Sentiment only after source retrieval, timestamps and deduplication are verified.

### Phase C — synthesis and paper evaluation
- Use the model for thesis synthesis and explanation, constrained to structured agent outputs.
- Save every run and compare decisions against subsequent market outcomes.
- Backtest with chronological splits, fees, spread, slippage and no look-ahead leakage.
- Evaluate calibration, drawdown, turnover and performance by regime; do not tune only for win rate.

### Phase D — release gate
No live execution work is in scope for this specification. Before any future execution feature, separately verify venue API contracts, server-side protective orders, idempotency, position reconciliation, maximum loss controls, emergency stop and credential security.

## 9. Acceptance criteria

1. Every score has evidence, timeframe and method.
2. Missing inputs are explicit and never silently imputed.
3. Invalid/stale data prevents a trade decision.
4. Risk veto always overrides directional scores.
5. Position size is derived from stop-distance risk and then capped.
6. All scenario probabilities total 100% when supplied.
7. Backtests use only information available at the simulated decision time.
8. The app displays `NO_TRADE` and the precise reason when any mandatory gate fails.
9. Analysis and paper-trading paths cannot call a live order endpoint.
10. Build success is not described as strategy validation or device verification.
