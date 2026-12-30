# Changelog

All notable changes to Work Log are recorded here. Versions follow semantic versioning and GitHub release tags use the `vX.Y.Z` format.

## v1.6.0 - 2026-12-30 (unreleased)

Google Play preparation. versionCode 19, versionName 1.6.0. No database schema change (Room schema v8). No Firestore rules change: the v1.5.0 rules (610 lines, SHA-256 starts `f594ea0f423fead4`) stay live. Not tagged and not released yet; the v1.5.0 pre-release stays the latest published build.

### Added

- Google Play build: a new `play` build type in `app/build.gradle.kts`, separate from `debug` and `release` so the existing task names and package names do not change. It is release-like, signs with the release key (the Play upload key), and sets `BuildConfig.SELF_UPDATE_SUPPORTED = false`. `app/src/play/AndroidManifest.xml` removes `REQUEST_INSTALL_PACKAGES` with `tools:node="remove"`, so the Play app has no installer permission. `:app:bundlePlay` builds `app-play.aab`; `:app:assemblePlay` builds the Play APK used by CI. The update worker, update checks, update screen and update settings are inactive in the Play build; debug and release keep self-updates. `FIREBASE_API_KEY` is required for Play tasks too.
- Account deletion in the app:
  - Owner: **Team → Delete account and team** (under "Delete team and data") deletes the whole team and the Firebase account.
  - Worker (member): **Settings → Team → Delete account** deletes the account and leaves the team; the team and its work entries and payments stay with the owner; the worker's days off are removed from the team list at the next sync.
  - Pending requester: **Delete account** on the waiting screen deletes the request and the account.
  - Teamless email account: after an owner deletes the team, a member leaves, a request is declined, or an email sign-in finds no team (`NO_TEAM`), `TeamRepository.teamlessEmail` (a `StateFlow<String?>`) exposes the remembered email. The Team start screen shows a "Signed in as <email>" card with **Delete account**, which uses the same dialog and `deleteAccount(password)` path. After an app restart the sign-in must be entered again to bring the card back.
  - An email-linked account must enter its password first. The backend signs in again with `accounts:signInWithPassword`; a wrong password returns `BAD_CREDENTIALS` and changes nothing, an empty password returns `INVALID_INPUT`. An anonymous account deletes without a password.
  - Backend `deleteAccount(password)`: re-check, owner delete (`deleteTeamOnce`) or member/pending leave (`leaveTeamOnce`), delete the `users/{uid}` pointer, then delete the Firebase Auth user (`accounts:delete`). `TeamRepository.deleteAccount` runs it under the sync mutex and clears the session, the timer and the shared team tables on the phone. Private jobs, payments and invoices stay. `InMemoryTeamBackend` mirrors the same rules for tests.
  - Hints and dialog: one shared `DeleteAccountDialog` serves the owner, member, pending and teamless buttons (`DeleteTeamAccountDialog`, `DeleteTeamlessAccountDialog`). The owner card has an owner-specific hint; the worker and pending hints do not mention team data deletion.
