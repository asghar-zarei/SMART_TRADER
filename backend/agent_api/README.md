# AI TRADER Agent API

The deployed Supabase Edge Function is the live Android API:

`https://dqlkxpizevxynsauipgq.supabase.co/functions/v1/ai-trader-agents`

It validates the Supabase user token, runs three explainable specialist agents, persists analysis in Supabase, and creates a paper order only after explicit user approval.

A FastAPI self-hosted implementation is also included in `app/`, `requirements.txt`, and the Dockerfile. It implements the same authenticated workflow for a separate Python deployment.

The deployed function requires a valid JWT at the gateway (`verify_jwt=true`) and also resolves the user through Supabase Auth. It forwards the caller's own JWT to PostgREST so RLS remains active. It never uses the service-role key.

## Routes

- `POST /agent-runs` — accepts symbol, timeframe, 55–1000 OHLC candles, account balance, and risk percent.
- `GET /agent-runs/{run_id}` — fetches only the caller's own run.
- `POST /agent-runs/{run_id}/paper-order` — explicit approval for one eligible paper order.
- `GET /health` — authenticated health response.

## Agent model

Trend Agent uses EMA50; Momentum Agent uses RSI14; Candle Agent uses the latest candle body. Their findings are coordinated into BUY / SELL / HOLD. ATR14 determines a 1.5 ATR stop and 2.25 ATR target. Position size is calculated from account balance and risk percent. This is a research/demo strategy, not a validated profitable system.

If `AI_PROVIDER_BASE_URL`, `AI_PROVIDER_API_KEY`, and `AI_MODEL` are configured as Edge Function secrets, an OpenAI-compatible model may coordinate the supplied evidence. Without those secrets the API clearly reports `local_consensus`. The LLM has no broker or order-execution tools; risk validation remains deterministic.

## Android

The Analysis page includes an AI Desk card. It sends the current symbol, timeframe, last 200 candles, demo balance, and 0.5% risk setting using the signed-in user's access token. A separate confirmation button is enabled only for a valid BUY/SELL proposal. The created record is explicitly labelled paper-only.

## Python API local run

```bash
pip install -r requirements.txt
cp .env.example .env
uvicorn app.main:app --reload
```

See `.env.example`. Never use a Supabase secret/service-role key in Android or expose it to clients.
