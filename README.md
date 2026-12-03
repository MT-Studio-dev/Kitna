# Kitna

Kitna is MT Studio's Android expense tracker. Keep local records without an account, or sign in with Google to collaborate on selected expense ledgers through Supabase. Kitna records external repayments; it does not move money or verify bank transfers.

**Download** [Kitna v0.8.3 release candidate APK](https://github.com/MT-Studio-dev/Kitna/releases/download/v0.8.3/Kitna-0.8.3.apk) · [Release notes and checksum](https://github.com/MT-Studio-dev/Kitna/releases/tag/v0.8.3)

## Candidate 0.8.3

Pull down on Groups to refresh, manage sharing from Group settings, and retry a verified app update after the installer closes. Settle up highlights the payment amount and both people, and the payer and split controls in Add expense now have visible outlines. [0.8.3 release notes](docs/releases/v0.8.3.md)

## Candidate 0.8.2

Choose a balance before recording a payment, open expenses and payments from Activity, and review new members before invitations. Group settings now includes personal split defaults, and Friends settings brings profile editing and removal together. See the [0.8.2 notes](docs/releases/v0.8.2.md) and [interaction comparison and remaining work](docs/SPLITWISE_INTERACTION_AUDIT.md).

## Working candidate 0.8.1

Settled friends can leave the Friends list without losing group or expense history. Group settings now includes **Delete group**, with retained history and **Settings → Recently deleted → Restore group**. Shared deletion uses the owner's authenticated service action. See [0.8.1 notes](docs/releases/v0.8.1.md) and the [Splitwise interaction audit and remaining changes](docs/SPLITWISE_INTERACTION_AUDIT.md).

## Working candidate 0.8.0

Adds a tappable group People list, email-first member additions with an explicit name-only option, first-open notification permission requests, in-app update checks/downloads and shake-to-report with reviewed screenshots and diagnostic logs. Existing records use the same database and update certificate. See [candidate notes](docs/releases/v0.8.0.md) and [update publishing](docs/UPDATES.md).

## Version 0.7.4

- Fully settled groups are hidden on the Groups tab. Tap **Show settled groups** to view them and their history. New groups and groups with any open balance stay visible.
- Touch and hold a group or tap **⋮** for actions like **Archive group** and **Leave group**. The menu reflects your role and the group's sharing status.
- Kitna alerts use the app logo. In **Account → Settings → Notifications**, control expense, repayment and other group alerts separately.

See the [v0.7.4 release notes](docs/releases/v0.7.4.md) for screenshots and verification. [v0.7.3](docs/releases/v0.7.3.md) includes the friend sync review, [privacy policy](https://mt-studio-dev.github.io/privacy/) and [account-deletion requests](https://mt-studio-dev.github.io/delete-account/).

## Version 0.7.2

- Settle up with a friend using the balance across groups and direct expenses. See how the actual payment is allocated, without inventing transfers between opposing debts. Suggested amounts follow the selected context while manually entered amounts stay intact.
- Review incoming friend and group invitations from a count shown on Friends and Groups. Acceptance remains explicit and private.
- Expense history distinguishes **Saved on this phone**, **Waiting for connection**, **Sharing…**, **Shared** and **Needs attention**, with appropriate Retry or Review actions.
- Undo a deleted expense or repayment immediately. Deleted history and ordered, version-checked synchronization are retained.

See [v0.7.2 release notes](docs/releases/v0.7.2.md) for infrastructure and executed verification. The previous release's changes are retained below.

## Retained v0.7.1 changes

- Replaced brown/warm base colors with cool indigo/slate light and dark themes. Larger expenses use visual emphasis without a caption. Settle up now focuses on payer, recipient and amount, with optional details hidden.
- Fixed the live invitation error by applying the explicitly approved protocol-3 migration on 28 November 2026. Existing expense/history/receipt counts were preserved; all 11 deployment checks pass.
- Add a normal group bill with **description, amount, Save**. Group members, your payment, equal split, today's date and General category are defaults. Payer and split controls sit in one sentence; category, group, date, camera/receipt and notes use compact selectors.
- Split bills with one or several friends without creating a visible group. Friend history includes these bills and their repayments. Personal spending stays separate from friend debt.
- Add a name-only friend, import one selected contact, search saved friends immediately, or send a private exact-email invitation. No phone authentication, SMS service, public account directory or address-book upload is implied.
- Create a group using only its name. Add several existing friends together from **Add members**, create a person inline, or share an invitation.
- Share actual invitation links through Android's share sheet. Group codes remain a fallback. Pending invitations survive Google OAuth and app restarts; joining requires explicit acceptance.
- Reuse historical participant identities through verified email or explicit sender confirmation. Group-slot claims additionally require server authorization. Forwarding an unaddressed link does not silently assign a historical person's balances.
- Keep the Manga Panels identity, saved light/dark appearance, receipts, budgets, settlements, backups, exports, notifications, ownership transfer, durable outbox and version-checked shared edits.

See [the v0.7.1 release notes](docs/releases/v0.7.1.md), [feature matrix](docs/FEATURES.md), [implementation audit](docs/V07_AUDIT.md) and [invitation deployment guide](docs/APP_LINKS.md). Earlier release evidence remains in [v0.6](docs/releases/v0.6.0.md) and [v0.5](docs/releases/v0.5.0.md).

## Use the app

1. Set your name and start local records, or continue with Google for collaboration. The introductory explanation is optional.
2. Open Add expense from Groups/Friends, a group, a friend or Non-group expenses. Context selects the right people. Enter a description and INR amount, then save.
3. Tap **you** to change payer or enter several contributions. Tap **equally** for equal, exact, percentage, shares or adjustment splits and participant exclusions. Every allocation reconciles in integer paise.
4. Use **Add friends** for name-only people, selected contacts and invitations. In a group, **Settings -> Add members** lets you select several people in one action.
5. Sharing a ledger requires Google sign-in and internet. Invite links/code acceptance opens the authorized group. Incoming friend and group invitations appear on Friends and Groups for explicit acceptance.
6. Offline local records remain usable. Shared edits save locally with durable retryable operations. Review retained pending/conflicting drafts under Group settings → Sharing and sync when another member changes the same record.
7. Export complete ZIP backups from Account. Sign out before restoring or erasing this device's book. Restores create local records and do not replay cloud commands.

## Backend and invitation setup

The Android build contains only a Supabase project URL, publishable key and user session. Elevated keys, database passwords and Google secrets must stay outside the app. Existing Google OAuth remains browser-based PKCE, with Keystore-encrypted sessions and callback `app.kitna://auth/callback`.

The configured project uses Google callback `https://hoevqcscyvjgwrqxfevc.supabase.co/auth/v1/callback`. See [SUPABASE_SETUP.md](docs/SUPABASE_SETUP.md) and [CLOUD_DEPLOYMENT.md](docs/CLOUD_DEPLOYMENT.md).

Apply migrations in order:

1. `202611240001_shared_groups.sql` (existing)
2. `202611240002_invitation_codes.sql` (existing)
3. `202611250001_simplified_collaboration.sql` (new protocol 3)

The new migration was **deployed to the configured production project on 28 November 2026 with explicit user approval**. Hosted status is protocol 3; the missing invitation functions are now present. It preserves financial records, IDs, private receipts, command idempotence, versions and existing codes. Protocol 3 is required for new friendship, preview, explicit group-email acceptance and batch-member RPCs. The older migrations are unchanged.

Invitation links now use MT Studio's controlled `https://mt-studio-dev.github.io/invite/` host. The static fallback, direct certificate association and Google's Digital Asset Links response were checked on 29 November 2026. The Android build defaults to this host and retains custom links/codes. Android's actual verified-link state still requires a connected-device check; automatic deferred installation is not provided. Reopen the original link after installation or use its group code. See [APP_LINKS.md](docs/APP_LINKS.md).

## Data and updates

Application identity stays `app.kitna`. v0.7.4 uses version code 11 and Room schema 1. Update safety copies, existing database and receipt locations remain intact. Hidden non-group ledgers reuse the established integer-paise accounting and backup format without adding visible groups. Sharing is explicit and selected-ledger only.

Install the newer APK over the existing app using the same signing identity. Uninstalling or clearing app data deletes local records/photos; Android automatic backup is disabled. Keep a complete portable ZIP before changing devices. See [UPDATES.md](docs/UPDATES.md) and [TRIP_FEATURES.md](docs/TRIP_FEATURES.md).

## Build and verify

Java 17, Kotlin, Jetpack Compose, SDK 35; minimum Android 8/API 26. Use the existing Gradle wrapper:

```powershell
.\gradlew.bat :core:test :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
cd supabase/tests
npm test
```

SDK paths and signing settings stay in ignored `local.properties`. `:app:assembleRelease` creates the signed distribution APK at `app/build/outputs/apk/release/app-release.apk`. Use the existing update key and see the [build verification](docs/releases/v0.7.4.md) before distribution.

**v0.7.3 verification:** 233 core/Android tests (90 + 143), 53 PostgreSQL tests and 5 hosting tests passed. Both builds and both lint variants passed with 0 lint errors and 44 warnings each. The Motorola upgrade preserved records and receipt bytes. The phone and emulator verified App Links, exchanged a receipt and repayment, and tested offline retry and conflicting edits with two Google accounts. First-time-user feedback is pending.

Support: [official.mtstudio.dev@gmail.com](mailto:official.mtstudio.dev@gmail.com). Creator: [MT Studio](https://github.com/MT-Studio-dev).
