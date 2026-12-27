# Testing history (v1.3.0 and older)

These checks are kept as written at that time. Current status is in [TESTING.md](TESTING.md).

## Staff app, Phase 3 (email sign-in and collected payments)

Database schema v6 (Room migration 5→6 adds `team_payments`). No release. Rules are **not** published to the production project.

### Phase 3 checks

- **Firestore rules tests: 17 pass** on the local Firestore emulator (`firebase/rules-test/rules.test.mjs`). New in Phase 3: account pointer `users/{uid}` (self read/write only, needs membership, no list); collected payments (assigned worker creates own payment or linked negative correction, same job and currency, one-time write, no edits or deletes, workers read and list only own payments, owner reads all, owner marks cash handed over once and cannot change other fields, outsiders refused).
- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 111 tests, 1 skipped live test). New in Phase 3 (`TeamRepositoryIntegrationTest`): email link and sign-in on a new phone restores the same team, member id and assigned jobs; wrong password, session conflict and email already in use are refused; worker records a payment offline, synced payment is not duplicated on retry, a negative correction links to the original, the owner marks cash handed over, the private link stays local, a correction larger than the original is refused, owner cannot record and worker cannot mark handed over; leave warnings count unsynced changes and cash not handed over; a finished job without a payment is flagged. Backup test updated for schema version 6.
- **AndroidTest compile clean** (`:app:compileDebugAndroidTestKotlin`). The migration test now goes v1→v6 and inserts a `team_payments` row after the upgrade.
- **Not verified for Phase 3 (not run):** the instrumented emulator tests were not run locally (CI runs them on the pull request), so the Phase 3 screens (sign-in card, payment and correction dialogs, Cash to collect, leave warnings) were not viewed or run on a device or emulator. Email sign-in against real Firebase Auth was not run (needs Email/Password enabled in Firebase Console and the live rules); the live Firestore test (`FIREBASE_LIVE_TEST=1`) was not run. No physical phone. `firebase/firestore.rules` is not published.

## Staff app, Phase 2 (assigned jobs and worker mode)

Database schema v5 (Room migration 4→5 adds the new `team_jobs` columns). No release. Rules are **not** published to the production project; the live Firebase project still has the older rules.

### Phase 2 checks

- **Firestore rules tests: 14 pass** on the local Firestore emulator (`firebase/rules-test/rules.test.mjs`). New in Phase 2: owner creates/updates jobs with the new fields (time, contact, amount, assigned workers, status); limits on the new fields; owner can set every status; an assigned worker reads the job directly and with the `assignedUids array-contains uid` query, a plain collection list is refused, an unassigned member reads nothing; an assigned worker changes only `status`, `updatedAt`, `serverSeq`, only forward (planned → started → done), and cannot change any other field; the owner edits all fields after the worker finish; an unassigned member cannot change the status; migration of a 1.3.0 team document still passes.
- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 107 tests, 1 skipped live test), including the Phase 2 tests in `TeamRepositoryIntegrationTest`: a worker sees only assigned jobs and the sync result lists new jobs; unassigning removes the job from the worker's phone; worker Start/Finish works offline and reaches the owner; the owner cannot call Start; a worker cannot change the title (forced through the backend); a done job cannot start again; an unassigned member cannot start a job; sync reports new, changed and cancelled jobs once and nothing on an unchanged sync.
- **AndroidTest compile clean** (`:app:compileDebugAndroidTestKotlin`). The migration test now goes v1→v5 and inserts a Phase 2 team job after the upgrade.
- **Not verified for Phase 2 (not run):** the instrumented emulator tests were not run locally (CI runs them on the pull request), so the v1→v5 migration, the worker UI, the owner job editor, the team calendar, reminders and notifications were not viewed or run on a device or emulator. Notifications and reminders were not tested on a real phone. No physical phone. No two real devices against real Firestore. `firebase/firestore.rules` is not published and was tested only in the emulator. Release build not tested.
- **Not covered by tests:** the overlap warning helper (`overlappingWorkerNames`) and the time parsing helper are UI code with no unit test; the real notification channel and POST_NOTIFICATIONS request were not run; the live Firestore test (`FIREBASE_LIVE_TEST=1`) was not run for Phase 2 (live project rules are older).

## Staff app, Phase 1 (team roles and security)

No database schema change (Room schema v4). No release. Rules are **not** published to the production project.

### Phase 1 checks

