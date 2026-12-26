# Publish the ShipOnce console through Cloudflare Tunnel

The planner stays on `https://shiponce.github.io`. The account form posts to a separate public HTTPS hostname, such as `https://console.example.org`. The browser can see that hostname. The tunnel connects outward from the Docker host, so the public DNS record does not need the server's IP address.

## Before connecting

- Use an active domain in the Cloudflare account with an unused hostname. GitHub controls the nameservers for `github.io`. Entering a Pages address in Turnstile only authorizes the widget. [Quick Tunnels](https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/) are temporary and unsuitable for a production login callback.
- Prepare an always-on Docker host with a current Compose plugin, Docker Engine 25 or later and outbound [Cloudflare connectivity](https://developers.cloudflare.com/tunnel/setup/). Keep inbound service ports closed. The Compose configuration binds the console and optional identity provider to loopback. Never publish the database, Docker socket, metrics or administrative endpoints.
- Follow [Console accounts](accounts.md) for PostgreSQL, verified email, two-factor sign-in and Turnstile. Set `SHIPONCE_ORIGIN` to your public console origin and `SHIPONCE_PAGES_ORIGIN=https://shiponce.github.io`. Use the console origin plus `/auth/callback` as the exact OIDC redirect. Keep private configuration outside the Git checkout.

## Check a dashboard export

The ShipOnce CLI can check a token-only file or a dashboard export containing an optional tunnel ID and a Windows service install command. The check runs offline. It validates the format and compares the IDs when both are present. It never executes the command or prints the token. Only a running connector can confirm that Cloudflare accepts the credential.

```sh
kotlin/gradlew -p kotlin -PserverOnly :tools:installDist
kotlin/tools/build/install/tools/bin/tools tunnel-check /private/path/Tunnel_Secrets.txt
```

On Windows use `kotlin\gradlew.bat` and `kotlin\tools\build\install\tools\bin\tools.bat`. Keep the original export accessible only to its owner. Anyone with the token can run a connector.

If your secret manager already provides the raw token, mount it directly. To convert an export on a Linux deployment host, run the following as the connector's mapped user with a private writable directory outside the repository. The destination must be a new absolute `.token` path on a POSIX filesystem. The CLI creates it with mode 0400. Using `-` as input also accepts a protected stream from a secret manager.

```sh
kotlin/tools/build/install/tools/bin/tools tunnel-check /private/path/Tunnel_Secrets.txt \
  --prepare /run/secrets/shiponce-tunnel.token
```

Keep the original in a secret manager and reprovision the file after a reboot if using a temporary filesystem. For rotation, prepare a new filename and change `SHIPONCE_TUNNEL_TOKEN_FILE` before recreating the connector.

## Connect the server

1. In [Cloudflare Tunnels](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/get-started/create-remote-tunnel/), create a remotely managed `cloudflared` tunnel called `shiponce-console`. Use one connector process per replica. The Compose service runs the connector itself.
2. Provision only the tunnel token in a protected file on the host. Set `SHIPONCE_TUNNEL_TOKEN_FILE` to its absolute path, default `/run/secrets/shiponce-tunnel.token`. On Linux with ordinary Docker UID mapping, make the file readable by UID 65532 only (mode 0400). Adjust for rootless or remapped Docker. Keep the connector token separate from the Turnstile secret. Do not put credentials in command arguments or GitHub variables.
3. Start the services from the repository root with the private deployment environment injected by the host's secret manager. Include `--profile keycloak` alongside `--profile tunnel` only for the bundled identity service.

```sh
docker compose -f deploy/console.compose.yaml --profile tunnel config --quiet
docker compose -f deploy/console.compose.yaml --profile tunnel up -d --build --wait --wait-timeout 180
docker compose -f deploy/console.compose.yaml --profile tunnel ps
```

The console probe verifies local database and asset readiness, the public login configuration and an empty anonymous session. Compose waits for that probe before starting the connector. The connector checks its own loopback readiness endpoint. Neither check proves a full login. Keep the pinned connector image updated when upgrading the stack.

4. In the tunnel's **Routes** area, add a **Published application** for the exact console hostname, all paths, HTTP service `console:8180`. The complete target is `http://console:8180` inside Compose. The connector has its own loopback address. Verify the hostname has a proxied tunnel record and a valid edge certificate. Enforce HTTPS and bypass caching for the account host. Remove any conflicting DNS records only after confirming ownership and planning the cutover.
5. If using bundled Keycloak, use a separate identity hostname with a trusted [reverse proxy](https://www.keycloak.org/server/reverseproxy) that overwrites forwarded headers. Forward only the required ShipOnce realm and resource paths to `http://identity:8080`. Keep the master realm, management and admin paths private. An external issuer does not require this route.

## Verify and enable sign-in

Run these checks against the public address from outside the server. They require only the two public settings and print no session data.

```sh
set -eu
curl --proto '=https' -fsS --max-time 12 "$SHIPONCE_ORIGIN/readyz" |
  jq -e '.status == "ok" and .service == "shiponce-ktor" and .demo == false' >/dev/null
curl --proto '=https' -fsS --max-time 12 "$SHIPONCE_ORIGIN/api/console/session" |
  jq -e --arg key "$TURNSTILE_SITE_KEY" '.oidcAvailable == true and .demoAvailable == false and
    .loginOrigin == "https://shiponce.github.io" and .turnstileSiteKey == $key and .workspaces == []' >/dev/null
```

Confirm the connector is healthy in Cloudflare. Set only the public Pages variables described in [Console accounts](accounts.md) and deploy the tested main branch. Complete a real registration, email verification, password and authenticator sign-in and logout. Check the Turnstile validation result in Cloudflare.

To suspend the tunnel, run `docker compose -f deploy/console.compose.yaml --profile tunnel stop tunnel` on each replica. Disable the public route if needed. Leave PostgreSQL and the private volume intact. To hide the sign-in form, clear the Pages console origin and redeploy. For suspected token exposure, follow [Cloudflare's token rotation procedure](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/configure-tunnels/remote-tunnel-permissions/) and disconnect existing replicas.
