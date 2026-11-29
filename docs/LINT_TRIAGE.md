# Release candidate lint triage

The v0.7.2 report contained 52 warnings and no errors. The final v0.7.3 debug and release lint runs each found 44 warnings and no errors.

## Fixed in the candidate

- Expense participants and group members use immutable list state with explicit saved-state conversion. Their selectors continue to replace the list on each change, so recomposition and process recreation use the same values.
- Internal editor helpers accept the standard optional `Modifier` and apply their default width inside the component.
- Expense rows choose their compact or expanded layout from the actual available width. A narrow pane in a wide window receives the same accessible layout as a narrow phone.
- The unused pre-adaptive launcher drawable is removed. The working API 26 adaptive icons and API 33 monochrome variants retain the existing brand artwork. Android 8 remains the minimum supported version.

## Deliberately retained

| Warning | Review decision |
|---|---|
| Newer dependency versions | Keep the tested pinned versions for this candidate. A version suggestion is not a security advisory; dependency updates need their own compatibility review. |
| `UseKtx` | These are equivalent Kotlin convenience APIs. Rewriting authentication, persistence and sharing calls for style adds no release behavior. |
| Synchronous preference commits | Account switching, invitation persistence and notification cursors need durable ordering. Do not replace these calls with asynchronous writes solely to silence lint. |
| Application-context singleton | `KitnaRuntime` deliberately owns only `context.applicationContext` for the process-wide store/sync runtime. It does not retain an Activity or View. Keep the finding visible instead of adding a broad suppression. |
| Platform `ExifInterface` | The current receipt path reads JPEG orientation from a copied private source and has image-copy/dimension/byte-integrity tests. Physical camera orientation and provider interoperability remain device checks. Replacing it with AndroidX requires a new pinned dependency and format/provider testing; no receipt parser rewrite is included in this candidate. |
| Launcher icon qualifier / monochrome | Retain the working API 26 foreground/background pair and API 33 monochrome pair. Moving the monochrome tag into a single unqualified adaptive resource lets AAPT qualify that resource to API 33, removing the API 26 baseline; the consolidated attempt was reverted after an actual link failure. Compatibility takes precedence over these lint suggestions. |

The report is an input to review. Automated lint does not establish physical TalkBack behavior, keyboard/inset correctness, provider interoperability or a completed update on a phone.
