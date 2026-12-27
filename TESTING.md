# Testing and release status

## v1.4.4: days off (pre-release)

versionCode 17, versionName 1.4.4. Room schema v8 (migration 7→8 adds `team_days_off`). Rules are **not** published to the production project yet. Publish `firebase/firestore.rules` in Firebase Console before you use days off in a team.

- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 134 tests, 0 failures, 1 skipped = live test; without the Firebase emulators 9 are skipped = 8 emulator tests + 1 live test). New in `TeamRepositoryIntegrationTest`: `workerDaysOffReachTheOwner_andRemovalLeavesBothPhones` (offline marking, marking the same day adds no row, the owner sees the days with the worker's name, removal syncs to both phones, the owner cannot mark a day off, the backend refuses owner writes and stores the worker's own member id and name) and `leavingTeamRemovesDaysOffToo` (a member who leaves loses the rows on their phone, and the owner's next sync drops that member's days off). New in `TeamJobBridgeTest`: `ownerWarningNamesAssignedWorkersWhoAreOffOnTheJobDate` (the day-off warning helper: selected workers only, other dates ignored, removed days ignored, removed and pending people ignored). `BackupServiceTest` expects schema version 8.
- **Firestore rules tests: 24 pass** on the local Firestore emulator (`firebase/rules-test/rules.test.mjs`). New: a worker checks the missing document, creates own day off, and bad shapes are refused (wrong id field, another member id, non-boolean deleted, bad date, extra field, sequence step over 1000); the owner reads one and lists all days off but cannot create; a worker reads own days and must filter the list query by `memberId`, cannot read another worker's day; another worker and the owner cannot change a day; the member, day and name never change, timestamps and sequence must rise, removal is a soft delete and the same day can be marked again; nobody deletes the document; outsiders and signed-out users are refused; a pending requester cannot read or write days off.
- **End-to-end Firebase test: 8 pass** (`FirebaseEmulatorTest`, real `FirebaseTeamApi` + `TeamRepository` with the Auth and Firestore emulators and the real rules). New: `workerDaysOffReachTheOwnerAndRemovalLeavesBothPhones` — offline marking of two days, repeated mark adds no row, the owner sees both days after sync, removal reaches the owner and stays on the worker phone, owner cannot mark a day off.
- **AndroidTest compile clean** (`:app:compileDebugAndroidTestKotlin`). The migration test now goes v1→v8 and inserts a `team_days_off` row after the upgrade; `TeamScreenInstrumentedTest` clears the new table. Instrumented tests were not run locally (no Android system image on this machine).
- **Tag release workflow:** `v1.4.4` runs the unit tests, Firestore rules tests and the Android 14 emulator instrumented tests, then builds, signs and publishes the pre-release APK (the same workflow as v1.4.3). The download page shows 1.4.4 and serves `/download/work-log-1.4.4.apk` through the site mirror with the same size and SHA-256 as the GitHub release asset.
- **Not viewed on a device or emulator:** the worker Days off tab (three bottom tabs, "Add a day off" date picker limited to today and future dates, list and Remove, offline banner) and the owner day-off warning in the team job dialog and the owner job form. **Not run:** the live Firebase test (`FIREBASE_LIVE_TEST=1`). `firebase/firestore.rules` is not published; days off need the new rules published in Firebase Console, rules and app together.

## v1.4.3: English-only invoices and update download

versionCode 16, versionName 1.4.3. No database schema change (Room schema v7).

- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 130 tests, 0 failures, 8 skipped without emulators = 7 emulator tests + 1 live test). New `InvoiceEnglishTest`: a new invoice stores `en`, and an invoice with a legacy stored `ru` language sends the English email subject and body even from a Russian context. Repository, backup and invoice workflow tests are updated for the English-only invoice inputs and labels. New `ReleaseSelectorTest` cases cover the download URL order (release asset first, download-page mirror second) and skip the mirror for invalid or unknown asset names.
- **AndroidTest compile clean** (`:app:compileDebugAndroidTestKotlin`). The invoice PDF, messaging, UI and backup instrumented tests now check that invoices stay English with a legacy stored language and a Russian app context. Instrumented tests were not run locally (no Android system image on this machine); the tag `v1.4.3` release workflow runs them on an Android 14 emulator before it builds the APK.
- **Download page and mirror:** the download page serves `/download/work-log-1.4.3.apk` from the preview and production sites, and the file size and SHA-256 match the GitHub release asset. The in-app retry and mirror fallback are covered by the selector tests only; the app download was not run on a phone.
- **Not viewed on a device by hand:** the invoice screens without the language picker and the in-app update download.

