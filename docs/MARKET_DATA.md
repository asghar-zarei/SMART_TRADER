# SMART TRADER market data

## Current mobile implementation

- The chart remains a TradingView embedded chart.
- The demo engine now has a separate OHLC feed using Yahoo Finance's public chart endpoint.
- Supported requested intervals: 1m, 5m, 15m, 30m, 1h, locally aggregated 4h, and 1d.
- The app calculates EMA50, RSI14, and ATR14 from downloaded bars.
- The major-pair scanner samples EURUSD, GBPUSD, USDJPY, USDCHF, USDCAD, AUDUSD, and NZDUSD. It reports approximate recent percentage changes and a relative currency-strength estimate derived from those pairs.
- Demo BUY/SELL controls become available only after valid OHLC data is received. Orders remain local paper trades and are not sent to any broker.

## Important data limitations

Yahoo Finance's chart endpoint is a third-party public endpoint, not a contracted market-data service. Symbol coverage, update frequency, history depth, and request limits can change without notice. Quotes can be delayed or unavailable. The displayed feed must not be treated as an executable broker quote or used to route live orders.

The relative currency-strength output is a simple average of the available major-pair percentage changes, not an institutional index. The scanner can show partial results when one or more symbols are unavailable.

## Not yet implemented

- A licensed low-latency consolidated feed and server-side cache.
- A real multi-broker gateway (REST/WebSocket or MT4/MT5 server integration).
- Live order execution, order book/market depth, and broker-side risk checks.
- Tick-level replay/backtesting and audited performance reports.
- Sentiment/news/event feeds and a full configurable widget marketplace.
- AI-assisted strategy/widget authoring.

Never place broker passwords, Supabase service-role keys, or other privileged secrets in the Android application. Real trading must remain disabled until a broker-authorized server integration, secure credential flow, and end-to-end demo validation exist.
