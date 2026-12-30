# Google Play release guide

This guide lists what the repository does for Google Play and what you must do in Play Console. It is written for Work Log 1.6.0 (versionCode 19, package `com.worklog.app`), prepared on 2026-12-30.

**Status:** the code, the Play build and the public legal pages are ready. The app is **not** uploaded to Google Play yet. The v1.6.0 tag is not pushed, so no AAB has been built by CI yet.

## 1. What is ready in this repository

| Item | Where | Notes |
| --- | --- | --- |
| Play build type | `app/build.gradle.kts` | `create("play")`. It is release-like, uses the release signing key, and sets `BuildConfig.SELF_UPDATE_SUPPORTED = false`. |
| Manifest override | `app/src/play/AndroidManifest.xml` | Removes `REQUEST_INSTALL_PACKAGES` with `tools:node="remove"`. The merged Play manifest has no installer permission. |
| Update gating | `UpdateWorker.kt`, `UpdateManager.kt`, `WorkLogViewModel.kt`, `SettingsScreens.kt`, `WorkLogApp.kt` | The Play build does not schedule, check, download or install updates. It has no update card, no update route and no test-version switch. |
| Account deletion | `FirebaseTeamApi.deleteAccount`, `TeamRepository.deleteAccount`, `InMemoryTeamBackend.deleteAccount` | Owner: deletes the account and the whole team. Worker: deletes the account and leaves the team (work entries and payments stay with the team; days off leave the team list at the next sync). Pending: deletes the account and the request. Teamless email account (after the team is deleted, after leaving, or on a sign-in that finds no team): deletes the account and sign-in. Anonymous account: no password. Email account: password re-check first; a wrong password changes nothing. |
| Deletion screens | `TeamScreen.kt`, `TeamModeScreens.kt` | Team screen: "Delete account and team" (owner, after "Delete team and data") or "Delete account" (pending, member). Worker: Settings → Team → "Delete account". Team start screen: "Signed in as <email>" card with "Delete account" when a signed-in email account has no team. |
| Privacy policy link | `ui/LegalLinks.kt`, About card in Settings, Team privacy notice | Opens https://work-log-download-bb4b47.freebuff.site/privacy |
| Public pages | `artifacts/share-site/public/privacy.html`, `delete-account.html`, `worker.mjs` | https://work-log-download-bb4b47.freebuff.site/privacy and https://work-log-download-bb4b47.freebuff.site/delete-account |
| Store graphics | `play/icon-512.png`, `play/feature-graphic-1024x500.png` | Icon: 512×512, 32-bit RGBA PNG. Feature graphic: 1024×500, 24-bit RGB PNG. |
| CI check | `.github/workflows/android-tests.yml` | Step "Check the Google Play build": builds `:app:assemblePlay`, checks the merged Play manifest has no `REQUEST_INSTALL_PACKAGES`, checks `SELF_UPDATE_SUPPORTED = false`. |
| Release pipeline | `.github/workflows/release.yml` | Builds `:app:assembleRelease :app:bundlePlay`, verifies the AAB with `jarsigner`, checks the Play manifest, and uploads the AAB as the Actions artifact `work-log-<version>-play-aab`. The AAB is not attached to the GitHub Release. |
| Version | `app/build.gradle.kts` | versionCode 19, versionName 1.6.0. compileSdk/targetSdk 36, minSdk 26. |
| Firestore rules | `firebase/firestore.rules` | No change from v1.5.0. The v1.5.0 rules are already live. Account deletion uses the existing owner-delete, member-leave, pointer-delete and team-delete rules. |

Other facts that help the Play listing:

- The app is free. It has no in-app purchases, no subscriptions, no ads, no analytics and no crash reporting. It does not use the advertising ID.
- The Play AAB contains 8 small native libraries from AndroidX (`libandroidx.graphics.path.so` and `libdatastore_shared_counter.so` for four ABIs). They are 16 KB page-size aligned: `zipalign -c -P 16 -v 4` passes on the Play APK and the ELF LOAD segments use 0x4000 alignment. Check the Play Console pre-launch 16 KB report after the first upload.
- Private data stays on the phone. Only the optional team feature sends data to Firebase (Authentication and Cloud Firestore) over HTTPS.
- The app uses no Google Play services library and no Firebase SDK. It calls the Firebase REST API directly.
- Package name: `com.worklog.app` (debug builds use `com.worklog.app.debug` and are not uploaded).

