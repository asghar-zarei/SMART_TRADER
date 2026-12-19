# SMART TRADER — Multi-user / Multi-broker architecture

## Scope and implementation status

This repository is the Android client. The account center currently exposes the multi-user and broker onboarding flow as a clearly marked setup shell. It does not create real users or connect trading accounts yet. Those operations require a deployed backend and broker-approved credentials/integration.

## Components

- Android app: UI, secure session storage, account selection, broker status, trade confirmation.
- Identity API: email verification, password hashing via a managed identity provider, short-lived access tokens and rotating refresh tokens.
- Application API: user profiles, broker-account metadata, transaction/deposit status, audit events.
- Broker gateway: server-side adapters, one per supported broker/platform. The Android app never receives broker master passwords or bridge secrets.
- Broker adapters: MT4 and MT5 are platform families, not broker identities. Each adapter must be paired with a broker's documented API, OAuth/partner integration, or an explicitly authorized server-side bridge. No generic credential-based connection is assumed.
- Cashier: redirects to a broker-owned HTTPS deposit/withdrawal page. SMART TRADER never receives or holds customer funds or card/bank credentials.

## Isolation and security requirements

1. Every API query and database row is scoped to the authenticated user_id; enforce this in the database with row-level security or equivalent server-side authorization.
2. Never trust a client-supplied user ID. Derive identity from the verified access token.
3. Store broker tokens/secrets only in a server-side secret manager, encrypted at rest and scoped to the owning user/account.
4. Require TLS, rate limits, email verification, audit logs, revocation, and re-authentication for sensitive actions.
5. Keep demo and live accounts separated by environment and explicit user confirmation. Default to demo.
6. Do not expose deposit/withdrawal controls until the broker cashier URL is allowlisted and verified.

## Suggested data model

- users(id, email, status, created_at)
- broker_accounts(id, user_id, broker_code, platform, environment, external_account_ref, connection_status, created_at)
- broker_credentials(id, broker_account_id, secret_ref, token_expires_at, created_at) — secret material lives in a vault, never in this table or mobile app.
- orders(id, user_id, broker_account_id, client_order_id, broker_order_id, side, symbol, volume, status, created_at)
- cashier_events(id, user_id, broker_account_id, event_type, amount, currency, status, external_reference, created_at)
- audit_events(id, user_id, event_type, resource_id, created_at, metadata)

## API contract (v1)

- POST /v1/auth/register — create account through the configured identity provider.
- POST /v1/auth/login — authenticate and issue tokens.
- POST /v1/auth/refresh — rotate refresh token.
- GET /v1/me — current profile.
- GET /v1/brokers — broker adapters actually enabled by the deployment.
- POST /v1/broker-accounts — begin broker connection; returns an opaque connection flow, not a password form.
- GET /v1/broker-accounts — list only the current user's accounts.
- DELETE /v1/broker-accounts/{id} — revoke/disconnect an owned account.
- GET /v1/broker-accounts/{id}/status — connection and account status.
- POST /v1/broker-accounts/{id}/cashier-session — request a short-lived broker-hosted cashier redirect.
- GET /v1/broker-accounts/{id}/cashier-events — read broker-confirmed deposit/withdrawal status.

All endpoints require authorization except the identity-provider's registration/login routes. Broker actions must validate ownership and account status on the server.

## Broker adapter contract

Each server adapter must implement: capability discovery, authorization/connection handshake, account metadata, quote/candle retrieval, order preview, order submission, order status, positions, and disconnect/revoke. An adapter may declare unsupported operations. Never emulate unsupported operations or report a connection as active until a broker-side health check succeeds.

## Release gate before live trading

- Select a backend and deploy it over HTTPS.
- Configure identity provider, database isolation policies, secret manager, and audit pipeline.
- Obtain written/official API access from each broker.
- Validate demo account connection, market data, order lifecycle, reconnects, and failure handling.
- Complete security and jurisdictional/compliance review before enabling live orders or payment-related workflows.