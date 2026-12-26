# ShipOnce Console accounts

ShipOnce has two separate data locations. The public planner holds local drafts in the current browser. The account console runs on an HTTPS Ktor host with PostgreSQL. It creates an empty personal workspace after the first successful two-factor login. It never uploads local plans during login. Keep the Pages origin dedicated to trusted projects. All scripts on that origin can access the planner's local data. The console serves private data and session cookies on its own host.

## Use an account

1. Choose **Sign in → Create account**. Finish the Cloudflare check, then register at the identity provider. Verify the email address and return to sign-in.
2. Enter your password and set up an authenticator app. If enrollment only produces password proof, sign in again with a fresh authenticator code. Every successful login requires both factors. Contact your identity administrator if you lose the authenticator.
3. Select **Projects → New project** and enter the Android package or iOS bundle identifier and listing locale. Under **Publishing dashboard**, choose the store and use the listing link for that store. Use **Listing** to edit shared and store-specific fields. Only workspace members with the required role can edit.
4. Use **Connections** to see the [store requirements](store-access.md). The account label is a local reference. It grants no provider permissions. Never paste store credentials into a draft or an account label.
5. Use **Sign out** to revoke your browser session. Mobile device access and project automation tokens have their own revocation controls.

## Run the console

Choose a stable HTTPS console host distinct from GitHub Pages, e.g. `https://console.example.org`. A platform-provided hostname works with Turnstile. You can keep `https://shiponce.github.io/` as the entry point. Its DNS remains with GitHub.

Set environment variables through a private server secret manager. Use a dedicated PostgreSQL database, restrict its network access, protect backups and configure TLS for remote connections. The root Compose example is a local demo. Use [the console configuration](../deploy/console.compose.yaml) for accounts.

| Variable | Meaning |
| --- | --- |
| `SHIPONCE_ORIGIN` | HTTPS console origin without a path or trailing slash |
| `SHIPONCE_DEMO` | `0` in production. The dedicated Compose file sets it explicitly |
| `DATABASE_URL` | Private PostgreSQL URL with a dedicated role |
| `OIDC_ISSUER`, `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET` | Trusted issuer and confidential web client |
| `SHIPONCE_PAGES_ORIGIN` | `https://shiponce.github.io` when login begins on Pages. Set to an empty value for a standalone console |
| `TURNSTILE_SITE_KEY`, `TURNSTILE_SECRET_KEY` | Public widget key and private server verification key |

The console address and site key appear in the public browser build. Treat them as public information. Keep the database, server IP if private, management endpoints and credentials out of Pages settings. The [Compose configuration](../deploy/console.compose.yaml) takes `TURNSTILE_SECRET_KEY` from the deployment environment and mounts it as a [Compose secret](https://docs.docker.com/reference/compose-file/secrets/) for the console only. For direct Ktor hosting, use either that variable or `TURNSTILE_SECRET_FILE` pointing to a restricted read-only file containing just the secret. Keep the original Cloudflare export outside the build context and limit access to it. Do not log form bodies, cookie values, authorization codes or keys.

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

### Cloudflare and GitHub Pages

1. Create a [Turnstile widget](https://developers.cloudflare.com/turnstile/get-started/) in managed mode for the exact form hostname. Use `shiponce.github.io` for Pages or the console host for a standalone deployment. Leave pre-clearance off. Never ship the secret key to a browser or a public repository.
2. For Pages, set only the GitHub Actions **variables** `SHIPONCE_CONSOLE_ORIGIN` (same value as `SHIPONCE_ORIGIN`) and `TURNSTILE_SITE_KEY` (public). Rebuild the Pages workflow after a variable change. The public main workflow checks readiness and compares the anonymous session settings with the expected Pages origin and public widget key before deploying. This configuration check cannot verify an actual challenge or login. Omit the console origin and rebuild to keep the planner available with sign-in disabled.
3. For network proxying, use a domain you control. Optionally add the `tunnel` profile with a protected Cloudflare tunnel token file at `SHIPONCE_TUNNEL_TOKEN_FILE` and a pinned `SHIPONCE_CLOUDFLARED_IMAGE`. Route your console hostname to `http://console:8180`. With bundled Keycloak route the allowed identity paths to `http://identity:8080` and block administrative paths. Do not attempt to change GitHub's nameservers.
4. Check `/readyz`, then complete email verification and two independent sign-ins on a non-production account. Confirm login is rejected if either factor is missing, logout revokes the session and another account cannot see the project. Confirm the Turnstile dashboard records successful validations. Check both desktop and mobile widths.

The Pages form makes a top-level POST to `/auth/start`. Only this route accepts the configured Pages origin. Ktor validates the [single-use Turnstile token](https://developers.cloudflare.com/turnstile/get-started/server-side-validation/), hostname, action and challenge time before issuing a state cookie. Use synchronized server clocks. A PostgreSQL uniqueness constraint stops simultaneous reuse across instances. Only a digest is stored for replay checks, with expired entries removed on subsequent successful starts. Unavailable verification blocks sign-in. An expired challenge requires a fresh check. Turnstile protects the account form. The public static site remains accessible.

There is no cross-origin data API. The callback consumes one state, validates the nonce and signed claims, then issues a Secure, HttpOnly, SameSite=Lax cookie for 12 hours. The database keys accounts by issuer and subject. The account migration clears prior non-demo browser sessions and pending logins. Back up the database before upgrading.

[Keycloak authentication flows and AMR](https://www.keycloak.org/docs/latest/server_admin/) · [Cloudflare Tunnel parameters](https://developers.cloudflare.com/tunnel/reference/run-parameters/) · [Operating the backend](operations.md)
