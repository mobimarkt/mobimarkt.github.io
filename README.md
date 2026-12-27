# Mobimarkt

Mobimarkt is a Flutter client for web, Android and iOS, a Dart HTTP service and a Dart CLI. The [public planner](https://mobimarkt.github.io/) uses browser-local storage. The private console uses PostgreSQL. The pre-migration source is preserved in the remote tag [backup-kotlin-before-flutter](https://github.com/mobimarkt/mobimarkt.github.io/tree/backup-kotlin-before-flutter).

The new mobile identifiers and web origin use separate storage. Back up existing drafts, databases and object storage before migrating. Reconfigure deployment secrets under the MOBIMARKT_ prefix and validate new signing identities.

## Run the console

Use Flutter 3.50.4 with Dart 3.14.4. Build the static client first.

```sh
cd client
flutter pub get
flutter analyze
flutter test
flutter build web --release --no-web-resources-cdn
```

Serve `client/build/web` on a static host for the local planner. For an independent private console, supply its HTTPS origin with `--dart-define=MOBIMARKT_CONSOLE_ORIGIN=https://console.example.org` on the static host only. The self-hosted build uses same-origin APIs.

For a local demo, use `docker compose up --build` from the repository root or start the service from `server` with an empty test PostgreSQL database. Set the environment variables in [.env.example](.env.example) in the process environment. The service uses the current directory for SQL migrations and its default web path.

```sh
cd server
dart pub get
dart analyze
dart run bin/server.dart
```

Open [the local console](http://localhost:8180), choose **Workspace** and select **Demo · Studio Notes**. The demo creates its own workspace. Add a version and notes under Studio Notes to test a simulated approval. The public planner stores user checklists separately. It never uploads a package during format checks.

Use a dedicated database for tests. Set `MOBIMARKT_TEST_DATABASE_URL` and run `dart test` from `server`. The integration test writes fixtures and exercises migration history, access controls, attachments, pairing, simulated approval and token revocation.

## Mobile

Run these commands in `client`. Supply `--dart-define=MOBIMARKT_API_ORIGIN=https://console.example.org` to preset the service address. Mobile access uses a device code confirmed by a signed-in browser. Tokens stay in memory.

```sh
flutter build apk --debug
flutter build appbundle --release
# macOS with Xcode
flutter build ios --simulator --debug
flutter build ios --release --no-codesign
```

Android uses `com.mobimarkt.android` and iOS uses `com.mobimarkt.ios`. Android release signing reads `MOBIMARKT_ANDROID_UPLOAD_KEYSTORE`, `MOBIMARKT_ANDROID_UPLOAD_ALIAS`, `MOBIMARKT_ANDROID_UPLOAD_STORE_PASSWORD` and `MOBIMARKT_ANDROID_UPLOAD_KEY_PASSWORD` from secure environment variables. Unconfigured release builds are unsigned. Use Xcode signing for distribution on Apple platforms.

## Current coverage

- English and Turkish planning tasks for eight stores, multiple versions, listing drafts, local format checks, media size guidance and pricing examples.
- OIDC login with fresh password and OTP claims, individual workspaces, demo mode, local private object storage, listing edits with revision checks and project-scoped automation.
- [CLI commands](docs/automation.md) and [deployment details](docs/operations.md).

The Dart service also implements company profiles, inventory imports, read-only store connectors, build checks, media assignments, screenshot drafts and reviews, S3 storage, Stripe billing and MCP. Release planning, approval, submission and retry can be exercised in the demo. The queue produces synthetic results only.

Enable production integrations only after upgrade tests with existing data and staging tests with identity, billing, storage, AI and store providers have passed. The standalone Play internal command requires separate validation and explicit confirmation.