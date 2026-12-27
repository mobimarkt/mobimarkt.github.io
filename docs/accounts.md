# ShipOnce Console accounts

ShipOnce has two separate data locations. The public planner holds local drafts in the current browser. The account console runs on an HTTPS Ktor host with PostgreSQL. It creates an empty personal workspace after the first successful two-factor login. It never uploads local plans during login. Keep the Pages origin dedicated to trusted projects. All scripts on that origin can access the planner's local data. The console serves private data and session cookies on its own host.

## Use an account

1. Choose **Create account**. Select **Individual** or **Company** and enter your contact details. Complete registration at the identity provider using the same email address. Verify the email address and return to sign-in.
2. Enter your password and set up an authenticator app. If enrollment only produces password proof, sign in again with a fresh authenticator code. Every successful login requires both factors. Contact your identity administrator if you lose the authenticator.
3. Select **Projects → New project** and enter the Android package or iOS bundle identifier and listing locale. Under **Publishing dashboard**, choose the store and use the listing link for that store. Use **Listing** to edit shared and store-specific fields. Only workspace members with the required role can edit.
4. Use **Connections** to see the [store requirements](store-access.md). The account label is a local reference. It grants no provider permissions. Never paste store credentials into a draft or an account label.
5. Use **Sign out** to revoke your browser session. Mobile device access and project automation tokens have their own revocation controls.

## Run the console

Choose a stable HTTPS console host distinct from GitHub Pages, e.g. `https://console.example.org`. You can keep `https://shiponce.github.io/` as the entry point. Its DNS remains with GitHub.

Set environment variables through a private server secret manager. Use a dedicated PostgreSQL database, restrict its network access, protect backups and configure TLS for remote connections. The root Compose example is a local demo. Use [the console configuration](../deploy/console.compose.yaml) for accounts.

| Variable | Meaning |
| --- | --- |
| `SHIPONCE_ORIGIN` | HTTPS console origin without a path or trailing slash |
| `SHIPONCE_DEMO` | `0` in production. The dedicated Compose file sets it explicitly |
| `DATABASE_URL` | Private PostgreSQL URL with a dedicated role |
| `OIDC_ISSUER`, `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET` | Trusted issuer and confidential web client |
| `SHIPONCE_PAGES_ORIGIN` | `https://shiponce.github.io` when login begins on Pages. Set to an empty value for a standalone console |

The console address appears in the public browser build. Keep database access, management endpoints and private credentials outside Pages settings. Do not log form bodies, cookie values, authorization codes or keys.

### Identity provider

Register the single redirect URI `<SHIPONCE_ORIGIN>/auth/callback`. Require authorization code flow with S256 PKCE, RS256 ID tokens, email verification, self-registration with `prompt=create`, and fresh password plus authenticator OTP at each login. Return signed `email`, boolean `email_verified`, `auth_time` and an `amr` array containing `pwd` and `otp` from the completed authentication steps. Do not populate these claims with constants or user-editable profile fields. Ensure the issuer supports client secret POST. A provider with different MFA semantics needs a verified integration before enabling login.

For an existing provider, start the console behind your HTTPS reverse proxy.

```sh
docker compose -f deploy/console.compose.yaml up -d --build console
```

For a new Keycloak instance, use the optional `keycloak` profile and the [ShipOnce realm](../deploy/identity/shiponce-realm.json). Set `SHIPONCE_IDENTITY_ORIGIN` to the public HTTPS identity host, `OIDC_ISSUER` to that origin plus `/realms/shiponce`, and `OIDC_CLIENT_ID=shiponce`. Set a generated OIDC client secret. Supply a separate database with `KC_DB_URL` (JDBC PostgreSQL), `KC_DB_USERNAME` and `KC_DB_PASSWORD`. Set `SHIPONCE_SMTP_HOST`, `SHIPONCE_SMTP_PORT`, `SHIPONCE_SMTP_FROM`, `SHIPONCE_SMTP_USER` and `SHIPONCE_SMTP_PASSWORD` for authenticated STARTTLS delivery. The import runs for a new realm. Apply configuration changes explicitly to existing realms.

```sh
docker compose -f deploy/console.compose.yaml --profile keycloak up -d --build
```

The services bind to loopback ports 8180 and 8181. Forward HTTPS to the matching service through a trusted proxy that overwrites forwarded headers. Keep identity administration and the master realm private. Restrict public identity routes to the required ShipOnce realm and resources. Exclude login, callbacks and private responses from caches. Rate-limit login, registration and verification at the edge.

### GitHub Pages

1. Deploy the console, verify `/readyz` and confirm that the anonymous `/api/console/session` response shows the expected login origin, OIDC enabled, demo mode disabled and no workspaces.
2. Set the public GitHub Actions variable `SHIPONCE_CONSOLE_ORIGIN` to the same HTTPS address as `SHIPONCE_ORIGIN`. Rebuild the Pages workflow. It checks the anonymous session and readiness before deployment. Clear the variable and rebuild to keep the planner available without sign-in.
3. Complete registration and two independent sign-ins on a test account. Confirm login fails if either factor is missing, logout revokes the session and another account cannot see the project.

The Pages form posts the requested action, destination, email and any registration details to `/auth/start`. The email is passed to the issuer as an OIDC login hint. Redact query strings from identity logs. Registration records are bound to the verified subject and email before the first two-factor sign-in. Pending profiles expire after one day. Company details are self-reported and confer no additional privileges. Only this route accepts the configured Pages origin. Login and registration share a limit of 30 starts per minute per network peer. With a reverse proxy the application sees the proxy address, so configure per-client limits there too.

There is no cross-origin data API. The callback consumes one state, validates the nonce and signed claims, then issues a Secure, HttpOnly, SameSite=Lax cookie for 12 hours. The database keys accounts by issuer and subject. The account migration clears prior non-demo browser sessions and pending logins. Back up the database before upgrading.

[Keycloak authentication flows and AMR](https://www.keycloak.org/docs/latest/server_admin/) · [Operating the backend](operations.md)
