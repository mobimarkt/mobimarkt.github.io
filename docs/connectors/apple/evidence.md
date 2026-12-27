# Apple App Store

Checked 18 December 2026. App Store Connect describes Build Uploads and upload tooling, review submission, and manual app-record creation. An API key uses signed ES256 short-lived tokens and a provider role. Signed IPA and processing eligibility are app-specific.

The Kotlin CLI can check access to the exact app record. Set `MOBIMARKT_ASC_ISSUER_ID`, `MOBIMARKT_ASC_KEY_ID` and `MOBIMARKT_ASC_KEY_FILE` for an authorized App Store Connect team key in the protected release environment. Run `tools store-check apple com.mobimarkt.ios` from the installed CLI distribution. The token is limited to the bundle ID lookup, and the result includes the App Store Connect app ID.

- [List apps](https://developer.apple.com/documentation/appstoreconnectapi/get-v1-apps)
- [Create the app record in App Store Connect](https://developer.apple.com/help/app-store-connect/create-an-app-record/add-a-new-app/)
- [Build Uploads API](https://developer.apple.com/documentation/appstoreconnectapi/build-uploads)
- [Upload builds](https://developer.apple.com/help/app-store-connect/manage-builds/upload-builds/)
- [API token generation](https://developer.apple.com/documentation/appstoreconnectapi/generating-tokens-for-api-requests.md)
- [Submit for review](https://developer.apple.com/help/app-store-connect/manage-submissions-to-app-review/submit-an-app/)

Synthetic fixtures cover the token and app lookup. Live adapter writes are disabled. TestFlight certification requires a signed archive, processing and verification in the intended tester group. Agreements, privacy, age rating and export compliance require confirmed fields or manual action.

The earlier team key check covered a different bundle ID. Access to `com.mobimarkt.ios` has yet to be verified. Confirm the bundle registration, team and signing profile before creating or mapping the app record under Projects → Store mapping.

Checked 28 December 2026 against the [App Store Connect OpenAPI specification](https://developer.apple.com/sample-code/app-store-connect/app-store-connect-openapi-specification.zip). The disabled-by-default [worker](../../publishing.md) can [associate a processed build with a beta group](https://developer.apple.com/documentation/appstoreconnectapi/post-v1-betagroups-_id_-relationships-builds) or [submit a prepared review](https://developer.apple.com/documentation/appstoreconnectapi/patch-v1-reviewsubmissions-_id_). Synthetic tests cover both group types, mismatched groups and a single iOS review item. Apple account testing and IPA staging remain external.
