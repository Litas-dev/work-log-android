# Testing

This project is tested at three levels: pure JVM logic tests, Robolectric tests against the real Room database and Android resources, and a manual device checklist for things Robolectric cannot exercise (native PDF drawing, email chooser, Android installer and real-device UI rendering).

## Automated tests

Run everything:

```bash
./gradlew --no-daemon :app:testDebugUnitTest
```

At v1.0.0 this runs **64 tests with 0 failures**. Reports are written to `app/build/reports/tests/testDebugUnitTest/index.html`.

| Test class | Covers |
| --- | --- |
| `FinancialCalculatorTest` | Job totals, 100% validation, largest-remainder earnings allocation, payment and invoice status rules including overpayment, overdue and draft behaviour. |
| `RepositoryWorkflowTest` | End-to-end Room workflows with an in-memory database: job create/edit/duplicate/delete, invalid inputs rejected atomically, multi-worker splits, payment partial/full/overpayment/duplicate/edit/delete, invoice numbering, items, staged invoices, snapshots, privacy, status transitions, currency lock and settings validation. |
| `ResourceParityTest` | Every `R.string` key exists in English and Lithuanian with matching placeholders, key screens differ between languages, Lithuanian diacritics survive, and money/number/date formatting is locale-aware. |
| `BackupServiceTest` | Backup/restore round trip across all tables and preferences, replacement of existing data, rejection of malformed files, unsupported format versions, invalid percentages, wrong earnings, broken foreign keys and inconsistent invoices. |
| `CsvExporterTest` | CSV escaping and report content. |
| `PdfTextLayoutTest` | PDF text wrapping, line breaking and layout helpers for both languages. |
| `ReleaseSelectorTest` | Semantic version ordering, prerelease and draft filtering, newer-only selection, APK asset preference, checksum parsing and constant-time comparison. |

### Robolectric configuration

Robolectric tests pin `@Config(sdk = [34])`. They use `app/src/main/res` resources and an in-memory Room database, so they do not touch a real device database.

### What automated tests can confirm

- Financial maths is exact in integer minor units and `BigDecimal`.
- Room transactions reject invalid jobs/payments/invoices without leaving partial rows.
- Room migrations compile and the exported v2 schema is committed at `app/schemas/.../2.json`.
- Both language resource sets are complete and consistent.
- Backup validation is strict and restore is exact.
- Update selection never downgrades and never selects drafts or disallowed prereleases.

## Manual device checklist

These items need a real Android phone or emulator with an email app and a PDF viewer. They were **not** executed in the cloud build environment and should be checked before broad distribution.

### Install and offline use

1. Install `work-log-1.0.0.apk` on Android 8.0+ after enabling install from the browser/file manager.
2. Turn on airplane mode and confirm first launch, onboarding language choice, and all screens work.
3. Force-stop and reopen the app; confirm language, settings and records persist.

### Language

1. Complete onboarding in English, then switch to Lietuvių in Settings. Confirm every tab, dialog, validation message, empty state and button updates without clipped text.
2. Check long Lithuanian labels on a small phone and in landscape.
3. Create an invoice in English while the app is Lithuanian, then one in Lithuanian while the app is English. Confirm PDF text and email subject/body follow the invoice language, not the app language.
4. Confirm Lithuanian characters (ą, č, ę, ė, į, š, ų, ū, ž) render in the UI, PDF and email.

### Jobs, clients and colleagues

1. Add a client, then create a job with 4 hours at 30.00 and two workers at 50% each; confirm total 120.00 and earnings 60.00 each.
2. Toggle "Include expenses in the earnings split" and confirm the split base and shares update immediately while the job total stays unchanged.
3. Try percentages that do not total 100%; confirm saving is blocked with a clear message.
4. Archive a client/colleague with history and confirm history stays intact while they disappear from new-job pickers.
5. Edit a colleague's default share and confirm past job earnings do not change.

### Payments

1. On a completed job, record 30.00 then 50.00 against a 120.00 job; confirm received 80.00 and outstanding 40.00.
2. Confirm a second identical payment asks for confirmation before saving.
3. Record the remaining 40.00; confirm status becomes fully paid. Add an extra payment and confirm credit is shown.
4. Edit and delete payments; confirm balances recalculate each time.

### Invoices and PDFs

1. Generate an invoice from a job; confirm automatic number `INV-001`, next number increments, and the invoice appears in history.
2. Edit the client/job after generation and reopen the invoice; confirm the snapshot is unchanged.
3. Try generating a second invoice for the same job; confirm it requires explicit confirmation and never exceeds the unbilled amount.
4. Open invoice preview; test Save PDF, Share PDF, Print and Email invoice.
5. Confirm the PDF is A4, has selectable text, shows payment history and remaining balance, and contains **no colleague names or earnings split**.
6. Confirm the email chooser is pre-filled with recipient, subject, body and PDF attachment, and that the invoice is **not** marked sent until you mark it manually.
7. Delete a draft invoice; confirm generated invoices cannot be deleted.

### Backup and restore

1. Export a backup to a chosen folder using the system file picker.
2. Change or add records, then restore the backup; confirm the warning appears first and data returns exactly.
3. Try opening a non-backup or truncated file; confirm it is rejected without changing data.

### GitHub updates

1. Open Settings → Application updates and tap Check for updates; confirm current version, latest release and release notes load when online.
2. Tap Download and install; allow "Install unknown apps" when Android asks.
3. Confirm checksum, package, version and signature checks run and the Android installer opens with a confirmation prompt.
4. Confirm the app does not claim the update is installed before Android confirms it, and that existing data is preserved after installation.
5. Publish a higher version tag and confirm the update is detected; publish an older tag and confirm it is ignored.

## Known environment limits

- Native `android.graphics.pdf.PdfDocument` output cannot be rendered or visually compared under Robolectric; PDF structure/layout logic is unit tested, but a real-device PDF smoke test is still required.
- Email chooser availability and the Android package installer depend on device apps and permissions and are covered only by the manual checklist.
- No emulator or physical device was available in the build environment used to produce v1.0.0.