## 2. Build the upload bundle (AAB)

Google Play requires an Android App Bundle (`.aab`), not an APK.

### Option A: from the release workflow (recommended)

1. Push the `v1.6.0` tag. The release workflow runs all tests first, then builds the signed GitHub APK and the signed Play AAB.
2. Open **GitHub → Actions → the v1.6.0 run → Artifacts** and download `work-log-1.6.0-play-aab`.
3. Unzip it. The file inside is `work-log-1.6.0-play.aab`.
4. Check it locally (optional):

```bash
jarsigner -verify work-log-1.6.0-play.aab
```

The output must contain `jar verified`.

The workflow uses the existing repository secrets (`FIREBASE_API_KEY`, `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`). No new secret is needed. The same run also publishes the GitHub pre-release `work-log-1.6.0.apk`.

### Option B: on your computer

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
export FIREBASE_API_KEY=...            # the Firebase Web API key
export RELEASE_STORE_FILE=/secure/path/worklog-release.jks
export RELEASE_STORE_PASSWORD=...
export RELEASE_KEY_ALIAS=worklog-release
export RELEASE_KEY_PASSWORD=...

./gradlew --no-daemon :app:bundlePlay
ls -lh app/build/outputs/bundle/play/app-play.aab
jarsigner -verify app/build/outputs/bundle/play/app-play.aab
```

Do not commit the keystore, `keystore.properties`, the AAB or the API key. The AAB is for Play only; do not give it to users for sideloading.

Useful local checks:

```bash
# The Play APK build (also built by CI):
./gradlew --no-daemon :app:assemblePlay
# Merged Play manifest: no REQUEST_INSTALL_PACKAGES, versionCode 19, versionName 1.6.0
grep -c REQUEST_INSTALL_PACKAGES app/build/intermediates/merged_manifests/play/processPlayManifest/AndroidManifest.xml
# Play BuildConfig: SELF_UPDATE_SUPPORTED = false
grep SELF_UPDATE_SUPPORTED app/build/generated/source/buildConfig/play/com/worklog/app/BuildConfig.java
```

For the debug build the same flag is `true`, and the release build keeps self-updates for GitHub APK users.

## 3. Play Console setup (one time)

1. **Developer account.** Create or open a Google Play Console account and pay the one-time registration fee (25 USD). Complete identity verification. Organization accounts need a D-U-N-S number; personal accounts need an ID check. Check the exact prompts in Console → Setup.
2. **Create the app.** App name: `Work Log`. Default language: English (US). Type: App. Free. Accept the developer program policies and the US export law declaration.
3. **App signing.** Enroll in Play App Signing (required for new apps). The key in `.signing/worklog-release.jks` (SHA-256 `9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb`) becomes the **upload key**. Google generates and holds the **app signing key** and re-signs the app for Play users.
   - Keep the keystore and the `RELEASE_*` GitHub secrets. If the upload key is lost, request an upload key reset in Play Console → App signing.
   - Do not change the package name (`com.worklog.app`). It links the existing Firebase configuration to the Play app.
4. **Add the Play signing certificate to the Firebase API key.** Do this after the first AAB upload (internal testing is enough):
   1. Play Console → **Test and release → Setup → App signing** → copy the **SHA-1** of the app signing key certificate.
   2. Google Cloud Console → **APIs & Services → Credentials** → open the same Web API key that is in `FIREBASE_API_KEY` → **Restrict usage to your Android apps**.
   3. Add an Android entry with package `com.worklog.app` and the Play app signing SHA-1. Keep the existing entry with the release certificate SHA-1 `DE:A0:9E:EF:7B:92:05:BD:54:E7:0A:29:7D:A2:4E:54:30:23:5A:89` (it still serves GitHub APK users).
   4. API restrictions stay the same: **Identity Toolkit API** and **Token Service API**.
   5. Without this step, email sign-in, password reset and account deletion fail in Play-installed builds (`SERVER` error). Firestore sync does not use the API key.

Migration note: Play installs are signed with Google's app signing key, not with the GitHub APK key. A GitHub APK cannot update a Play install, and a Play install cannot update a GitHub APK. See section 7.

## 4. App content forms

Play Console → **Policy → App content** (names can change slightly):

| Form | Answer | Notes |
| --- | --- | --- |
| App access | All functionality is available without special access (no credentials) | Team features are set up inside the app. A team creates an anonymous Firebase account in the app; linking an email is optional. In the instructions box, write: "All features are available without a login. The Team tab creates a team or joins with an invite code." |
| Ads | No ads | No advertising SDK, no ad ID. |
| Content rating | Start questionnaire | Category: Utility, productivity, communication or other. Answer every content question truthfully (violence, sexuality, language, drugs, gambling, crime: No). The app has no public user-generated content and no location sharing. Submit and use the IARC rating shown (expected: Everyone / PEGI 3 / suitable for all). |
| Target audience | 18+ (adults) | The app is a work tool for adults. Do not select any children age group. |
| Data safety | See the table in section 5 | Must match the privacy policy. |
| Privacy policy | `https://work-log-download-bb4b47.freebuff.site/privacy` | Public page; no login. |
| Account deletion | Yes, users can create accounts; in-app deletion is available; URL `https://work-log-download-bb4b47.freebuff.site/delete-account` | Team mode creates a Firebase account. Deletion is in the app and by email. |
| Financial features | No | The app records payments and invoices you enter. It does not move money, lend, bank, trade crypto or provide payment accounts. |
| Advertising ID | No | The app does not request `AD_ID`. |
| Other declarations | Health, government, news, VPN, etc.: No | No such features. |
| DSA trader status (EU) | Trader (Byts2 Ltd) | Required for distribution in the EU. Use your business name, address and contact email. Check the exact options in Console → Legal. |
| Developer verification | Complete the prompts | Personal account: ID verification. Organization: D-U-N-S and organisation details. |

