# Publishing dashboard

## Hosting on GitHub Pages

Mobimarkt targets the [organization site repository](https://github.com/mobimarkt/mobimarkt.github.io) and the root URL `https://mobimarkt.github.io/`. The canonical page, sharing metadata and repository links use this identity. Relative asset URLs also work in a fork. Change the identity metadata and links before publishing under a different name.

1. Before making a repository public, review its history for credentials, private files and third-party rights. Choose an appropriate source license. The bundled font has its own license.
2. On the public repository, select **Settings → Pages → Build and deployment → Source → GitHub Actions**. Leave the custom domain blank. Restrict deployments in the `github-pages` environment to `main`.
3. Run **Kotlin platform checks** on `main` or push a change to that branch. The web job builds and tests the site. The Pages job deploys that artifact and reports the published URL. A change of repository visibility alone does not start the workflow.
4. Open the deployment URL and choose **Explore the console → Studio Notes → Open plan**, switch to another store and reload. The dashboard uses relative URLs. A fork or renamed project needs no route rewrites.

The static build copies the client, CSS, favicon and brand assets into `kotlin/web/build/pages`. It excludes source maps, private configuration, build tools and APKs. The planner works offline with local data. [Optional console access](accounts.md) starts sign-in or registration with a direct form submission to Ktor. Sessions and private projects remain on the console host. Follow [GitHub's Pages workflow guide](https://docs.github.com/en/pages/getting-started-with-github-pages/using-custom-workflows-with-github-pages) to troubleshoot the deployment environment.

## Using the planner

- Add an app through the app switcher. Enter a package name or bundle ID for the app record. Studio Notes contains illustrative progress only.
- Select a store. Each setup task opens instructions, a link to the official console and any draft fields. You can copy compatible fields from another store. The completion check is always separate.
- Finish the setup tasks before advancing through gated channels. Internal testing can start early. Final eligibility depends on your developer account and the store. The dashboard records your progress, including manual submission and availability checks.
- Use the version link above the channels to edit the initial version and release notes before starting channel checks. Creating a version preserves the app setup and prior versions. Changing an earlier channel step reopens the following steps while retaining their saved fields. Select a version to review older checklists.
- The public dashboard saves app data in local storage. Clearing site data removes these plans. Other projects served on the same origin can share browser storage. Only enter public app information. Keep reviewer logins, API tokens, signing material and personal data in secure systems.

| Store | Planning scope |
| --- | --- |
| [Google Play](https://support.google.com/googleplay/android-developer/answer/9859152) | App registration, twelve setup tasks, [internal, closed and open tests](https://support.google.com/googleplay/android-developer/answer/9845334), pre-registration and production |
| [Apple App Store](https://developer.apple.com/help/app-store-connect/get-started/app-store-connect-workflow/) | App record, privacy, rights, age rating, export compliance, pricing, TestFlight groups, pre-order, [App Review](https://developer.apple.com/help/app-store-connect/manage-submissions-to-app-review/submit-an-app/) and availability |
| [Samsung Galaxy Store](connectors/samsung/evidence.md) | Seller and content ID checks, device compatibility and distribution |
| [Huawei AppGallery](connectors/huawei/evidence.md) | AppGallery Connect project and app, distribution region and HMS dependencies |
| [Xiaomi GetApps](connectors/xiaomi/evidence.md) | Global and China portal distinction, package and variant checks |
| [OPPO App Market](connectors/oppo/evidence.md) | Partner eligibility, account verification and package ownership |
| [Vivo App Store](connectors/vivo/evidence.md) | Regional approval, APK and expansion files |
| [HONOR App Market](connectors/honor/evidence.md) | Account region, first release and update eligibility |

All six regional workflows include a common content, listing, pricing, build, review and publication checklist. Confirm any beta or pre-registration channel in the official portal before using it. The available features and required declarations vary by region and account. See the [connector evidence register](connectors/README.md) for validation status.

## Self-hosted workspaces

Use the [Ktor deployment](operations.md) for shared projects, private uploads, screenshot review, mobile pairing and release approvals. Open **Projects → Publishing dashboard** to save a project plan. Edits require a workspace owner, administrator or developer. Reload if another session updated the plan. Browser-local plans stay separate. The same origin serves the authenticated browser APIs. Mobile and CLI clients need the Ktor origin. GitHub Pages cannot serve those APIs.

The root dashboard links to the self-hosted workspace. The previous product introduction is at `/about`. No planner check bypasses release preflight, account validation or approval.
