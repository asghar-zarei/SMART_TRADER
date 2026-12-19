# Supabase setup for SMART TRADER

This app's email/password registration and login use Supabase Auth directly over HTTPS. The mobile app uses only the Supabase project URL and the public anon/publishable key. Never put a Supabase service_role or secret key in Android, GitHub, or a client-side config.

## One-time setup

1. Create a Supabase project in your own account.
2. Open SQL Editor and run the complete file `backend/supabase/schema.sql`.
3. In Project Settings → API, copy the Project URL and the public anon/publishable key.
4. Configure the Android build with Gradle project properties:
   - `SUPABASE_URL=https://YOUR_PROJECT_REF.supabase.co`
   - `SUPABASE_ANON_KEY=YOUR_PUBLIC_ANON_OR_PUBLISHABLE_KEY`
5. Build the Android app again. Without these values, registration/login deliberately stays disabled and explains what is missing.
6. Configure email confirmation and SMTP in Supabase Auth before inviting real users. Test with non-production accounts first.

For a local Gradle build, put the two properties in the user-level Gradle properties file, not in this repository. For GitHub Actions, add repository Actions variables with the names above and pass them into Gradle as project properties in the workflow. Never use a service-role key.

## What is working in the Android client

- Email/password sign-up and login requests to Supabase Auth.
- Access and refresh tokens are encrypted with an AES-GCM key held by Android Keystore before being persisted in app-private preferences.
- Logout removes the local encrypted tokens.
- No broker password is requested or stored.

## What is not yet live

- This does not deploy a Supabase project or configure its secrets.
- Broker accounts cannot be connected until each broker supplies an approved API/OAuth or authorized server bridge.
- MT4/MT5 are trading platforms, not universal broker APIs. No generic MT4/MT5 password login is implemented.
- Cashier/deposit/withdrawal functions remain disabled. The SQL schema only records broker-confirmed events; clients cannot write those events.
- The broker gateway and signed broker webhooks must be deployed and security-reviewed before any live trading or cashier status is enabled.

## Data isolation

The SQL schema enables Row Level Security and scopes profile, broker-account, and cashier-event reads to `auth.uid()`. Cashier events are read-only to mobile users; only a trusted server/webhook with server-side credentials may record broker-confirmed events. Do not expose service-role credentials to the app.