**Closed testing rule for new personal accounts.** Personal developer accounts created after 13 November 2023 must run a closed test with at least 12 testers who opted in for 14 consecutive days before they can apply for production access. Organization accounts are exempt. Confirm the current rule on your Play Console dashboard. The 12 testers must be real Google accounts that accept the invite and install the app.

## 5. Data safety form

"Collected" means data that leaves the phone. Private jobs, clients, payments, invoices, photos and backups stay on the phone and are not collected. Team data is sent to Firebase only when a person creates or joins a team, so mark those rows as **optional** (users can use the app without a team).

| Play category | Data type | Collected | Shared | Optional | Ephemeral | Purposes |
| --- | --- | --- | --- | --- | --- | --- |
| Personal info | Name | Yes | No | Yes | No | App functionality |
| Personal info | Email addresses | Yes | No | Yes | No | App functionality; Account management |
| Personal info | Address | Yes | No | Yes | No | App functionality |
| Personal info | Phone numbers | Yes | No | Yes | No | App functionality |
| Personal info | User IDs | Yes | No | Yes | No | App functionality; Account management |
| Financial info | Other financial info | Yes | No | Yes | No | App functionality |
| App activity | Other user-generated content | Yes | No | Yes | No | App functionality |
| All other categories | Location, Contacts, Photos, Files, Messages, Health, Device IDs, Crash logs, Diagnostics, etc. | No | - | - | - | - |

What each row covers:

- **Name**: team member display name; client contact name on shared team jobs.
- **Email addresses**: only when the user links an email to a team account (Firebase Authentication). Used for sign-in, password reset and deletion.
- **Address**: job address on shared team jobs.
- **Phone numbers**: client contact phone on shared team jobs.
- **User IDs**: Firebase account ID of a team account.
- **Other financial info**: collected payments recorded by workers on shared team jobs (amount, currency, method, note).
- **Other user-generated content**: shared team jobs, work entries, notes and days off.

