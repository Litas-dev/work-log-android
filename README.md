# Work Log

Offline-first Android app for self-employed workers, independent contractors, tradespeople and small teams. Record completed jobs, split earnings with colleagues, track partial and full payments, and issue professional PDF invoices. The app works offline, with no ads and no tracking. Team sharing is optional and syncs through Firebase (Cloud Firestore). The GitHub build receives signed updates directly from GitHub Releases; a separate Play build is prepared for Google Play (see [GOOGLE_PLAY.md](GOOGLE_PLAY.md)).

**Repository:** https://github.com/Litas-dev/work-log-android  
**Latest release:** https://github.com/Litas-dev/work-log-android/releases

GitHub `/releases/latest` does not show pre-releases. The latest release is a pre-release, so the **Latest release** link opens the releases page, where v1.5.0 is listed. The in-app update check skips pre-releases unless test versions are enabled (see [Update installation](#update-installation)).

Version 1.5.0 (pre-release) · Next, not released: 1.6.0 (versionCode 19, Google Play preparation) · Android 8.0+ (API 26) · English, Lithuanian and Russian

> **Release status: pre-release, not acceptance-ready.** v1.5.0 is the current pre-release: it adds a team data privacy notice, owner-only delete of all team data and invite-code cleanup in member documents, on top of days off (v1.4.4), join approval (v1.4.2), English-only invoices and the more reliable update download (v1.4.3), the staff app with worker mode, email sign-in and collected payments (v1.4.0), and team sharing on Firebase (v1.3.0). Automated tests pass and the v1.5.0 Firestore rules are live in the production project; real-device acceptance checks are still pending. The next version, 1.6.0 (unreleased), adds a Google Play build, in-app account deletion and privacy pages; see [GOOGLE_PLAY.md](GOOGLE_PLAY.md). See [TESTING.md](TESTING.md) and [CHANGELOG.md](CHANGELOG.md).

---

## Download and install (users)

1. Open [Releases](https://github.com/Litas-dev/work-log-android/releases) on your Android phone. The latest published item is the v1.5.0 pre-release. Do not treat a pre-release as the accepted production build.
2. Download the latest published APK, `work-log-1.5.0.apk` (testers/pre-release only). You can also download it from the download page: https://work-log-download-bb4b47.freebuff.site
3. Optionally verify the file against the `SHA-256` value in the release notes or the `work-log-1.5.0.apk.sha256` asset.
4. Open the downloaded APK. Android will ask you to allow installing apps from your browser or file manager the first time. Allow it for that app, then confirm the installation.
5. Open **Work Log**, choose **English**, **Lietuvių** or **Русский**, and start adding clients and jobs.

The app works fully offline. Without a team, internet is used only when you check for updates or send/share an invoice through your email app. Team sync is optional and uses Firebase.

### Update installation

The GitHub build updates through GitHub Releases. The Google Play build does not check for or install updates itself; Google Play updates it, and its update card and switches are hidden. In the GitHub build, open **Settings → Application updates**:

1. **Check for updates** asks the public GitHub Releases API for the newest release and compares it with the installed version. It skips pre-releases unless **Include test versions (pre-releases)** is enabled under **Settings → Advanced settings**.
2. **Download and install update** downloads the APK, verifies its SHA-256, package name, strictly newer version and signing certificate, then opens Android's package installer. A failed download is retried, and if GitHub stays unreachable the app tries the same file from the download-page mirror (`https://work-log-download-bb4b47.freebuff.site/download/work-log-<version>.apk`); the same SHA-256 and signature checks apply. The download page uses the same mirror link (`/download/work-log-<version>.apk`), so the phone browser downloads the APK from the page's own site instead of a GitHub link.
3. Android always asks you to confirm. Work Log never installs an update silently and never claims an update is installed before Android confirms it.
4. Updates install over the existing app and **keep your database and settings** — do not uninstall Work Log before updating.
5. Older versions are never installed over newer ones. Drafts are always skipped. Pre-releases are skipped unless test versions are enabled, and even then they are never installed automatically.

Android may ask you to allow **Install unknown apps** for Work Log. This is Android's standard permission for APKs distributed outside Google Play; Work Log never bypasses it.

**Important:** every release is signed with the same private key. Keep using the same keystore for all future versions. A new key would make Android reject the update as a different app.

v1.5.0 pre-release facts:

- Status: **pre-release** on GitHub Releases until the manual device checklist in [TESTING.md](TESTING.md) passes.
- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.5.0 (published 2026-12-28 by the tag-driven signed release workflow, run 52307447463)
- APK: `work-log-1.5.0.apk` (12,249,341 bytes)
- SHA-256: `c9c35780d461d5404ac1f4366ec2397be5996f878b9ed21c6917a4c177767dff`
- Package: `com.worklog.app`, versionCode 18, Room schema v8
- Download page: https://work-log-download-bb4b47.freebuff.site serves `/download/work-log-1.5.0.apk` through the site mirror with the same size and SHA-256 as the GitHub release asset
- Firestore rules: the v1.5.0 rules (610 lines, SHA-256 starts `f594ea0f423fead4`) are live in the Firebase project `kostas-coding-ai` since 2026-12-28. They add the owner delete of all team data and clear the invite code from member documents (see Team work on Firebase below)

Earlier v1.4.4 pre-release facts:

- Status: **pre-release** on GitHub Releases until the manual device checklist in [TESTING.md](TESTING.md) passes.
- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.4.4 (published 2026-12-27 by the tag-driven signed release workflow, run 52150181700)
- APK: `work-log-1.4.4.apk` (12,242,536 bytes)
- SHA-256: `944f673372a21167da1eaac6e575dcb328c9a435e2b1d4cfb1c0b79ddc3b0120`
- Package: `com.worklog.app`, versionCode 17, Room schema v8
- Firestore rules: shipped with the v1.4.4 rules (554 lines), replaced by the v1.5.0 rules on 2026-12-28

Earlier v1.0.5 pre-release facts:

- Status: **pre-release** on GitHub Releases until the manual device checklist in [TESTING.md](TESTING.md) passes.
- Includes all v1.0.4 changes: additional expenses show quantity 1 and the expense amount in the QTY / HRS and RATE columns, Settings → Demo data, the bottom-navigation fix, Google Drive backup shortcuts, and the Byts2 Ltd credit.
- Simple-mode changes (versionCode 6): three main dashboard figures with "Show more figures"; the job form hides the split until a colleague exists and defaults new jobs to Completed; "Add client" inside the job form; payment reference and notes under "More options"; invoice filters reduced to All / Unpaid / Paid; invoice language, payment instructions and notes under "More options"; new invoices start in the app language; Settings has an "Advanced settings" fold; plain words; one Delete button on job details.
- Release: https://github.com/Litas-dev/work-log-android/releases/tag/v1.0.5 (published 2026-12-24 by the tag-driven signed release workflow, [run 51580650356](https://github.com/Litas-dev/work-log-android/actions/runs/51580650356))
- APK: `work-log-1.0.5.apk` (11,255,676 bytes, signed with APK Signature Scheme v2)
- SHA-256: `b358b923fe31c2ef4201991ca414d2999613a502e78683adb2eff9d30d939c0f`
- Signing certificate SHA-256: `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`
- Package: `com.worklog.app`, versionCode 6

---

## Features

- **Home** — the amount clients still owe you, and "What to do next": late invoices, invoices to send, unpaid jobs, jobs to finish and missing business details. Your figures show earnings, payments received and unpaid invoices for today, this week, this month, this year or a custom range. Tap anything to open it.
- **Jobs** — quick entry with Today/Yesterday, one-tap hours, the usual rate and suggestions from earlier jobs for the same client; a "Not paid" filter; create, edit, duplicate, view and delete jobs; new jobs start as Completed (status can be changed to scheduled, in progress or cancelled); hours, hourly rate, expenses and optional notes; automatic total preview; "Add client" inside the job form; **Who will work?** gives the job to team members, with start and end time and "The worker collects the money"; the earnings split appears when you share the money with them, with live validation that percentages total exactly 100%; "Also split the expenses" shows with two or more workers; block deletion when payments or invoices exist. A **List / Week** switch shows a simple week planner (Monday to Sunday, week total, a "+" button on each day to add a job on that date). **Repeating jobs** can repeat every week, every 2 weeks or every month: the app adds the next visits as planned jobs up to 2 weeks ahead, and "Stop repeating" removes only untouched planned visits. **More options** holds the job address, **miles or kilometres driven** (for tax records, not shown on invoices), status and notes. When VAT is on, each job has "Add VAT". Before and after **photos** can be taken with the camera or picked from the gallery.
- **Clients** — full contact and billing details, optional default hourly rate, search, archive/restore, job history, invoices, completed job count, total value and outstanding balance. The client page shows **owed now**, **paid so far**, usual rate and usual payment time, with **Call, Text, Email and Directions** buttons and a **One invoice for unpaid jobs** shortcut. Clients with financial records cannot be deleted, only archived.
- **Colleagues** — your team members with an account (invite them on the Team screen; people without an account can no longer be added); contact, default share and notes; archive/restore; earnings history, monthly earnings and completed job shares. Historical earnings are stored snapshots and never change when a colleague's name or default share is edited.
- **Team work (optional)** — create a team, or ask to join one with an invite code. **Join approval:** a person who enters the invite code sends a request. The owner sees the request on the Team screen and taps Accept or Decline. A pending person sees only a waiting screen (Check again, Cancel request) and no team data: no members list, jobs, entries, payments or invite code. If the owner declines, the person is released from the waiting screen and the Team tab shows the answer. The owner creates jobs with assigned workers, start and end time, contact name and phone, amount to collect and a status (planned, started, done, cancelled), and sees a team calendar. A worker gets a worker mode: Today (next job with Directions, Call, Start, Finish), Calendar (day and week), My payments, and Settings with Leave team. Each member adds their own hours and expenses. The job card shows the combined hours and expenses and who added each entry. Shared data is separate from private jobs, payments and invoices. Each team has its own data space and membership is checked by Firebase security rules on every read and write. A worker syncs only jobs assigned to them; when the owner unassigns a job, it leaves the worker's phone at the next sync. A removed member loses access at once and their phone clears the shared copy at the next sync. Changes save offline and sync in the background, when the Team screen is open, and on **Sync now**. A worker's phone shows a local reminder before a job and a notification when a job is new, changed or cancelled. There is no push service: these alerts come from the phone's background sync and can be delayed. A worker can link an email and password and sign in on a new phone. A worker records collected payments (cash, card or transfer) on an assigned job; records are write-once and a mistake is fixed with a linked negative correction. The owner sees "Cash to collect", with totals per worker and per job, warnings for a different amount or a finished job without payment, marks cash handed over once, and can link a payment to a private payment record (the link stays on the phone). A worker can mark days off in the worker app (Days off tab): tap a date when they cannot work, and remove it later if plans change. The owner gets a red warning in the job editor ("Assigned workers" in the team job dialog and "Who will work?" in the owner's job form) when an assigned worker has marked the job date as a day off; the owner can still assign and save. Leaving the team warns about unsynced changes and cash not yet handed over. A short privacy notice "Team data in Firebase" appears before creating or joining a team, on the owner's Team screen and in the worker's Team settings; it lists what is stored in Firebase and that the owner can delete all team data. The owner can use **Delete team and data** on the Team screen to erase the team, members, invite code, all shared jobs (also removed jobs with the client contact name and phone), hours, payments and days off from Firestore; private data stays on the phone and workers' phones clear the shared copy at the next sync.
- **Payments** — separate dated transaction per payment; the invoice is picked automatically when the job has one; bank transfer, cash, card or other; reference and notes under "More options"; unpaid, partially paid, fully paid and overpaid states with credit shown; duplicate-payment warning; edit/delete with automatic recalculation.
- **Earnings overview** — totals for generated value, my share and colleagues' share, broken down by worker, client, month and job; a **Tax** section with VAT collected, distance driven and mileage allowance; private to the app; CSV and PDF report export (both include the tax section).
- **Invoices** — built from actual completed jobs; **One invoice for unpaid jobs** on a client page puts several finished unpaid jobs (one client, one currency) on one invoice, one line per job; payments for an invoice are shared over its jobs, oldest first; an **Add payment** button on the invoice records money received for the whole invoice, pre-filled with the amount left to pay; invoices are always in English; a draft or ready invoice has an **Edit invoice** button: change the dates, the amount of a one-job invoice, notes and payment instructions, and saving updates the line items, VAT, totals, snapshots and linked job billing; sent invoices cannot be edited; the list filters are All, Unpaid and Paid; automatic unique numbers (`INV-001` style) with configurable prefix and next number; full or partial/staged invoices with explicit confirmation; labour and expense line items; when VAT is added, the invoice shows subtotal, VAT and the VAT number; automatic payment history and remaining balance; draft, ready, sent, partially paid, paid and overdue states; snapshot of seller, client and job so later edits never change an issued invoice.
- **PDF invoices** — native `android.graphics.pdf` A4 documents with selectable text, navy header, green balance highlight and consistent spacing; subtotal, VAT line and VAT number when VAT is added; always in English, whatever the app language; save, share, print and reopen. Colleague names and earnings are **never** included.
- **Email invoices** — generates the PDF and opens Android's email chooser pre-filled with recipient, subject, body and attachment. The invoice is not marked sent automatically; the user marks it sent manually.
- **Settings** — business details, bank account, currency (GBP, NOK or EUR), payment terms, default rate, **Tax and mileage** (VAT registered, VAT number, VAT rate, miles or kilometres, rate per mile or km), **App lock** (fingerprint, face or phone screen lock), payment reminders, demo data (load and remove), manage links (clients, colleagues, earnings, backup, updates), language and light/dark/system theme. Invoice prefix and next number, date format, payment method, expense-split default, automatic update checks and test-version toggle sit under "Advanced settings".
- **App lock** — optional fingerprint, face or phone screen lock when the app opens and again after one minute away. While it is on, the app hides its preview in the recent apps list, and invoice reminders show no client or amount. The app stores no PIN; it uses the phone's own screen lock.
- **Backup and restore** — versioned JSON backup (format v2; format v1 files still restore) with strict validation and transactional restore; the backup includes repeating job series and combined-invoice job links; job photos stay on the phone and are not in the backup file. CSV earnings report; PDF earnings report. Export and import use Android's Storage Access Framework. The **Google Drive backup** shortcuts open the same file picker; choose Google Drive there to save or restore. Google Drive must be installed and signed in on the device. Work Log does not sign in to Google or connect to Drive directly.
- **GitHub updates** — WorkManager periodic check, optional check at app start, manual check, release notes, download size, progress and installation status.

### Privacy and money rules

- Private data is stored locally in a Room database. No analytics, ads or third-party SDKs. Shared team jobs, work entries, collected payments and days off sync only after you create or join a team, and only to the Firebase project `kostas-coding-ai` (anonymous Firebase sign-in; adding an email and password is optional and used only to sign in on a new phone). Team data is not part of the JSON backup. The team privacy notice is in [Team work on Firebase](#team-work-on-firebase) below. Removed jobs stay in Firestore as removed records until the owner deletes all team data in the app.
- Android cloud backup is disabled for the app (`allowBackup=false`) so financial data is not copied to Google backups without the user's action. Use the built-in backup export, including Google Drive through Android's file picker.
- Work Log needs no account for private use and does not use Google Sign-In or a Google Drive SDK. A team uses a Firebase account (anonymous by default; an email and password can be linked for sign-in on a new phone). The Google Play build has no self-update permission and is updated by Google Play. A Drive backup is copied only when the user chooses Google Drive in the system file picker.
- Money is stored as integer minor units plus its currency code; hours and percentages use `BigDecimal`. No floating-point money arithmetic is used. VAT is computed on the net amount (HALF_UP), added on top, and kept out of the earnings split. Each job and invoice keeps the VAT rate it was created with. Job distances are stored as plain numbers in the chosen unit (miles or kilometres) and converted when the unit changes.
- Job photos are copied into the app's private files folder, scaled down, and never leave the phone (not in the backup, not in invoices).
- The app never converts between currencies. Each job, payment and invoice stores its own currency. Currency can be changed only before the first job, invoice or payment exists; after that it is locked with an explanation.
- Colleague earnings are private internal data and are excluded from invoice entities, PDFs and email templates.

---

## Technology and architecture

- **Language:** Kotlin 2.2.21
- **UI:** Jetpack Compose, Material 3, custom navy/green theme, Compose BOM 2025.12.01, Navigation Compose
- **Architecture:** MVVM with a single app-scoped `WorkLogViewModel`, Repository pattern, clean separation of domain/data/UI
- **Database:** Room 2.8.3 (schema v8, exported schema, `MIGRATION_1_2` through `MIGRATION_7_8`, seed callback, foreign keys, transactions). v3 adds phone-local team tables. v4 adds repeating job series, VAT fields, job distance, job links on invoice items and job photos. v5–v8 add the team-mode fields, collected payments, account links and days off.
- **Async:** Kotlin Coroutines and Flow
- **Preferences:** DataStore Preferences
- **Background work:** WorkManager 2.11.0
- **PDF:** Native `android.graphics.pdf.PdfDocument` (no third-party PDF library)
- **JSON:** kotlinx.serialization
- **Build:** AGP 8.13.2, Gradle 8.13, JDK 17, compileSdk/targetSdk 36, minSdk 26
- **Tests:** JUnit 4, Robolectric 4.16.1, Room testing, coroutines-test; AndroidX Test + Compose UI Test + PDFBox-Android for instrumented emulator tests. Team tests use an in-memory backend with the same rules as Firestore; an optional live Firestore test (`FIREBASE_LIVE_TEST=1`) runs against the real project

### Project layout

```
app/src/main/java/com/worklog/app/
├── AppContainer.kt              Manual dependency container
├── MainActivity.kt              Single Activity, Compose entry
├── WorkLogApplication.kt        Container init and update scheduling
├── data/
│   ├── database/                Room entities, DAO, database, migration/seeding
│   └── repository/              Repository, inputs, DataStore preferences
├── team/                        Team API client, offline-first repository, WorkManager sync
├── domain/
│   ├── calculator/              FinancialCalculator (all money maths)
│   ├── model/                   Models, error codes, enums, reporting
│   └── usecase/                 BuildEarningsReportUseCase
├── localisation/                Locale formatters, invoice email/share intents
├── notifications/               Worker job alerts and reminder notifications
├── pdf/                         Invoice/report PDF generators, print adapter, layout
├── backup/                      Versioned JSON backup/restore, CSV exporter
├── update/                      GitHub Releases manager, selector, cache, WorkManager worker
└── ui/
    ├── components/              Shared cards, fields, badges, period filter
    ├── theme/                   Material 3 colour schemes and typography
    └── *.kt                     Dashboard, jobs, clients, workers, payments,
                                 invoices, earnings, settings, navigation
app/src/main/res/
├── values/                      English strings (UI, PDF, backup), theme, colours
├── values-lt/                   Complete Lithuanian strings
├── values-ru/                   Complete Russian strings
├── values-night/                Dark theme launch background
├── drawable/, mipmap-*          Launcher icon
└── xml/                         FileProvider paths, locale config
app/src/test/                    JVM + Robolectric tests
app/src/androidTest/             Instrumented tests (PDF, DB/backup, intents/print, UI E2E, live update)
app/src/play/                    Play build manifest (removes REQUEST_INSTALL_PACKAGES)
play/                            Play store icon (512×512) and feature graphic (1024×500)
firebase/                        Firestore rules, emulator config, Node rules tests
.github/workflows/android-tests.yml  Unit tests + Play build check, rules tests + Firebase emulator tests, Android 14 emulator instrumented tests
.github/workflows/release.yml    Tag-driven signed release pipeline: APK + Play AAB artifact (requires android-tests)
GOOGLE_PLAY.md                   Google Play setup, forms, store text and release steps
```

### Data integrity

- Multi-row financial operations (job + worker allocations, invoice + items + payment attachment, status changes, backup restore) run inside `RoomDatabase.withTransaction`.
- Foreign keys protect referential integrity: jobs reference clients (`RESTRICT`), payments reference jobs (`RESTRICT`) and invoices (`SET_NULL`), invoice items cascade from invoices, job worker snapshots keep a nullable link to workers (`SET_NULL`).
- Deleting a job with payments/invoices is blocked. Deleting a client or colleague with financial history is blocked and the UI offers archiving instead.
- Only completed jobs can receive payments or invoices. Only draft invoices can be deleted.
- Backup restore validates the whole file, percentages, earnings, foreign keys, invoice totals/items, VAT amounts, repeat series and payment links before clearing and replacing data in a single transaction.
- Combined invoices need finished, uninvoiced jobs of one client and one currency; jobs on an invoice can no longer be deleted or invoiced again. Repeated jobs never duplicate a visit date, and planned copies are created only up to two weeks ahead.

---

## Team work on Firebase

The team feature uses Firebase project `kostas-coding-ai`: anonymous Firebase Authentication plus Cloud Firestore. There is no team server to host. The app talks to the Firebase REST API directly (no Firebase SDK, no `google-services.json` in the repo).

Firebase config and the API key:

- No API key is stored in this repository. `app/build.gradle.kts` reads `FIREBASE_API_KEY` from the environment, from `~/.gradle/gradle.properties`, or from `-PFIREBASE_API_KEY=...`. Release builds stop with an error when the key is missing. In GitHub Actions, set the repository secret `FIREBASE_API_KEY` (Settings → Secrets and variables → Actions). `FIREBASE_PROJECT_ID` can be set the same way and defaults to `kostas-coding-ai`.
- A Firebase Web API key is not a server secret. It is compiled into every APK and can always be read from the app. Do not commit it and do not rely on encoding or hiding it. Restrict the key in Google Cloud Console → APIs & Services → Credentials. API restrictions: **Identity Toolkit API** and **Token Service API** (without the second one, every user loses the connection after one hour). Application restriction: Android apps, package `com.worklog.app` with the release certificate SHA-1 `DE:A0:9E:EF:7B:92:05:BD:54:E7:0A:29:7D:A2:4E:54:30:23:5A:89`. The app sends both values with every sign-in request (`FirebaseClientHeaders.kt`). Firestore requests do not use the key. Real access control comes from `firebase/firestore.rules`.
- If a key was ever committed or shared, treat it as leaked: delete or rotate it in Google Cloud Console, put the new key in the environment and in the `FIREBASE_API_KEY` GitHub secret, then resolve the GitHub secret scanning alert as revoked. Removing the key from files does not remove it from git history or from old APKs; rewriting history and deleting old releases is a separate, manual step.

Firestore layout:

```
teams/{teamId}                        name, ownerUid, seq, memberCount, pendingCount, createdAt
teams/{teamId}/private/invite         code (owner read only)
teams/{teamId}/members/{uid}          name, role, joinedAt, uid, jobsRev, status (+ inviteCode only while a request waits)
teams/{teamId}/jobs/{jobId}           shared job (assignedUids, startMinute, endMinute, contactName, contactPhone, amountToCollectMinor, status) + serverSeq
teams/{teamId}/entries/{entryId}      shared work entry + serverSeq
teams/{teamId}/payments/{paymentId}   collected payment or correction (write-once)
teams/{teamId}/daysOff/{docId}        worker day off (memberId + epoch day) + serverSeq
users/{uid}                           teamId (self only)
inviteCodes/{code}                    teamId, ownerUid
```

The security rules are in [firebase/firestore.rules](firebase/firestore.rules) with [firebase/firebase.json](firebase/firebase.json). The v1.5.0 rules (610 lines, SHA-256 starts `f594ea0f423fead4`) are live in the production project `kostas-coding-ai` since 2026-12-28; they replace the v1.4.4 rules (554 lines, SHA-256 starts `84543747c1ef3ec0`). The v1.5.0 rules add the owner delete of all team data and clear the invite code from member documents. The new rules refuse an owner accept that leaves `inviteCode` in the member document; the v1.5.0 app clears the code on join and on accept. With the new rules live, an owner still on 1.4.4 cannot accept a request from a 1.4.4 phone: update the owner phone first, or decline the request and let the person ask again from the new app. The app needs these rules: the default test rules allow only short-lived access and do not enforce membership. The v1.5.0 app release goes out on top of the live rules; if you change the rules later, publish app and rules together.

Access rules (enforced in the rules, not only in the UI):

- The invite code is stored in the owner-only `teams/{teamId}/private/invite` document. Only the owner can read it. A joiner resolves `inviteCodes/{code}` without reading the team document, so a removed member cannot read the code again. Invite codes cannot be listed. A pending member document carries the invite code only for the join request: the joiner clears it at once, and the owner clears it when accepting the request (the accept rule refuses a member document that still has the field). The owner or the member can also clear the field from an older member document (written by app 1.4.2 to 1.4.4). The app does this on every team refresh and sync. So active member documents give no worker a usable invite code (see the known limit below for pending requests).
- A member document is active when `status` is `active` or missing (members from older app versions). Only active members and the owner read team data. A join request has `status = pending`: that person can read only the team document (name, owner id, counters) and their own member document, and cannot read the members list, jobs, entries, payments or the invite document.
- Team documents are readable by active members, the owner and pending requesters (team document only; no other team data). Only the owner can create and edit shared jobs. A worker reads only jobs assigned to them (the app queries with `assignedUids array-contains uid`); a plain list of all jobs is refused for a worker. An assigned worker may change only the job status (planned → started → done, forward only) and the two counters; the owner can change every field, including `cancelled`. Work entries: a member writes only their own entries; the owner can edit every entry. Normally nobody deletes jobs or entries: a removed job or entry is a tombstone update (`deleted = true`) so other phones see the change. The owner can also hard-delete jobs, entries, payments and days off; the app does this only for the full team data delete, and normal removals stay tombstones. Payments: a worker creates write-once payment records (positive) and corrections (negative, linked to their own original payment of the same job, and not larger than it). The job must exist, but the assignment is not checked, so money collected before the owner changed the job still reaches the owner; a worker reads only own payment records, the owner reads all; only the owner can mark cash handed over and confirm a payment, once, and no other field can change. Days off: a worker (active member with role `member`) creates and updates only own day-off documents (`memberId == auth.uid`); the member, day and name never change, and removal is a soft delete; only the owner can hard-delete the document for the full team data delete. The owner reads all days off but cannot write them; a worker reads and lists only own days off; pending requesters and outsiders are refused. `users/{uid}` holds only the team id of that account and is readable, writable and removable (delete) by the same user only. Rule and app versions must be published together: the new rules require the newer job fields (and the join request and days-off shapes), so an older app build cannot write team data after the new rules are live.
- A join creates a **pending** member document (`status = pending`) and increases `pendingCount` in one atomic commit, with an invite code that resolves to this team. A join can never create an active member; the old direct join shape is refused. The owner accepts a request by setting the member to `active` and clearing `inviteCode`, with `memberCount + 1` and `pendingCount - 1` in the same commit. The owner declines a request, or the requester cancels it, by deleting the pending member document with `pendingCount - 1`. `memberCount` can decrease only when an active member deletes their own member document in the same commit, or when the owner removes another member. The owner cannot leave their own team. Rules cannot see which member document the owner changed or deleted in the same commit, so an owner-only decrement of `memberCount` or `pendingCount` is allowed (documented limit). A declined or cancelled request removes the pending member document and lowers `pendingCount` in the same commit; the owner's phone does this. The team limit of 50 counts active members plus open requests.
- Teams created by app version 1.3.0 still have an `inviteCode` field in the team document. The owner moves it to `private/invite` and removes the field on the first team refresh or invite rotation.
- Delete all team data (owner only): the app first deletes a missing job document as a rules check (a reserved job id that is not a UUID; the older v1.4.4 rules refuse this step, so with old rules the delete stops before any team data or the account pointer changes), deletes the invite code, removes every other member with the normal count protocol, deletes jobs (also removed jobs with the client contact name and phone), entries, payments, days off and the owner-only invite copy, then deletes the owner membership, the team document and the pointer in one commit. The rules allow the team delete only when `memberCount` is 1, `pendingCount` is 0 and the owner membership is deleted in the same commit, so member documents cannot stay behind. A worker or an outsider cannot delete team data; a worker's phone clears its shared copy at the next sync.

### Team data privacy notice

Work Log uses Firebase only for the team feature. When a person creates or joins a team, Firebase project `kostas-coding-ai` stores:

- the team name, member names, roles, join dates and a linked email address, plus the team ID of each account (`users/{uid}`);
- shared jobs: title, description, address, date, start and end time, assigned member IDs, client contact name and phone, amount to collect and status;
- work entries: member, date, hours, expense and note;
- collected payments: worker, amount, currency, method, time, note, job and hand-over status;
- days off: member and date;
- the invite code and the owner-only copy of it.

The owner reads all team data. An active worker reads the member list (names and roles), all work entries of shared jobs (member, date, hours, expense and note), and only jobs assigned to them, their own payments and their own days off; the invite code is closed to them (see the known limit below). A pending requester reads only the team document (team name, owner ID and counters) and their own request. The app uses anonymous Firebase Authentication; an email and password are added only when the user links them. Private clients, jobs, rates, payments, invoices, business details, settings and backups stay on the phone.

Known limit: the rules let active members read the member list, which includes pending request documents. A pending request keeps the invite code it was made with until the joiner or the owner clears it; the app clears it at once.

Removed jobs and entries stay in Firestore as removed records so other phones see the removal. A removed job still holds the client contact name and phone until the team data is deleted. **Team → Delete team and data** deletes the team, members, invite code, jobs (also removed jobs), entries, payments and days off from Firestore. The owner's `users/{uid}` pointer is deleted; a worker's pointer keeps only the old team ID, which no longer resolves to a team. Workers lose access; their phones clear the shared copy at the next sync. A linked email account is kept for the next team, and private data stays on the phone; own jobs lose their link to the deleted shared jobs. The app checks the owner-delete rules with a no-op delete of a missing job document before it changes team data: with older rules the delete stops with an error and the team stays as it was. The owner's `users/{uid}` pointer is deleted only in the final commit, so an interrupted wipe keeps email sign-in working. The same notice appears in the app in English, Lithuanian and Russian.

The notice, the owner delete and the invite-code cleanup are in the v1.5.0 app (pre-release on GitHub Releases). The v1.4.4 APK does not include them. The live Firestore rules already include the owner delete and the invite-code cleanup.

Account deletion (v1.6.0, unreleased): **Team → Delete account and team** (owner) or **Delete account** (member, pending requester, worker Settings → Team) deletes the Firebase account. An email-linked account must enter its password first: the app signs in again with `accounts:signInWithPassword`, and a wrong password returns `BAD_CREDENTIALS` without changing anything. An owner deletes the whole team with the owner-delete steps above; a member leaves the team with the normal leave step; a pending requester's request is removed. Then the app deletes the `users/{uid}` pointer and the Firebase Auth user (`accounts:delete`), and clears the local session and the shared team tables on the phone. Private data on the phone stays. A worker's entries and payments stay with the team; the worker's days off are removed from the team list at the next sync. An anonymous account has no email, so it deletes without a password. Teamless email account: after an owner deletes a team, a member leaves, a join request is declined, or an email sign-in finds no team (`NO_TEAM`), `TeamRepository.teamlessEmail` exposes the remembered email and the Team start screen shows a "Signed in as <email>" card with **Delete account**. After an app restart, sign in again with the email to bring the card back. The public page https://work-log-download-bb4b47.freebuff.site/delete-account explains the in-app and email steps. The v1.5.0 rules need no change for this: they already allow owner/member deletes and the pointer delete.

The rules have 29 automated tests in [firebase/rules-test](firebase/rules-test/rules.test.mjs) that run on the Firestore emulator (owner, worker, pending requester, removed member, outsider, days off, owner delete of all team data, invite-code cleanup). See TESTING.md.

What is shared: the team jobs, work entries, collected payments and days off in the privacy notice above. Private clients, payments, invoices, business details, settings and backups stay on the phone. The owner creates shared jobs; only the owner or the entry author can edit an entry, and the author of an entry never changes. Newest edit time wins on the same record; separate entries are never merged. A sync writes small atomic commits with `updateTime` preconditions, and an interrupted sync continues safely; a concurrent change makes the commit fail and the app retries with fresh data.

Limits of the Firebase design:

- The login starts as an anonymous Firebase user tied to the app install. An email and password can be linked in Team (or during sign-in) to open the same team on a new phone. **Forgot password?** sends the Firebase reset email. Enable Email/Password sign-in in Firebase Console → Authentication → Sign-in method. If no email is linked and the app data is cleared, the member must join again with the current invite code.
- Up to 50 members per team, including open join requests.
- Days off belong to the member account and date. When a member is removed or leaves, the owner's phone drops that member's days off at the next sync. If a removed member joins the same team again with the same account, their earlier days off can come back.
- The free Spark plan has daily Firestore read/write/delete quotas and no Cloud Storage. Photos for shared jobs need Cloud Storage (Blob Storage) enabled and a billing account (Blaze plan), because the Spark plan has no Storage.
- Team photos are not implemented yet; private job photos stay on the phone.
- Old sessions from the Node team server (`server/`) are dropped automatically on upgrade, and the Node server code has been removed.


---

## Build from source

### Requirements

- JDK 17
- Android SDK with platform **36** and build-tools **36.0.0**
- Gradle is provided via the wrapper (8.13); no global Gradle install is needed.
- `local.properties` with `sdk.dir=/path/to/android-sdk` (or set `ANDROID_HOME`).

### Debug build and tests

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:assembleDebug
```

Debug output: `app/build/outputs/apk/debug/app-debug.apk` (package `com.worklog.app.debug`). The debug build is not release-signed.

### Release signing

Release signing is read from environment variables first, then from an untracked root `keystore.properties`:

| Environment variable | `keystore.properties` key | Meaning |
| --- | --- | --- |
| `RELEASE_STORE_FILE` | `storeFile` | Path to the keystore (absolute, or relative to the project root) |
| `RELEASE_STORE_PASSWORD` | `storePassword` | Keystore password |
| `RELEASE_KEY_ALIAS` | `keyAlias` | Signing key alias |
| `RELEASE_KEY_PASSWORD` | `keyPassword` | Key password |

Example `keystore.properties` (never commit this file):

```properties
storeFile=/secure/path/worklog-release.jks
storePassword=…
keyAlias=worklog-release
keyPassword=…
```

Build the signed APK:

```bash
./gradlew --no-daemon :app:assembleRelease
ls -lh app/build/outputs/apk/release/app-release.apk
```

Verify the signature and checksum:

```bash
$ANDROID_HOME/build-tools/36.0.0/apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
sha256sum app/build/outputs/apk/release/app-release.apk
```

### Google Play build (AAB)

The `play` build type is a release-like build for Google Play. It uses the same release signing key (the upload key for Play App Signing), sets `BuildConfig.SELF_UPDATE_SUPPORTED = false`, and removes the `REQUEST_INSTALL_PACKAGES` permission through `app/src/play/AndroidManifest.xml`. The update worker, update checks, update screen and update settings are inactive in this build.

```bash
# Signed AAB for Play Console:
./gradlew --no-daemon :app:bundlePlay
ls -lh app/build/outputs/bundle/play/app-play.aab
jarsigner -verify app/build/outputs/bundle/play/app-play.aab

# Play APK build (used by CI to check the merged manifest and BuildConfig):
./gradlew --no-daemon :app:assemblePlay
```

`FIREBASE_API_KEY` is required for Play tasks too (use the environment, `~/.gradle/gradle.properties` or `-PFIREBASE_API_KEY=...`). Debug and release keep `SELF_UPDATE_SUPPORTED = true`. Full Play Console steps, store text, Data safety answers and test checks are in [GOOGLE_PLAY.md](GOOGLE_PLAY.md).

> **Signing key safety:** the keystore, `keystore.properties` and `.signing/` are listed in `.gitignore` and must never be committed. Back up the keystore and its passwords somewhere safe outside this repository. Losing the key means existing installs cannot be updated without uninstalling (and losing data). For the v1.0.0 build in this workspace, the ignored keystore is `.signing/worklog-release.jks` with credentials in the ignored root file `keystore.properties`.

### Create a release keystore (first time only)

```bash
mkdir -p .signing
keytool -genkeypair -v -keystore .signing/worklog-release.jks -storetype PKCS12 \
  -alias worklog-release -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=Work Log, OU=Release, O=Your Name, C=LT"
```

Do **not** create a new keystore for later versions of the same application.

---

## GitHub Actions release pipeline

`.github/workflows/android-tests.yml` runs on pushes to `main`/`master`, pull requests and manual dispatch. It has three jobs: the 146 JVM/Robolectric unit tests (plus a Play build check: `:app:assemblePlay`, no `REQUEST_INSTALL_PACKAGES` in the merged Play manifest, `SELF_UPDATE_SUPPORTED = false`); the 29 Firestore rules tests and the 12 Firebase end-to-end tests on local Auth and Firestore emulators; and an Android 14 (`google_apis`, x86_64) emulator job that installs the debug and test APKs, grants the `REQUEST_INSTALL_PACKAGES` app-op required by the live update test, and runs the 13 instrumented tests. The emulator job fails unless the output contains `OK (` and no `FAILURES!!!`.

`.github/workflows/release.yml` runs when a tag matching `v*.*.*` is pushed. It calls `android-tests.yml` as a required job first, then:

1. Checks out the source, installs JDK 17 and Android SDK 36 / build-tools 36.0.0.
2. Checks that the tag (`v1.0.0` → `1.0.0`) matches `versionName` in `app/build.gradle.kts` — a mismatch fails the release.
3. Runs `:app:testDebugUnitTest`; a failing test stops the pipeline.
4. Decodes the release keystore from GitHub Actions secrets into a temporary runner path.
5. Builds `:app:assembleRelease :app:bundlePlay`.
6. Verifies the APK with `apksigner` and renames it to `work-log-<version>.apk`. Verifies the Play AAB with `jarsigner` (`jar verified`), checks that the merged Play manifest has no `REQUEST_INSTALL_PACKAGES`, and copies it to `work-log-<version>-play.aab`.
7. Generates `work-log-<version>.apk.sha256` and writes release notes containing the SHA-256.
8. Creates the GitHub Release for the tag and uploads the APK, checksum and notes.
9. Uploads the AAB as the Actions artifact `work-log-<version>-play-aab` (not attached to the GitHub Release).
10. Deletes the temporary keystore from the runner.

### Required repository secrets

Configure these in **GitHub → repository → Settings → Secrets and variables → Actions**:

| Secret | Value |
| --- | --- |
| `FIREBASE_API_KEY` | Firebase Web API key for project `kostas-coding-ai` (needed by release builds) |
| `RELEASE_KEYSTORE_BASE64` | `base64 -w0 .signing/worklog-release.jks` (single line) |
| `RELEASE_STORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_ALIAS` | Key alias, e.g. `worklog-release` |
| `RELEASE_KEY_PASSWORD` | Key password |

Never commit these values. The workflow uses the automatically provided `GITHUB_TOKEN` with `contents: write` to create the release.

### Publishing a new version

1. Update `versionCode` (always increase by 1) and `versionName` in `app/build.gradle.kts`.
2. Update `CHANGELOG.md`, `RELEASE_NOTES.md` (the GitHub Release body) and, if needed, `TESTING.md`.
3. Commit and push the changes to `main`.
4. Tag and push:

```bash
git tag -a v1.0.4 -m "Work Log v1.0.4"
git push origin v1.0.4
```

5. Watch the **Release signed APK** workflow. When it succeeds, the new APK is attached to the GitHub Release, and users' in-app update check finds it through the public GitHub Releases API. The workflow marks every release as a pre-release, so the in-app update check offers it only when test versions are enabled. The same run uploads the Google Play AAB artifact `work-log-<version>-play-aab`; upload it in Play Console (see [GOOGLE_PLAY.md](GOOGLE_PLAY.md)). Each Play upload needs a higher `versionCode`.
6. For a pre-release test version, push a tag such as `v1.1.0-beta.1`; the workflow publishes it as a pre-release. The app skips it unless test versions are enabled, and it never installs a pre-release automatically.
7. Update the download page copy (version, size, SHA-256, notes). The page streams the APK from the GitHub Release for that version (`/download/work-log-<version>.apk`), so no file copy is needed. If `firebase/firestore.rules` changed, publish the rules in Firebase Console together with the app.

The release asset must keep the `work-log-*.apk` naming so the app prefers it, and `work-log-<version>.apk.sha256` should contain the SHA-256 hex digest.

---

## Internationalisation

The app is fully localised in English, Lithuanian and Russian using native Android resources. All user-visible text lives in XML, never in Compose code. The app language is chosen from a dropdown in onboarding and in Settings. Invoices and invoice emails are always in English.

- English: `app/src/main/res/values/strings*.xml`
- Lithuanian: `app/src/main/res/values-lt/strings*.xml`
- Russian: `app/src/main/res/values-ru/strings*.xml`
- Theme/launch resources: `values/themes.xml`, `values-night/themes.xml`
- Locales declared for Android 13+ per-app language: `res/xml/locales_config.xml`
- Language preference is stored in DataStore and also applied with `AppCompatDelegate.setApplicationLocales`, so it survives restarts and updates on Android 8+.

Files are split by feature: `strings.xml` (common, navigation, dashboard, errors, statuses, formats), `strings_jobs.xml`, `strings_clients.xml`, `strings_workers.xml`, `strings_payments.xml`, `strings_invoices.xml`, `strings_earnings.xml`, `strings_settings.xml` (settings, backup, updates), `strings_pdf.xml` and `strings_backup.xml` (PDF/backup layer text). Every key must exist in all three of `values/`, `values-lt/` and `values-ru/`; `ResourceParityTest` fails the build if a key, text or format placeholder is missing or mismatched.

### Changing translations

1. Edit the same key in all three of `values/`, `values-lt/` and `values-ru/` files.
2. Keep format placeholders (`%1$s`, `%2$d`) identical in all languages; in strings that have placeholders, write a literal percent sign as `%%`.
3. Escape `&` as `&amp;` and avoid raw ASCII apostrophes (use `’`) or escape them (`\'`).
4. Run `./gradlew --no-daemon :app:testDebugUnitTest` to validate resource parity and formatting tests.

### Changing invoice or email text

- Invoices (PDF, email and the in-app preview) are always in English. PDF labels and section headings use the English text in `strings_pdf.xml`, and PDF dates, numbers and money use English formatting. The app language does not change them.
- Email subject/body are `email_subject` and `email_body` in `strings.xml`; the body receives the invoice number and the seller signature, and is rendered in English, not the app's current language.
- New and edited invoices store `en`. Older invoices may have `lt` or `ru` stored; the PDF, email and preview ignore that value and stay English. Invoices snapshot all seller/client/job text, so changing a translation or app language never alters an already generated invoice.

### Adding a new language

The resource files and PDF font support cover Latin-extended and Cyrillic (complete Lithuanian and Russian glyphs). To add another language, for example Polish:

1. Copy `res/values/` string files to `res/values-pl/` and translate every entry; keep keys and placeholders identical.
2. Add the locale tag to `app/src/main/res/xml/locales_config.xml`.
3. Extend `AppLanguage` in `domain/model/Models.kt` with the new tag and display logic.
4. Update the onboarding and Settings language choices (`WorkLogApp.kt`, `SettingsScreens.kt`) to offer the new option.
5. Invoices stay English: do not add invoice language pickers. Keep the English PDF label lookup in the `pdf/` package.
6. Check date/number/currency formatting with `ResourceParityTest` and add the language to its parity cases.
7. Verify PDF glyph rendering on a real device; add a font asset if the language needs glyphs outside the current font coverage.
8. Add a database migration only if language values are constrained (v1.0.0 stores free `language` tags, so no schema change is needed for a new tag).

---

## Backup format

Backups are UTF-8 JSON produced by `BackupService`, with `formatVersion: 2` and the current database schema version (8 in app 1.5.0 and 1.6.0). Format version 1 files (from 1.1.x) still restore; their new fields get safe defaults (no series, no VAT, no distance). The file is documented by its version and validated strictly before restore.

Top-level structure:

```json
{
  "formatVersion": 2,
  "appVersion": "1.6.0",
  "appVersionCode": 19,
  "databaseSchemaVersion": 8,
  "createdAt": "2026-12-30T12:00:00Z",
  "counts": { "clients": 1, "workers": 2, "jobs": 1, "jobWorkers": 2, "payments": 1, "invoices": 1, "invoiceItems": 2, "jobSeries": 0 },
  "settings": { "...": "business settings row" },
  "preferences": { "languageTag": "en", "themeKey": "system", "onboardingComplete": true },
  "clients": [],
  "workers": [],
  "jobs": [],
  "jobWorkers": [],
  "payments": [],
  "invoices": [],
  "invoiceItems": [],
  "jobSeries": []
}
```

- All private tables are exported with their original IDs, timestamps, currency snapshots, invoice snapshots and links. New in v2: repeating series, job VAT rate/amount and distance, VAT rate/amount on invoices, and the job link on each invoice item (used by one invoice for several jobs). Photos are device files and are not exported. Team data (shared jobs, entries, collected payments and days off) is not in the backup.
- Restore checks the format version, schema version, required fields, counts, enums, money/percentage ranges, worker percentages totaling 100, recomputed job totals/earnings, share allocations, invoice totals/items/payment links and foreign keys.
- If any check fails, nothing is changed. If all checks pass, the current tables and preferences are replaced inside one Room transaction, and the backup's IDs are reused.
- Backups are **not encrypted**. Store them securely. The file picker is used for export/restore via the Storage Access Framework. Google Drive is one of the locations the picker can offer when the Google Drive app is installed and signed in.

---

## Security and reliability

- No signing keys, tokens or server secrets are stored in the repository; GitHub release checks are unauthenticated against the public repository. The Firebase Web API key is compiled into the app (it is not a server secret) and comes from the environment or the CI secret; it is not committed.
- APK verification before installation: SHA-256 checksum (constant-time compare), ZIP/APK parsing, package name equals `com.worklog.app`, version code strictly greater than installed, and signing-certificate set equals the installed app's certificate set. The download is written to a `.part` file and renamed only after verification.
- Cleartext traffic is disabled; only HTTPS URLs are used (GitHub Releases, the download-page mirror and Firebase).
- Update installation opens Android's package installer through FileProvider; the app does not attempt to bypass Android security.
- Job photos live in the app's private files folder; the camera receives a FileProvider URI for one temporary file and copies are scaled down.
- With the app lock on, the app window sets `FLAG_SECURE` (no screenshots or recent-apps preview) and reminder notifications show only neutral text (no client, invoice number or amount).
- Errors use stable `AppError` codes mapped to localised messages in the UI, while repository/domain code stays free of Android dependencies.
- Database schema is exported and migrations are explicit; `MIGRATION_1_2` through `MIGRATION_7_8` preserve existing rows.
- Release keystore and signing properties are ignored by Git; CI signing material exists only as encrypted GitHub Actions secrets and a temporary file removed after the build.

---

## Testing

See [TESTING.md](TESTING.md) for the full status matrix (tested / partial / not verified), how to run the test suites, and the manual device checklist that must pass before a release is promoted from pre-release.

```bash
# 146 JVM/Robolectric tests
./gradlew --no-daemon :app:testDebugUnitTest

# 29 Firestore rules tests on the local Firestore emulator
npm --prefix firebase/rules-test ci --no-audit --no-fund
cd firebase
npx --yes firebase-tools@14 emulators:exec --only firestore --project demo-worklog "node --test rules-test/rules.test.mjs"
cd ..

# 13 instrumented tests on a running Android 14 (API 34) emulator/device
./gradlew --no-daemon :app:installDebug :app:installDebugAndroidTest
adb shell appops set com.worklog.app.debug REQUEST_INSTALL_PACKAGES allow
adb shell am instrument -w -r com.worklog.app.debug.test/androidx.test.runner.AndroidJUnitRunner
```

---

## Documentation

- [GOOGLE_PLAY.md](GOOGLE_PLAY.md) — Google Play build, Play Console forms, store text and release steps
- [TESTING.md](TESTING.md) — automated coverage and manual device checklist
- [CHANGELOG.md](CHANGELOG.md) — release history
- [Releases](https://github.com/Litas-dev/work-log-android/releases) — signed APKs and SHA-256 checksums
- [Privacy Policy](https://work-log-download-bb4b47.freebuff.site/privacy) and [Delete account](https://work-log-download-bb4b47.freebuff.site/delete-account) — public pages for Google Play

---

Built and maintained by **Byts2 Ltd**.
