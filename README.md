# AI TRADER

AI TRADER is an Android-first market workspace for charting, market analysis, strategy evaluation, and paper trading.

## Current capabilities
- Separate workspaces for market overview, charts, analysis, paper trading, and account settings.
- Public market candles for supported FX symbols and Binance spot crypto pairs.
- Technical indicators and configurable demo strategy profiles.
- Risk sizing and historical candle backtesting.
- Supabase email/password authentication with encrypted local token storage.

## Safety and scope
- Trading is paper/demo only. No live broker order execution is enabled.
- Public market feeds may be delayed, incomplete, or unavailable and are not executable broker quotes.
- Broker connectivity and cashier operations require separately deployed, broker-authorized server integrations.
- Never put Supabase service-role keys, broker passwords, or other privileged secrets in the Android app.

## Build
The Android project uses Kotlin and Gradle. GitHub Actions builds the debug APK. See [Supabase setup](backend/supabase/SETUP.md), [market data notes](docs/MARKET_DATA.md), and [multi-broker architecture](docs/MULTI_BROKER_ARCHITECTURE.md).

## Branding
Product name: **AI TRADER**.

## Migration

The agent-native product direction, backend architecture, migration phases, and acceptance criteria are documented in [AI TRADER Migration Blueprint](docs/AI_TRADER_MIGRATION.md).


## Mobile navigation refresh

The Android app now uses five primary destinations: Markets, Signals, Analyze, History, and Settings. Existing market, analysis, paper-trading, and account pages remain in place; this navigation refresh does not imply live execution or premium signal generation.
