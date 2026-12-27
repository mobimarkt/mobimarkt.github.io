# Mobimarkt

Mobimarkt helps you prepare mobile apps for Google Play, the Apple App Store, Samsung Galaxy Store, Huawei AppGallery, Xiaomi GetApps, OPPO App Market, Vivo App Store and HONOR App Market.

## Publishing dashboard

For private projects, follow the [Mobimarkt Console account guide](docs/accounts.md). Account creation uses verified email and sign-in requires a password and an authenticator code. On a Pages deployment, the account forms stay offline until an HTTPS console origin is configured. Local demo plans stay separate from account data.

From [Mobimarkt](https://mobimarkt.github.io/), choose **Explore the console → Add app** to start with a blank plan. The home page compares registration fees. In **All apps**, select multiple stores, filter by status or choose a local APK, AAB or IPA for format suggestions. The file stays on your device. See the [store inventory guide](docs/store-inventory.md) for workspace imports, read-only integrations and channel checks.

Studio Notes is a labeled example. Select a store, fill in its setup tasks and open its official console for the required declarations. Use **Create release** for a fresh set of channel checklists. **Publishing overview** compares all eight stores for the selected version.

| Deployment | What it does | Where plans live |
| --- | --- | --- |
| GitHub Pages | App setup, listing drafts, version plans, tests, review and launch checklists | This browser only |
| Self-hosted Ktor | Same dashboard at the root, plus authenticated projects, media, approvals, mobile pairing and the queue | Browser for the root planner, PostgreSQL under **Projects → Publishing dashboard** |

Marking a task complete records your own check. It never uploads a file, approves a release or changes provider status. Use the official console for sensitive information and actual submission. See the [store coverage and Pages guide](docs/pages.md) for deployment steps and limitations.

## GitHub Pages

The public dashboard is configured for [mobimarkt.github.io](https://mobimarkt.github.io/) at the root of [mobimarkt/mobimarkt.github.io](https://github.com/mobimarkt/mobimarkt.github.io). Select **Settings → Pages → GitHub Actions** as the source and run **Kotlin platform checks** on `main`. Subsequent pushes to `main` publish the tested static files. Feature branches, pull requests and private repositories do not deploy.

```sh
kotlin/gradlew -p kotlin -PserverOnly :web:pagesDistribution
```

Serve `kotlin/web/build/pages/` with a static HTTP server to preview the site. There is no custom domain, service account or application secret to configure for this build.

## Build the self-hosted platform

The browser uses Kotlin/JS and Compose HTML. Android and iOS use native Compose Multiplatform screens. Ktor serves the web distribution and APIs. Shared Kotlin contracts are in `kotlin/contracts`.

Use JDK 21 and the checked-in Gradle wrapper:

```sh
cd kotlin
./gradlew :web:jsBrowserDistribution :backend:installDist :tools:installDist
./gradlew :backend:test :androidApp:assembleDebug :androidApp:bundleRelease
```

On Windows use gradlew.bat. Android needs SDK Platform 37. Build iOS with the Xcode project in kotlin/iosApp. For a one-command loopback demo with PostgreSQL, use `docker compose up --build`. See [operations](docs/operations.md) for production configuration. The service runs only while you start it.

## Features

- Eight-store registry, signed artifact inspection, listing text, preflight, approvals, target outcomes and audit reports.
- Store screenshot studio for Play and Apple device formats. Compose original app captures with AI-generated artwork and review each assignment. Personal keys remain encrypted through AWS KMS. OpenAI, Gemini and Grok create artwork. Claude refines prompts.
- English by default with Turkish, German, Spanish, Simplified Chinese and Russian navigation and key workflows. Regional list prices support monthly and annual subscriptions with Stripe-hosted checkout when configured.
- Native mobile release companion for read-only status, narrow metadata edits, and queueing a previously approved plan.
- Kotlin CLI and MCP stdio bridge. Use a project-scoped automation token from the web console.

[Mobile and internal testing](docs/mobile.md) · [Connector readiness](docs/connectors/README.md) · [Delivery checklist](docs/delivery.md)
