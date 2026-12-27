# Running the Dart service

Follow the [build instructions](../README.md). The service runs on port 8180 by default. The container exposes this port internally, and Compose publishes it on loopback. Use the demo only with an isolated local database.

The service applies the six existing PostgreSQL migrations in order under an advisory lock. It checks the recorded checksums before proceeding. Back up the database and object directory before any migration. Validate upgrades on a separate copy first.

Store private files under `MOBIMARKT_DATA_DIR/objects`, outside the web root. Images are decoded and checked. Archive structure alone cannot authorize a release. Configure MOBIMARKT_BUILD_INSPECTOR for package verification. MOBIMARKT_S3_BUCKET selects remote storage for non-demo workspaces. Verify existing objects and access policies before switching storage. The service reads catalog JSON from MOBIMARKT_CATALOG_DIR or ../client/assets.

For inventory reads, place short-lived tokens outside the web root under MOBIMARKT_STORE_TOKEN_DIR/WORKSPACE_UUID/STORE_ID.token. Stripe uses MOBIMARKT_STRIPE_SECRET_KEY, MOBIMARKT_STRIPE_WEBHOOK_SECRET and MOBIMARKT_STRIPE_PRICES (a JSON mapping such as team.month.TRY to a price ID). Demo billing is disabled. Use test credentials in staging.

Use `/healthz` for process health and `/readyz` for database and web availability. The compiled probe checks the local ready endpoint. For real accounts disable demo mode, use an HTTPS console origin and configure a dedicated identity provider with a confidential client. Require verified email, RS256, PKCE and fresh password and OTP claims. Register the callback at `/auth/callback`. Keep secrets in server-side configuration. Validate the provider and session lifecycle in staging before use.

The CI workflow runs Flutter and Dart validation. Publishing static files is limited to the Pages repository on main. Store releases are disabled.