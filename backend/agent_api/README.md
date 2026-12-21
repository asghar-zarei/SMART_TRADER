# AI TRADER Agent API (MVP)

This is the first independently implemented backend slice for AI TRADER. It is intentionally paper-only.

## What works

- Authenticates every user-scoped API request by validating the Supabase access token against Supabase Auth `/auth/v1/user`.
- Runs three independent, explainable technical-analysis agents: trend (EMA50), momentum (RSI14), and candle direction.
- Coordinates findings into BUY / SELL / HOLD. If an OpenAI-compatible provider is configured, a bounded coordinator call may synthesize the supplied evidence; otherwise the API explicitly reports `local_consensus`.
- Calculates position quantity from account balance, configured risk percentage, and stop distance.
- Saves user-scoped runs and creates a paper order only after an explicit approval request.
- Rejects HOLD proposals, invalid candle sequences, and duplicate paper orders.

## What is not implemented

- No live broker execution, deposits, withdrawals, custody, social feed, copy-trading, or multi-agent autonomous loop.
- The local SQLite store is for a single-instance MVP/development only. It is not a horizontally scalable production datastore and should be replaced with a managed persistent database before public deployment.
- No historical performance or profitability claim is made. Market data supplied to this API must include its source and freshness in the client workflow; this MVP does not independently verify the data vendor.
- The optional LLM coordinator does not get broker tools or order execution permissions. Risk checks remain deterministic.

## Run locally

Python 3.12 recommended.

```bash
cd backend/agent_api
python -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env
# Set AI_TRADER_SUPABASE_URL and AI_TRADER_SUPABASE_PUBLISHABLE_KEY
uvicorn app.main:app --reload
```

OpenAPI docs: `/docs`; health check: `/health`.

## API

- `POST /v1/agent-runs` — authenticated candle analysis and risk proposal.
- `GET /v1/agent-runs/{run_id}` — fetch only the authenticated user's run.
- `POST /v1/agent-runs/{run_id}/paper-order` — explicitly approve one paper order.

Example request:

```json
{
  "symbol": "EURUSD",
  "timeframe": "M5",
  "account_balance": 10000,
  "risk_percent": 0.5,
  "candles": [
    {"time": 1700000000, "open": 1.08, "high": 1.081, "low": 1.079, "close": 1.0805}
  ]
}
```

The example shows the candle shape only; the API requires at least 55 ascending, unique candles.

## Configuration

See `.env.example`. Never use a Supabase secret/service-role key here. The API only needs the publishable key plus the end-user's Supabase bearer token. Optional model-provider credentials belong only in the backend secret store.

## Production blockers

Before public deployment: replace SQLite with persistent per-user storage, add request rate limits and audit retention, add deployment secrets and HTTPS, run dependency/security scans, and test with real Supabase users. The current service is a development MVP, not a production-ready trading service.
