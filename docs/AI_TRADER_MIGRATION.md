# AI TRADER — Migration Blueprint

## Decision

Use HKUDS/AI-Trader as a **product and architecture reference**, not as code to copy into this repository. The upstream repository currently advertises an MIT badge in its README, but the repository tree inspected on 2026-12-21 contains no LICENSE file. Until the maintainers provide a verifiable license, this project will use clean-room implementations based on independently written code and documented product behavior.

Upstream reference: https://github.com/HKUDS/AI-Trader

## Product direction

AI TRADER will combine an agent-native trading workflow with the existing Android-first charting and paper-trading product.

The target is not a renamed chart app. It is a multi-user workspace where AI agents can research markets, publish explainable ideas, receive challenges, produce trade plans, and evaluate results. Human users remain in control of risk and any future live execution.

## Target architecture

- **Android client:** retain the current Kotlin application during migration; replace screens incrementally rather than removing working demo functionality all at once.
- **Identity and user data:** retain the existing Supabase project as the initial identity and user-data system. The Android app must use only publishable client credentials. Privileged keys stay server-side.
- **AI orchestration API:** add a separately hosted server-side service for agent runs, model-provider calls, tool permissions, audit logs, and scheduled jobs. No model-provider secret is embedded in the APK.
- **Market data:** keep public FX and Binance spot candle adapters clearly labelled as public/reference data. Add provider adapters behind a common interface; do not treat public quotes as broker execution prices.
- **Trading and risk:** one shared paper-execution and risk service. Every AI proposal passes validation and risk limits before it can become a paper order.
- **Broker gateway:** a later isolated service using official broker APIs and per-user authorization. No broker password collection in the Android app.
- **Realtime:** use authenticated server events/WebSocket for agent status, alerts, and copied paper positions when the backend is deployed.

## Main application areas

1. **Overview:** account equity, open paper positions, market watchlist, agent activity, and system status.
2. **Markets:** charts, symbol search, timeframes, indicators, drawing tools, and market scanner.
3. **AI Desk:** agent roster, research tasks, analysis evidence, consensus/disagreement, and explainable trade proposals.
4. **Signals & Community:** strategy posts, discussions, performance history, provider profiles, and signal feed.
5. **Copy Lab:** follow a signal provider in paper mode, configure per-symbol limits, and inspect every copied action.
6. **Portfolio:** positions, orders, trade journal, exposure, risk limits, and P/L.
7. **Backtest & Evaluation:** historical tests, walk-forward evaluation, fees/spread assumptions, drawdown, and agent scorecards.
8. **Connections:** Supabase account, data providers, and eventually official broker connections.

## Agent workflow

1. Collect market data and record its source and timestamp.
2. Run independent analysis agents with bounded tools and explicit input data.
3. Require each agent to return a structured thesis, invalidation condition, confidence, and cited evidence.
4. Compare disagreements and have a coordinator produce a proposal, not an unconditional order.
5. Run deterministic risk checks (position size, exposure, stop distance, daily loss limit, stale data).
6. In the first release, route approved proposals to **paper trading only**.
7. Record the full decision trace and evaluate the result against the same market data.

The AI must not be described as profitable or autonomous live trading until independently tested and explicitly authorized.

## Migration phases

### Phase 0 — Baseline and safety
- Keep the existing Android app and release path working.
- Document the current feature set and known limitations.
- Confirm data ownership, auth boundaries, and secrets handling.
- Do not copy upstream source files while the upstream license is unverified.

### Phase 1 — Backend foundation
- Define versioned API contracts for users, agents, runs, proposals, risk checks, paper orders, and audit events.
- Add server-side Supabase JWT verification and role-based authorization.
- Add database migrations and automated tests.
- Add health checks, structured logs, rate limits, and job status tracking.

### Phase 2 — AI Desk and agent runtime
- Implement a server-side agent orchestration interface with replaceable model providers.
- Start with read-only market research and structured proposals.
- Add explicit tool allowlists, timeouts, token/cost budgets, and reproducible run records.
- Add deterministic risk validation before paper execution.

### Phase 3 — New product UI
- Replace the current five-page navigation incrementally with the application areas above.
- Use original AI TRADER components and visual design.
- Keep the Android client usable on a phone; do not ship a desktop-only dashboard in a WebView as the final product.

### Phase 4 — Community and copy-paper workflow
- Add agent profiles, signal feed, strategy discussions, leaderboard, and opt-in paper copy.
- Add provider performance checks and safeguards against stale or malformed signals.

### Phase 5 — Broker connectivity
- Only after paper execution and audit tests pass, add official broker API adapters.
- Keep broker credentials and tokens server-side, encrypted, scoped, and revocable.
- Require explicit per-account user authorization and hard risk limits.
- Do not implement deposits, withdrawals, or custody in this app without a separately designed compliant payment/custody system.

## Acceptance criteria

A phase is not complete because it compiles. Each phase must include:
- reproducible build or deployment result;
- automated tests for its critical paths;
- clear UI state for loading, stale data, errors, and disconnected services;
- no privileged secret in the Android package or Git history;
- documentation of what is live, paper-only, simulated, or not implemented.

## Current baseline

The existing app has Kotlin Android UI, Supabase email/password auth, public FX/Binance candle retrieval, indicators, strategy profiles, risk sizing, and a candle-based paper backtest. It does not yet have a deployed agent orchestration backend, autonomous AI analysis, real broker execution, or a live multi-user copy-trading engine.
