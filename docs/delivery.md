# Delivery status

| Area | State |
|---|---|
| Web frontend | Kotlin/JS and Compose HTML, served by Ktor |
| Android | Native Compose Multiplatform. Verified app startup, device pairing and workspace reads on an Android emulator. Debug APK and unsigned release AAB |
| iOS | Native ComposeUIViewController and SwiftUI host. Xcode compilation requires macOS |
| Store catalogue | Eight stores; downstream credentials and production certification remain external |
| AI and screenshot studio | Play and Apple device slots, exact preset checks, personal KMS keys, real captures, and reviewed private exports. Test fixtures execute locally. Live provider credentials are needed for provider acceptance |
| Billing | USD and regional list prices, monthly/yearly selection, Stripe integration and signed webhooks. Requires a configured merchant account |
| Languages | English default with Turkish, German, Spanish, Simplified Chinese and Russian web navigation, pricing controls, and key app workflows |
| Distribution | Play internal testing and TestFlight require account access and signing. No actual submission occurred |

Local validation covered the browser pricing and screenshot workflows and the Ktor API against PostgreSQL. Store contract tests use synthetic provider responses. Production sign-in, AI providers, Stripe payments and store submissions require separate verification with the authorized accounts.
