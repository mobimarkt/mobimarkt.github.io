# Automation

Build the Kotlin CLI with `kotlin/gradlew -p kotlin :tools:installDist`. The resulting command is `kotlin/tools/build/install/tools/bin/tools`, or tools.bat on Windows. Set `MOBIMARKT_API_URL` to the Ktor origin and set `MOBIMARKT_WORKSPACE` and `MOBIMARKT_API_TOKEN`. The CLI rejects the public Pages host. Issue a read, draft, or submit-scoped token from the project workspace.

```sh
tools apps list
tools builds list PROJECT_UUID
tools upload PROJECT_UUID /path/to/signed.aab
tools release create PROJECT_UUID /path/to/draft.json
tools release preflight RELEASE_UUID
tools release status RELEASE_UUID
tools release submit RELEASE_UUID PLAN_UUID PLAN_HASH TARGET_UUID
```

Use a JSON draft with version, notes, sourceCommit and targets containing store, buildId and track. Use MOBIMARKT_IDEMPOTENCY_KEY for an explicit repeatable submit key. Submit requires web approval and a permitted target subset.

Run `tools mcp` for the Kotlin stdio bridge with the same environment. Its tools cannot self-approve. It uses bounded responses and fixed API routes. Remote OAuth MCP transport and GitHub OIDC federation still require a dedicated integration.

For a closed Play test, include the custom channel ID as `closedTrack` alongside `"track":"closed"`. The CLI accepts `--partial` to acknowledge exclusions. Production also requires `--confirm-production` or the explicit boolean `confirmProduction` in REST and MCP. [Store authorization](publishing.md) and web approval apply to every caller.
