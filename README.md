<p align="center">
  <img src="docs/kitna-logo.png" width="80" height="80" alt="Kitna app icon">
</p>

<h1 align="center">Kitna</h1>

<p align="center">Split bills in rupees, see who owes whom, and keep a record when friends pay each other back.</p>

<p align="center">
  <strong><a href="https://github.com/MT-Studio-dev/Kitna/releases/download/v0.8.6/Kitna-0.8.6.apk">Download the Android APK</a></strong>
  &nbsp;·&nbsp; <a href="https://github.com/MT-Studio-dev/Kitna/releases/tag/v0.8.6">Release notes &amp; checksum</a>
</p>

<p align="center">Android 8.0 or newer · v0.8.6 release candidate · Created by <a href="https://github.com/MT-Studio-dev">MT Studio</a></p>

## A look inside

| Group expenses | Add an expense | Settle up |
| :---: | :---: | :---: |
| <a href="docs/screenshots/v0.8.3/group-expenses.png"><img src="docs/screenshots/v0.8.3/group-expenses.png" width="230" alt="A Goa weekend group showing the balance, dinner and taxi expenses"></a> | <a href="docs/screenshots/v0.8.3/add-expense.png"><img src="docs/screenshots/v0.8.3/add-expense.png" width="230" alt="An expense for ₹1,250 with controls to change who paid and how to split it"></a> | <a href="docs/screenshots/v0.8.3/settle-up.png"><img src="docs/screenshots/v0.8.3/settle-up.png" width="230" alt="The dark theme showing a ₹60 repayment from Alex to you"></a> |

## What you can do

- **Split a bill.** Add one or more payers, attach a receipt, and divide the total equally, by exact amounts, percentages or shares. Use adjustments when one person owes a little extra.
- **Track a trip or a household.** Keep a ledger for each group, set a budget, and see each person's balance. You can also track expenses with a friend outside a group.
- **Record a repayment.** After someone pays, choose the payer, recipient and amount. Kitna updates the balance. The money changes hands outside the app.
- **Work offline or share a group.** Start tracking on your phone without an account. To collaborate, sign in with Google and open **Group settings → Sharing and sync** for the group you want to share.

## Install or update

Download the signed APK above and open it on your Android device. If Android asks, allow installation from the app you used to open the file. To upgrade an existing installation, install over your current copy to keep its records and receipts.

In Kitna, open **Account → Settings → Check for updates**. Turn on **Include preview releases** to receive release candidates. Before switching phones, use **Account → Settings → Save a backup** to export your records, history and receipt photos together. [Update and backup guide](docs/UPDATES.md) · [All releases](https://github.com/MT-Studio-dev/Kitna/releases)

Kitna shows new releases and announcements when you open the app. Maintainers can publish event messages from GitHub. [Send an announcement](docs/ANNOUNCEMENTS.md)

## Build from source

Install JDK 17 and Android SDK 35, then run the Gradle wrapper from the repository root. In PowerShell, use `.\gradlew.bat` in place of `./gradlew`.

```sh
./gradlew :app:assembleDebug
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Local expense tracking works without cloud credentials. For a build with Google sign-in and shared groups, follow the [Supabase setup guide](docs/SUPABASE_SETUP.md).

## Help and privacy

[Report a bug](https://github.com/MT-Studio-dev/Kitna/issues/new?template=bug_report.yml) · [Suggest an improvement](https://github.com/MT-Studio-dev/Kitna/issues/new?template=feature_request.yml) · [Email MT Studio](mailto:official.mtstudio.dev@gmail.com)

For account-specific questions, use email and leave personal expenses and receipts out of public issues. [Privacy policy](https://mt-studio-dev.github.io/privacy/) · [Request account deletion](https://mt-studio-dev.github.io/delete-account/)
