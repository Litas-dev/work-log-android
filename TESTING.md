# Testing and release status

## Current status: v1.1.1 is a pre-release and NOT acceptance-ready

The v1.0.5 GitHub Release is marked **pre-release** and replaces the superseded v1.0.4, v1.0.3, v1.0.2, v1.0.1 and v1.0.0 pre-releases. It is a simple-mode UI update: a shorter dashboard, a shorter job form (new jobs default to Completed; the split shows only when colleagues exist; Add client inside the form), fewer payment and invoice fields under "More options", invoice filters All / Unpaid / Paid, new invoices start in the app language, advanced settings folded away, plain words, and one Delete button on job details. It includes all v1.0.4 changes (the additional expenses invoice fix and the Byts2 Ltd credit) (versionCode 6). Real-device acceptance checks are still pending, so 1.0.5 is not yet the accepted production build.

Verified v1.0.5 release asset: `work-log-1.0.5.apk`, 11,255,676 bytes, SHA-256 `b358b923fe31c2ef4201991ca414d2999613a502e78683adb2eff9d30d939c0f` (matches the `.sha256` asset and release digest), package `com.worklog.app`, versionCode `6`, versionName `1.0.5`, signing certificate SHA-256 `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`. The release was built and published by the tag-driven workflow ([run 51580650356](https://github.com/Litas-dev/work-log-android/actions/runs/51580650356)) on 2026-12-24; the downloaded APK was checked with `apksigner` and `aapt`.

### v1.1.1 (look only)

v1.1.1 changes colours, shadows, number style, the Home header and the app icon. It does not change data or logic. The same automated checks must pass before the tag is published. Light and dark mode were checked on the emulator by eye.

Verified v1.1.0 release asset: `work-log-1.1.0.apk`, 11,455,931 bytes, SHA-256 `d8f193de93878c75adc44bdd38493001416cbb2d1c0f9a1f5fbac8243f62b8a0`, package `com.worklog.app`, versionCode `7`, signing certificate SHA-256 `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`. An update from 1.0.5 to 1.1.0 on the emulator kept all demo data.

### v1.1.0 source checks

- **77 JVM/Robolectric unit tests: pass**, including 5 `SmartHelpersTest` tests (next steps, suggestions, rate choice) and 6 `TeamRepositoryIntegrationTest` tests that use the real `server/src/server.mjs` process and two separate databases.
- **2 Node.js server tests: pass** (`node --test server/test/server.test.mjs`).
- **11 instrumented tests: pass** on an Android 14 (API 34) emulator. They include the full business journey, demo data, database upgrade from version 1 to 3, backup and restore, PDF, and the Team screen with background sync against a local server.
- **Not verified:** a physical phone, a real HTTPS team server, and two phones in one team.

What was verified for the v1.0.5 release source:

- **66 JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 0 failures/errors/skipped), including demo data load/remove tests, resource parity, and invoice workflow assertions for expense quantity 1 and rate = expense amount. The v1.0.5 release unit job also passed.
- **10 instrumented tests: pass on an Android 14 (API 34, `google_apis`, x86_64) emulator** (`OK (10 tests)`) in v1.0.5 release run [51580650356](https://github.com/Litas-dev/work-log-android/actions/runs/51580650356), including the updated Compose UI journey (Settings → Clients/Colleagues, completed-by-default job, More options fields, dashboard Show more figures), demo data load/removal plus bottom-tab navigation regression test, real SQLite close/reopen, v1→v2 migration, native PDF rendering/text extraction, backup/restore, email/share/print intents, and a live GitHub Release check + APK download/verification.
- **Signed release build: verified** with the Work Log certificate `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`; the downloaded `work-log-1.0.5.apk` matches its SHA-256, `.sha256` asset and GitHub asset digest, is `com.worklog.app` versionCode 6/versionName 1.0.5, and verifies with APK Signature Scheme v2.
- **GitHub Actions release workflow: green** — [run 51580650356](https://github.com/Litas-dev/work-log-android/actions/runs/51580650356) passed the unit, emulator and release jobs and published the v1.0.5 pre-release on 2026-12-24. The `instrumented-test-output` artifact was downloaded and inspected (`OK (10 tests)`).

What has **not** been verified, and therefore blocks declaring 1.0.5 ready:

- Real physical Android device testing (only an API 34 emulator was used).
- Real email app chooser and actual delivery (only intent resolution and attachment bytes were verified).
- System print dialog and printed output (only `PrintDocumentAdapter` output bytes were verified).
- Android package installer confirmation screen and a full in-app update from an installed older release to a newer release (only installer intent resolution, FileProvider readability and APK verification were verified).
- Storage Access Framework document picker flows for backup export/restore, PDF saving and CSV/PDF report export, including choosing Google Drive in the picker (the underlying services/exports are tested; the system picker UI and Google Drive account are not automated).
- Visual/accessibility review on real devices: small screens, landscape, large font sizes, long Lithuanian labels and dark theme.

## Automated tests

### JVM and Robolectric (66 tests)

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest
```

Reports: `app/build/reports/tests/testDebugUnitTest/index.html`.

| Test class | Covers |
| --- | --- |
| `FinancialCalculatorTest` | Job totals, 100% validation, largest-remainder earnings allocation, payment and invoice status rules including overpayment, overdue and draft behaviour. |
| `RepositoryWorkflowTest` | End-to-end Room workflows with an in-memory database: job create/edit/duplicate/delete, invalid inputs rejected atomically, multi-worker splits, payment partial/full/overpayment/duplicate/edit/delete, invoice numbering, items, staged invoices, snapshots, privacy, status transitions, currency lock and settings validation. |
| `ResourceParityTest` | Every `R.string` key exists in English and Lithuanian with matching placeholders, key screens differ between languages, Lithuanian diacritics survive, and money/number/date formatting is locale-aware. |
| `BackupServiceTest` | Backup/restore round trip across all tables and preferences, replacement of existing data, rejection of malformed files, unsupported format versions, invalid percentages, wrong earnings, broken foreign keys and inconsistent invoices. |
| `CsvExporterTest` | CSV escaping and report content. |
| `PdfTextLayoutTest` | PDF text wrapping, line breaking and layout helpers for both languages. |
| `ReleaseSelectorTest` | Semantic version ordering, prerelease and draft filtering, newer-only selection, APK asset preference, checksum parsing and constant-time comparison. |
| `DemoDataServiceTest` | Demo data load fills blank business fields and creates demo clients, colleagues, jobs, payments and invoices; removal deletes only tracked demo rows, keeps real records, keeps a demo client still used by a real job, and clears demo-filled business fields only when unchanged. |

Robolectric tests pin `@Config(sdk = [34])` and use Android resources with an in-memory Room database.

### Instrumented tests on an Android emulator (10 tests)

These run against the real debug app package (`com.worklog.app.debug`), real Room/SQLite files, real Android PDF rendering, real intents and the live GitHub Releases API.

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:installDebug :app:installDebugAndroidTest
# Required by the live update test: grant before the instrumentation process starts.
adb shell appops set com.worklog.app.debug REQUEST_INSTALL_PACKAGES allow
adb shell am instrument -w -r com.worklog.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

A successful run ends with `OK (10 tests)`.

| Test file | Tests | Covers |
| --- | --- | --- |
| `DemoDataAndNavigationInstrumentedTest` | 1 | Real `MainActivity`: bottom tabs always open the selected screen (Dashboard never reopens Settings after switching tabs), Settings → Demo data loads demo records that appear on Dashboard and Jobs, and Remove demo data (with confirmation) deletes them so Dashboard and Jobs are empty again. |
| `WorkLogUiEndToEndInstrumentedTest` | 1 | Real `MainActivity` + ViewModel + Room + DataStore journey entered entirely through the UI: onboarding → business settings → client → colleague (50%) → job (4h × GBP 30 + GBP 10 = GBP 130, split 50/50 = GBP 65 each) → mark completed → partial payment GBP 30 → invoice in Lithuanian while the app is English → mark sent → dashboard totals (GBP 130 / 65 / 65 / 30 / 100 outstanding, 1 unpaid invoice) → switch app language to Lithuanian → close and restart activity → data and language persist. |
| `NativePdfInstrumentedTest` | 2 | Native PDF invoice in English and Lithuanian: `%PDF-` header, A4 page size, PDFBox text extraction, Lithuanian diacritics, multi-page Lithuanian invoice, `PdfRenderer` page smoke rendering/header coverage, selectable text, and **no colleague names, earnings or 50% split** in either language. Earnings report PDF in both languages includes worker sections. |
| `DatabaseBackupAndMigrationInstrumentedTest` | 3 | Real SQLite database close/reopen persistence; backup JSON round trip through the real app, tamper rejection and unsupported format version rejection; manual v1→v2 Room migration with existing rows preserved and defaults applied. |
| `InvoiceMessagingAndPrintInstrumentedTest` | 2 | Email and share intents resolve (test-only `FakeEmailActivity`), attachment URI is readable and byte-equal to the PDF, Lithuanian email subject/body are independent of app language; `InvoicePrintAdapter` writes the exact PDF bytes and the expected document info. |
| `UpdateManagerLiveInstrumentedTest` | 1 | Live GitHub check against the latest published release: default stable check never returns a pre-release; opt-in pre-release check finds the latest release and its APK; downloads the real APK, compares its SHA-256 with the release checksum; accepts real package/version/signer and rejects wrong package, same/older version, wrong signer and invalid APK; `downloadAndVerify` rejects the debug package and cleans up; installer intent resolves and the FileProvider URI can be read. |

Notes:

- The UI test resets app data, preferences and the AppCompat locale before each run.
- The update test needs `REQUEST_INSTALL_PACKAGES` granted **before** the instrumentation process starts, because changing that app-op while the process runs makes Android kill the app.
- Clearing app tables does not reset SQLite `AUTOINCREMENT` sequences. This is why list keys in production use string prefixes (for example `job:5`) instead of raw integer IDs; mixed keyed/unkeyed `LazyColumn`s previously crashed when an ID matched a slot index.

### CI

`.github/workflows/android-tests.yml` runs:

1. JVM/Robolectric unit tests on `ubuntu-latest`.
2. An Android 14 (`google_apis`, x86_64) emulator job that installs debug + test APKs, grants the app-op above, runs all instrumented tests and fails unless the output contains `OK (` and no `FAILURES!!!`.

It runs on pushes to `main`/`master`, pull requests and manual dispatch. `.github/workflows/release.yml` calls this workflow as a required job before any signed release is built and published.

Verified green runs: [51570605913](https://github.com/Litas-dev/work-log-android/actions/runs/51570605913) (tag `v1.0.4`, commit `82f563a3745722fe8bfabee1c92a700fb3f5dcaa`: 66/66 unit tests, `OK (10 tests)`, signed APK published), [51565591213](https://github.com/Litas-dev/work-log-android/actions/runs/51565591213) (tag `v1.0.3`, commit `899bbeb5d8c558a889df0e9c7672c357b24ef86d`: 66/66 unit tests, `OK (10 tests)`, signed APK published), [51391078744](https://github.com/Litas-dev/work-log-android/actions/runs/51391078744) (commit `db9847882e14efb93dea43a20264f506b7da862e`, demo data + navigation fix: 66/66 unit tests, `OK (10 tests)`), [51376891102](https://github.com/Litas-dev/work-log-android/actions/runs/51376891102) (commit `8ae408244033d32b9da6a7e04a50054b98cf1f12`, post-v1.0.2 release: 64 unit tests, `OK (9 tests)`), [51363778852](https://github.com/Litas-dev/work-log-android/actions/runs/51363778852) (commit `1050a829130578ac1544f55a7d2ebcc3a2022a91`, post-v1.0.1 release) and earlier runs — all passed the unit job (64/64 tests) and the emulator job (`OK (9 tests)`). The v1.0.2 release workflow run [51370255033](https://github.com/Litas-dev/work-log-android/actions/runs/51370255033) (attempt 2) and the v1.0.1 release workflow run [51361610648](https://github.com/Litas-dev/work-log-android/actions/runs/51361610648) passed gating tests and published signed pre-release assets. The unit jobs prefetch the Robolectric Android 14 runtime jar from the Google Maven Central mirror with retries and checksum files, because Maven Central rate-limited the CI IP (HTTP 429) during the v1.0.2 release. The emulator job enables KVM permissions before launching the emulator, sets the emulator DNS server to `8.8.8.8`, and its script is written as single-line commands because `reactivecircus/android-emulator-runner` executes each non-comment line in a separate shell. The live GitHub test retries transient network failures without relaxing assertions.

## Feature status matrix

Legend: **Tested** = verified by an automated test at the stated level; **Partial** = implementation exists and part of its behaviour is tested, but a user-visible step is not verified; **Not verified** = no real-device verification yet; **Not implemented** = absent.

| Area | Implemented | Automated verification | Real-device status |
| --- | --- | --- | --- |
| Money arithmetic, splits, payment/invoice status rules | Yes | **Tested** (JVM unit tests) | No device dependency |
| Room schema, DAO workflows, v1→v2 migration, SQLite persistence | Yes | **Tested** (JVM Robolectric + instrumented on emulator) | Not tested on physical device |
| Backup/restore validation and transactional replace | Yes | **Tested** (JVM + instrumented round trip/tamper/version rejection) | SAF picker UI flow and Google Drive save/restore not verified |
| Team sharing: team create/join, invite rotation, member removal, shared jobs, work entries, offline sync, team isolation | Yes (server + app code) | **Partial** (4 JVM integration tests against the real server + 2 Node server tests; UI code compiles only) | Team screen, background sync and live HTTPS host not verified on a device |
| Save to / restore from Google Drive (via Android file picker) | Yes | **Partial** (same backup service and SAF launchers are tested; Drive picker flow not automated) | Real Google Drive account and cross-device restore not verified |
| Jobs, clients, colleagues, earnings, payments UI | Yes | **Tested** (Compose E2E journey on API 34 emulator) | Not tested on physical device; layout/accessibility not reviewed |
| Invoice creation, numbering, snapshots, statuses, privacy | Yes | **Tested** (JVM + UI E2E + PDF privacy assertions) | Not tested on physical device |
| Invoice additional expenses line (QTY 1, RATE = expense amount) | Yes | **Partial** (JVM test checks saved quantity 1 and rate = expense amount; invoice preview/PDF layout not visually checked) | Not checked on physical device or paper |
| Native A4 PDF invoice, EN/LT text, selectable text, multi-page, diacritics | Yes | **Tested** (PDFBox text extraction + `PdfRenderer` on emulator) | Not visually reviewed on physical device or paper |
| Earnings report PDF | Yes | **Tested** (emulator PDFBox in EN/LT) | Not tested on physical device |
| Earnings CSV export | Yes | **Tested** (JVM `CsvExporterTest`) | SAF save flow not verified |
| Email invoice | Yes | **Partial** (intent extras/attachment bytes tested; no real email app delivery) | Not verified with a real email client |
| Share invoice PDF | Yes | **Partial** (share intent resolves; attachment readable) | Not verified with real share targets |
| Print invoice | Yes | **Partial** (`PrintDocumentAdapter` output bytes verified; system print UI not exercised) | System print dialog not verified |
| Save invoice PDF via SAF | Yes | **Partial** (PDF bytes tested; document creation UI not automated) | SAF picker not verified |
| Language switch, persistence, invoice language independence | Yes | **Tested** (UI E2E + resource parity + PDF/email language tests) | Physical-device layout/locale edge cases not reviewed |
| GitHub update check, prerelease filtering, download, SHA-256/package/version/signature verification | Yes | **Tested** (JVM selector tests + live GitHub instrumented test) | Full install over an older installed release not tested |
| Android package installer hand-off | Yes | **Partial** (installer intent resolves, FileProvider bytes readable; confirmation screen not automated) | Real installer confirmation not verified |
| Release signing, checksum, tag-driven release workflow | Yes | **Tested** (tag `v1.0.4` run [51570605913](https://github.com/Litas-dev/work-log-android/actions/runs/51570605913) passed unit + emulator tests, built and signed the APK, verified signature, uploaded APK + SHA-256; downloaded asset SHA-256, package, versionCode 5/versionName 1.0.4 and certificate verified) | Signed release not installed/tested on a physical device yet |
| Tag-driven releases gated by emulator tests | Yes | **Tested** (v1.0.4 release job ran only after the Unit and emulator tests reusable workflow passed) | No physical-device update-install test yet |

## Manual device checklist (required before promoting 1.0.4)

These items still need a real Android phone (ideally API 26/29/34+) and are the reason 1.0.4 remains a pre-release.

### Install and offline use

1. Install the signed APK after enabling install from the browser/file manager.
2. Turn on airplane mode and confirm first launch, onboarding language choice and all screens work.
3. Force-stop and reopen; confirm language, settings and records persist.

### Language and layout

1. Complete onboarding in English, switch to Lietuvių in Settings; confirm every tab, dialog, validation message, empty state and button updates without clipped text.
2. Check long Lithuanian labels on a small phone, in landscape and with large font sizes.
3. With the app in Lithuanian, start a new invoice and confirm the invoice language defaults to English. Create an invoice in English while the app is Lithuanian, and one in Lithuanian while the app is English; confirm PDF text and email subject/body follow the invoice language.
4. Confirm Lithuanian characters (ą, č, ę, ė, į, š, ų, ū, ž) render in UI, PDF and email. (PDF and email strings are already verified on the emulator.)

### Jobs, clients, colleagues, payments

1. Add a client, create a job with 4 hours at 30.00 and two workers at 50% each; confirm total 120.00 and earnings 60.00 each.
2. Toggle "Include expenses in the earnings split"; confirm split base and shares update while job total stays unchanged.
3. Try percentages that do not total 100%; confirm saving is blocked with a clear message.
4. Archive a client/colleague with history; confirm history stays intact while they disappear from new-job pickers.
5. Edit a colleague's default share; confirm past job earnings do not change.
6. Record 30.00 then 50.00 against a 120.00 job; confirm received 80.00 and outstanding 40.00. Confirm duplicate-payment confirmation, full payment and overpayment credit. Edit and delete payments and confirm recalculation.

### Invoices and PDFs

1. Generate an invoice from a job; confirm `INV-001`, next number increments and history shows it.
2. Edit the client/job after generation and reopen the invoice; confirm the snapshot is unchanged.
3. Try a second invoice for the same job; confirm explicit confirmation is required and the unbilled amount is never exceeded.
4. Use Save PDF, Share PDF, Print and Email invoice with real apps.
5. Confirm the PDF is A4, has selectable text, payment history and remaining balance, and contains **no colleague names or earnings split**.
6. Confirm the email chooser is pre-filled and that the invoice is **not** marked sent until marked manually.
7. Delete a draft invoice; confirm generated invoices cannot be deleted.

### Backup and restore

1. Export a backup to a chosen folder using the system file picker.
2. Tap **Save to Google Drive**, choose Google Drive in the Android file picker, and confirm the backup file appears in Drive.
3. Change or add records, then tap **Restore from Google Drive**, choose that file and confirm the warning appears first and data returns exactly. Repeat on a second device signed in to the same Google account.
4. Try opening a non-backup or truncated file; confirm it is rejected without changing data.
5. Export CSV and PDF earnings reports through the system picker and open them in external apps.

### GitHub updates

1. Open Settings → Application updates and tap Check for updates; confirm current version, latest release and release notes load when online.
2. Tap Download and install; allow "Install unknown apps" when Android asks.
3. Confirm checksum, package, version and signature checks run and the Android installer opens with a confirmation prompt.
4. Confirm the app does not claim the update is installed before Android confirms it, and that existing data is preserved after installation.
5. Publish a higher stable version tag and confirm the update is detected; publish an older tag and confirm it is ignored; confirm pre-releases are ignored unless the setting is enabled.