## v1.4.2: join approval

- **Firestore rules tests: 22 pass** on the local Firestore emulator (`firebase/rules-test/rules.test.mjs`). New in this change: a join creates only a pending member document with `pendingCount + 1` (the old direct-join shape without `status`, and a direct `status = active`, are refused); a pending requester reads only the team document and the own member document and is refused the members list, jobs, entries and payments; a pending requester cannot accept or decline, and an outsider cannot accept or decline; only the owner accepts (status active, `memberCount + 1`, `pendingCount - 1`, atomic), declines (`pendingCount - 1` with the request removed) and removes a pending request; the requester cancels only their own request; the 50 limit counts active members plus requests; a legacy active member (no status field) keeps full access.
- **End-to-end Firebase test: 7 pass** (`FirebaseEmulatorTest`, real `FirebaseTeamApi` + `TeamRepository` with the Auth and Firestore emulators and the real rules). New: `joinRequestNeedsOwnerApproval` — pending join, no team data and no alerts while waiting, owner sees the request, decline clears the phone and reports `REQUEST_DECLINED`, the same account asks again (same user id and email), a new phone signs in while pending, owner accepts, and the assigned job reaches the worker.
- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 127 tests, 0 failures, 8 skipped without emulators = 7 emulator tests + 1 live test). New integration tests in `TeamRepositoryIntegrationTest`: `newMemberWaitsForApproval_andDeclinedRequestClearsThePhone` (pending join gets no data, a pending requester cannot accept or decline, decline clears the phone, a linked email account is kept for the next request, new-phone sign-in while pending, accept then job sync) and `pendingRequesterCanCancel_theRequestAndAskAgain` (requester cancels, the owner sees no request, the code works again, the owner can accept).
- **Instrumented tests: pass on the Android 14 emulator in CI** (13 tests, not run locally: no Android system image on this machine), including the updated `TeamScreenInstrumentedTest` (pending waiting screen, decline then re-request, owner Accept).
- **Not viewed on a device by hand:** the pending waiting screen and the owner requests card (the CI instrumented test runs them on an Android 14 emulator). **Not run:** the live Firebase test (`FIREBASE_LIVE_TEST=1`). `firebase/firestore.rules` is not published. The app UI for join approval needs the new rules published in Firebase Console; rules and app must go live together.

## v1.4.0: staff app

versionCode 13, Room schema v6.

- **End-to-end Firebase test: 6 pass** (`FirebaseEmulatorTest`). It runs the real `FirebaseTeamApi` and `TeamRepository` against the Firebase Auth and Firestore emulators with the real `firestore.rules`: team lifecycle, payment-only sync, offline payment with correction, 25 jobs with entries, payments and corrections in one sync, a job taken away while the worker is offline, email sign-in on a new phone and a new team with the same account, and a rejected API key or closed rules that must not delete data. All 6 failed on the code before v1.4.0. It runs in CI. Run it locally:

  ```
  cd firebase
  npx firebase-tools@14 emulators:exec --only auth,firestore --project demo-worklog \
    "cd .. && ./gradlew :app:testDebugUnitTest --tests '*FirebaseEmulatorTest*'"
  ```

- **Instrumented tests: 11 pass** on a local Android 14 emulator. The owner and worker screens of the staff app (Cash to collect, sign-in, job, payment, calendar, settings) were viewed on the emulator in English, light theme.
- **Firestore rules tests: 17 pass.** Added: limits for the sync counter and corrections, and payments after a changed assignment.
- **Not verified:** the live Firebase project (published rules, Email/Password sign-in, restricted key, reset email) and a physical phone.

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

## Current status: v1.2.2 is a pre-release and NOT acceptance-ready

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

## Automated tests

