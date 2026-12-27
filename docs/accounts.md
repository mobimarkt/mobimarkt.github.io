# Mobimarkt Console accounts

Mobimarkt requires an account. The HTTPS Ktor host stores workspaces and sessions in PostgreSQL. The first completed registration creates an empty workspace. Signing in alone cannot provision a new account. GitHub Pages links to the HTTPS console for registration and sign-in. The old browser planner, guest links and demo endpoint are retired. Legacy browser drafts stay untouched on the device.

## Use an account

1. Choose **Create account**. Select **Individual** or **Company** and enter your contact details. Complete registration at the identity provider using the same email address. Verify your email address, set a password and pair your authenticator during registration.
2. Confirm the new registration with your password and a fresh authenticator code. Wait for the next code if you just used one. Every login requires both factors. Contact your identity administrator if you lose the authenticator.
3. Select **Projects → New project** and enter the Android package or iOS bundle identifier and listing locale. Under **Publishing dashboard**, choose the store and use the listing link for that store. Use **Listing** to edit shared and store-specific fields. Only workspace members with the required role can edit.
4. Use **Connections** to see the [store requirements](store-access.md). The account label is a local reference. It grants no provider permissions. Never paste store credentials into a draft or an account label.
5. Use **Sign out** to revoke your browser session. Mobile device access and project automation tokens have their own revocation controls.

## Interrupted registration

Return to the console and select **Cancel account setup** to invalidate the current attempt. An abandoned attempt expires after ten minutes. No Mobimarkt user, workspace or session is created until both factors succeed. A verified identity may still exist at the identity provider. Choose **Continue an unfinished registration**, enter the same email and complete both factors to start a fresh attempt. A regular sign-in never creates a missing account.

## Run the console

Use the [GitHub and Render setup](hosting.md) or choose a stable HTTPS console host distinct from GitHub Pages, e.g. `https://console.example.org`. You can keep `https://mobimarkt.github.io/` as the entry point. Its DNS remains with GitHub.

Set environment variables through a private server secret manager. Use a dedicated PostgreSQL database, restrict its network access, protect backups and configure TLS for remote connections. The root Compose example uses a separate local PostgreSQL volume and requires a trusted identity provider. Use [the console configuration](../deploy/console.compose.yaml) for accounts.

| Variable | Meaning |
| --- | --- |
| `MOBIMARKT_ORIGIN` | HTTPS console origin without a path or trailing slash |
| `MOBIMARKT_DEMO` | `0` in production. The dedicated Compose file sets it explicitly |
| `DATABASE_URL` | Private PostgreSQL URL with a dedicated role |
| `OIDC_ISSUER`, `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET` | Trusted issuer and confidential web client |
| `MOBIMARKT_PAGES_ORIGIN` | Leave empty for same-origin forms. Only set this for a separately trusted form host |

The console address appears in the public browser build. Keep database access, management endpoints and private credentials outside Pages settings. Do not log form bodies, cookie values, authorization codes or keys.

### Identity provider

Register the single redirect URI `<MOBIMARKT_ORIGIN>/auth/callback`. Require authorization code flow with S256 PKCE, RS256 ID tokens, email verification, self-registration with `prompt=create`, and fresh password plus authenticator OTP at each login. Return signed `email`, boolean `email_verified`, `auth_time` and an `amr` array containing `pwd` and `otp` from the completed authentication steps. Do not populate these claims with constants or user-editable profile fields. Ensure the issuer supports client secret POST. A provider with different MFA semantics needs a verified integration before enabling login.

For an existing provider, start the console behind your HTTPS reverse proxy.

```sh
docker compose -f deploy/console.compose.yaml up -d --build console
```

For a new Keycloak instance, use the optional `keycloak` profile and the [Mobimarkt realm](../deploy/identity/mobimarkt-realm.json). Set `MOBIMARKT_IDENTITY_ORIGIN` to the public HTTPS identity host, `OIDC_ISSUER` to that origin plus `/realms/mobimarkt`, and `OIDC_CLIENT_ID=mobimarkt`. Set a generated OIDC client secret. Supply a separate database with `KC_DB_URL` (JDBC PostgreSQL), `KC_DB_USERNAME` and `KC_DB_PASSWORD`. Set `MOBIMARKT_SMTP_HOST`, `MOBIMARKT_SMTP_PORT`, `MOBIMARKT_SMTP_FROM`, `MOBIMARKT_SMTP_USER` and `MOBIMARKT_SMTP_PASSWORD` for authenticated STARTTLS delivery. The import runs for a new realm. Apply configuration changes explicitly to existing realms. Under **Authentication → Required actions**, enable **Configure OTP** and **Verify Email** as default actions. Retain the required password and OTP browser steps and disallow OTP reuse. Verify this with a new account before publishing.

```sh
docker compose -f deploy/console.compose.yaml --profile keycloak up -d --build
```

The services bind to loopback ports 8180 and 8181. Forward HTTPS to the matching service through a trusted proxy that overwrites forwarded headers. Keep identity administration and the master realm private. Restrict public identity routes to the required Mobimarkt realm and resources. Exclude login, callbacks and private responses from caches. Rate-limit login, registration and verification at the edge.

### GitHub Pages

1. Deploy the console, verify `/readyz` and confirm that the anonymous `/api/console/session` response shows the console URL as the login origin, OIDC enabled, demo mode disabled and no workspaces.
2. Set the public GitHub Actions variable `MOBIMARKT_CONSOLE_ORIGIN` to the same HTTPS address as `MOBIMARKT_ORIGIN`. Rebuild the Pages workflow. It checks the anonymous session and readiness before deployment. Clearing the variable and rebuilding disables account links and keeps the public store directory available.
3. Complete registration and two independent sign-ins on a test account. Confirm login fails if either factor is missing, logout revokes the session and another account cannot see the project.

The static site blocks form submission. It links to the console, which posts the requested action, destination, email and registration details to `/auth/start` on its own origin. The email is passed to the issuer as an OIDC login hint and must match the verified claim at callback. Redact query strings from identity logs. Registration records are bound to the verified subject and email before the first two-factor sign-in. The browser receives a new single-use challenge for the final proof. The server binds this challenge to the verified issuer and subject. The account, initial workspace and session are written in one transaction. Company details are self-reported and confer no additional privileges. Only this route accepts an optional additional trusted origin. Login and registration share a limit of 30 starts per minute per network peer. With a reverse proxy the application sees the proxy address. Apply per-client limits at the edge and monitor for shared network throttling.

There is no cross-origin data API. The callback consumes one state, validates the nonce and signed claims, then issues a Secure, HttpOnly, SameSite=Lax cookie for 12 hours. The database keys accounts by issuer and subject. The account migration clears prior non-demo browser sessions and pending logins. Back up the database before upgrading.

[Keycloak authentication flows and AMR](https://www.keycloak.org/docs/latest/server_admin/) · [Operating the backend](operations.md)
