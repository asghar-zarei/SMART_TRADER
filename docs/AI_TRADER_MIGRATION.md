# AI TRADER — Migration Blueprint

## Product direction
AI TRADER combines an agent-native trading workflow with the existing Android-first charting and paper-trading product. It is a multi-user workspace where agents research markets, publish explainable ideas, and produce trade plans. Human users remain in control of risk and any future live execution.

Reference: https://github.com/HKUDS/AI-Trader

The upstream README advertises MIT, but the repository tree inspected on 2026-12-21 had no LICENSE file. This project therefore uses independently written implementations and does not copy upstream source files unless licensing is verified.

## Implemented

- Supabase tables `agent_runs` and `paper_orders` created with per-user RLS and minimum authenticated grants.
- Supabase Edge Function `ai-trader-agents` deployed with JWT verification enabled.
- Android AI Desk screen calls the Edge Function using the signed-in user's access token and current OHLC candles.
- Three specialist analysis agents (EMA50 trend, RSI14 momentum, candle direction) produce explainable BUY/SELL/HOLD findings.
- Deterministic ATR-based stop/target and risk sizing gate the paper-only order workflow.
- Explicit user approval is required before a paper order is stored.

## Target architecture
- Android Kotlin client, migrated incrementally.
- Supabase Auth for identity; only publishable client credentials in Android.
- Supabase Edge Function for authenticated orchestration; optional model-provider secrets remain server-side.
- Public FX and Binance candle adapters clearly labelled as reference data.
- Deterministic risk and paper execution before any broker integration.
- Later: agent profiles, signals/community, paper-copy workflows, evaluation, and official broker APIs.

## Application areas
1. Overview: equity, paper positions, watchlist, agent activity.
2. Markets: charts, symbols, timeframes, indicators, scanner.
3. AI Desk: agent findings, evidence, consensus, trade proposals.
4. Signals & Community: posts, discussions, performance history.
5. Copy Lab: opt-in paper copying with per-symbol limits.
6. Portfolio: positions, orders, journal, exposure, risk.
7. Backtest & Evaluation: historical tests, walk-forward tests, drawdown, scorecards.
8. Connections: identity, data providers, later broker connections.

## Remaining phases
- Configure optional model-provider secrets for LLM coordination.
- Expand specialist agents and agent evaluation.
- Replace Android navigation incrementally with original AI TRADER screens.
- Add community, signals, and opt-in paper-copy features.
- Add official broker connectivity only after paper execution and audit tests pass.

## Safety and limitations
The deployed Edge Function uses deterministic specialist agents unless a server-side model provider is configured. No model-provider key is bundled in Android. No live broker execution, payment, custody, or verified profitability is implemented. Public candle feeds are not broker execution prices.
