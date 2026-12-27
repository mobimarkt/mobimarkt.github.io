# Mobimarkt mobile

Run from `client` after `flutter pub get`.

| Platform | Identifier | Validation |
| --- | --- | --- |
| Android | `com.mobimarkt.android` | `flutter build apk --debug` and `flutter build appbundle --release` |
| iOS | `com.mobimarkt.ios` | `flutter build ios --simulator --debug` and `flutter build ios --release --no-codesign` on macOS |

These identifiers create distinct installations from older builds. Register the identifiers and configure store records, signing and provisioning before release. See [signing settings](../README.md). Use the Runner workspace for Xcode signing.

Pair the app with the HTTPS private console. Sign in on the web and confirm the code in the intended workspace. The public Pages site only hosts the planner.
