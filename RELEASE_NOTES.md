# Work Log ${VERSION} (pre-release)

> **Pre-release, not acceptance-ready.** Physical-device acceptance checks in TESTING.md are still pending.

Offline-first job, payment and invoice manager for self-employed workers and small teams.

## What is in this release

- Signed release APK for Android 8.0+ (API 26 or newer).
- Google Play build: the release workflow also builds a signed Android App Bundle and uploads it as the Actions artifact `work-log-${VERSION}-play-aab`. The Play build has no installer permission and does not update itself; Google Play updates it. It is not attached to this release and is not yet published on Google Play (see GOOGLE_PLAY.md).
- Delete account: the owner can delete the account and the whole team (Team → Delete account and team); a worker deletes the account and leaves the team (Settings → Team → Delete account); a pending requester deletes the request and the account; a signed-in email account without a team (after deleting a team, leaving a team, or a sign-in that finds no team) deletes the account from the Team start screen. Email accounts confirm their password first; a wrong password changes nothing. Private data stays on the phone; a worker's entries and payments stay with the team, and the worker's days off are removed from the team list at the next sync.
- Privacy policy: a "Privacy policy" button in Settings → About and in the Team privacy notice opens https://work-log-download-bb4b47.freebuff.site/privacy. The public page /delete-account explains the deletion steps.
- Complete English, Lithuanian and Russian interface. Choose the app language from a dropdown during setup or in Settings; app screens, earnings reports and CSV follow it.
- Jobs, clients, colleagues, earnings splits, partial payments and outstanding balances.
- Invoices are always in English: the preview, PDF and email use English labels, dates, numbers and text, whatever the app language. The invoice language picker is gone. Invoices made by older versions with another language also show and export in English.
- Edit an invoice before sending: change the dates, the amount of a one-job invoice, notes and payment instructions. Line items, VAT, totals, snapshots and the linked job billing update. Sent invoices stay read-only.
- Native A4 PDF invoices, always in English, with email, share, print and save.
- Fixed dropdown menus: the language, currency, date format, client, colleague, job, status, repeat and payment menus now open directly under their field instead of below the helper text.
- New professional look in light and dark mode: navy and green theme, soft card shadows, aligned money figures, a new app icon and larger text and buttons.
- The Home screen shows how much clients owe you and what to do next: late payments, invoices to send, unpaid jobs.
- Faster job entry: Today and Yesterday buttons, one-tap hours, the usual rate, and earlier jobs for the same client. The total and Save button stay in view.
- Payments start with the amount that is left to pay. The job list can show only unpaid jobs.
- Optional reminders for invoices that are late or due soon.
- Optional team work on Firebase: the owner assigns jobs, workers see only their own jobs, start and finish them, and add hours. Each team is protected by server rules.
- Team join approval: a person who enters the invite code sends a request and waits. The owner taps Accept or Decline on the Team screen. A pending person sees no team data.
- Workers record collected money (cash, card or transfer). The owner sees Cash to collect and marks cash as handed over.
- Days off: workers mark days when they cannot work in the new Days off tab. The owner sees a warning when assigning a worker on a marked day, and can still assign the job.
- Team data privacy notice: a short "Team data in Firebase" card on the Team screens lists what Firebase stores, who can see it and that the owner can delete all team data.
- Owner delete: "Delete team and data" on the owner's Team screen deletes the team, invite code, members, jobs (also removed jobs), entries, payments and days off from Firestore. The owner's private data stays on the phone; workers lose access and their phones clear the shared copy.
- Invite-code cleanup: active member documents no longer keep the invite code. The joiner clears it on join, the owner clears it on accept, and the app removes it from older member documents.
- Email sign-in opens the same team on a new phone, with a password reset.
- Additional expenses invoice lines now show quantity 1 and the expense amount in the QTY / HRS and RATE columns.
- Versioned JSON backup and restore, including Google Drive save/restore shortcuts through Android's file picker, plus CSV/PDF earnings reports.
- Settings → Demo data: load sample records, then remove them again without deleting real records.
- Bottom navigation reliably opens the selected tab after longer job or invoice flows.
- In-app GitHub update checker with SHA-256, package, version and signing-certificate checks. A failed download is retried, and if GitHub stays unreachable the app downloads the same APK from the download page's mirror with the same checks. The download page serves the APK through its own site, so the phone browser does not open a GitHub link.

The Firestore rules for this version are already live in the production project (published 2026-12-28). Update the owner phone first: with the new rules live, an owner still on 1.4.4 cannot accept a join request. The new app clears the invite code on join and on accept.

## Download and installation

GitHub APK users: the build below updates itself from GitHub Releases. Google Play users get updates from Google Play; the Play build and the GitHub APK use different signing keys and cannot update each other (back up, uninstall, install from the other source, restore). See GOOGLE_PLAY.md.

1. Download `${APK_NAME}` from the assets below.
2. Compare its SHA-256 with the checksum shown here or in `${APK_NAME}.sha256`.
3. Open the APK on your phone and confirm installation. Android may ask you to allow installing apps from your browser or file manager.
4. Updates install over the existing app and keep your database, as long as every release uses the same signing key.

Minimum Android version: 8.0 (API 26).

## SHA-256

`${SHA}`

## Source and documentation

Full build, signing, testing and translation instructions are in the repository README.
