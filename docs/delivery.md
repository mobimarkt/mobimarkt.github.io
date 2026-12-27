# Delivery checks

The [Flutter and Dart workflow](../.github/workflows/flutter.yml) tests the Flutter client, builds web, Android debug APK and release AAB, runs Dart integration tests against PostgreSQL and compiles the server. macOS runners build the iOS simulator and an unsigned release.

Only successful main builds in the Mobimarkt site repository deploy to GitHub Pages. The workflow does not submit store releases. Keep signing keys and production credentials outside repository files. Validate the new application identifiers with the corresponding store accounts before distribution.
