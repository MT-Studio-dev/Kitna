# Invitation links and deployment

Kitna 0.7 handles `app.kitna://join?token=CODE_OR_TOKEN` and `app.kitna://friend?token=TOKEN`. The native share sheet includes the actual link, and group shares include the manual code. Group codes keep their seven-day expiry. Private previews require sign-in and reveal only the group name/count, never balances, receipts or member names. Joining still requires an explicit tap.

The pending invitation kind and token are committed to app-private preferences before starting Google OAuth. They survive activity recreation, process death and restart. Successful acceptance clears them only after local persistence. Reopening a code as an existing member opens the same group. A failed/offline attempt keeps the original link for retry.

## HTTPS App Links

The official MT Studio host **https://mt-studio-dev.github.io** was published on **29 November 2026**, from [MT-Studio-dev/MT-Studio-dev.github.io](https://github.com/MT-Studio-dev/MT-Studio-dev.github.io), `main` at the repository root. No existing website was replaced. GitHub Pages enforces HTTPS. The Android build now defaults to that host; an explicit `kitna.inviteHost` in ignored `local.properties` can override it, and an empty override retains the custom-scheme fallback.

New shared URLs use one real static page:

- `https://mt-studio-dev.github.io/invite/#group/TOKEN_OR_CODE`
- `https://mt-studio-dev.github.io/invite/#friend/TOKEN`

Fragments keep bearer tokens out of the static host's HTTP requests. The page exists at `/invite/`, so these links work with GitHub Pages without catch-all rewrites or a 404. The parser also accepts previous HTTPS path routes and static query routes for compatibility; this hosting deployment does not promise arbitrary legacy path rewrites. Custom `app.kitna://join?token=...` and `app.kitna://friend?token=...` links and manual group codes remain supported.

`hosting/invitations` contains editable HTML, CSS, JavaScript and tests; `hosting/policies` contains the privacy and deletion-request content. Run `python hosting/invitations/build_pages.py` to generate six deployable files under `hosting/pages`: root `index.html`, `.nojekyll`, `.well-known/assetlinks.json`, `invite/index.html`, `privacy/index.html` and `delete-account/index.html`. They mirror the official site. The bundled invitation page uses exact SHA-256 CSP hashes for its inline script/style, `connect-src 'none'`, no third-party scripts, no analytics, and no private-data requests. It validates routes and token shape and writes invitation text with `textContent`. The backend remains authoritative for expiry, revocation and acceptance; the static page never declares a token valid.

The browser fallback matches Kitna's indigo/slate light and dark appearance. It offers Open Kitna, Copy invitation link, a manual group code when applicable, and the published direct v0.7.2 development APK download. Android browsers receive a package-targeted native intent from the explicit Open Kitna action. After installation, reopen the saved original link or enter the group code. There is **no automatic deferred-installation service**. Update the source download URL only after a replacement APK asset is published, regenerate the bundle and republish `invite/index.html`.

### Published certificate association

`https://mt-studio-dev.github.io/.well-known/assetlinks.json` returns **HTTP 200**, `application/json`, without a redirect. It associates package `app.kitna` with the existing **development APK signing certificate**:

```text
89:72:63:79:34:02:89:5A:B3:DD:75:54:35:BB:15:45:56:4F:46:A3:EB:E3:72:47:73:48:96:EE:63:E1:88:95
```

Public read-only checks found the same association through Google's Digital Asset Links `statements:list` API. Historical publication evidence is recorded in [hosting/verification-v0.7.2.json](../hosting/verification-v0.7.2.json). After publishing the policy pages, all six hosted files match their mirrored bytes, the invitation and policy CSP hashes pass, and the certificate association is unchanged; see [hosting/verification-v0.7.3.json](../hosting/verification-v0.7.3.json). Re-run with `python hosting/invitations/verify_host.py`. These checks verify publication and public association retrieval; the script does not exercise Android or two-account acceptance.

Native Chrome review of the live page also confirmed the copy action and both themes with a synthetic code. [Dark screenshot](screenshots/v0.7.2/invitation-web-dark.png) and [light review screenshot](screenshots/v0.7.2/invitation-web-light-review.png) are desktop browser captures at 80% zoom. The light capture includes the DevTools sidebar used to emulate the color preference. They are not Android screenshots and contain no real invitation.