- Privacy policy link: `ui/LegalLinks.kt` holds `PRIVACY_POLICY_URL` (https://work-log-download-bb4b47.freebuff.site/privacy). The About card in Settings and the Team privacy notice open it.
- Public pages `/privacy` and `/delete-account` on the download site (served by `worker.mjs`), linked from the download page footer.
- Store graphics: `play/icon-512.png` (512×512, 32-bit RGBA) and `play/feature-graphic-1024x500.png` (1024×500, 24-bit RGB).
- `GOOGLE_PLAY.md`: Play Console setup, App signing and the Firebase API key SHA-1 step, App content and Data safety answers, store listing text, GitHub/Play migration steps and a phone test checklist.

### Changed

- Update UI hidden in the Play build: the "Application updates" card and the "Check for updates at app start" and "Include test versions" switches are not shown, the Updates route is not registered, and no update worker is scheduled or one-time check runs.
- About and onboarding text no longer say the app has no account; team work syncs through Firebase.
- CI unit job: new step "Check the Google Play build" builds `:app:assemblePlay` and checks that the merged Play manifest has no `REQUEST_INSTALL_PACKAGES` and that the Play `BuildConfig` has `SELF_UPDATE_SUPPORTED = false`.
- Release workflow: builds `:app:assembleRelease :app:bundlePlay`, verifies the AAB with `jarsigner` (`jar verified`), checks the merged Play manifest, and uploads the AAB as the Actions artifact `work-log-<version>-play-aab` (not attached to the GitHub Release).

### Tests

- JVM/Robolectric unit tests: 146 tests, 0 failures, 13 skipped locally (12 Firebase emulator tests + 1 live test). New in `TeamRepositoryIntegrationTest`: `ownerDeletesAccount_teamAndSignInGo_privateDataStays` (wrong password keeps the team; right password deletes the team, invites, account and shared tables on the phone; sign-in fails), `workerDeletesAccount_teamStays_accountAndSignInGo` (wrong password keeps membership; right password removes the member, pointer, account and phone copy; the owner keeps working; sign-in fails), `anonymousOwnerDeletesAccount_withoutPassword`, `pendingRequesterDeletesAccount_requestAndAccountGo` (the request goes and the invite code still works for a new account) and `teamlessEmailAccountDeletesAccount_afterTeamIsGone` (wrong password keeps the teamless account; right password deletes it and sign-in fails; a `NO_TEAM` sign-in remembers the account and can delete it).
- End-to-end Firebase tests: 12 tests (CI expects `tests="12"`). New `accountDeletionRemovesTeamOrMembershipAndSignIn` (wrong password changes nothing; worker deletion removes membership and sign-in while the team stays; owner deletion removes the team, invite code and sign-in; anonymous owner deletion works without a password) and `pendingAndTeamlessAccountDeletion` (a pending requester deletes the account and the owner's list drops the request; the owner deletes the team and then the teamless email account, with a wrong-password check; a `NO_TEAM` sign-in on a new phone remembers the account and deletes it).
- Local checks: `:app:testDebugUnitTest` (146 tests, 0 failures, 13 skipped = 12 emulator + 1 live), `:app:assemblePlay`, `:app:compileDebugAndroidTestKotlin` and the signed `:app:bundlePlay` pass. The 12 Firebase emulator tests pass locally against the Auth and Firestore emulators with the real rules. The Play AAB `app/build/outputs/bundle/play/app-play.aab` (about 11.2 MB) passes `jarsigner -verify` (`jar verified`; signer SHA-256 `9F:0C:5C:…:DA:BB`, the release upload key) and `zipalign -c -P 16 -v 4` passes on the Play APK (the 8 AndroidX native libraries are 16 KB aligned). Merged Play manifest `app/build/intermediates/merged_manifests/play/processPlayManifest/AndroidManifest.xml` has no `REQUEST_INSTALL_PACKAGES`, package `com.worklog.app`, versionCode 19, versionName 1.6.0. `BuildConfig.SELF_UPDATE_SUPPORTED` is `false` for play and `true` for debug.
- Not verified yet: the Play build was not installed or run on a phone or emulator and was not uploaded to Play; the delete-account cards and dialogs were not viewed on a device and have no UI test; store phone screenshots are not made; the live Firebase project was not used (`FIREBASE_LIVE_TEST=1` not run).

## v1.5.0 - 2026-12-28 (pre-release)

Team data privacy notice, owner-only delete of all team data and invite-code cleanup. versionCode 18, versionName 1.5.0. No database schema change (Room schema v8). The `firebase/firestore.rules` from this version (610 lines, SHA-256 starts `f594ea0f423fead4`) are live in the production project `kostas-coding-ai` since 2026-12-28; they replace the v1.4.4 rules. Tag `v1.5.0` was published as a pre-release on 2026-12-28 (release workflow run 52307447463). The new rules refuse an owner accept that leaves `inviteCode` in the member document; the new app clears the code on join and on accept. With the new rules live, an owner still on 1.4.4 cannot accept a request from a 1.4.4 phone until the owner updates the app; decline the request and let the person ask again from the new app.

### Added

- Team privacy notice: a short notice "Team data in Firebase" appears on the Team screen before creating or joining a team, on the owner's Team screen and in the worker's Team settings. It lists what is stored in Firebase (team and member names, job addresses, client contact name and phone, linked email, jobs, hours, collected payments and days off), who can see it (the owner reads all team data; a worker reads the member list, all hours and notes of team jobs, assigned jobs, own payments and own days off), and that the owner can delete all team data. README has the full notice.
- Owner delete: "Delete team and data" on the owner's Team screen deletes the team and all team data from Firestore after a confirmation dialog: the invite code, all other members, jobs (also removed jobs with the client contact name and phone), entries, payments, days off, the owner-only invite copy, the owner membership, the team document and the owner's account pointer. The app first deletes a missing job document as a rules check; the v1.4.4 rules refuse this step, so with old rules the delete stops before any team data or the account pointer changes and shows an error that the Firestore rules must be published. The owner's account pointer is deleted only in the final commit, so an interrupted wipe keeps email sign-in working. The owner's private jobs, payments and invoices stay on the phone; own jobs lose their link to the deleted shared jobs. A linked email account creates the next team. Workers lose access and their phones clear the shared copy at the next sync.

### Security

- Rules: the owner delete of all team data starts with a rules check: a no-op delete of a missing job document (a reserved id that is not a UUID). The v1.4.4 rules refuse it, so old rules stop the wipe before any team data or the account pointer changes. The owner's `users/{uid}` pointer is deleted only in the final commit. Owner-only deletes cover team data (jobs, entries, payments, days off, `private/invite`, team document). The team document can be deleted only when `memberCount` is 1, `pendingCount` is 0 and the owner membership is deleted in the same commit, so member documents cannot stay behind. The owner's hard-delete permission also allows deleting one team record; the app uses it only for the full wipe. Workers and outsiders still cannot delete team data; normal job and entry removals stay tombstones.
- Invite code cleanup: active member documents no longer keep the invite code. A join request carries the code in the pending member document; the joiner clears it at once. The owner must clear `inviteCode` when accepting a request (the rule refuses an accept that keeps it). The owner or the member can remove the field alone from an older member document (written by app 1.4.2 to 1.4.4). The app does this on every team refresh and sync: a member clears own document, the owner clears every member document. So active member documents give no worker a usable invite code (see Known limits for pending documents).

### Known limits

- A pending member document holds the invite code from the join until the joiner or the owner clears it. The app clears it at once on join; an older pending document from app 1.4.2 to 1.4.4 is cleared by the joiner's own refresh or by the owner's next refresh or sync. During that short window an active member can read the pending document in the members list. The owner can make a new code at any time.

### Tests

- Firestore rules tests: 29 pass (5 new: the full owner wipe with a removed job and client phone, the counter and membership requirements, a batch of 50 job deletes in one commit, accepting must clear the invite code, and members clear the invite code from older member documents; also checks that deleting a missing job document is allowed for the owner and refused for a worker, and that the owner's account pointer stays until the final commit).
- JVM/Robolectric unit tests: new `ownerDeletesTeamData_andRemovedJobsAndPhonesLeaveTheServer` and `inviteCodeIsClearedFromMemberDocuments` in `TeamRepositoryIntegrationTest` and `ownerDeletesTeam_ownJobsLoseTheSharedLink` in `TeamJobBridgeTest` (139 tests total, including 10 Firebase emulator tests).
- Firebase emulator tests: new `ownerDeletesTeamData_andEveryPhoneClearsTheSharedCopy` and `inviteCodeNeverStaysInMemberDocuments` (10 tests total).
- Not viewed on a device: the privacy notice cards, the delete button and the confirmation dialog. The instrumented Team screen test now scrolls to the create form below the notice card; it ran on the CI Android emulator (workflow run 52276610696, success), not locally.

## v1.4.4 - 2026-12-27 (pre-release)

Workers can mark days when they cannot work, and the owner gets a warning before assigning a job on that day. versionCode 17, Room schema v8 (new `team_days_off` table; migration 7→8). Backup format v2 is unchanged; team data is not in backups. Publish `firebase/firestore.rules` from this version in Firebase Console before you use days off in a team: the rules add the `daysOff` collection, and app and rules must go live together.

### Added

- Worker app: a new "Days off" tab. A worker taps "Add a day off", chooses today or a future date in the picker, and marks a day when they cannot work; marked days are listed and can be removed. The phone shows an offline banner when sync fails. Changes save offline and sync with the team.
- Owner warning: in the team job editor ("Assigned workers") and in the owner's own job form ("Who will work?"), a red warning names each assigned worker who marked the job date as a day off (not for cancelled jobs). The owner can still save the job.
- Sync and storage: `teams/{teamId}/daysOff/{docId}` in Firestore and the phone-local `team_days_off` table. A worker pushes own days off and pulls the full list of own days; the owner pulls every day off changed since the last sync. Removal is a soft delete, so both phones see it.
- Rules: a worker (active member with role `member`) creates and updates only own day-off documents; the owner reads all and cannot write; members read and list only own days off; pending requesters and outsiders are refused.

### Changed

- Database schema v8: migration 7→8 adds `team_days_off`. Backup export marks schema version 8; older backups still restore. The migration instrumented test now goes v1→v8.
- Tests: new integration tests for worker days off, leave cleanup and the owner warning helper; a new Firebase emulator test and new Firestore rules tests for days off.

### Known limits

- Days off belong to the member account and date. The owner's phone drops a departed member's days off at the next sync. If a removed member joins the same team again with the same account, their earlier days off can come back.

## v1.4.3 - 2026-12-27 (pre-release)

Invoices are always in English, and the app update download is more reliable. versionCode 16. No database schema change (Room schema v7). Backup format v2 is unchanged.

### Changed

- Invoices are always in English: the preview, PDF and email use English labels, dates, numbers and text, whatever the app language. The invoice language picker is gone from the new-invoice and edit-invoice screens. The app interface stays in English, Lithuanian and Russian.
- Older invoices that stored Lithuanian or Russian are shown, exported and emailed in English. A new invoice always stores `en`.

### Fixed

- App update download: a failed download is retried. If GitHub stays unreachable, the app downloads the same APK from the download page's mirror (`/download/work-log-<version>.apk`). The same SHA-256, package, version and signing-certificate checks apply to both sources.
- Download page: the APK is served through the page's own site (`/download/work-log-<version>.apk`) instead of a github.com link, so the Android GitHub app cannot take over the download. The site retries short GitHub failures with a fresh redirect each time.

## v1.4.2 - 2026-12-27 (pre-release)

A person who joins a team with the invite code now waits for the owner to accept or decline the request. versionCode 15, Room schema v7. Publish `firebase/firestore.rules` from this version in Firebase Console before you use the join flow: the old app join is refused by the new rules.

### Added

- Join requests: the person who enters the invite code sends a request and sees a waiting screen with "Check again" and "Cancel request". The owner sees "Requests to join" on the Team screen and taps "Accept" or "Decline". Only accepted people become team members and see team jobs.
- A pending requester whose account is linked to an email keeps that account when the owner declines: the next request uses the same user id, and email sign-in on a new phone keeps waiting for the answer.

### Security

- Rules: a new member document must be pending (`status = pending`). The owner accepts it (status active, `memberCount + 1`, `pendingCount - 1`) or declines it (request removed, `pendingCount - 1`). A pending requester can read only the team document and their own member document; the members list, jobs, entries, payments and invite stay closed. Join requests count toward the limit of 50.

## v1.4.1 - unreleased

Give jobs to your team from the normal Jobs screen, and a simpler app for workers. versionCode 14, Room schema v7. The Firestore rules are the same as in v1.4.0.

### Added

- "Who will work?" in the job form: choose team members with an account, the start and end time, and whether the worker collects the money. The job goes to the worker's phone. Rates, notes and invoices stay with the owner.
- The worker's Start and Finish change the status of the owner's job. Job details show the status, the hours and the collected money. Repeating and duplicated jobs are sent too.
- Worker: one step after Finish with the hours (filled in from Start) and the question "Did you collect ...?". Hours, money and status are saved together or not at all.

### Changed

- Colleagues without an account can no longer be added. Old jobs and earnings keep their names. A team member with the same name as an old colleague uses that record.
- A worker without a default share gets 0% of the money, not 50%. "Split the money with them" opens the shares.
- Worker: two tabs, "My jobs" and "My money", instead of four. Settings is an icon at the top.
- "I have an invite code" is the first form on the Team screen. "Add job" there opens the normal job form.

### Fixed

- Worker: the "Next job" card did not open the job, and a finished job disappeared from the list.
- Worker: errors on the first screen were not shown.

## v1.4.0 - 2026-12-26 (pre-release)

The staff app: roles, assigned jobs, worker mode, email sign-in and collected payments (Phases 1 to 3 below), plus the fixes in this section. versionCode 13, Room schema v6. Publish `firebase/firestore.rules` from this version before you use teams.

### Fixed

These faults were found with a new end-to-end test that runs the real Firebase code against the Firebase emulators. The earlier tests used an in-memory backend and did not show them.

- Collected payments never reached the owner: the rules refused the check before the first write, and a sync with only payments was refused.
- The owner's sync stopped when one worker got two or more new jobs at once.
- A worker's sync stopped forever when the owner took away, cancelled or finished a job that the worker had changed offline. Now the server copy of the job wins, and the hours and the collected money still reach the owner.
- A payment and its correction, both recorded offline, blocked the sync.
- A rejected or replaced API key, closed rules or a Firebase fault could remove the team and unsynced changes from the phone. Now this happens only when the server confirms that the member was removed or the account is gone.
- Linking an email failed in Firebase projects with email enumeration protection (the default). The team pointer is now written at the same time, so older accounts can also sign in on a new phone.
- An email could not be used again after its owner left a team. The same account now joins or creates the next team.
- Several corrections together could take off more than the payment. After cash was handed over, a correction still showed as open cash.
- Payments of a deleted job were hidden from the owner. The payment date could be one day wrong near midnight.
- The password was readable while typing. Errors on the Cash to collect screen were not shown. The Back button closed the Team tab instead of the open screen.
- Worker screens: "Today" and "My payments" were under the status bar, "Record payment" was under the navigation bar, and the calendar showed "…" instead of the day. The calendar now shows the weekday, the day and a dot on days with jobs.
- Removing a member, leaving and changing the invite code are repeated when another phone syncs at the same moment.

### Added

- Forgot password: the app asks Firebase to send a reset email.
- The app sends its package name and signing certificate to the Firebase sign-in service, so the API key can be restricted to this Android app.

### Security

- Rules: a member can no longer move the sync counter to the end of the number range and block the whole team. A correction cannot be larger than its payment. Expenses have an upper limit.

## Staff app, Phase 3: email sign-in and collected payments

Room schema v6 (new `team_payments` table; migration 5→6). Backup format v2 is unchanged; team data is not in backups. No release yet.

### Added

- Email sign-in: link an email and password to the existing account in Team (same user id, so teams and memberships stay). A worker on a new phone signs in with email and password and gets the same team and assigned jobs. The sign-in pointer is `users/{uid}` (self only). Firebase Console must have Email/Password sign-in enabled.
- Worker payment records: amount (integer minor units + currency), method (cash, card or transfer), time, note and job. Records are write-once on the server and retry-safe (document id = local UUID). A correction is a negative record linked to the original payment (`correctsId`); the original is never edited or deleted.
- Owner screen "Cash to collect": totals per worker and per job, flags for a recorded amount that differs from the amount to collect, a finished job with no payment, and corrections. The owner marks cash handed over and confirms the payment (owner only, once), and can link a payment to a private payment record. The link stays on the owner's phone and is not synced.
- Leave warning: before a worker leaves (and before the owner removes a member), the app warns about unsynced changes and cash not yet handed over.
- Firestore rules: `teams/{teamId}/payments` holds write-once payment and correction records; an assigned worker creates own records, a worker reads only own payments, only the owner marks cash handed over. `users/{uid}` is a self-only pointer to the team.
- Firestore emulator rules tests: 17 tests (account pointer and collected payments added).
- Team tests: email sign-in and restore on a new phone, write-once payments, corrections, owner hand-over, private link, leave warnings and the finished-job flag.
- Room 5→6 migration adds `team_payments`; the migration test now goes v1→v6 and writes a team payment after the upgrade.
- New text in English, Lithuanian and Russian.

## Staff app, Phase 2: assigned jobs and worker mode

Room schema v5 (new columns on `team_jobs`). Backup format v2 is unchanged; old backups still restore. No release yet.

### Security

- The Firebase Web API key is no longer stored in the repository. `app/build.gradle.kts` reads `FIREBASE_API_KEY` from the environment, from Gradle properties, or from the GitHub Actions secret `FIREBASE_API_KEY`; release builds fail when the key is missing. The key from v1.3.0 was committed and flagged by GitHub secret scanning: rotate it in Google Cloud Console, restrict the new key, and resolve the alert as revoked. Removing it from files does not remove it from git history or old APKs.

### Added

- Team jobs have assigned workers, start and end time (HH:MM), contact name and phone, amount to collect (integer minor units + currency) and a status: planned, started, done, cancelled. The owner edits all fields; the job editor warns when an assigned worker already has another job at the same time.
- Worker team mode: when the signed-in member is a worker (`role = member`), the app shows Today (next job with Directions, Call, Start, Finish), Calendar (day and week), My payments (own hours and expenses per job), and Settings (reminder time, language, theme, Leave team). The owner keeps the full app and gets a Team tab with a team calendar.
- Worker sync pulls only jobs assigned to that worker (`assignedUids array-contains uid`) and replaces the worker's job list, so an unassigned job leaves the phone. Start and Finish save offline and reach the owner at the next sync.
- Job alerts: a local reminder before a job (15, 30 or 60 minutes before the start time) and notifications for new, changed and cancelled jobs. They run from foreground sync and background sync (`TeamSyncWorker`). No push service: alerts depend on the phone's background work and can be delayed.
- Room v4→v5 migration adds the new `team_jobs` columns with safe defaults. Existing team jobs and private data are kept.
- New text in English, Lithuanian and Russian.

### Changed

- Firestore rules: a worker reads a job only when it is assigned to them, and may change only `status`, `updatedAt` and `serverSeq`, with status moving forward only (planned → started → done). The owner edits all fields, including `cancelled`. Owner job writes bump `jobsRev` of newly assigned workers.
- Firestore emulator rules tests: 14 tests, including assigned-job read/list, worker status transitions, worker field limits and owner-only job edits.
- **Rules and app must be published together:** the Phase 2 rules require the new job fields, so an old app build (1.3.0 or older) cannot write team jobs after the new rules are published. The live Firebase project still has the older rules; they were not published.

## Staff app, Phase 1: team roles and security

No database schema change (Room schema v4). No release yet.

### Changed

- Firestore rules now enforce roles: only the owner creates, edits and deletes shared jobs. A member writes only their own work entries. Only the owner can change a member document (the job revision counter).
- The invite code moved from the team document to the owner-only `teams/{teamId}/private/invite` document. Members can no longer read it, so a removed member cannot read the current code. Joining resolves `inviteCodes/{code}` only; invite codes cannot be listed. Teams created by 1.3.0 are migrated by the owner on the first refresh or rotation.
- `memberCount` can go up only in the same commit that adds the joining member with a valid code. It can go down only when a member leaves (own member document deleted in the same commit) or when the owner removes a member. Non-members can no longer change it.
- Team screen: the invite card and the job buttons (add, edit, delete) are shown to the owner only. A worker keeps Add work / edit own work and Leave team. The repository also blocks job writes from a worker before it reaches the server.
- New Firestore emulator rules tests in `firebase/rules-test` (13 tests: owner, worker, removed member, outsider, migration of a 1.3.0 team). The in-memory test backend follows the same rules.

## v1.3.0 - 2026-12-26 (pre-release)

Version code 12. No database schema change (Room schema v4). Backup format v2 is unchanged.

### Changed

- Team sharing now uses Firebase (Cloud Firestore and anonymous Firebase Authentication) instead of the Node team server. Teams, invite codes, shared jobs and work entries sync through Firebase project `kostas-coding-ai`; there is no server address to enter. The Team screen shows only Create a team and Join a team.
- Old sessions from the Node team server are dropped on upgrade (the shared copy on the phone is cleared). The Node server code and its tests were removed.
- Sync sends each batch as one atomic Firestore commit with `updateTime` preconditions. A concurrent change fails the commit and the app retries with fresh data.
- Firebase security rules are in `firebase/firestore.rules`; publish them in the Firebase Console before sharing teams.
- Team tests now use an in-memory backend with the same rules as Firestore; the live Firestore test runs only with `FIREBASE_LIVE_TEST=1`.

## v1.2.2 - 2026-12-26 (pre-release)

Version code 11. No database schema change (Room schema v4). Backup format v2 is unchanged.

### Fixed

- Dropdown menus now open directly under their field instead of below the helper text. The helper text stays below the field and is covered only while the menu is open. This fixes the language menus in setup, Settings and invoices, and also the currency, date format, client, colleague, job, status, repeat and payment menus.

## v1.2.1 - 2026-12-26 (pre-release)

Version code 10. No database schema change (Room schema v4). Backup format v2 is unchanged; backups with the `lt` language tag still restore.

### Added

- Russian language: the full interface, PDF invoices, earnings reports, CSV, email text and backup screens are now available in English, Lithuanian and Russian. Dates, numbers and money follow the selected language.
- Edit invoice before sending: a prominent "Edit invoice" button on a draft or ready invoice opens an edit form for the invoice date and due date and, for a one-job invoice, the amount. More options let you change the invoice language, notes and payment instructions. Saving rebuilds the invoice line items, VAT, totals and seller/client/job snapshots, and recalculates the linked job billing. Payments and the balance of a paid invoice are kept. Sent invoices cannot be edited.
- Language choice is now a dropdown menu: during setup, in Settings → Language and in the invoice builder. An invoice starts in the app language and can use English, Lithuanian or Russian per invoice.
- Onboarding has a Continue button below the language dropdown.

### Changed

- New edit-invoice and sent-invoice strings in all three languages.
- The Download and release notes structure now lists the three languages and invoice editing.

### Tests

- 99 JVM/Robolectric unit tests: three-language resource parity (keys, placeholders, Lithuanian diacritics, Cyrillic text), three new `RepositoryWorkflowTest` invoice edit tests (single-job edit with items, VAT, snapshots and job billing; VAT recalculation; combined invoice edit, sent-invoice block and validation), plus Russian backup, CSV and PDF tests.
- Instrumented tests updated for the Russian language, the onboarding Continue button and the Settings language dropdown.

## v1.2.0 - 2026-12-26 (pre-release)

Version code 9. Room schema v4 (automatic upgrade from v3). Backup format v2; older format v1 backups still restore.

### Added

- Repeating jobs: every week, every 2 weeks or every month. The app adds the next visits as planned jobs, up to 2 weeks ahead. "Stop repeating" on a job removes only the planned visits that were not touched.
- One invoice for several jobs: on a client page, "One invoice for unpaid jobs" puts all finished unpaid jobs of that client on one invoice. Each job stays its own line. A payment for the invoice is shared over its jobs, oldest first.
- Client page: "Owed now", "Paid so far", usual rate, usual payment time, Call, Text, Email and Directions buttons, and the one-invoice shortcut.
- Week planner on the Jobs screen: switch between List and Week. The week runs Monday to Sunday, shows the week total and has a "+" button on each day to add a job on that date.
- Mileage: write the distance driven on each job (miles or kilometres) and set a rate per mile or km. The Earnings screen shows total distance and the mileage allowance. Saved distances convert when you change the unit.
- Optional VAT for VAT-registered users: VAT number and rate under Settings → Tax and mileage. Each job has "Add VAT"; invoices show subtotal, VAT and the VAT number. VAT is added on top and is never part of the earnings split.
- Tax section on the Earnings screen, CSV report and PDF report: VAT collected, distance driven and mileage allowance.
- Before and after photos on a job: take a photo or pick one from the gallery. Photos stay in the app's private storage, are made smaller and are not in the backup file.
- App lock: ask for fingerprint, face or the phone screen lock when the app opens, and again after one minute away. While it is on, the app preview is hidden in the recent apps list and invoice reminders do not show the client or the amount.
- Invoice detail: an "Add payment" button records money received for the whole invoice, pre-filled with the amount left to pay.

### Changed

- Settings: new "Tax and mileage" card. The app lock switch sits with payment reminders.
- Earnings: "Total generated" includes VAT on jobs where VAT is added. Worker shares do not include VAT.
- Backup files now use format version 2 and include repeating job series and the job links of combined invoices. Format version 1 backups still restore.
- Jobs: explicit List / Week switch. A link from Home or a client with a filter always opens the list, so no filter is silently lost.
- Client page: the contact buttons wrap to a second line on small screens.

## v1.1.1 - 2026-12-25 (pre-release)

Version code 8. A more professional look. No data changes: the database stays at version 3.

### Changed

- New colour theme: deep navy and green on a calm grey-white background, in light and dark mode. All text keeps WCAG AA contrast.
- Home: the date is shown above the title, and the "Clients still owe you" card has a navy gradient.
- Cards have a soft shadow. Money figures use same-width digits, so amounts line up.
- Selected filters are navy. The selected bottom tab has a soft green mark and a bold label.
- Each client and colleague has their own avatar colour.
- New app icon: a page with a green tick.

## v1.1.0 - 2026-12-25 (pre-release)

Version code 7. Easier for ordinary users, with a new look. Existing data stays: the database upgrades itself from version 2 to 3. Published by the tag-driven release workflow as a pre-release until the manual physical-device checklist in `TESTING.md` passes.

### Added

- Home: a "What to do next" list. It shows late invoices first, then invoices to send, unpaid jobs, jobs that need to be finished, and missing business details. A tap opens the right record.
- Home: one large figure for everything clients still owe, for all dates. An "Add job" button on Home.
- Job form: Today and Yesterday buttons, one-tap hours, and "Same as before" suggestions from earlier jobs for the same client. The rate comes from the client, then the client's latest job, then the default rate. A single client is chosen automatically.
- Jobs: a "Not paid" filter.
- Optional reminders for invoices that are late or due within three days.
- Optional team work with a self-hosted server (see README).

### Changed

- New look: light top bars with large titles, larger text and buttons, clearer icons, client initials on job cards.
- Job form: the total and Save button stay in view above the keyboard. Address, status and notes are under "More options".
- Job details: "Add payment" and "Create invoice" are at the top. The split shows only for shared jobs.
- Payments start with the amount that is left to pay.
- Invoices: "Email invoice" is the main button when an invoice is ready.
- Settings: Clients, Colleagues, Earnings, Team, Backup and Updates are at the top.

### Fixed

- "Add my first job" now opens the job form, not the job list.
- The rate of a client was ignored when a default rate was set.
- Status bar icons were hard to see on the dark top bar.
- Team sync: an edit made during a sync could be replaced by a colleague's change. Leaving a team during a refresh could bring the old session back.

## v1.0.5 - 2026-12-24 (pre-release)

Version code 6. Simple-mode UI update to make the app easier for ordinary users. Published by the tag-driven release workflow ([run 51580650356](https://github.com/Litas-dev/work-log-android/actions/runs/51580650356)) as a pre-release until the manual physical-device checklist in `TESTING.md` passes. Includes all v1.0.4 changes.

- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.0.5
- APK: `work-log-1.0.5.apk` (11,255,676 bytes)
- SHA-256: `b358b923fe31c2ef4201991ca414d2999613a502e78683adb2eff9d30d939c0f`
- Signing certificate SHA-256: `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`
- Verified: release workflow [run 51580650356](https://github.com/Litas-dev/work-log-android/actions/runs/51580650356) passed the unit, Android 14 emulator (`OK (10 tests)`) and release jobs and published the signed v1.0.5 pre-release on 2026-12-24.

### Changed

- Dashboard now shows three main figures: Outstanding, My earnings and Unpaid invoices. Completed jobs, job value, payments received and colleagues' earnings sit behind "Show more figures". Colleagues' earnings appear only when colleagues exist.
- Removed the repeated Clients, Colleagues and Earnings buttons from Dashboard and Jobs. They remain in Settings → Manage.
- New jobs are Completed by default. The job form hides the earnings split until a colleague exists. Removed the separate "Worked with" field. Added a "Add client" shortcut inside the job form. The expense-split switch shows only when two or more workers share the job.
- Payments: payment reference and notes are now under "More options".
- Invoices: the list filter has three choices: All, Unpaid, Paid. The invoice builder puts language, payment instructions and notes under "More options". New invoices start in the app language instead of always English.
- Settings: the defaults card is now "Preferences", with an "Advanced settings" fold for invoice numbering, date format, updates and other options.
- Job details: one Delete button (top bar) instead of two. Duplicate job is a full-width button.
- Plain words in English and Lithuanian for split amounts, invoice balance, share totals and test versions.

## v1.0.4 - 2026-12-24 (pre-release)

Version code 5. Published by the tag-driven release workflow ([run 51570605913](https://github.com/Litas-dev/work-log-android/actions/runs/51570605913)) as a pre-release until the manual physical-device checklist in `TESTING.md` passes. Includes all changes from v1.0.3.

- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.0.4
- APK: `work-log-1.0.4.apk` (11,252,918 bytes)
- SHA-256: `b4bf4dafe9f15b5990dadc2aeeba8dfed7fd7e95f9f1049e529754f7c71d032d`
- Signing certificate SHA-256: `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`

### Fixed

- Additional expenses on an invoice now show quantity 1 and the expense amount in the QTY / HRS and RATE columns instead of `-`. Older saved invoices show the same values. The invoice total does not change.
- Release workflow [run 51570605913](https://github.com/Litas-dev/work-log-android/actions/runs/51570605913) passed 66 unit tests and 10 instrumented tests (`OK (10 tests)`) and published the signed v1.0.4 pre-release.

## v1.0.1 - 2026-12-23 (pre-release)

Version code 2. Published by the tag-driven release workflow ([run 51361610648](https://github.com/Litas-dev/work-log-android/actions/runs/51361610648)) as a pre-release until the manual physical-device checklist in `TESTING.md` passes.

- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.0.1
- APK: `work-log-1.0.1.apk` (11,211,222 bytes)
- SHA-256: `57f90a0cf3de5bed0c6b08b5ffa743bef63691bb79fc9d4e402cf79564369bcb`
- Signing certificate SHA-256: `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`

### Added

- Instrumented test suite and CI workflow described below, verified green on GitHub Actions (64 unit tests and 9 emulator instrumented tests).

### Fixed

- UI completion callbacks now run on the Android main thread.
- List items now use string-prefixed `LazyColumn` keys to prevent key collisions.
- Emulator CI script and KVM/DNS setup fixed; live update test retries transient network failures.

## v1.0.2 - 2026-12-23 (pre-release)

Version code 3. Published by the tag-driven release workflow ([run 51370255033](https://github.com/Litas-dev/work-log-android/actions/runs/51370255033), attempt 2) as a pre-release until the manual physical-device checklist in `TESTING.md` passes.

- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.0.2
- APK: `work-log-1.0.2.apk` (11,211,704 bytes)
- SHA-256: `982e5f074357fd76567b795a6d97ca7531ecff62a47b0258ad8ad008d85cfb04`
- Signing certificate SHA-256: `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`

### Added

- Settings → About now shows "Built and maintained by Byts2 Ltd" in English and Lithuanian. README also credits Byts2 Ltd.

### Changed

- Includes all fixes and tests from v1.0.1; v1.0.1 and v1.0.0 pre-release APKs are superseded.

### Fixed

- CI unit jobs prefetch the Robolectric Android 14 runtime jar from the Google Maven Central mirror with retries, avoiding a Maven Central HTTP 429 transient failure that failed the first release attempt and main CI runs.

## v1.0.3 - 2026-12-24 (pre-release)

Version code 4. Published by the tag-driven release workflow ([run 51565591213](https://github.com/Litas-dev/work-log-android/actions/runs/51565591213)) as a pre-release until the manual physical-device checklist in `TESTING.md` passes.

- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.0.3
- APK: `work-log-1.0.3.apk` (11,252,900 bytes)
- SHA-256: `8cadb3c4f180342f8ba1b0e6ddb47aa271c613654f332ab3642a616511d34c27`
- Signing certificate SHA-256: `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`

### Added

- Release workflow [run 51565591213](https://github.com/Litas-dev/work-log-android/actions/runs/51565591213) passed 66 unit tests and 10 instrumented tests (`OK (10 tests)`) and published the signed v1.0.3 pre-release.
- Settings → Backup and restore → Google Drive backup: "Save to Google Drive" and "Restore from Google Drive" open Android's file picker, where the user selects Google Drive. This uses the existing backup format and validation. It does not add Google Sign-In, a Google Drive SDK or API keys; the Google Drive app must be installed and signed in.
- CI verified green in run [51391078744](https://github.com/Litas-dev/work-log-android/actions/runs/51391078744) (commit `db9847882e14efb93dea43a20264f506b7da862e`): 66 JVM/Robolectric unit tests and 10 instrumented tests (`OK (10 tests)`), including the new demo data / bottom-navigation test and the live v1.0.2 update check.
- Settings → Demo data: "Load demo data" adds two demo clients, two demo colleagues, three demo jobs (two completed with invoices and payments, one scheduled), and "Remove demo data" deletes only those tracked demo records, leaving real user data in place. Demo values used to fill empty business fields are cleared again when they are still unchanged.
- Demo data unit tests and a new instrumented test for demo loading/removal and bottom-tab navigation.
- Instrumented test suite under `app/src/androidTest` (10 tests) running on an Android 14 (API 34) emulator/device:
  - full Compose UI business journey on the real database, including Lithuanian invoice creation, dashboard totals, app language switch and activity-restart persistence;
  - demo data load/removal and bottom-tab navigation regression test;
  - native invoice and earnings-report PDF verification with PDFBox text extraction and `PdfRenderer` checks;
  - real SQLite close/reopen, backup/restore round trip with tamper rejection, and v1→v2 migration;
  - email/share/print intent and byte-level checks;
  - live GitHub Release check, APK download, SHA-256/package/version/signature verification and installer-intent checks.
- `.github/workflows/android-tests.yml` running unit tests and Android 14 emulator instrumented tests; the release workflow now requires it before signing/publishing.
- CI verified green in run [51357035012](https://github.com/Litas-dev/work-log-android/actions/runs/51357035012) (commit `34b2bdedb6b002657bacd5d9332ef5ac695adaba`) and earlier run [51353724624](https://github.com/Litas-dev/work-log-android/actions/runs/51353724624) (commit `4946fb39b89273f849d93fcad2922574a6bc9a10`): 64 unit tests passed and the emulator job passed all 9 instrumented tests. The emulator job enables KVM permissions, sets emulator DNS to `8.8.8.8`, and runs its script as single-line commands because the emulator action executes each line in a separate shell. The live GitHub update test retries transient network failures without relaxing assertions after one CI run hit a transient `api.github.com` connection failure right after emulator boot.

### Fixed

- Bottom navigation now resets to a clean top-level stack instead of restoring saved tab state. Tapping Dashboard can no longer reopen Settings after a longer job or invoice flow; all bottom tabs always open the selected screen.
- Opening Settings from the invoice builder now returns to Dashboard with the back button instead of leaving the invoice flow underneath.
- UI completion callbacks from Room/DataStore work now run on the Android main thread (`onMain`), preventing `setCurrentState must be called on the main thread` crashes when navigating after saving.
- `LazyColumn` items now use string-prefixed keys (`job:`, `payment:`, `invoice:`, `client:`, `worker:`, etc.). Raw integer entity IDs could collide with Compose's default index keys in mixed keyed/unkeyed lists and crash once an ID reached the slot index.
- Live update test adapted to the v1.0.0 pre-release: stable checks must ignore it, opt-in prerelease checks find and verify it.

### Changed

- New invoices now default to English regardless of the app language. The invoice builder still lets the user choose Lithuanian for each invoice. Demo data invoices are also English.
- v1.0.0 GitHub Release marked **pre-release, not acceptance-ready**; its APK predates the fixes above. 1.0.0 must not be declared ready until real-device acceptance checks pass (see `TESTING.md`).

## v1.0.0 - 2026-12-23 (pre-release)

Initial signed build.

### Added

- Offline-first Work Log app for self-employed workers and small teams.
- Job management with automatic totals, expenses, statuses, duplication and configurable earnings splits.
- Client database with search, archive protection and financial history.
- Colleague management with default shares, archive protection and preserved historical earnings.
- Payment tracking with partial, full and overpaid states, duplicate protection, editing and deletion.
- Earnings overview with breakdowns by worker, client, month and job, plus CSV and PDF export.
- Invoice generator with automatic numbering, snapshots, staged invoices, drafts and status workflow.
- Native A4 PDF invoices in English or Lithuanian with save, share, print and email chooser support.
- Versioned JSON backup and restore with strict validation and transactional replacement.
- Business settings, supported currencies GBP, NOK and EUR, themes, date formats and preferences.
- Full English and Lithuanian interface resources, including PDF and backup text.
- GitHub Releases update checker, SHA-256 verification, APK package/version/signature verification and installer hand-off.
- GitHub Actions workflow that runs tests, builds a signed APK, verifies it and publishes the release with checksum.
