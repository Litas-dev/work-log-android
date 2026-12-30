# Testing and release status

Current status is the v1.6.0 section, the v1.5.0 section and the v1.4.4 section below, plus the Feature status matrix near the end. Notes for older versions stay as written at that time. Checks for v1.3.0 and older are in [TESTING_HISTORY.md](TESTING_HISTORY.md).

## v1.6.0: Google Play build and account deletion (unreleased)

versionCode 19, versionName 1.6.0. No database schema change (Room schema v8). No Firestore rules change: the v1.5.0 rules stay live. Not tagged or released; v1.5.0 stays the latest published pre-release. `GOOGLE_PLAY.md` has the Play Console steps, store text and phone checklist.

- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 146 tests, 0 failures, 13 skipped locally = 12 Firebase emulator tests + 1 live test; 133 run and pass). New in `TeamRepositoryIntegrationTest`: `ownerDeletesAccount_teamAndSignInGo_privateDataStays` (wrong password returns `BAD_CREDENTIALS` and keeps the team and the store; right password deletes the team, invite code, account and pointers and clears the phone's shared tables; sign-in fails afterwards), `workerDeletesAccount_teamStays_accountAndSignInGo` (wrong password keeps membership; right password removes membership, pointer, account and phone copy, the owner still syncs, the team stays), `anonymousOwnerDeletesAccount_withoutPassword`, `pendingRequesterDeletesAccount_requestAndAccountGo` (a pending requester deletes the account; the request goes and the invite code works for a new account) and `teamlessEmailAccountDeletesAccount_afterTeamIsGone` (after the owner deletes the team, a wrong password keeps the teamless account, the right password deletes it and sign-in fails; a `NO_TEAM` sign-in remembers the account and can delete it).
- **Firebase emulator tests: 12 pass locally** (`FirebaseEmulatorTest`, Auth and Firestore emulators with the real rules; the CI grep now expects `tests="12"`). `accountDeletionRemovesTeamOrMembershipAndSignIn` checks wrong-password refusal for worker and owner, worker delete (membership gone, owner still syncs, sign-in fails), owner delete (team and invite code gone, invite and sign-in refused) and anonymous owner delete without a password. `pendingAndTeamlessAccountDeletion` checks a pending requester deleting the account (the owner's list drops the request and the invite code still works), the owner deleting the team and then the teamless email account (wrong password keeps it), and a `NO_TEAM` sign-in on a new phone remembering the account for deletion.
- **Play build checks (local):** `:app:assemblePlay`, `:app:compileDebugAndroidTestKotlin` and the signed `:app:bundlePlay` pass. Merged manifest `app/build/intermediates/merged_manifests/play/processPlayManifest/AndroidManifest.xml`: 0 matches for `REQUEST_INSTALL_PACKAGES`, package `com.worklog.app`, versionCode 19, versionName 1.6.0. `BuildConfig.SELF_UPDATE_SUPPORTED` = `false` (play) and `true` (debug). The Play AAB `app/build/outputs/bundle/play/app-play.aab` (about 11.2 MB) passes `jarsigner -verify` (`jar verified`; signer SHA-256 `9F:0C:5C:…:DA:BB`, the release upload key). `zipalign -c -P 16 -v 4` passes on the Play APK: the 8 AndroidX native libraries are 16 KB page-size aligned. CI has a new "Check the Google Play build" step with the manifest and `BuildConfig` checks.
- **Release workflow:** builds `:app:assembleRelease :app:bundlePlay`; checks the AAB with `jarsigner`, checks the Play manifest, and uploads the artifact `work-log-<version>-play-aab`. The signed `:app:bundlePlay` was run locally with the release keystore; the workflow job itself runs in CI on the v1.6.0 tag (not tagged yet).
- **Public pages:** `/privacy` and `/delete-account` are added to the download site, with footer links on all three pages. They were deployed to preview and production and return HTTP 200.
- **Not viewed on a device or emulator:** the new "Delete account" cards, the delete-account dialogs and the Play build's Settings/About screen. The Play build was not installed, not run, and not uploaded to Google Play; no AAB upload, no Play signing, no Firebase Play SHA-1 restriction and no store screenshots yet. The live Firebase project was not used for account deletion (`FIREBASE_LIVE_TEST=1` not run).

## v1.5.0: team data privacy notice and owner delete (pre-release)

versionCode 18, versionName 1.5.0. No database schema change (Room schema v8). The `firebase/firestore.rules` from this version (610 lines, SHA-256 starts `f594ea0f423fead4`) are **live** in the production project `kostas-coding-ai` (published 2026-12-28) and replace the v1.4.4 rules (554 lines). The app is published as a pre-release (tag `v1.5.0`, release workflow run 52307447463); it is not promoted yet. The app deletes a missing job document as the owner-delete rules check; the v1.4.4 rules refuse that delete, so with old rules the wipe stops before any team data or the account pointer changes and shows an error that the Firestore rules must be published. The new rules refuse an owner accept that leaves `inviteCode` in the member document; the new app clears the invite code on join and on accept. With the new rules live, an owner still on 1.4.4 cannot accept a request from a 1.4.4 phone: update the owner phone first, or decline the request and let the person ask again from the new app.

- **Firestore rules tests: 29 pass** on the local Firestore emulator (`firebase/rules-test/rules.test.mjs`). Owner-delete tests: the owner erases jobs (including a removed job with a client phone number), entries, payments, days off, the invite code, the owner-only invite copy, the owner membership, the team document and the owner's pointer, and an admin read confirms nothing is left; workers and outsiders cannot delete any team data; the owner cannot delete the team while the owner membership stays, while another member exists or while a join request is open; the owner deletes a full batch of 50 job documents in one commit (the app's delete batch size); deleting a missing job document is allowed for the owner and refused for a worker, and the owner's `users/{uid}` pointer stays until the final commit. Invite-code tests: the joiner clears the code from the pending document at once; accepting without clearing the code is refused; the owner or the member can clear `inviteCode` from an older member document, no other field can change, and nobody else can clear it. Existing tests expect the owner to be able to hard-delete jobs, entries, payments, days off and the own `users/{uid}` pointer, while workers still cannot.
- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 139 tests, 0 failures, 1 skipped = live test; without the Firebase emulators 11 are skipped = 10 emulator tests + 1 live test). New in `TeamRepositoryIntegrationTest`: `ownerDeletesTeamData_andRemovedJobsAndPhonesLeaveTheServer` (a configured team with a removed job with client phone, a live job, an entry, a payment and a day off; a worker cannot delete the team; the owner deletes it; the server team, invite, jobs, entries, payments and days off are gone; the owner phone clears its shared tables and keeps the linked email for the next team; the worker's next sync reports `UNAUTHORIZED` and clears the worker phone) and `inviteCodeIsClearedFromMemberDocuments` (a join request keeps no code; accepting clears the code; the owner refresh and sync and the member refresh and sync clear an older stored code). New in `TeamJobBridgeTest`: `ownerDeletesTeam_ownJobsLoseTheSharedLink` (the owner's own job linked to a shared job stays private on the phone and loses its `teamJobId` link when the owner deletes the team).
- **End-to-end Firebase tests: 10 pass** (`FirebaseEmulatorTest`, real `FirebaseTeamApi` + `TeamRepository` with the Auth and Firestore emulators and the real rules). New: `ownerDeletesTeamData_andEveryPhoneClearsTheSharedCopy` (link email, removed job with client phone, live job with entry, payment and day off; worker delete is refused; owner delete succeeds; both phones clear; old invite code stops working; email sign-in returns `NO_TEAM`; the owner creates a new team with the same linked account) and `inviteCodeNeverStaysInMemberDocuments` (the pending and accepted member documents have no `inviteCode`; an older stored code is cleared by the owner refresh and sync and by the member refresh and sync).
- **AndroidTest compile clean** (`:app:compileDebugAndroidTestKotlin`). `TeamScreenInstrumentedTest` now scrolls to the create form below the privacy notice card. Instrumented tests were not run locally (no Android emulator binary in this workspace); workflow run 52276610696 passed the instrumented CI job on `62c65d4`.
- **Release published (pre-release):** versionCode 18, versionName 1.5.0 on `main`; the CI check expects 10 Firebase emulator tests (it expected 9 after v1.4.4). The release-notes template describes the v1.5.0 changes and the live rules. The tag release workflow [52307447463](https://github.com/Litas-dev/work-log-android/actions/runs/52307447463) passed on attempt 1 (JVM unit tests, Firestore rules tests, Firebase emulator tests, Android 14 emulator instrumented tests, signed release job) and published the pre-release `work-log-1.5.0.apk` (12,249,341 bytes, SHA-256 `c9c35780d461d5404ac1f4366ec2397be5996f878b9ed21c6917a4c177767dff`). The download page serves `/download/work-log-1.5.0.apk` through the site mirror with the same size and SHA-256.
- **Not viewed on a device or emulator:** the "Team data in Firebase" notice cards (join/create screen, owner Team screen, worker Team settings), the owner "Delete team and data" button and its confirmation dialog. The rules and the delete flow were run only against the emulators, not the live Firebase project; the live Firebase test (`FIREBASE_LIVE_TEST=1`) was not run under the new rules.

## v1.4.4: days off (pre-release)

versionCode 17, versionName 1.4.4. Room schema v8 (migration 7→8 adds `team_days_off`). App version 1.4.4 shipped with the v1.4.4 Firestore rules (554 lines, SHA-256 starts `84543747c1ef3ec0`), which were live in the production project `kostas-coding-ai` from 2026-12-27 until the v1.5.0 rules replaced them on 2026-12-28 (see the v1.5.0 section). App version 1.4.4 and these rules go together.

- **JVM/Robolectric unit tests: pass** (`:app:testDebugUnitTest`, 134 tests, 0 failures, 1 skipped = live test; without the Firebase emulators 9 are skipped = 8 emulator tests + 1 live test). New in `TeamRepositoryIntegrationTest`: `workerDaysOffReachTheOwner_andRemovalLeavesBothPhones` (offline marking, marking the same day adds no row, the owner sees the days with the worker's name, removal syncs to both phones, the owner cannot mark a day off, the backend refuses owner writes and stores the worker's own member id and name) and `leavingTeamRemovesDaysOffToo` (a member who leaves loses the rows on their phone, and the owner's next sync drops that member's days off). New in `TeamJobBridgeTest`: `ownerWarningNamesAssignedWorkersWhoAreOffOnTheJobDate` (the day-off warning helper: selected workers only, other dates ignored, removed days ignored, removed and pending people ignored). `BackupServiceTest` expects schema version 8.
- **Firestore rules tests: 24 pass** on the local Firestore emulator (`firebase/rules-test/rules.test.mjs`). New: a worker checks the missing document, creates own day off, and bad shapes are refused (wrong id field, another member id, non-boolean deleted, bad date, extra field, sequence step over 1000); the owner reads one and lists all days off but cannot create; a worker reads own days and must filter the list query by `memberId`, cannot read another worker's day; another worker and the owner cannot change a day; the member, day and name never change, timestamps and sequence must rise, removal is a soft delete and the same day can be marked again; nobody deletes the document; outsiders and signed-out users are refused; a pending requester cannot read or write days off.
- **End-to-end Firebase test: 8 pass** (`FirebaseEmulatorTest`, real `FirebaseTeamApi` + `TeamRepository` with the Auth and Firestore emulators and the real rules). New: `workerDaysOffReachTheOwnerAndRemovalLeavesBothPhones` — offline marking of two days, repeated mark adds no row, the owner sees both days after sync, removal reaches the owner and stays on the worker phone, owner cannot mark a day off.
- **AndroidTest compile clean** (`:app:compileDebugAndroidTestKotlin`). The migration test now goes v1→v8 and inserts a `team_days_off` row after the upgrade; `TeamScreenInstrumentedTest` clears the new table. Instrumented tests were not run locally (no Android system image on this machine).
- **Tag release workflow:** `v1.4.4` runs the unit tests, Firestore rules tests and the Android 14 emulator instrumented tests, then builds, signs and publishes the pre-release APK (the same workflow as v1.4.3). The download page shows 1.4.4 and serves `/download/work-log-1.4.4.apk` through the site mirror with the same size and SHA-256 as the GitHub release asset.
- **Not viewed on a device or emulator:** the worker Days off tab (three bottom tabs, "Add a day off" date picker limited to today and future dates, list and Remove, offline banner) and the owner day-off warning in the team job dialog and the owner job form. **Not run:** the live Firebase test (`FIREBASE_LIVE_TEST=1`). The v1.4.4 rules were live in the production project until 2026-12-28 (the live rules now also have the owner delete and invite-code cleanup; see the v1.5.0 section); the days-off screens still need a look on a real phone.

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
- **Not viewed on a device by hand:** the pending waiting screen and the owner requests card (the CI instrumented test runs them on an Android 14 emulator). **Not run:** the live Firebase test (`FIREBASE_LIVE_TEST=1`). `firebase/firestore.rules` was not published when these v1.4.2 checks were written; the rules have been live since 2026-12-27 and the v1.5.0 rules are live since 2026-12-28 (see the v1.5.0 section).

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

## Automated tests

### JVM and Robolectric (146 tests)

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest
```

Reports: `app/build/reports/tests/testDebugUnitTest/index.html`.

Current count for v1.6.0: 146 tests, 0 failures, 13 skipped without the emulators = 12 emulator tests + 1 live test (133 run and pass). With the Firebase emulators running, 145 run and pass and only the live test is skipped.

| Test class | Covers |
| --- | --- |
| `FinancialCalculatorTest` | Job totals, 100% validation, largest-remainder earnings allocation, payment and invoice status rules including overpayment, overdue and draft behaviour. |
| `RepositoryWorkflowTest` | End-to-end Room workflows with an in-memory database: job create/edit/duplicate/delete, invalid inputs rejected atomically, multi-worker splits, payment partial/full/overpayment/duplicate/edit/delete, invoice numbering, items, staged invoices, snapshots, privacy, status transitions, currency lock, settings validation and invoice editing before sending (single-job and combined, VAT recalculation, snapshots, job billing, sent-invoice block, validation). |
| `ResourceParityTest` | Every `R.string` key exists in English, Lithuanian and Russian with matching placeholders, key screens differ between languages, Lithuanian diacritics and Russian Cyrillic text survive, language tags normalise to en/lt/ru, and money/number/date formatting is locale-aware. |
| `BackupServiceTest` | Backup/restore round trip across all tables and preferences, replacement of existing data, rejection of malformed files, unsupported format versions, invalid percentages, wrong earnings, broken foreign keys and inconsistent invoices. |
| `CsvExporterTest` | CSV escaping and report content. |
| `PdfTextLayoutTest` | PDF text wrapping, line breaking and layout helpers for English, Lithuanian and Russian. |
| `ReleaseSelectorTest` | Semantic version ordering, prerelease and draft filtering, newer-only selection, APK asset preference and download-page mirror fallback, checksum parsing and constant-time comparison. |
| `DemoDataServiceTest` | Demo data load fills blank business fields and creates demo clients, colleagues, jobs, payments and invoices; removal deletes only tracked demo rows, keeps real records, keeps a demo client still used by a real job, and clears demo-filled business fields only when unchanged. |
| `NewFeaturesRepositoryTest` | Repeating jobs (copies two weeks ahead, missed dates skipped, month-end dates, stop repeating keeps finished and paid visits), VAT (added on top, never split, not added when not registered, mixed rates), mileage and unit conversion on saved jobs, one invoice for several jobs (lines, earlier payments, payment sharing, rejection rules), client insights, earnings tax section and backup round trip of v2 data. |
| `SmartHelpersTest` | Next steps on Home, job suggestions from earlier jobs and rate choice. |
| `TeamRepositoryIntegrationTest` | Team flows against the in-memory backend (same rules as Firestore) with two separate databases: isolation, roles, conflicts, entry immutability, invite rotation, member removal, join approval (pending waiting state, decline, re-request, accept), invite-code cleanup in member documents (join, accept, older member documents), worker mode (assigned jobs only, unassigning, Start/Finish), collected payments and corrections, days off (marking, removal, leaving cleanup), deleted-job tombstones, owner delete of team data (server data, both phones and the kept email account) and account deletion (owner deletes team and account, worker leaves and deletes account, pending requester, teamless email account after the team is deleted or on `NO_TEAM`, anonymous owner; a wrong password keeps data and membership). |
| `TeamJobBridgeTest` | Owner job form and team job bridge: publishing jobs with assigned workers, status changes from worker Start/Finish, removing the shared copy when the owner deletes a job, and the day-off warning helper (assigned active workers only; other dates, removed days, removed and pending people ignored). |
| `InvoiceEnglishTest` | New invoices store `en`; an invoice with a legacy stored `ru` language sends the English email subject and body even from a Russian context. |
| `FirebaseEmulatorTest` | Runs the real `FirebaseTeamApi` and `TeamRepository` against the Firebase Auth and Firestore emulators with the real rules (12 tests; needs the emulators), including owner delete of all team data, invite-code cleanup, account deletion, pending and teamless account deletion. |
| `FirebaseLiveTest` | Optional live test against the real Firestore project when `FIREBASE_LIVE_TEST=1`; skipped otherwise. |

Robolectric tests pin `@Config(sdk = [34])` and use Android resources with an in-memory Room database.

### Instrumented tests on an Android emulator (13 tests)

These run against the real debug app package (`com.worklog.app.debug`), real Room/SQLite files, real Android PDF rendering, real intents and the live GitHub Releases API.

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:installDebug :app:installDebugAndroidTest
# Required by the live update test: grant before the instrumentation process starts.
adb shell appops set com.worklog.app.debug REQUEST_INSTALL_PACKAGES allow
adb shell am instrument -w -r com.worklog.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

A successful run ends with `OK (13 tests)`.

| Test file | Tests | Covers |
| --- | --- | --- |
| `DemoDataAndNavigationInstrumentedTest` | 1 | Real `MainActivity`: bottom tabs always open the selected screen (Dashboard never reopens Settings after switching tabs), Settings → Demo data loads demo records that appear on Dashboard and Jobs, and Remove demo data (with confirmation) deletes them so Dashboard and Jobs are empty again. |
| `WorkLogUiEndToEndInstrumentedTest` | 1 | Real `MainActivity` + ViewModel + Room + DataStore journey entered entirely through the UI: onboarding → business settings → client → colleague (50%) → job (4h × GBP 30 + GBP 10 = GBP 130, split 50/50 = GBP 65 each) → mark completed → partial payment GBP 30 → invoice created while the app is English (invoices stay English) → mark sent → dashboard totals (GBP 130 / 65 / 65 / 30 / 100 outstanding, 1 unpaid invoice) → tap Continue on onboarding in English → switch the app language to Russian and then to Lithuanian via the Settings dropdown → close and restart activity → data and language persist. |
| `NativePdfInstrumentedTest` | 2 | Native PDF invoices are always English: `%PDF-` header, A4 page size, PDFBox text extraction, English labels, dates and money, selectable text, `PdfRenderer` page smoke rendering/header coverage, and **no colleague names, earnings or 50% split**. An invoice with Russian job text, long Russian notes and a legacy stored `ru` language stays English (Cyrillic notes and payment instructions render, multi-page, header on later pages) even from a Russian context. Earnings report PDF in all three languages includes worker sections. |
| `DatabaseBackupAndMigrationInstrumentedTest` | 3 | Real SQLite database close/reopen persistence; format v2 backup JSON round trip through the real app, tamper rejection and unsupported format version rejection; manual v1→v8 Room migration with existing rows preserved and defaults applied (team tables, collected payments and a `team_days_off` row inserted after the upgrade; old jobs get no series, zero VAT and zero distance). |
| `TeamScreenInstrumentedTest` | 3 | Real Team screen on the emulator with the in-memory backend (no network). (1) Create a team, add a shared job and work entry; a second member asks to join, the owner declines, the same account asks again, the owner accepts and the member sees the data; **Sync now**; the WorkManager worker pulls new work while the Team screen is closed; periodic sync `team_sync` is scheduled. (2) The owner assigns a job to a worker in the normal job form (time and amount to collect); the worker gets the job without private data, and the worker's Finish completes the owner's job. (3) Worker day: Start, Finish, the finish step requires a payment answer before it saves; hours and the cash payment are saved and the job becomes done. |
| `UpdateManagerLiveInstrumentedTest` | 1 | Live GitHub check against the latest published release: default stable check never returns a pre-release; opt-in pre-release check finds the latest release and its APK; downloads the real APK, compares its SHA-256 with the release checksum; accepts real package/version/signer and rejects wrong package, same/older version, wrong signer and invalid APK; `downloadAndVerify` rejects the debug package and cleans up; installer intent resolves and the FileProvider URI can be read. |
| `InvoiceMessagingAndPrintInstrumentedTest` | 2 | Email and share intents resolve (test-only `FakeEmailActivity`), attachment URI is readable and byte-equal to the PDF, email subject/body are English even for an invoice with a legacy stored `ru` language and a Russian app context; `InvoicePrintAdapter` writes the exact PDF bytes and the expected document info. |

Notes:

- The UI test resets app data, preferences and the AppCompat locale before each run.
- The update test needs `REQUEST_INSTALL_PACKAGES` granted **before** the instrumentation process starts, because changing that app-op while the process runs makes Android kill the app.
- Clearing app tables does not reset SQLite `AUTOINCREMENT` sequences. This is why list keys in production use string prefixes (for example `job:5`) instead of raw integer IDs; mixed keyed/unkeyed `LazyColumn`s previously crashed when an ID matched a slot index.

### CI

`.github/workflows/android-tests.yml` runs:

1. JVM/Robolectric unit tests on `ubuntu-latest` (146 tests), then the Google Play build check (`:app:assemblePlay`; no `REQUEST_INSTALL_PACKAGES` in the merged Play manifest; `SELF_UPDATE_SUPPORTED = false`).
2. Firestore rules tests on the local Firestore emulator (29 tests), then the app's Firebase code (`FirebaseEmulatorTest`, 12 tests) against the Auth and Firestore emulators with the real rules.
3. An Android 14 (`google_apis`, x86_64) emulator job that installs debug + test APKs, grants the app-op above, runs all 13 instrumented tests and fails unless the output contains `OK (` and no `FAILURES!!!`.

It runs on pushes to `main`/`master`, pull requests and manual dispatch. `.github/workflows/release.yml` calls this workflow as a required job before any signed release is built and published. The v1.5.0 release run [52307447463](https://github.com/Litas-dev/work-log-android/actions/runs/52307447463) passed all three jobs and the signed release job on attempt 1 and published the pre-release APK `work-log-1.5.0.apk` (12,249,341 bytes, SHA-256 `c9c35780d461d5404ac1f4366ec2397be5996f878b9ed21c6917a4c177767dff`). The v1.4.4 release run [52150181700](https://github.com/Litas-dev/work-log-android/actions/runs/52150181700) passed all three jobs and published the pre-release APK (12,242,536 bytes, SHA-256 `944f673372a21167da1eaac6e575dcb328c9a435e2b1d4cfb1c0b79ddc3b0120`).

Verified green runs: [51570605913](https://github.com/Litas-dev/work-log-android/actions/runs/51570605913) (tag `v1.0.4`, commit `82f563a3745722fe8bfabee1c92a700fb3f5dcaa`: 66/66 unit tests, `OK (10 tests)`, signed APK published), [51565591213](https://github.com/Litas-dev/work-log-android/actions/runs/51565591213) (tag `v1.0.3`, commit `899bbeb5d8c558a889df0e9c7672c357b24ef86d`: 66/66 unit tests, `OK (10 tests)`, signed APK published), [51391078744](https://github.com/Litas-dev/work-log-android/actions/runs/51391078744) (commit `db9847882e14efb93dea43a20264f506b7da862e`, demo data + navigation fix: 66/66 unit tests, `OK (10 tests)`), [51376891102](https://github.com/Litas-dev/work-log-android/actions/runs/51376891102) (commit `8ae408244033d32b9da6a7e04a50054b98cf1f12`, post-v1.0.2 release: 64 unit tests, `OK (9 tests)`), [51363778852](https://github.com/Litas-dev/work-log-android/actions/runs/51363778852) (commit `1050a829130578ac1544f55a7d2ebcc3a2022a91`, post-v1.0.1 release) and earlier runs — all passed the unit job (64/64 tests) and the emulator job (`OK (9 tests)`). The v1.0.2 release workflow run [51370255033](https://github.com/Litas-dev/work-log-android/actions/runs/51370255033) (attempt 2) and the v1.0.1 release workflow run [51361610648](https://github.com/Litas-dev/work-log-android/actions/runs/51361610648) passed gating tests and published signed pre-release assets. The unit jobs prefetch the Robolectric Android 14 runtime jar from the Google Maven Central mirror with retries and checksum files, because Maven Central rate-limited the CI IP (HTTP 429) during the v1.0.2 release. The emulator job enables KVM permissions before launching the emulator, sets the emulator DNS server to `8.8.8.8`, and its script is written as single-line commands because `reactivecircus/android-emulator-runner` executes each non-comment line in a separate shell. The live GitHub test retries transient network failures without relaxing assertions.

## Feature status matrix

Legend: **Tested** = verified by an automated test at the stated level; **Partial** = implementation exists and part of its behaviour is tested, but a user-visible step is not verified; **Not verified** = no real-device verification yet; **Not implemented** = absent.

| Area | Implemented | Automated verification | Real-device status |
| --- | --- | --- | --- |
| Money arithmetic, splits, payment/invoice status rules | Yes | **Tested** (JVM unit tests) | No device dependency |
| Room schema (v8), DAO workflows, v1→v8 migrations, SQLite persistence | Yes | **Tested** (JVM Robolectric + instrumented on emulator) | Not tested on physical device |
| Backup/restore validation and transactional replace | Yes | **Tested** (JVM + instrumented round trip/tamper/version rejection) | SAF picker UI flow and Google Drive save/restore not verified |
| Team sharing: team create/join with owner approval, invite rotation, member removal, shared jobs, work entries, collected payments, offline sync, team isolation | Yes (Firestore + app code; rules in `firebase/firestore.rules`) | **Tested** at emulator level (JVM integration tests against the in-memory backend; 29 rules tests; 10 Firebase emulator tests; instrumentation UI + WorkManager tests) | v1.5.0 rules live in the production project (published 2026-12-28), including owner delete and invite-code cleanup; no two-phone test yet, live `FIREBASE_LIVE_TEST=1` not run under the production rules, no physical phone |
| Team data in Firebase: short privacy notice, invite-code cleanup and owner delete of all team data | Yes (Firestore + app code; rules in `firebase/firestore.rules` and live in the production project) | **Partial** (JVM integration tests, 5 rules tests, 2 Firebase emulator tests; the notice cards and delete dialog are compiled but not viewed) | Rules live since 2026-12-28; app v1.5.0 published as a pre-release on 2026-12-28; not tested on a physical phone or in the live project |
| Account deletion (owner and team, worker, pending, teamless email account, anonymous; email password re-check) | Yes | **Partial** (5 new JVM integration tests; 2 new Firebase emulator tests pass locally; the delete buttons and dialogs are compiled but not viewed and have no UI test) | Not tested on a device or in the live Firebase project |
| Google Play build (Play build type, no self-update, no REQUEST_INSTALL_PACKAGES, AAB artifact, privacy and deletion pages) | Yes | **Partial** (local `:app:assemblePlay` and manifest/BuildConfig checks; CI Play build check and release workflow AAB build added; pages deployed; no Play upload) | Not installed from Play; not run on a phone; signed `bundlePlay` and Play signing not tested yet |
| Days off (worker Days off tab, owner warning, sync, soft delete) | Yes | **Partial** (JVM integration tests, `TeamJobBridgeTest` warning helper, 1 Firebase emulator test, rules tests) | Days-off screens not viewed by hand on a device or emulator; not tested on a physical phone |
| Email and password sign-in (link account, sign in on a new phone, password reset) | Yes | **Partial** (JVM integration tests against the in-memory backend; not run against real Firebase Auth) | Not tested in the live project yet; Email/Password sign-in must be enabled in Firebase Console |
| Collected payments and Cash to collect (write-once records, corrections, mark handed over, confirm) | Yes | **Tested** at emulator level (JVM integration tests against the in-memory backend; Firebase emulator tests; rules tests) | Not tested on a physical phone or with two real phones |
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
| GitHub update check, prerelease filtering, download, mirror fallback, SHA-256/package/version/signature verification | Yes | **Tested** (JVM selector tests for release asset and mirror order, live GitHub instrumented test; the mirror download was not run on a phone) | Full install over an older installed release not tested |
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

### v1.4.4 additions

1. **Days off:** in the worker app, open **Days off** and tap **Add a day off**; pick today and confirm the date appears under **My days off**. Mark the same date again and confirm no second row appears. Remove a day off and confirm it disappears from the list.
2. **Owner warning:** on the owner phone, assign that worker to a job on a marked date in **Who will work?** (job form) and in the team job dialog; confirm the red warning "Warning: <name> has a day off on this date" appears, that it is absent for cancelled jobs, and that the job still saves. Remove the day off on the worker phone, sync, and confirm the warning disappears.
3. **Offline sync:** turn on airplane mode on the worker phone, mark a day off and confirm the offline banner shows; turn the network back on and tap **Sync now** on the owner phone; confirm the day arrives.
4. **Upgrade:** install 1.4.3, add data, then install 1.4.4 over it; confirm all data stays.
5. **Rules:** the live rules already match `firebase/firestore.rules`; confirm a worker account cannot see another worker's days off (covered by the emulator rules tests).

### v1.5.0 additions (team data privacy notice and owner delete)

1. **Rules live:** the `firebase/firestore.rules` from this version are live in the production project since 2026-12-28; no publish step is needed. The v1.4.4 rules refuse the owner delete with a permission error, and the new rules refuse an owner accept that leaves `inviteCode` in the member document. With the new rules live, an owner still on 1.4.4 cannot accept a request from a 1.4.4 phone: update the owner phone, or decline the request and let the person ask again from the new app.
2. **Privacy notice:** open Team without a team; confirm the "Team data in Firebase" card is shown before the join and create forms. Create or join a team; confirm the same notice is at the bottom of the owner's Team screen and in the worker's Team settings (Team tab → top icon → Settings). Check it in English, Lithuanian and Russian.
3. **Owner delete:** on the owner phone, create a team, accept a worker, add a job with a client contact name and phone, assign it to the worker, let the worker add hours, a payment and a day off, sync both phones, and remove one job in the Team screen. Tap **Delete team and data** at the bottom of the Team screen and confirm the dialog. Confirm the app returns to the Team create/join screen and the owner's private jobs, payments and invoices are still there. On the worker phone, tap Sync now (or reopen Team): confirm the shared data is gone and the screen returns to the join form.
4. **Firestore check:** after the owner accepts a member and both phones refresh or sync, confirm in Firebase Console → Firestore Database that every member document has no `inviteCode` field (also after accepting a request made by an app 1.4.4 phone). After the owner delete, confirm the team document, its `jobs`, `entries`, `payments`, `daysOff`, `members` and `private` subcollections, the `inviteCodes` document and the owner's `users/{uid}` document are gone. Repeat the old invite code on another phone and confirm it is refused.
5. **Upgrade:** install v1.5.0 over 1.4.4 without uninstalling; confirm all data stays (no database migration in this change).

### v1.6.0 additions (Google Play build and account deletion)

Full Play Console checklist: [GOOGLE_PLAY.md](GOOGLE_PLAY.md) section 8.

1. **Play build:** install the Play build (from internal testing or a local signed `app-play.aab`/APK on a test phone). Confirm Settings → About has "Privacy policy" and no "Application updates" card, Advanced settings has no update switches, Manage links has no Updates link, and the app makes no GitHub release request. Confirm the installed app has no "install unknown apps" permission (no `REQUEST_INSTALL_PACKAGES`).
2. **Privacy links:** About → Privacy policy and the Team privacy notice → Privacy policy open https://work-log-download-bb4b47.freebuff.site/privacy on a phone. Check that https://work-log-download-bb4b47.freebuff.site/delete-account opens without a login.
3. **Owner delete account:** create a team, accept a worker, add a shared job with a client phone, let the worker add hours, a payment and a day off, sync; link the owner's email. Team → Delete account and team: a wrong password shows an error, the account and team stay. The right password deletes the team; the app returns to the Team start screen; private jobs, payments and invoices stay; the worker's next sync clears the team; the old invite code is refused; email sign-in with the deleted account fails.
4. **Worker delete account:** link the worker's email, open worker Settings → Team → Delete account. A wrong password changes nothing. The right password deletes the account and membership; the owner's next sync no longer lists the worker; entries and payments stay with the owner; the worker's days off disappear from the owner's team list at the next sync; worker sign-in fails.
5. **Pending and anonymous:** a pending requester taps Delete account on the waiting screen; the owner sees the request gone. An anonymous owner or worker deletes with no password prompt; the old anonymous account cannot be used again.
6. **Teamless email account:** delete a team as the owner (or leave as a worker). On the Team start screen, confirm the "Signed in as <email>" card with Delete account appears. A wrong password keeps the account; the right password deletes the sign-in and the card disappears; signing in with that email fails. After closing and reopening the app, sign in once with the email; the card returns.
7. **Email sign-in on the Play build:** proves the Play App Signing SHA-1 is in the Firebase API key restriction. Sign in on a second phone; the same team opens.
8. **Migration (optional):** on a test phone with the GitHub build, export a backup, uninstall, install the Play build, restore the backup; confirm private data returns. A GitHub APK cannot update a Play install, and a Play install cannot update a GitHub APK.
9. **Upgrade:** install a later Play build over this one; confirm data stays.