### JVM and Robolectric (99 tests)

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest
```

Reports: `app/build/reports/tests/testDebugUnitTest/index.html`.

| Test class | Covers |
| --- | --- |
| `FinancialCalculatorTest` | Job totals, 100% validation, largest-remainder earnings allocation, payment and invoice status rules including overpayment, overdue and draft behaviour. |
| `RepositoryWorkflowTest` | End-to-end Room workflows with an in-memory database: job create/edit/duplicate/delete, invalid inputs rejected atomically, multi-worker splits, payment partial/full/overpayment/duplicate/edit/delete, invoice numbering, items, staged invoices, snapshots, privacy, status transitions, currency lock, settings validation and invoice editing before sending (single-job and combined, VAT recalculation, snapshots, job billing, sent-invoice block, validation). |
| `ResourceParityTest` | Every `R.string` key exists in English, Lithuanian and Russian with matching placeholders, key screens differ between languages, Lithuanian diacritics and Russian Cyrillic text survive, language tags normalise to en/lt/ru, and money/number/date formatting is locale-aware. |
| `BackupServiceTest` | Backup/restore round trip across all tables and preferences, replacement of existing data, rejection of malformed files, unsupported format versions, invalid percentages, wrong earnings, broken foreign keys and inconsistent invoices. |
| `CsvExporterTest` | CSV escaping and report content. |
| `PdfTextLayoutTest` | PDF text wrapping, line breaking and layout helpers for English, Lithuanian and Russian. |
| `ReleaseSelectorTest` | Semantic version ordering, prerelease and draft filtering, newer-only selection, APK asset preference, checksum parsing and constant-time comparison. |
| `DemoDataServiceTest` | Demo data load fills blank business fields and creates demo clients, colleagues, jobs, payments and invoices; removal deletes only tracked demo rows, keeps real records, keeps a demo client still used by a real job, and clears demo-filled business fields only when unchanged. |
| `NewFeaturesRepositoryTest` | Repeating jobs (copies two weeks ahead, missed dates skipped, month-end dates, stop repeating keeps finished and paid visits), VAT (added on top, never split, not added when not registered, mixed rates), mileage and unit conversion on saved jobs, one invoice for several jobs (lines, earlier payments, payment sharing, rejection rules), client insights, earnings tax section and backup round trip of v2 data. |
| `SmartHelpersTest` | Next steps on Home, job suggestions from earlier jobs and rate choice. |
| `TeamRepositoryIntegrationTest` | Team flows against the in-memory backend (same rules as Firestore) with two separate databases: isolation, roles, conflicts, entry immutability, refresh-token rotation, dropped Node-server sessions and deleted-job tombstones. `FirebaseLiveTest` runs the same lifecycle against the real Firestore project when `FIREBASE_LIVE_TEST=1`. |

Robolectric tests pin `@Config(sdk = [34])` and use Android resources with an in-memory Room database.

### Instrumented tests on an Android emulator (11 tests)

These run against the real debug app package (`com.worklog.app.debug`), real Room/SQLite files, real Android PDF rendering, real intents and the live GitHub Releases API.

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:installDebug :app:installDebugAndroidTest
# Required by the live update test: grant before the instrumentation process starts.
adb shell appops set com.worklog.app.debug REQUEST_INSTALL_PACKAGES allow
adb shell am instrument -w -r com.worklog.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

A successful run ends with `OK (11 tests)`.

| Test file | Tests | Covers |
| --- | --- | --- |
| `DemoDataAndNavigationInstrumentedTest` | 1 | Real `MainActivity`: bottom tabs always open the selected screen (Dashboard never reopens Settings after switching tabs), Settings → Demo data loads demo records that appear on Dashboard and Jobs, and Remove demo data (with confirmation) deletes them so Dashboard and Jobs are empty again. |
| `WorkLogUiEndToEndInstrumentedTest` | 1 | Real `MainActivity` + ViewModel + Room + DataStore journey entered entirely through the UI: onboarding → business settings → client → colleague (50%) → job (4h × GBP 30 + GBP 10 = GBP 130, split 50/50 = GBP 65 each) → mark completed → partial payment GBP 30 → invoice created while the app is English (invoices stay English) → mark sent → dashboard totals (GBP 130 / 65 / 65 / 30 / 100 outstanding, 1 unpaid invoice) → tap Continue on onboarding in English → switch the app language to Russian and then to Lithuanian via the Settings dropdown → close and restart activity → data and language persist. |
| `NativePdfInstrumentedTest` | 2 | Native PDF invoices are always English: `%PDF-` header, A4 page size, PDFBox text extraction, English labels, dates and money, selectable text, `PdfRenderer` page smoke rendering/header coverage, and **no colleague names, earnings or 50% split**. An invoice with Russian job text, long Russian notes and a legacy stored `ru` language stays English (Cyrillic notes and payment instructions render, multi-page, header on later pages) even from a Russian context. Earnings report PDF in all three languages includes worker sections. |
| `DatabaseBackupAndMigrationInstrumentedTest` | 3 | Real SQLite database close/reopen persistence; format v2 backup JSON round trip through the real app, tamper rejection and unsupported format version rejection; manual v1→v4 Room migration with existing rows preserved and defaults applied (old jobs get no series, zero VAT and zero distance). |
| `TeamScreenInstrumentedTest` | 1 | Real Team screen on the emulator with the in-memory backend (no server, no network): create a team, add a shared job and work entry, a second member joins and sees the data, **Sync now**, then the WorkManager worker pulls new work while the Team screen is closed; periodic sync `team_sync` is scheduled. |
| `UpdateManagerLiveInstrumentedTest` | 1 | Live GitHub check against the latest published release: default stable check never returns a pre-release; opt-in pre-release check finds the latest release and its APK; downloads the real APK, compares its SHA-256 with the release checksum; accepts real package/version/signer and rejects wrong package, same/older version, wrong signer and invalid APK; installer intent resolves and the FileProvider URI can be read. |
| `InvoiceMessagingAndPrintInstrumentedTest` | 2 | Email and share intents resolve (test-only `FakeEmailActivity`), attachment URI is readable and byte-equal to the PDF, email subject/body are English even for an invoice with a legacy stored `ru` language and a Russian app context; `InvoicePrintAdapter` writes the exact PDF bytes and the expected document info. |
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
| Room schema, DAO workflows, v1→v4 migrations, SQLite persistence | Yes | **Tested** (JVM Robolectric + instrumented on emulator) | Not tested on physical device |
| Backup/restore validation and transactional replace | Yes | **Tested** (JVM + instrumented round trip/tamper/version rejection) | SAF picker UI flow and Google Drive save/restore not verified |
| Team sharing: team create/join, invite rotation, member removal, shared jobs, work entries, offline sync, team isolation | Yes (Firestore + app code; rules in `firebase/firestore.rules`) | **Partial** (7 JVM integration tests against the in-memory backend, 1 live Firestore test under the console test rules, 1 emulator UI + WorkManager test) | Live Firestore lifecycle verified with the console test rules; `firebase/firestore.rules` not published or tested, no two real phones, no release-build sync |
| Repeating jobs (weekly, every 2 weeks, monthly; planned visits 2 weeks ahead; stop repeating) | Yes | **Tested** (JVM repository tests: copies, missed dates, month-end, stop keeps finished/paid visits) | Repeat picker and Stop repeating dialog not exercised on the emulator; not tested on physical device |
| One invoice for several unpaid jobs + payment sharing | Yes | **Partial** (JVM repository tests for totals, items, earlier payments, payment sharing and rejection rules; created and viewed on the emulator by hand; VAT subtotal checked by eye) | Not tested on physical device |
| Week planner (List / Week switch, add job on a day) | Yes | **Partial** (Week view with demo data viewed on the emulator; day "+" pre-fills the job date in code; no automated UI test) | Not tested on physical device |
| Client page (owed, paid, usual rate, pay days, contact buttons, one invoice shortcut) | Yes | **Partial** (insights tested in JVM; page, contact buttons and shortcut viewed on the emulator; call/text/email/directions intents not automated) | Not tested on physical device |
| VAT (optional; job toggle; invoice subtotal, VAT and VAT number; tax totals) | Yes | **Partial** (JVM tests for VAT maths, invoices, earnings, CSV and backup; tax card, job form and invoice preview viewed on the emulator; VAT line in the invoice PDF not asserted by a PDF text test) | Not tested on physical device or paper |
| Mileage (distance per job, mi/km, rate, allowance) | Yes | **Partial** (JVM tests for storage, validation, unit conversion, allowance and report data; settings card, job form and Earnings tax section viewed on the emulator) | Not tested on physical device |
| Job photos (before/after, camera or gallery) | Yes | **Partial** (storage, scaling and FileProvider code reviewed; photo section not exercised on the emulator) | Camera, gallery and real photo files not verified |
| App lock (fingerprint, face or phone screen lock; hides recent-apps preview; neutral reminders) | Yes | **Partial** (BiometricPrompt wiring and source review only; no automated test; prompt not triggered because the emulator AVD has no enrolled screen lock) | Real fingerprint, face, PIN and pattern flows not verified on a physical device |
| Save to / restore from Google Drive (via Android file picker) | Yes | **Partial** (same backup service and SAF launchers are tested; Drive picker flow not automated) | Real Google Drive account and cross-device restore not verified |
| Jobs, clients, colleagues, earnings, payments UI | Yes | **Tested** (Compose E2E journey on API 34 emulator) | Not tested on physical device; layout/accessibility not reviewed |
| Invoice creation, numbering, snapshots, statuses, privacy | Yes | **Tested** (JVM + UI E2E + PDF privacy assertions) | Not tested on physical device |
| Invoice additional expenses line (QTY 1, RATE = expense amount) | Yes | **Partial** (JVM test checks saved quantity 1 and rate = expense amount; invoice preview/PDF layout not visually checked) | Not checked on physical device or paper |
| Native A4 PDF invoice, EN/LT text, selectable text, multi-page, diacritics | Yes | **Tested** (PDFBox text extraction + `PdfRenderer` on emulator) | Not visually reviewed on physical device or paper |
| Earnings report PDF | Yes | **Partial** (emulator PDFBox in EN/LT for worker sections; the new VAT/mileage Tax block is not asserted by a PDF text test) | Not tested on physical device |
| Earnings CSV export | Yes | **Tested** (JVM `CsvExporterTest`) | SAF save flow not verified |
| Email invoice | Yes | **Partial** (intent extras/attachment bytes tested; no real email app delivery) | Not verified with a real email client |
| Share invoice PDF | Yes | **Partial** (share intent resolves; attachment readable) | Not verified with real share targets |
| Print invoice | Yes | **Partial** (`PrintDocumentAdapter` output bytes verified; system print UI not exercised) | System print dialog not verified |
| Save invoice PDF via SAF | Yes | **Partial** (PDF bytes tested; document creation UI not automated) | SAF picker not verified |
| Language switch, persistence, English-only invoices | Yes | **Tested** (UI E2E + resource parity + `InvoiceEnglishTest` + PDF/email tests) | Physical-device layout/locale edge cases not reviewed |
| GitHub update check, prerelease filtering, download, SHA-256/package/version/signature verification | Yes | **Tested** (JVM selector tests + live GitHub instrumented test) | Full install over an older installed release not tested |
| Android package installer hand-off | Yes | **Partial** (installer intent resolves, FileProvider bytes readable; confirmation screen not automated) | Real installer confirmation not verified |
| Release signing, checksum, tag-driven release workflow | Yes | **Tested** (tag `v1.0.4` run [51570605913](https://github.com/Litas-dev/work-log-android/actions/runs/51570605913) passed unit + emulator tests, built and signed the APK, verified signature, uploaded APK + SHA-256; downloaded asset SHA-256, package, versionCode 5/versionName 1.0.4 and certificate verified) | Signed release not installed/tested on a physical device yet |
| Tag-driven releases gated by emulator tests | Yes | **Tested** (v1.0.4 release job ran only after the Unit and emulator tests reusable workflow passed) | No physical-device update-install test yet |

## Manual device checklist (required before promoting a pre-release)

These items still need a real Android phone (ideally API 26/29/34+) and are the reason the app remains a pre-release.

### Install and offline use

1. Install the signed APK after enabling install from the browser/file manager.
2. Turn on airplane mode and confirm first launch, onboarding language choice and all screens work.
3. Force-stop and reopen; confirm language, settings and records persist.

### Language and layout

1. Complete onboarding in English, switch to Lietuvių and then to Русский from the Settings language dropdown; confirm every tab, dialog, validation message, empty state and button updates without clipped text.
2. Check long Lithuanian and Russian labels on a small phone, in landscape and with large font sizes.
3. With the app in Lithuanian, start a new invoice and confirm there is no invoice language picker. Create the invoice with notes and payment instructions, then open the preview, PDF and email and confirm the labels, dates, numbers and money are in English. Switch the app to English and repeat; confirm invoices stay English.
4. Confirm Lithuanian characters (ą, č, ę, ė, į, š, ų, ū, ž) and Russian Cyrillic (а–я, ё, й) render in UI, PDF and email. (PDF and email strings are already verified on the emulator.)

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

### v1.2.0 additions

1. **Repeating jobs:** create a job with Repeat → Every week; confirm planned visits appear up to 2 weeks ahead, editing or deleting one visit does not break the others, and Stop repeating removes only untouched planned visits. Check a monthly job on day 29–31 across a short month.
2. **One invoice for several jobs:** finish two unpaid jobs for one client, open the client page, tap One invoice for unpaid jobs, untick one job and confirm the total follows; create the invoice and record one payment; confirm the payment shows on the jobs, oldest first, and a job on an invoice cannot be deleted or invoiced again.
3. **Week planner:** switch Jobs to Week, move to previous/next week, tap "+" on a day and confirm the new job form opens with that date (future dates start as Scheduled). Open Jobs from a Home figure with a filter and confirm the list (not the week) opens with the filter.
4. **Client page:** check Owed now, Paid so far, usual rate and usual payment time; test Call, Text, Email and Directions on a small phone and confirm the buttons wrap and do not cut their labels.
5. **VAT:** turn on I am VAT registered, add VAT number and rate, add VAT to a job; confirm the job total, invoice preview and PDF show subtotal, VAT and VAT number, and worker shares do not include VAT. Check that a combined invoice with different VAT rates shows just "VAT" without a percentage.
6. **Mileage:** add miles to a job, switch Miles ↔ Kilometres in Tax and mileage and confirm old job distances convert; check the Earnings screen, CSV and PDF Tax section.
7. **Photos:** on a job, take a before photo with the real camera app and pick an after photo from the gallery; open and delete a photo; delete the job and confirm the photos disappear. Confirm photos are not in the backup file.
8. **App lock:** set a phone screen lock first, turn the app lock on and restart the app; confirm the fingerprint/PIN prompt appears, Back returns to the home screen, the app preview is hidden in recent apps, and returning after more than a minute asks again. Confirm reminders show only neutral text while the lock is on, and that turning the lock on does not lock the current session.
9. **Upgrade:** install 1.1.1, add data, then install 1.2.0 over it; confirm all data stays and the database upgrades automatically.

### v1.2.1 additions

1. **Russian language:** open Settings → Language, pick Русский from the dropdown; confirm all screens, dialogs, errors and empty states are Russian, and that an invoice PDF, earnings report PDF, CSV export and email text in Russian show Cyrillic text. Switch back to English and Lietuvių and confirm the change applies at once.
2. **Onboarding language dropdown:** fresh install shows a language dropdown and a Continue button; pick each language and confirm the onboarding text follows, then continue.
3. **Edit invoice:** create an invoice for a completed job (draft or ready), tap Edit invoice and change the date, due date, amount, language, notes and payment instructions; save and confirm the invoice detail, preview, PDF and the job's billed amount show the new values. Edit a combined invoice and confirm the amount is read-only while dates, language, notes and instructions can change. Record a payment, edit again and confirm payments and the balance stay. Mark the invoice sent and confirm the Edit button is gone and a note explains that sent invoices cannot be edited.
4. **Upgrade:** install 1.2.0, add data, then install 1.2.1 over it; confirm all data stays.

### v1.2.2 additions

1. **Dropdown position:** in Settings → Language, open the dropdown and confirm the menu starts directly under the field border, not under the helper text. Check the same on onboarding, invoice language, currency, date format, client, colleague, job, status, repeat and payment dropdowns, in light and dark mode and in all three languages.
2. **Upgrade:** install 1.2.1, add data, then install 1.2.2 over it; confirm all data stays.
