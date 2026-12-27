# Samsung Galaxy Store

Checked 18 December 2026. Seller Portal Content Publish API exposes app detail, upload sessions, file uploads, and submission. Requires a commercial seller, registered content ID, and a service account with the publishing scope. APK and AAB acceptance depends on content and account constraints.

- [Content Publish API](https://developer.samsung.com/galaxy-store/galaxy-store-developer-api/content-publish-api/overview.html)
- [Token creation](https://developer.samsung.com/galaxy-store/galaxy-store-developer-api/create-an-access-token.html)
- [Read seller app details](https://developer.samsung.com/galaxy-store/galaxy-store-developer-api/content-publish-api/view-sellers-app-details.html)
- [Submit app](https://developer.samsung.com/galaxy-store/galaxy-store-developer-api/content-publish-api/submit-app.html)

Live adapter writes are disabled. Verify fixture schema, exact package format, media requirements, content state transition and review status with authorized test content.

Checked 28 December 2026. The disabled-by-default [worker](../../publishing.md) checks contentInfo and submits one prepared REGISTERING binary using contentSubmit. Synthetic tests cover version mismatch, a 204 response and a lost response. Staging, account certification and observed review state remain external.