- **Firestore rules tests: 13 pass** on the local Firestore emulator (`firebase/rules-test/rules.test.mjs`, via `firebase-tools emulators:exec`). They cover: team creation without the invite code in the team document; join by code with the member document and `memberCount + 1` in one commit (a member document alone, or the count alone, is rejected); an existing member cannot raise the count; 50-member limit; wrong code; outsider and signed-out access; `memberCount` decrease by outsider, by a member without leaving, by a member leaving, and by the owner removing a member (a member delete without the count drop is rejected); owner cannot leave; member document updates by the owner only (`jobsRev`); invite code rotation (only the owner; the old code stops working; the private copy must point to an existing code for the team); removed member has no team access; jobs by the owner only; entries by author or owner; migration of a 1.3.0 team document with the same write the app makes. A CI job (`Firestore rules tests (emulator)`) runs them in GitHub Actions.
- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`), including the new Phase 1 team tests (owner-only jobs, invite code only for the owner, rotation stops the old code, removed member loses access) against the in-memory backend, which follows the same rules.
- **Live Firestore test: pass** (`FIREBASE_LIVE_TEST=1`, run on 2026-12-26) with the new create/join/getTeam/rotate/remove protocol.** This ran under the Firebase Console test rules that were active, not under `firebase/firestore.rules`. Test teams were removed afterwards.
- **Instrumented tests compile clean** (`:app:compileDebugAndroidTestKotlin`); they use the in-memory backend and were not run on an emulator for Phase 1 locally (the GitHub workflow runs them on pull requests).
- **Not verified for Phase 1:** `firebase/firestore.rules` is not published to the real project and was not tested against real Firestore (only the emulator); no physical phone; the Team screen changes (owner-only invite card and job buttons) were not viewed on a device; release build not tested.

## v1.3.0: team sharing on Firebase (pre-release)

v1.3.0 (versionCode 12) replaces the Node team server with Firebase (Cloud Firestore + anonymous Firebase Authentication). No database schema or backup change (Room schema v4, backup format v2).

Verified v1.3.0 release asset: `work-log-1.3.0.apk`, 11,892,346 bytes, SHA-256 `36f62d3b79a9a4e3092ce70ffcf1fd2f1ef79b3f1dfd09526fd5c34f64ee3d4b` (matches the `.sha256` asset), package `com.worklog.app`, versionCode `12`, versionName `1.3.0`, signing certificate SHA-256 `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`. Built and published as a pre-release by the tag-driven workflow ([run 51971845862](https://github.com/Litas-dev/work-log-android/actions/runs/51971845862)) on 2026-12-26. The unit job, the emulator job (11 instrumented tests) and the release job all passed on the first attempt. The downloaded APK was checked with `aapt` and `apksigner`, and the download page serves the same file and checksum at https://work-log-download-bb4b47.freebuff.site.

### v1.3.0 source checks

- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`), including 7 `TeamRepositoryIntegrationTest` tests against the in-memory backend (same rules as Firestore) and the `FirebaseLiveTest` skipped unless `FIREBASE_LIVE_TEST=1`.
- **Live Firestore test: pass** (`FIREBASE_LIVE_TEST=1 ./gradlew :app:testDebugUnitTest --tests '*FirebaseLiveTest*'`). This ran the real Firebase project `kostas-coding-ai`: anonymous sign-in, create team, join with invite code, share a job, add and edit a work entry, rotate the invite code, remove a member and get UNAUTHORIZED at the next sync. It ran under the Firebase Console test rules that were active on 2026-12-26, not under `firebase/firestore.rules`. Each run leaves a test team in Firestore.
- **Instrumented tests compile clean** (`:app:compileDebugAndroidTestKotlin`); `TeamScreenInstrumentedTest` now uses the in-memory backend and needs no server.
- **Not verified for v1.3.0:** `firebase/firestore.rules` is not published or tested (no Firebase CLI or console access from the build machine); the instrumented tests were not run on an emulator for this change; no physical phone and no two real phones in one team; release-build team sync; Cloud Storage and team photos (Storage is not enabled in the project).

## v1.2.2 (history): pre-release and NOT acceptance-ready

v1.2.2 (versionCode 11) fixes dropdown menus so they open directly under their field instead of below the helper text. There is no database schema or backup change (Room schema v4, backup format v2). It includes all v1.2.1 changes (Russian language, language dropdowns in setup, Settings and invoices, and invoice editing before sending) and all v1.2.0 changes. The automated tests pass, but real-device acceptance checks are still pending, so v1.2.2 is a pre-release and not the accepted production build.

