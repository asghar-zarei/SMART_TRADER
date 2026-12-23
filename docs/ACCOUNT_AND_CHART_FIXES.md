# Account and chart navigation fixes

## Account registration and sign-in
- Distinguish a successful signup that returns a session from signup that requires email confirmation.
- Detect duplicate identities where Supabase returns an empty identities array.
- Keep the authentication dialog open on failures and show the server's available error message.
- Persist access and refresh tokens only when Supabase returns a valid session.

## Symbol selection
- Selecting a market symbol now navigates directly to the chart page after starting chart and market-data loading.

## Verification status
- Source changes merged into `main` in commit `ce779d9959813f8f3d02ec559b0e385cc228c38e`.
- Android build and on-device authentication/chart behavior must be verified separately.
- No live trading behavior was added.
