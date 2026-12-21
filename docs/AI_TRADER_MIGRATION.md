# AI TRADER — Migration Blueprint

## Product direction
AI TRADER combines an agent-native trading workflow with the existing Android-first charting and paper-trading product. It is a multi-user workspace where agents research markets, publish explainable ideas, and produce trade plans. Human users remain in control of risk and any future live execution.

Reference: https://github.com/HKUDS/AI-Trader

The upstream README advertises MIT, but the repository tree inspected on 2026-12-21 had no LICENSE file. This project therefore uses independently written implementations and does not copy upstream source files unless licensing is verified.

## Implemented first slice
The initial FastAPI Agent API is in `backend/agent_api`. It validates Supabase access tokens, runs independent EMA/RSI/candle analysis agents, calculates deterministic risk, records analysis runs in local SQLite, and supports explicit paper-order approval only. See its README for limitations and setup.

## Target architecture
- Android Kotlin client, migrated incrementally.
- Supabase Auth for identity; only publishable client credentials in Android.
- Server-side FastAPI orchestration; provider secrets stay on the backend.
- Public FX and Binance candle adapters clearly labelled as reference data.
- Deterministic risk and paper execution before any broker integration.
- Later: agent profiles, signals/community, paper-copy workflows, evaluation, and official broker APIs.

## Application areas
1. Overview: equity, paper positions, watchlist, agent activity.
2. Markets: charts, symbols, timeframes, indicators, scanner.
3. AI Desk: agent roster, evidence, consensus, trade proposals.
4. Signals & Community: posts, discussions, performance history.
5. Copy Lab: opt-in paper copying with per-symbol limits.
6. Portfolio: positions, orders, journal, exposure, risk.
7. Backtest & Evaluation: historical tests, walk-forward tests, drawdown, scorecards.
8. Connections: identity, data providers, later broker connections.

## Agent workflow
1. Collect market data and preserve source/time.
2. Run independent bounded analysis agents.
3. Require structured thesis, invalidation, confidence, and evidence.
4. Coordinate disagreement into a proposal, not an unconditional order.
5. Apply deterministic risk checks.
6. Route only to paper trading in the first release.
7. Record decision traces and evaluate results.

## Migration phases
- Phase 0: baseline, security, and build stability.
- Phase 1: authenticated backend and API contracts. **Initial MVP started.**
- Phase 2: configurable LLM providers and richer specialist agents.
- Phase 3: replace Android navigation incrementally with original AI TRADER screens.
- Phase 4: community, signals, and paper-copy features.
- Phase 5: official broker connectivity only after paper execution and audit tests pass.

## Acceptance criteria
Each phase requires reproducible builds/deployments, automated tests, clear stale/loading/error states, no privileged secrets in Android/Git, and accurate labels for live, paper, simulated, and unavailable features.

## Current limitations
The current Android app still does not call the Agent API. The SQLite backend is single-instance development storage, not production persistence. No autonomous live trading, broker execution, payment, custody, or verified profitability is implemented.
