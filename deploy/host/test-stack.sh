#!/usr/bin/env bash
# Disposable GitHub-hosted Linux runner only. Never read production configuration.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
cd "$(dirname "$0")"
export CONSOLE_HOST=console.localhost
export DB_ADMIN_PASSWORD="$(openssl rand -hex 32)"
export CONSOLE_PASSWORD="$(openssl rand -hex 32)"
export IDENTITY_PASSWORD="$(openssl rand -hex 32)"
export OIDC_CLIENT_SECRET="$(openssl rand -hex 32)"
export MOBIMARKT_SMTP_HOST=smtp.invalid MOBIMARKT_SMTP_USER=fixture MOBIMARKT_SMTP_PASSWORD=fixture
export MOBIMARKT_SMTP_FROM=qa@example.org CONSOLE_IMAGE="mobimarkt-ci:$GITHUB_SHA"
project="mobimarkt-test-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT"
stack() { docker compose --env-file /dev/null -p "$project" -f compose.yaml "$@"; }
stack config --format json | jq -e '
  [.services | to_entries[] | select(.value.ports != null) | .key] == ["edge"] and
  .services.console.environment.MOBIMARKT_PUBLISH_STORES == "" and
  .services.console.environment.MOBIMARKT_DEMO == "0" and
  .services.console.read_only == true and .networks.database.internal == true' >/dev/null
docker build --label "org.opencontainers.image.revision=$GITHUB_SHA" -t "$CONSOLE_IMAGE" ../..
cleanup() {
  if [[ "$?" != 0 ]]; then
    stack ps
    stack logs --tail=50 console edge identity database
  fi
  stack down -v --remove-orphans
}
trap cleanup EXIT
stack up -d --build --wait --wait-timeout 210
# Loopback stands in for Render's private connection to the public gateway.
fetch() {
  curl --silent --show-error --noproxy '*' --max-time 12 -H "Host: $1" \
    "http://127.0.0.1:10000/$2" "${@:3}"
}
fetch "$CONSOLE_HOST" readyz --fail | jq -e '.demo==false and .status=="ok"'
fetch "$CONSOLE_HOST" api/console/session --fail | jq -e '.oidcAvailable and .demoAvailable==false and .workspaces==[]'
fetch "$CONSOLE_HOST" realms/mobimarkt/.well-known/openid-configuration --fail --retry 24 --retry-all-errors --retry-delay 4 |
  jq -e '.issuer=="https://console.localhost/realms/mobimarkt"'
for path in admin/ realms/master/.well-known/openid-configuration metrics health/ready; do
  [[ "$(fetch "$CONSOLE_HOST" "$path" -o /dev/null -w '%{http_code}')" == 404 ]]
done
[[ "$(fetch "$CONSOLE_HOST" auth/demo -X POST -o /dev/null -w '%{http_code}')" == 404 ]]
[[ "$(fetch "$CONSOLE_HOST" auth/start -d 'action=login&email=x%40example.org' -H 'Origin: https://other.invalid' -o /dev/null -w '%{http_code}')" == 403 ]]
stack exec -T database psql -U postgres -Atqc "SELECT NOT has_database_privilege('console_app','identity','CONNECT') AND NOT has_database_privilege('identity_app','console','CONNECT')" | grep -qx t
echo "Isolated console, identity, gateway and database checks passed."