### v1.2.2 source checks

- **99 JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`).
- **2 Node.js server tests: pass** (`node --test server/test/server.test.mjs`).
- **Instrumented tests compile clean** (`:app:compileDebugAndroidTestKotlin`, 11 tests). They run on an Android emulator in the tag-driven release workflow.
- **Not verified for v1.2.2:** the dropdown position on a physical phone (the menu now anchors to the field box, not to the field plus helper text), a physical phone in general, the Russian layout on a small screen, the invoice edit flow on a real device, a real HTTPS team server, two phones in one team, real camera and gallery apps, the real fingerprint/PIN prompt and release-build team sync.

Verified v1.2.2 release asset: `work-log-1.2.2.apk`, 11,894,322 bytes, SHA-256 `5f4966fca3ead79915a5b610e6bee3eb012b7ac03e6e16c665b71646c9162ae0` (matches the `.sha256` asset), package `com.worklog.app`, versionCode `11`, versionName `1.2.2`, signing certificate SHA-256 `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`. Built and published as a pre-release by the tag-driven workflow ([run 51964556267](https://github.com/Litas-dev/work-log-android/actions/runs/51964556267)) on 2026-12-26. The unit job (99 unit tests plus the 2 Node server tests), the emulator job (11 instrumented tests) and the release job all passed on the first attempt. The downloaded APK was checked with `aapt` and `apksigner`.

### v1.2.1 source checks

- **99 JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`), including 3 new `RepositoryWorkflowTest` invoice edit tests (single-job edit rebuilds line items, VAT, snapshots and job billing; VAT recalculation; combined invoice edit, sent-invoice block and validation), three-language resource parity (keys, placeholders, Lithuanian diacritics, Cyrillic text) and Russian backup, CSV and PDF tests.
- **2 Node.js server tests: pass** (`node --test server/test/server.test.mjs`).
- **11 instrumented tests: pass** on the Android 14 emulator in the tag-driven release workflow (rerun of the failed emulator job; the first run had one flaky `TeamScreenInstrumentedTest` failure on periodic team sync scheduling). The Russian PDF, email and backup checks and the onboarding dropdown UI journey passed.
- **Not verified for v1.2.1:** a physical phone, the Russian layout on a small screen, the invoice edit flow on a real device, a real HTTPS team server, two phones in one team, real camera and gallery apps, the real fingerprint/PIN prompt and release-build team sync.

Verified v1.2.1 release asset: `work-log-1.2.1.apk`, 11,894,329 bytes, SHA-256 `f0c185e630e5319e9cb41cc4e105062f270937c91d3d344e47e03ffa2a71abf0` (matches the `.sha256` asset), package `com.worklog.app`, versionCode `10`, versionName `1.2.1`, signing certificate SHA-256 `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`. Built and published as a pre-release by the tag-driven workflow ([run 51960813125](https://github.com/Litas-dev/work-log-android/actions/runs/51960813125), attempt 2) on 2026-12-26. The unit job (99 unit tests plus the 2 Node server tests) passed in the first attempt; the emulator job passed on rerun, then the release job built and signed the APK. The downloaded APK was checked with `aapt` and `apksigner`.

### v1.2.0 source checks

- **94 JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`), including 16 new `NewFeaturesRepositoryTest` tests (VAT added on top and never split, mileage and allowance, repeating job copies and stop, one invoice for several jobs and payment sharing, client insights, mixed VAT rates, distance unit conversion, earnings report tax section, backup round trip of v2 data).
- **2 Node.js server tests: pass** (`node --test server/test/server.test.mjs`).
- **11 instrumented tests: pass** on an Android 15 (API 35) x86_64 emulator (`:app:connectedDebugAndroidTest`, 0 failed), including the v1→v4 database upgrade, format v2 backup round trip, the full UI journey, PDF, the Team screen with background sync, and the live GitHub update check.
- **Checked by eye on the emulator (light mode):** Home, Jobs list and Week planner, job details, job form (top fields, VAT toggle, More options with miles driven), client page with contact buttons and the one-invoice shortcut, One invoice screen, invoice details and preview with subtotal/VAT, Record payment dialog, Settings Tax and mileage card, and the Earnings overview Tax section.
- **Not verified:** a physical phone, a real HTTPS team server, two phones in one team, camera and gallery photo flows with real photo apps, the phone's real fingerprint/PIN prompt, and release-build team sync.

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
