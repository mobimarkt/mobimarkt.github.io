# Project automation

An owner or administrator can open an authenticated project and select **Create CLI token**. Store the displayed value securely. It grants read and draft access to that project for 24 hours. Use **Revoke** to end access earlier.

Set `MOBIMARKT_API_URL` to the console HTTPS origin, `MOBIMARKT_WORKSPACE` to the workspace slug and `MOBIMARKT_API_TOKEN` to the token. The CLI also accepts loopback HTTP for local tests. Run it from `server`.

```sh
dart run bin/mobimarkt.dart apps list
dart run bin/mobimarkt.dart builds list PROJECT_UUID
dart run bin/mobimarkt.dart release create PROJECT_UUID manifest.json
dart run bin/mobimarkt.dart release status RELEASE_UUID
```

Drafts take `version`, `notes`, an optional `sourceCommit` and a `targets` array of objects with `store`, `track` and `buildId`. Review and approve the returned plan in the web console. Only an owner can opt into the submit scope when issuing the token. Reuse MOBIMARKT_IDEMPOTENCY_KEY when retrying a submission.

```sh
dart run bin/mobimarkt.dart upload PROJECT_UUID FILE
dart run bin/mobimarkt.dart release preflight RELEASE_UUID
dart run bin/mobimarkt.dart release submit RELEASE_UUID PLAN_UUID HASH TARGET_UUID
dart run bin/mobimarkt.dart mcp
```

MCP reads JSON-RPC messages on stdin. It supports listing projects and builds, status, preflight and submission of approved targets. Approval stays in the web application. The standalone read commands are `store-check play PACKAGE` and `store-check apple BUNDLE_ID`. Keep signing material outside the repository.