Security and deletion questions:

- Is all collected data encrypted in transit? **Yes** (HTTPS only; cleartext traffic is disabled).
- Do you provide a way for users to request that their data be deleted? **Yes** → `https://work-log-download-bb4b47.freebuff.site/delete-account`.
- Is data shared with third parties? **No**. Google Firebase processes the data on our behalf as a service provider. No data is sold, and there are no ads or analytics.
- Data deletion: the account is deleted in the app or by email request. Users can delete all data by deleting the account (owner: deletes the team; worker: leaves the team and the team records stay with the owner; see the page).
- Independent security review: No.

## 6. Store listing

### Text

- **App name** (max 30): `Work Log`
- **Short description** (max 80): `Jobs, payments and invoices. Offline. Simple for teams.` (58 characters)
- **Category**: Business
- **Contact email**: `kojankus@gmail.com` (change it in the pages and here if you want another address)
- **Website** (optional): `https://work-log-download-bb4b47.freebuff.site`
- **Privacy policy URL**: `https://work-log-download-bb4b47.freebuff.site/privacy`

**Full description** (max 4000; copy-ready):

```text
Work Log is a simple app for self-employed workers, tradespeople and small teams. Record your jobs and payments, and send clear invoices. It works offline, with no ads and no tracking.

• Jobs and clients: quick entry, usual rate, repeating jobs, a week planner, and photos before and after the work.
• Payments: partial payments, cash, card or bank transfer, and a clear view of what clients still owe you.
• Invoices: PDF invoices in English. Email, share, print or save them. Put several unpaid jobs on one invoice.
• Earnings and tax: split earnings with colleagues, add VAT and mileage, and export CSV and PDF reports.
• Backup and restore: save a full backup file and restore it on a new phone, including to Google Drive through Android's file picker.
• Team work (optional): sync jobs, work entries, payments and days off with your team through Google Firebase. The owner accepts new members. Workers see only their own jobs.
• Your data: private data stays on your phone. Team data is stored in Firebase. You can delete your account and team data in the app.
• Languages: English, Lithuanian and Russian. Invoices are always in English.

Simple, fast and private. Start with no account.
```

### Graphics

| Asset | Requirement | File |
| --- | --- | --- |
| App icon | 512×512 px, 32-bit PNG with alpha, up to 1 MB | `play/icon-512.png` |
| Feature graphic | 1024×500 px, JPEG or 24-bit PNG, no alpha | `play/feature-graphic-1024x500.png` |
| Phone screenshots | 2–8 images, PNG or JPEG, each side 320–3840 px, 16:9 or 9:16, 1080 px wide or more | **You must capture these** |

Screenshots must show the current 1.6.0 app. Do not use old v1.2.0 images. Good set (4–6 shots) from the release or Play build on a real phone:

1. Home with totals and "What to do next".
2. Jobs list (or the week planner).
3. A finished job with hours and payment.
4. An invoice preview or PDF.
5. Team screen (or worker Today screen).
6. Settings / Earnings.

Use demo data or sample names only. Do not show real client names, addresses, phone numbers or emails. Do not add claims that are not in the app (for example "Play Store" badges or prices).

Tablet screenshots are optional. If you do not upload tablet screenshots, the listing shows phone screenshots on tablets.

## 7. Release steps in Play Console

1. Push the `v1.6.0` tag and download the artifact `work-log-1.6.0-play-aab` (section 2). If you build locally, use `app/build/outputs/bundle/play/app-play.aab`.
2. **Internal testing first.** Test and release → Testing → Internal testing → Create new release → upload the AAB. Release name: `1.6.0 (19)`. Add your own email as a tester. Save, review the warnings, and start the rollout.
3. **Add the Play signing SHA-1 to the Firebase API key** (section 3, step 4). Wait a few minutes for Google to apply it.
4. **Open the opt-in link on a phone**, install the Play build, and run the checks in section 8. If email sign-in fails with a server error, check the API key restriction and the SHA-1 again.
5. **Closed testing (if your account needs it).** Create a closed test track, add at least 12 testers, keep them opted in for 14 days, then apply for production access on the dashboard. If your account is an organization account or was created before 13 November 2023, this may not apply.
6. **Production.** Test and release → Production → Create new release → upload the same AAB (Play lets you promote a tested bundle) → add release notes → complete the store listing, App content and pricing → send for review → rollout. Choose a staged rollout (for example 20%) if you want an early warning.
7. **After launch, check the Play Console inbox:** pre-launch report, crash reports (none expected; the app has no crash SDK), policy warnings, and user emails to `kojankus@gmail.com`.

