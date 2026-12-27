# Kotlin architecture

The same web application has two distributions. The GitHub Pages build has a relative base URL and renders the account entry and store directory without a session lookup. The sign-in form starts a top-level navigation to the configured console. Ktor serves the regular build, authentication callbacks and private APIs on one separate origin. See [Publishing dashboard](pages.md) and [Console accounts](accounts.md).

Planning answers are separate from project metadata, signed builds, approval snapshots and provider outcomes. The browser session can write a project plan only with the workspace metadata scope and a matching revision. The server checks the origin, locks the workspace, verifies membership and project ownership, then records an audit event. The mobile and automation APIs have no planner write route.

All application code is in the Kotlin Gradle workspace. Shared Kotlin Multiplatform contracts compile for JVM, JS, Android and iOS. The web client uses Compose HTML on Kotlin/JS and Ktor serves its static distribution and live API. Android hosts shared Compose UI in a native ComponentActivity. The SwiftUI iOS host uses ComposeUIViewController. Device pairing can open the platform browser, and mobile screens themselves use Compose.

Ktor handles OIDC and PostgreSQL sessions, workspace-scoped release policy, projects and listings, asset inspection, screenshot composition, a durable release worker, and billing. Ktor selects native provider contracts from its fixed AI catalog. Credential records are encrypted with AWS KMS and bind provider, workspace and subject in the encryption context.

User artwork prompts may be sent to the chosen AI API. Original app screenshots stay in Mobimarkt storage for composition. Exact app captures are required in raw-only device slots. An image must pass the explicit review step before it enters a release snapshot.

Stripe Checkout and the customer portal are hosted by Stripe. Backend validates each recurring price ID against the Kotlin catalog before creating a session. A verified webhook reads the Stripe subscription and saves actual observed billing status.

Production store certification is pending. The worker reserves a dispatch in PostgreSQL before calling an authorized provider. Unverified targets stay manual. The [publishing runbook](publishing.md) describes supported operations. The Kotlin command for Mobimarkt's own Play internal track is separate and requires a signed AAB and its authorized Google service account. It cannot select a production track.
