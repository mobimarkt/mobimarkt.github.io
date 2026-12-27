# Mobimarkt architecture

The Flutter client in `client/lib` shares screens across web, Android and iOS. The public planner saves drafts locally. The private web console uses a same-origin Dart API. Mobile clients pair with the console and receive scoped, short-lived grants. The CLI and MCP server use project tokens.

The Dart process in `server/bin/server.dart` serves Flutter web files, API routes and a PostgreSQL-backed worker. The service checks workspace membership, roles and revisions. Submission requires an approved plan and an idempotency key. Demo outcomes are synthetic. Live publishing through the worker remains disabled.

See [operations](operations.md), [mobile](mobile.md) and [Pages](pages.md).