For another signing identity, use `hosting/invitations/assetlinks.template.json` with the SHA-256 certificate signing the installed APK. For Play App Signing, use the app-signing certificate, not the upload certificate. Do not overwrite the existing association until update compatibility is considered. The association must remain at the hostname root; a project Pages path such as `/Kitna/.well-known/assetlinks.json` does not qualify.

### Android device verification and remaining checks

On 29 November 2026, `pm get-app-links` reported the host **verified** on a Motorola Edge 50 Pro running API 36 and a Google Play emulator running API 35, both with Kitna v0.7.3. The phone's native share sheet showed the actual group invitation URL. Android routed the link to Kitna on both devices. The emulator recovered the pending invitation after restart and a second Google account joined the test group. The phone reopened its existing membership using the same link. See [v0.7.3 device evidence](../releases/v0.7.3-verification.json) for the scope of these checks.

Install an APK signed by the published certificate and containing the configured host. On an internet-connected Android 12+ device, request re-verification, wait for the asynchronous verifier, then inspect:

```text
adb shell pm verify-app-links --re-verify app.kitna
adb shell pm get-app-links app.kitna
adb shell am start -W -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d "https://mt-studio-dev.github.io/invite/#group/REAL_INVITATION_CODE"
```

The host must report `verified`. Check group and friend links from another application, explicit acceptance, a link opened before Google sign-in, and reopening after installation. Do not publish real bearer tokens in screenshots or logs. See [Android verification](https://developer.android.com/training/app-links/verify-applinks), [website associations](https://developer.android.com/training/app-links/configure-assetlinks), and [Google statements.list](https://developers.google.com/digital-asset-links/reference/rest/v1/statements/list).

## Privacy and account-deletion requests

The public [Kitna Privacy Policy](https://mt-studio-dev.github.io/privacy/) and [account-deletion request page](https://mt-studio-dev.github.io/delete-account/) were published on 29 November 2026. They require no website account or app installation and use no forms or scripts. The deletion action composes an email to MT Studio support for user review; an address and instructions are also visible for people without an email app. Help in the Android app links directly to both pages and offers the same reviewed email draft.

This is an operational **manual request channel**, not an automatic deletion service. Actual fulfillment requires identity verification and case-specific handling of ownership, historical personal content, receipts, sessions and provider backups. The [operator runbook](ACCOUNT_DELETION_RUNBOOK.md) and tested read-only inventory describe the existing foreign-key limits and prevent treating a banned or deleted login alone as completed data deletion. No real account was deleted, no email was sent, and no new production SQL was applied for these pages. Play Console compliance or a real fulfilled deletion is not claimed. Desktop browser screenshots: [privacy policy](screenshots/v0.7.3/privacy-policy-web.png) and [deletion request](screenshots/v0.7.3/deletion-request-web.png).

## Supabase

With explicit user approval, `202611250001_simplified_collaboration.sql` was deployed to Kitna project `hoevqcscyvjgwrqxfevc` on **28 November 2026**, after the two existing migrations. Hosted protocol 3 is available for friendship invitations, explicit acceptance, private previews, batch members and name-only groups. All 11 deployment checks passed and existing group/participant/record/revision/receipt counts were unchanged. New RPCs now reject anonymous calls with permission errors rather than missing-function errors; Google preflight remains healthy. See `cloud-preflight-v071.log`, [cloud-rpc-v071.json](releases/evidence/v0.7.1/cloud-rpc-v071.json) and [CLOUD_DEPLOYMENT.md](CLOUD_DEPLOYMENT.md) for evidence and verification limits. Real two-account invitation acceptance and device synchronization remain unverified.

Protocol 3 lists addressed group invitations in Shared groups. Signing in and synchronizing never accepts them. The recipient explicitly joins only the selected group, using its inbox entry, targeted link or code.

Private friendship polling uses indexes for both friendship endpoints and both invitation inbox directions; sender history and pending-link retries do not require scanning every user's invitations. `supabase/verify_collaboration.sql` checks protocol, grants and these indexes and passed against the deployed project.

Friend lookup never exposes an account directory. An exact email creates a private, expiring invitation whether or not an account currently exists. Only the verified addressed Google identity can accept it. Link invitations without an email can be accepted by the intended recipient receiving the bearer secret. Account display names never establish identity.

General group links create a new participant slot. Connecting historical shares requires an owner-issued verified-email invitation; legacy unbound participant-claim links are refused. Removed members cannot use a general link to bypass the owner's authorization. Use explicit reinvitation. Revocation and expiration are checked on the server.