For every later upload, `versionCode` must be higher than 19 (for example 1.6.1 → 20). The GitHub tag workflow still publishes `work-log-<version>.apk` for GitHub users and the `work-log-<version>-play-aab` artifact for Play. If you change Firestore rules, publish them before or together with the app.

## 8. Test the Play build on a phone

Automated checks cover compilation and unit tests. The Play build has not been installed from Play on a phone yet. Check these on the first Play install (also add them to TESTING.md):

1. Onboarding, Home, Jobs, Payments, Invoices, Earnings and Settings work as in the GitHub build.
2. **No update UI:** Settings → About has "Privacy policy" and no "Application updates" card; Advanced settings has no "Check for updates at app start" or "Include test versions" switch; the app makes no GitHub update request. There is no "Updates" link in Manage links.
3. **Privacy policy:** About → Privacy policy and the Team privacy notice → Privacy policy open https://work-log-download-bb4b47.freebuff.site/privacy in the browser.
4. **Team and email:** create a team, link an email, add a second phone with a different account, accept it as a worker, sync a job. Confirm email sign-in works on a new phone (this proves the Firebase key accepts the Play signing SHA-1).
5. **Delete account, owner (email account):** Team → Delete account and team → wrong password shows an error and keeps the team and account; right password deletes the team and the account. The app returns to the Team start screen; private jobs, payments and invoices stay. The worker's next sync clears the team copy. The old invite code is refused. Signing in with the deleted email fails.
6. **Delete account, worker (email account):** Settings → Team → Delete account → wrong password changes nothing; right password deletes the account and membership. The owner's next sync no longer lists the worker; entries and payments stay with the owner; the worker's days off disappear from the owner's team list at the next sync. Sign-in with the deleted email fails.
7. **Delete account, pending and anonymous:** a pending requester deletes the account from the waiting screen; an anonymous owner/worker deletes with no password prompt. A deleted anonymous account cannot sign in again (it has no email).
8. **Delete account, email without a team:** after the owner deletes the team (or a worker leaves, or you sign in with an email that has no team), the Team start screen shows a "Signed in as <email>" card with Delete account. A wrong password keeps the account; the right password deletes the sign-in and the card goes away; sign-in with that email fails. After an app restart, sign in once with the email and the card returns.
9. **Upgrade path:** install the Play build over an older Play build later and confirm data stays. The GitHub APK and the Play build cannot update each other (see below).
10. **Backup and restore:** export a backup, restore it, and confirm the same data returns.

## 9. Moving between the GitHub APK and Google Play

Both builds have the package `com.worklog.app` but different signing keys. Android refuses to update one with the other. Do not try to install one over the other.

**GitHub APK → Play build:**

1. In the GitHub build, export a backup (Settings → Backup → save the file to the phone or Google Drive).
2. If you own or use a team, link an email first (Team → Link email, or worker Settings → Team → Link email). An email-linked account keeps the team when you sign in on the Play build.
3. Uninstall the GitHub build. This deletes the app's private data on the phone.
4. Install Work Log from Google Play.
5. Restore the backup (Settings → Backup → restore). Choose the backup file.
6. Open Team. If you have an email-linked account, sign in with your email and password and the same team opens. A worker without an email joins again with the invite code. A worker with an email uses sign-in.
7. You do not need to uninstall the Play build when a new Play update arrives; Play updates it.

**Play build → GitHub APK:** not needed for normal use. The steps are the same in reverse (backup, uninstall, install the APK, restore).

