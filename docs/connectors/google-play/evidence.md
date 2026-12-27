# Google Play

Checked 18 December 2026. Global Android Publisher API v3. Scope `androidpublisher` plus explicit per-app Play Console permissions. Requires a registered, eligible test app and signed APK or AAB with verified version code and upload certificate.

The Kotlin CLI can read the internal track of a specified package without opening an edit. With an authorized service account file configured through `MOBIMARKT_PLAY_SERVICE_ACCOUNT_FILE`, run `tools store-check play com.mobimarkt.android` from the installed CLI distribution. The command reports the number of releases returned by the provider. Check the package and internal track in Play Console when certifying the account.

- [API resource index](https://developers.google.com/android-publisher/api-ref/rest)
- [Create the app in Play Console](https://support.google.com/googleplay/android-developer/answer/9859152)
- [Track releases read](https://developers.google.com/android-publisher/api-ref/rest/v3/applications.tracks.releases/list)
- [Upload app bundle](https://developers.google.com/android-publisher/api-ref/rest/v3/edits.bundles/upload)
- [Update track](https://developers.google.com/android-publisher/api-ref/rest/v3/edits.tracks/update)
- [Commit edit](https://developers.google.com/android-publisher/api-ref/rest/v3/edits/commit)

A synthetic HTTP fixture covers the read request. Mobimarkt has a separate signed AAB command for its own internal track. Checked 28 December 2026. The [workspace connector](../../publishing.md) implements [track selection](https://developers.google.com/android-publisher/tracks), [APK](https://developers.google.com/android-publisher/api-ref/rest/v3/edits.apks/upload) and bundle upload, edit validation and commit. Synthetic transport tests cover four channels and rejection of changed bytes and unexpected baselines. Live operations are disabled by default. Certification still needs authorized testing of build identity, upload and track updates, declarations and review state.

The earlier service account check covered a different package. Verify the Play Console record, signing key and internal-track permissions for `com.mobimarkt.android` before mapping the package under Projects → Store mapping.
