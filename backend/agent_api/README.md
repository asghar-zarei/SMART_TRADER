# AI TRADER Agent API (MVP)

This is the first independently implemented backend slice for AI TRADER. It is intentionally paper-only.

## What works

- Validates every user-scoped request by asking Supabase Auth to verify the caller's access token.
- Uses the same user token against Supabase PostgREST, so database Row Level Security enforces ownership. No service-role key is used.
- Runs three independent, explainable technical-analysis agents: trend (EMA50), momentum (RSI14), and candle direction.
- Coordinates findings into BUY / SELL / HOLD. If an OpenAI-compatible provider is configured, a bounded coordinator call may synthesize the supplied evidence; otherwise the API explicitly reports `local_consensus`.
- Calculates position quantity from account balance, configured risk percentage, and stop distance.
- Persists analysis runs and paper orders in the user's Supabase project.
- Creates a paper order only after an explicit approval request; HOLD proposals and duplicate orders are rejected.

## What is not implemented

- No live broker execution, deposits, withdrawals, custody, social feed, or copy-trading.
- The optional LLM coordinator does not get broker tools or order execution permissions. Risk checks remain deterministic.
- No historical performance or profitability claim is made. Market data supplied to this API is not independently checked against the data vendor.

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

The analysis endpoint requires at least 55 ascending, unique OHLC candles. Each candle has `time, open, high, low, close`. The API returns the three agent findings, consensus, entry, stop, target, confidence, and risk calculation.

## Configuration

See `.env.example`. Never use a Supabase secret/service-role key here. The API only needs the publishable key plus the end-user's Supabase bearer token. Optional model-provider credentials belong only in the backend secret store.

## Security and deployment

The migration creates `agent_runs` and `paper_orders` with RLS enabled, ownership policies, and explicit minimum Data API grants. The backend forwards the caller's JWT to PostgREST; it does not bypass RLS.

Deploy behind HTTPS and configure the environment variables in the backend host's secret manager. Do not embed any backend or model-provider secret in Android. Add rate limiting, observability, and deployment-specific abuse controls before exposing this API publicly.
