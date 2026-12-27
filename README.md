# Mobimarkt

Mobimarkt helps you prepare mobile apps for Google Play, the Apple App Store, Samsung Galaxy Store, Huawei AppGallery, Xiaomi GetApps, OPPO App Market, Vivo App Store and HONOR App Market.

## Publishing dashboard

[Mobimarkt](https://mobimarkt.github.io/) supports sign-in and individual or company registration when connected to the [HTTPS account console](docs/accounts.md). Verify your email and sign in with a password and a fresh authenticator code. Private plans live in PostgreSQL. Anonymous visitors can compare store fees.

1. Under **Projects**, create an app with its package or bundle ID, or [import an inventory](docs/store-inventory.md).
2. Use **Store mapping** for registration steps and provider IDs. Save shared and store-specific text under **Listing**. The **Publishing dashboard** stores checklists separately from submissions.
3. Upload a signed package, select the destination for each store under **Releases** and run preflight. Review any manual steps in the official console. [Authorized operations](docs/publishing.md) require account and connector certification plus an approved plan. No store is enabled by default.

## GitHub Pages

The public dashboard is configured for [mobimarkt.github.io](https://mobimarkt.github.io/) at the root of [mobimarkt/mobimarkt.github.io](https://github.com/mobimarkt/mobimarkt.github.io). Select **Settings → Pages → GitHub Actions** as the source and run **Kotlin platform checks** on `main`. Subsequent pushes to `main` publish the tested static files. Feature branches, pull requests and private repositories do not deploy.

```sh
kotlin/gradlew -p kotlin -PserverOnly :web:pagesDistribution
```

Serve `kotlin/web/build/pages/` with a static HTTP server to preview the site. Set the public Actions variable `MOBIMARKT_CONSOLE_ORIGIN` to the validated HTTPS Ktor origin for account access. Without it the account links remain disabled. See the [GitHub Actions and Render setup](docs/hosting.md) for the hosted API and identity service.

## Build the self-hosted platform

The browser uses Kotlin/JS and Compose HTML. Android and iOS use native Compose Multiplatform screens. Ktor serves the web distribution and APIs. Shared Kotlin contracts are in `kotlin/contracts`.

Use JDK 21 and the checked-in Gradle wrapper:

```sh
cd kotlin
./gradlew :web:jsBrowserDistribution :backend:installDist :tools:installDist
./gradlew :backend:test :androidApp:assembleDebug :androidApp:bundleRelease
```

On Windows use gradlew.bat. Android needs SDK Platform 37. Build iOS with the Xcode project in kotlin/iosApp. The local Compose stack requires an HTTPS proxy and an OIDC provider. See [operations](docs/operations.md) for production configuration. The service runs only while you start it.

## Features

- Eight-store registry, signed artifact inspection, listing text, preflight, approvals, target outcomes and audit reports.
- Store screenshot studio for Play and Apple device formats. Compose original app captures with AI-generated artwork and review each assignment. Personal keys remain encrypted through AWS KMS. OpenAI, Gemini and Grok create artwork. Claude refines prompts.
- English by default with Turkish, German, Spanish, Simplified Chinese and Russian navigation and key workflows. Regional list prices support monthly and annual subscriptions with Stripe-hosted checkout when configured.
- Native mobile release companion for read-only release status and editing of app titles, descriptions and release notes.
- Kotlin CLI and MCP stdio bridge. Use a project-scoped automation token from the web console.

[Mobile and internal testing](docs/mobile.md) · [Connector readiness](docs/connectors/README.md) · [Delivery checklist](docs/delivery.md)