**Warning for team owners without a linked email:** an anonymous team account is tied to the app install. If you uninstall the GitHub build without linking an email first, you lose access to your team. The team data stays in Firebase and no phone can open it. Link an email before switching, or delete the team first.

Your team data in Firebase is not touched by the uninstall. Other members keep working. The Firestore rules are the same for both builds.

## 10. What the 1.6.0 changes mean for Play

- **Account deletion** (required by Play for apps with accounts): in-app deletion for owners, workers, pending requesters and anonymous accounts, plus the public page `/delete-account`. Email accounts must re-enter their password. A wrong password changes nothing. The owner deletes the whole team; a worker's entries and payments stay with the team, and the worker's days off are removed from the team list at the next sync. An email account with no team (after deleting the team, leaving, or a sign-in that finds no team) can delete itself from the Team start screen.
- **Privacy policy** (required): public page `/privacy`, also linked in the app.
- **No self-update installer** (Play policy): the Play build has no `REQUEST_INSTALL_PACKAGES` permission, no update worker and no install code path. GitHub APK builds keep self-updates for sideloaded users.
- **Data safety**: see section 5. The policy and the form describe the same data.
- **Store assets**: icon and feature graphic are in `play/`.
- **No Firestore rules change**: the live v1.5.0 rules already cover the delete-account calls. v1.5.0 and v1.6.0 builds work with the same rules.

## 11. What is not done yet

- No Play Console app, forms, upload, testing track or review. These steps need your Google account and your decisions (developer name, contact email, EU trader details, testers).
- The Play signing SHA-1 is not in the Firebase API key restriction yet. This needs the first AAB upload.
- Phone screenshots for the listing are not made. Take them from the 1.6.0 app on a phone.
- The v1.6.0 tag is not pushed, and the release workflow has not built the signed AAB yet.
- Verified locally: `:app:testDebugUnitTest` (146 tests, 0 failures, 13 skipped = 12 emulator tests + 1 live test), the 12 Firebase emulator tests against the local Auth and Firestore emulators with the real rules (including account deletion, pending and teamless deletion), `:app:compileDebugAndroidTestKotlin`, `:app:assemblePlay`, and the signed `:app:bundlePlay` (about 11.2 MB; `jarsigner -verify` shows `jar verified`; signer SHA-256 `9F:0C:5C:…:DA:BB`). The merged Play manifest has no `REQUEST_INSTALL_PACKAGES`, and `zipalign -c -P 16 -v 4` passes on the Play APK (16 KB aligned native libraries).
- Not run: the Play build was not installed or run on a phone or emulator, and it was not tested from Play. The account deletion cards and dialogs were not viewed on a device and have no UI test. Store phone screenshots are not made. The live Firebase project was not used for deletion (`FIREBASE_LIVE_TEST=1` not run).
- Check the current Play Console rules yourself: target API level for the submission date, the 12-tester closed-test rule, DSA trader status, and developer verification.

## 12. Quick checklist

- [ ] Play Console account is active, fee paid, identity verified.
- [ ] App created: Work Log, English (US), App, Free.
- [ ] `v1.6.0` tag pushed; artifact `work-log-1.6.0-play-aab` downloaded; `jarsigner -verify` shows `jar verified`.
- [ ] AAB uploaded to internal testing (1.6.0, versionCode 19).
- [ ] Play App Signing is on; app signing key SHA-1 added to the Firebase API key Android restriction for `com.worklog.app`.
- [ ] App access, Ads, Content rating, Target audience (18+), Data safety, Account deletion, Financial features, DSA trader status completed.
- [ ] Store listing text, icon `play/icon-512.png`, feature graphic `play/feature-graphic-1024x500.png` uploaded.
- [ ] 4–6 real 1.6.0 phone screenshots uploaded (sample data only, no real clients).
- [ ] Play build installed from internal testing; section 8 checks passed on a phone.
- [ ] Closed testing with at least 12 testers for 14 days, if your account needs it; production access granted.
- [ ] Production release reviewed and rolled out.
