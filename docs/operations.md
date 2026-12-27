# Operations

See [GitHub and Render deployment](hosting.md) for the managed runtime. The commands below cover self-hosting.

## Build and run

```sh
kotlin/gradlew -p kotlin -PserverOnly :web:jsBrowserDistribution :backend:installDist :tools:installDist
docker compose up --build
```

The local Compose console binds only to loopback. Configure a trusted HTTPS reverse proxy, OIDC issuer and client before startup. Use a fresh database for account testing. Stop it with `docker compose down`. The production image uses a JVM and serves Kotlin/JS files and API from one Ktor process.

Ktor can terminate HTTPS directly. Set `MOBIMARKT_TLS_KEYSTORE` to a private PKCS#12 file, `MOBIMARKT_TLS_KEYSTORE_PASSWORD` through the runtime secret environment, and `MOBIMARKT_TLS_KEY_ALIAS` to the certificate's key alias. The default alias is `localhost`. Match `MOBIMARKT_ORIGIN` to the HTTPS URL and use `MOBIMARKT_KTOR_HOST=127.0.0.1` for a loopback deployment.

## Upgrading a self-hosted instance to Mobimarkt

1. Back up PostgreSQL and private media. Stop the previous workers and web service before switching over. Preserve the deployed database, roles and mounted volumes. Keep any legacy demo database separate.
2. In an existing database, rename the application's previous migration history table to `mobimarkt_schema_history` before first startup. Keep its rows, versions and checksums intact. Skip this step on a new database.
3. Map the deployment settings and secrets to the `MOBIMARKT_` names in `.env.example`. Point `MOBIMARKT_DATA_DIR` at the existing private volume or continue using the existing private bucket. For previously encrypted AI credentials, set `MOBIMARKT_AI_CONTEXT_PURPOSE` to the exact purpose used when they were encrypted. Keep the same KMS key and identity bindings.
4. Set `MOBIMARKT_ORIGIN` to the Ktor service address, update OIDC redirects and sign in again. Legacy browser drafts do not transfer across origins.

## Production prerequisites

1. Set MOBIMARKT_DEMO=0 and serve HTTPS with the exact MOBIMARKT_ORIGIN value. Register the requested domain with DNS and route it to the authorized hosting environment. Provide a separate PostgreSQL instance, backups and protected egress.
2. Follow the [console account guide](accounts.md) to configure a trusted OIDC issuer with password and OTP proof. The service validates discovery, PKCE, nonce, audience, signed authentication methods, authentication time, verified email and the RS256 ID token signature. Configure an upstream country header only when the gateway overwrites untrusted values.
3. Set a private S3 bucket or durable private filesystem volume. Configure a trusted sandboxed signature/identifier inspector. Unknown signatures remain in structure-only state and cannot pass live release preflight.
4. Grant the service identity the specific KMS operations for MOBIMARKT_AI_KMS_KEY_ID. Users enter their keys in the AI settings themselves. The provider charges usage on the user's account.
5. Enable Stripe in test mode first. Create the corresponding recurring Prices and map `solo.month.USD`, `solo.year.USD`, and other enabled SKU strings to actual IDs. Register `/api/webhooks/stripe` for checkout and subscription updates. Checkout refuses a mismatch between displayed currency, amount or interval and the configured Price. Configure tax and commercial policy in the merchant account before live activation.
6. Certify each target connector against an eligible account and its test app. Do not treat simulated results as live provider status.

## Validation

Build the web distribution first with `kotlin/gradlew -p kotlin :web:pagesDistribution`. Then run `kotlin/gradlew -p kotlin :backend:test :tools:test :androidApp:assembleDebug`. Set MOBIMARKT_TEST_DATABASE_URL to a disposable database whose role can create schemas. Set MOBIMARKT_BROWSER_EXECUTABLE to a Chromium executable and PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1. Browser and mobile tests start isolated loopback Ktor instances. Synthetic workspaces exist only in the test harness.

Use `/healthz` to check that the Ktor process is responding. Use `/readyz` before routing traffic. It returns HTTP 503 when PostgreSQL or the web distribution is unavailable. Provider and account checks are part of environment validation.

Startup applies pending SQL migrations within a PostgreSQL transaction and records each checksum in `mobimarkt_schema_history`. The first upgraded process records the existing idempotent migrations. Add new migrations to the end of the migration list and keep applied SQL files intact. Back up the database before a schema upgrade and test the upgrade against a copy of the staging data.

The runtime rejects MOBIMARKT_DEMO=1. Legacy demo sessions, mobile grants and automation credentials do not authenticate. The worker skips legacy demo workspaces. Follow the [store publishing runbook](publishing.md) for authorization, staging and reconciliation.

Back up PostgreSQL and object storage together. Restore into staging before opening traffic. Production backups, hosted identity, Stripe webhooks, AI providers and store permissions require environment-level verification.
