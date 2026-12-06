# Updating Kitna without losing records

Open **Account → Settings → Check for updates**. Turn on **Include preview releases** if you want release candidates. You can also download a signed APK from [Kitna releases](https://github.com/MT-Studio-dev/Kitna/releases) and install it over your existing copy. Before changing phones, export a complete ZIP with **Account → Settings → Save a backup**.

You can skip intermediate versions. If an older Kitna installation already offers an earlier release, tap **Check for updates** again on the **App updates** screen. The signed APK linked on the repository home page can also update an older installation directly.

If 0.8.5 or 0.8.6 shows **The update service is busy**, download the newest signed APK from the home page and choose **Update** in Android. Installing it over your existing copy keeps your book and receipts. From 0.8.7 onward, routine checks use a public release file that works when GitHub limits API requests.

Install a newer Kitna APK **over the installed app**. Android keeps an app's private data during a normal package update when the application ID and signing certificate remain the same. Kitna continues using application ID `app.kitna`, the same `kitna.db` file, and Room database schema version 1.

New fields have backward-compatible defaults. Existing groups receive the default group icon and teal color until you choose another style, and start without a budget. Older expenses start without receipt attachments. Stored expense categories, dates, notes, allocations, payments, comments, deleted records and edit history are loaded without being recategorized or replaced. Private receipt files remain in the same installation. The category suggestion helper only changes an expense when its editor's auto-categorization is enabled.

Before the first valid book is opened by a newer installed version, Kitna keeps an exact JSON safety copy in its private `noBackupFilesDir/upgrade-backups/` directory. A complete, synced temporary file is renamed into place; a partially written copy is not treated as a finished backup. Each target version has its own filename, and later edits do not replace that version's original safety copy. If validation or a required schema migration fails, Kitna reports an error and retains the stored data instead of resetting the database.

These internal copies stay on the same phone and are not uploaded. They are protection for app updates, **not** a backup for uninstalling, clearing Android app data, factory-resetting, or replacing a phone. They are removed by the app's explicit **Erase all local data** action too. Use **Account → Settings → Save a backup** to keep a complete portable ZIP somewhere you control. It contains the book and every receipt referenced by the current expenses or their history. An internal JSON snapshot alone does not contain the image bytes.

If Android refuses an update because its signing certificate is different, do not uninstall the installed version just to bypass the error. Build or obtain an APK signed with the original key, or save a portable backup from the installed app first. Versions before 0.4 export JSON; version 0.4 exports ZIP so receipt photos travel with the book.

## Compatibility with older versions

Fully settled groups appear under **Show settled groups** and in search. Archiving a group keeps its history available under **Show archived**. Existing notification opt-in carries forward. Individual alert switches start enabled, and the master switch pauses them together.

The v0.7.2 payment allocations remain ordinary repayment records in their original ledgers. Their integer paise, direction, date, payment reference and deleted state are preserved; the update does not combine, replay or recalculate historical payments. Local deletion Undo tokens are tied to record history, and shared tokens to ordered operation generations. Those short-lived UI actions do not replace the durable deleted records and history included in backups.

v0.7 keeps `app.kitna`, the established development signing configuration, Room schema 1 and existing receipt paths. Phone/account identity fields have compatible empty defaults. Hidden non-group ledgers use the existing aggregate format. Historical identity connections rewrite local references atomically and refuse ambiguous shared participant merges. No destructive migration/reset is used.

## Developer safeguards

- Keep `applicationId = "app.kitna"` and the original signing key; raise `versionCode` for each release.
- Keep compatible model defaults for newly added fields. The database builder does not use destructive migration fallback.
- Any future change to Room's SQL schema must supply and test an explicit migration before increasing the database schema version.
- Test updates against an existing database, not only a clean installation. `LocalStoreUpdateRuntimeTest` simulates v0.2 → v0.3 and a subsequent update, compares all record types and exact dates, checks per-version safety copies, and verifies corrupt or unsupported old data is retained. `ReleaseDataCompatibilityRuntimeTest` exercises v0.7.2/code 9 → candidate code 10 with multi-ledger repayments, deleted history, exact balances and actual receipt bytes, then exports/restores a complete ZIP into a separate app context. These simulated storage checks do not establish a completed physical APK upgrade.
- Old backups that never stored a field cannot supply its original value. Absent fields use the compatible model defaults; an historical value that was never serialized cannot be recovered from that backup. Current v0.2/v0.3 saves include defaults and retain their explicit dates.

## Retaining the original signing certificate

The update key is kept outside this repository at:

```text
~/.kitna-signing/kitna-updates.keystore
```

The local build points to it through ignored `local.properties`:

```properties
kitna.signingStore=C:/Users/<your-user>/.kitna-signing/kitna-updates.keystore
```

Use the actual absolute path on your computer. Keep the original private keystore safe and copy it securely when moving development machines. The private key and `local.properties` must not be committed or published. A newly generated keystore with the same filename or alias is still a different signing identity and will not replace the installed app.

The expected **public certificate SHA-256 fingerprint** for existing Kitna updates is:

```text
897263793402895ab3dd755435bb1545564f46a3ebe37247734896ee63e18895
```

After building, inspect the APK's certificate using the Android SDK tool and compare it with this value:

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\build-tools\35.0.0\apksigner.bat" verify --print-certs "app\build\outputs\apk\debug\app-debug.apk"
```

This fingerprint is public verification metadata, not a private key. Never solve a certificate mismatch by uninstalling an app that holds the only copy of your records.

## Publishing releases for the in-app updater

Version 0.8.0 adds **Account → Settings → Check for updates** and automatic availability checks when the app starts. An app with this feature must be installed once using the existing APK update procedure. Later compatible releases can be downloaded and opened in Android's installer from Kitna.

GitHub Releases provides the signed APKs. The **Refresh Android update feed** workflow reads published releases with its own repository token and writes the highest numeric stable and preview versions to a small public file. Phones read that file without credentials and select their chosen channel. If the file is unavailable or unreadable, they can check the paginated GitHub releases API. [Published releases](https://github.com/MT-Studio-dev/Kitna/releases) · [Public update feed](https://raw.githubusercontent.com/MT-Studio-dev/Kitna/main/releases/update-feed.json)

Prepare each release as follows:

1. Increase `versionCode` beyond every shipped build. Set `versionName` to the new `major.minor.patch`, such as `0.8.1`, and use release tag `v0.8.1` or `0.8.1`. Suffixes such as `-rc1` are not supported by the updater's version parser; use GitHub's prerelease setting for release candidates.
2. Build the release APK with application ID `app.kitna` and the existing update signing key. Verify its signing certificate against the fingerprint above. Changing either the package or signing identity prevents an update of the installed app.
3. Name the downloadable asset exactly `Kitna-0.8.1.apk` for version `0.8.1`. Upload `Kitna-0.8.1.apk.sha256` alongside it. Its single line must contain the APK's SHA-256, two spaces, and the exact APK filename, followed by a newline. The updater accepts GitHub's `sha256:` asset digest or this matching sidecar file. A missing or invalid checksum prevents installation.
4. Add the user-facing changes to the release body; Kitna displays that text under **What's new**. Upload and verify the complete APK and checksum before publishing the release with `draft=false`.
5. For a candidate, enable GitHub's **Set as a pre-release** option. **Include preview releases** is enabled by default for Kitna's current `0.x` distribution and can be turned off in App updates. Stable-only users receive releases with `prerelease=false`. An empty eligible channel reports that no release is available; it does not claim that a failed check established the latest version.
6. Check the published release without authentication, including its asset names, byte size, checksum and APK download. Test discovery from an older installed build and complete a real Android update over that installation, confirming that its records and receipts remain available.

Publishing, editing or withdrawing a release refreshes the public feed. Check the workflow run and the tag in the feed after publication. If you replace an asset separately, use **Run workflow** on **main** to refresh its checksum and download size. [Refresh Android update feed](https://github.com/MT-Studio-dev/Kitna/actions/workflows/sync-release-feed.yml)

Kitna checks for releases when you open or return to the app. Reopening within a minute can reuse a recent check. A newer release, including one already downloaded, gets a home-screen prompt. **Later** pauses reminders for that version for a day. A newer version can appear during that time.

Kitna checks the release list again when you open App updates, start a download, or tap **Install update**. If a newer release has appeared since the download, the screen offers that version. If the phone is offline, a saved APK stays available for retry when you reconnect.

Downloads show progress. Before opening the installer, Kitna verifies the byte count, SHA-256, package name, version name, higher version code, and signing certificate against the installed app and the selected release.

Android controls installation approval. After the user taps **Install update**, Android may require **Allow from this source** for Kitna, then the user confirms the package update in Android's installer. Kitna requests this access only for the installation action and does not install an APK silently. This uses Android's [`canRequestPackageInstalls`](https://developer.android.com/reference/android/content/pm/PackageManager#canRequestPackageInstalls()) permission flow and a narrowly scoped FileProvider URI; it does not require broad phone storage access.
