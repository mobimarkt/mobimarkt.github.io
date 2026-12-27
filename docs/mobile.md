# Native Android and iOS

The application UI runs in Kotlin Multiplatform and Compose Multiplatform. Android calls setContent in ComponentActivity. iOS renders ComposeUIViewController inside SwiftUI. The OS browser is used for first-party device pairing. Mobile endpoints do not accept builds, screenshots or generic uploads.

All mobile sessions have read access. Owners, admins and developers can edit only the title, short description, full description and listing notes in existing locales, plus release notes before execution. Store overrides, identifiers, build and channel data, approvals and submission are read-only. The mobile API has no submission route. An existing device immediately inherits any role downgrade.

## Android

Use JDK 21 and Android SDK Platform 37. Android targets API 36 and requires API 26 or later. Build:

```sh
kotlin/gradlew -p kotlin :androidApp:assembleDebug :androidApp:bundleRelease
```

An unsigned AAB is prepared when Mobimarkt upload signing is absent. Supply MOBIMARKT_ANDROID_UPLOAD_KEYSTORE, MOBIMARKT_ANDROID_UPLOAD_ALIAS, MOBIMARKT_ANDROID_UPLOAD_STORE_PASSWORD and MOBIMARKT_ANDROID_UPLOAD_KEY_PASSWORD through your protected release environment. Keep the package ID com.mobimarkt.android. Set mobimarktBuildNumber to an unused version code and mobimarktVersion to the release version.

For the initial authorized Play internal release configure MOBIMARKT_PLAY_SERVICE_ACCOUNT_FILE, build the signed AAB, and run the Kotlin `tools play-internal path/to/signed.aab --confirm-internal` command. It targets only the Mobimarkt application's internal track and stops if the internal track already contains a release. Verify the resulting version, tester list and accessibility in the official console before reporting availability.

## iOS

Open kotlin/iosApp/Mobimarkt.xcodeproj in Xcode 26 or newer. The scheme invokes Gradle to build the shared iOS framework. Use com.mobimarkt.ios, the authorized Apple team and the App Store provisioning identity. Build the simulator scheme and then archive for an eligible iOS device. Upload the signed build through Xcode Organizer or an authorized official Transporter/altool integration and verify processing in the intended internal TestFlight group.

The platform checks on `main` retain the ARM64 simulator app ZIP and unsigned device archive as GitHub Actions artifacts for seven days. The device archive needs signing and export with the authorized Apple team before distribution.

The account entry page lives at [mobimarkt.github.io](https://mobimarkt.github.io/). Pairing requires a separate Ktor workspace. Configure the HTTPS server through the Android `mobimarktOrigin` Gradle property or `MOBIMARKT_API_ORIGIN` environment variable and the iOS `MOBIMARKT_API_ORIGIN` build setting. Without a configured server the app prompts for a workspace address. Use a trusted HTTPS account console for device pairing.

Mobimarkt needs its own store records and signing configuration. The package and bundle IDs identify distinct applications from any earlier registrations. Verify access before attempting a store upload.
