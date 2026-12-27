# Account release operations

Live mutations are disabled by default. The [evidence register](connectors/README.md) tracks the remaining provider checks. The Ktor worker and all tests in this repository are independent of the developer's personal store accounts.

## Prepare a release

1. Sign in with both factors. Save the account reference in **Connections**. Use **Projects → Store mapping** to follow the official registration steps and link the provider ID. Account labels and manually imported inventories grant no publishing permissions.
2. Save shared and store-specific listings. Upload the signed artifact to the same project. Set MOBIMARKT_BUILD_INSPECTOR to a private, sandboxed verifier executable. It receives the format and staging path as two arguments and has 30 seconds to verify the signature. Its JSON result must contain identifier, numeric versionCode, and signer as a 64-character hexadecimal certificate digest. An absent verifier leaves the build in STRUCTURE_ONLY. The inspector and credential broker are external infrastructure.
3. Under **Releases**, select a build and channel per store. Closed Play testing requires the exact custom track ID. Run preflight. Resolve blocked targets and use **Export report** to inspect the effective listing, identifiers, SHA-256 digest, manual steps and authorized actions.
4. Complete declarations and review listing text, screenshots and compliance in each official console. The API operations below do not change listings or media. Keep the staged assets unchanged through submission. A manual check records only the user's observation.
5. Run preflight again after authorization. Check the account, build, channel and operations. An owner or release manager approves the exact plan in the browser within 30 minutes. Explicitly acknowledge excluded targets and confirm production separately. Never resubmit an uncertain outcome.

| Provider | Implemented API operation after validation | Manual work |
| --- | --- | --- |
| [Play](connectors/google-play/evidence.md) | Upload an inspected AAB or APK to an edit, set default-locale release notes, check the destination, validate and commit a completed release. Internal uses qa, open uses beta, closed uses the custom ID and production uses production. | Create the app, set up tracks, check declarations, ensure the credential has no other open edits and certify the exact baseline. Staged rollouts, multi-version tracks and promotions of a previously uploaded version require Play Console. A completed production release requests full rollout. |
| [Apple](connectors/apple/evidence.md) | Assign a processed iOS build to a matching internal or external TestFlight group. For production submit an existing review containing only the matching iOS version and build. | Upload through Xcode or Transporter. Confirm processing, encryption, beta review, group membership and release policy. Prepare the App Review submission in App Store Connect. The current inspector contract accepts numeric build numbers. |
| [Samsung](connectors/samsung/evidence.md) | Submit one staged REGISTERING binary for review against its 12-digit content ID. | Stage the binary and listing in Seller Portal. Beta, multi-binary and rollout settings stay manual. |
| Huawei, Xiaomi, OPPO, vivo, HONOR | No automated writes. Inventory import, mapping, listings, checklists and preflight are available. | Confirm region, partner rights and channel eligibility. Use each target's official portal and record the manual check. Beta is a planning category and depends on provider eligibility. |

## Operator controls

Use a separate environment with eligible test accounts first. Record contract version, test date, account, app, region, signer, allowed action and observed provider result in the operator's evidence system. A trusted broker must independently verify the connector and account before issuing a permit. Only provision a production permit after production certification. Never use synthetic test results as evidence.

The worker accepts a comma-separated allowlist of store IDs in MOBIMARKT_PUBLISH_STORES. Leave it empty to disable all writes. Provision MOBIMARKT_PUBLISH_DIR as a read-only volume outside the repository and web root. Only the broker can write it. Never put these values in the static build. The inventory token directory is separate.

Each file is named `<workspace UUID>/<store ID>/<target UUID>.json` below the mount. Use the authenticated session for the workspace UUID and the release report for target IDs and plan.snapshotHash. Replace files atomically. The JSON is strictly decoded.

| Field | Required value |
| --- | --- |
| connectorStatus, accountStatus | VERIFIED_TEST or PRODUCTION_READY for tests. Both must be PRODUCTION_READY for production. |
| accountId, evidenceId | Opaque references using letters, digits, underscore or hyphen. Samsung uses the actual service account ID. These references are shown to reviewers. |
| snapshotHash | Exact preflight snapshot including the connection, project revision, build, destination and notes. Reissue after changes. |
| expiresAt, accessToken | Short-lived UTC ISO instant and broker-issued bearer token for the bound provider account. The broker must verify the token principal and allowed scope. The server never returns the token to the browser or saves it in the database. |
| previousCodes | Play only. Empty array for an empty track or a single existing completed version code as a string. The worker stops on a different baseline. |
| appleBuild, appleDestination | Apple only. Processed build ID and the exact beta group ID or review submission ID. |
| galaxyBinary | Samsung only. Exact binarySeq as a string. |

The broker must verify the staged binary's identity against the uploaded digest for Apple and Samsung. The worker checks the available provider identifiers and versions. Removal of a permit stops subsequent writes after the next authorization check. Disable a connector by removing it from the allowlist and restarting workers. Revoke the provider credential for immediate incident response. An in-flight request may already have reached the store.

## Recovery

The worker reserves a unique dispatch per app, destination and artifact digest. A second dispatch to the same app is blocked while one remains unresolved. Inspect the release report, store_dispatches, deployment_jobs and audit events after interruption. A reference can identify an edit, group, review or content record. A receipt means the provider accepted the operation. Verify actual review, distribution and availability separately.

For a timeout, process crash or unexpected provider response, reconcile against the official console before attempting a new release. Record the evidence and actual state. With workers stopped, a database operator can set the matching unresolved dispatch phase to RECONCILED after verification to free the app for a different artifact. The original digest reservation remains. Finish that artifact manually if needed. Never clear the reservation to retry an ambiguous commit.
