# Bank Debts checklist

**Goal:** add a Bank Debts section to the Android app, with an English and a Persian version (Jalali calendar).

**Task (my words):** "i want to add a section named bank debts that have list of debt, when they should be payed and how much is monthly payment, and on top is sum of all of them, also have number of remaining debts, each month i want to mark a debt is payed, i want both English version and Persian version of it, Persian version should have jalali calendar"

Saved in `docs/` (new folder), because no existing subfolder fits.

## Scope

In:
- Bank Debts screen in the Android app: list, add, edit, delete, mark months paid, totals, remaining count.
- English and Persian for the whole Android app, Persian right to left.
- Jalali calendar for Persian.

Out of scope:
- `snotes` command line, `notes-core`, the vault format (`FORMAT.md`).
- Reminders and notifications, interest calculation, partial payments, currency units.
- Export of the Bank Debts screen.
- Translating category names typed by the user, and the file warnings produced by Rust.

## Decisions taken

- [x] D1: how is the language chosen - chosen: "user select language in first page before login"
- [x] D2: where is Bank Debts - chosen: Android app only
- [x] D3: what is entered per debt - chosen: name, monthly payment, first due date, number of monthly payments
- [x] D4: which calendar do due dates follow - chosen: the one used when the debt was entered, converted for display
- [x] D5: sum on top - chosen: both (due this month and unpaid, and everything left)
- [x] D6: number of remaining debts - chosen: debts to be paid this month, including delayed ones
- [x] D7: marking paid - chosen: pick any month from the debt's list
- [x] D8: which screens change with the language - chosen: the whole app, right to left
- [x] D9: storage - default (change if you disagree): each debt is a note in the reserved category `bank debts`, so it is encrypted and syncs, with no Rust or format change
- [x] D10: "this month" - default (change if you disagree): the current month of the calendar of the selected language; due means unpaid with a due date on or before its last day
- [x] D11: short months - default (change if you disagree): the due day is clamped to the month length, always counted from the first due date
- [x] D12: language before any choice - default (change if you disagree): English
- [x] D13: Persian numbers - default (change if you disagree): Persian digits on screen, ASCII digits in storage
- [x] D14: conflicted debt - default (change if you disagree): listed with a conflict mark, left out of totals and count
- [x] D15: when to release - chosen: finish the whole checklist first, then release the apk with the Bank Debts section
- [x] D16: how to release - chosen: push a version tag and let the `android-apk.yml` workflow build the apk and attach it to a GitHub release, like before
- [x] D17: version number - chosen: minor bump (new feature) from the current version

## Open decisions

None

## Tasks

All Kotlin paths are under `android/app/src/main/kotlin/app/snotes/`.

### Calendar and data

- [x] New `JalaliDate.kt`: `data class CalDate(year, month, day)`; convert to and from `java.time.LocalDate`. Anchor: 1405-01-01 = 2026-03-21. Leap year when `year % 33` is in {1,5,9,13,17,22,26,30}. Months 1-6 have 31 days, 7-11 have 30, month 12 has 29 (30 in a leap year). Accept years 1380-1450 only.
- [x] Same file: `addMonths(first, n)` for both calendars with the D11 clamp, `monthLength`, `today(calendar)`, and parse/format of `yyyy-MM-dd` accepting Persian digits. The calendar enum is `CalKind`. The 1380-1450 limit applies to entered dates (Gregorian ones by their Jalali year); computed due dates may go past it.
- [x] New `BankDebt.kt`: `const val DEBT_CATEGORY = "bank debts"` and a parser/writer for this note body (title = debt name). Use `splitAmount`, `joinAmount`, `parseAmount` from `Money.kt`. Unknown or repeated lines make the body unreadable, so a rewrite never drops text.

      Amount: 5000000
      Calendar: jalali
      First due: 1405-09-15
      Count: 24
      Paid: 1,2,5

  `Calendar` is `jalali` or `gregorian`. `Paid` holds 1-based month numbers and may be empty. An unreadable body returns null. `Count` is 1-600.
- [x] Same file: calculations: due date of month k; next unpaid month; overdue (unpaid and before today); unpaid months due by the end of the current month (D10); amount left = monthly x unpaid count; totals and remaining count over all debts (D5, D6). The caller leaves conflicted debts out of the totals (D14).

### Language

- [x] New `Lang.kt`: read and write preference `lang` (`en` or `fa`) in the `snotes` SharedPreferences; wrap a `Context` with that locale and its layout direction using `createConfigurationContext`; format numbers (D13).
- [x] `NotesActivity.kt`: override `attachBaseContext` to use the `Lang.kt` wrapper, so screens and dialogs follow the language.
- [x] `NotesActivity.kt`, unlock and create-vault screen: add two pills, `English` and `فارسی`; on tap save the preference and call `recreate()`. Check `onStop`, `pendingShare` and `autoPrompt` so a shared receipt and fingerprint unlock still work. Needs `tmp_paste/NotesActivity.part00` pasted (for `onStop` and `pendingShare`).
- [x] New `res/values/strings.xml` and `res/values-fa/strings.xml` under `android/app/src/main/`: created with the first strings moved, using `plurals` for "1 note / N notes".
- [x] `NotesActivity.kt`, lines 1 to 450: move every user-visible literal to the two string files. Done for everything in `part01`. `part00` is done up to the first lines of `submit` inside `showUnlock` (helpers, share dialog, export dialog, new category, fingerprint, settings, passphrase dialog, field hints, button label, first two toasts). The rest of `showUnlock` and the other literals after it in `part01` remain; the last paste was cut off inside `submit`, so `part01` must be pasted alone.
- [x] `NotesActivity.kt`, lines 451 to 870 (home, search, category): same. Stored values (`Drafts`, `UNTITLED`, `DRAFT_HEADER`, suggested category names) stay unchanged. Done up to the end of `part01` (inside `fillCategory`); check the rest in `part02`.
- [x] `NotesActivity.kt`, line 871 to the end (totals, editor, dialogs, conflict): same. Done for everything in `part02` (from `amtBox` in the editor to the end of the file: editor labels, hints, dialogs, toasts, delete, conflict). Editor field creation (hints) and the totals screen are now done too. Still to do in `NotesActivity.kt`: the Rust error toasts (next item) and a final `git grep` for English left. `conflict_version` uses the plain counter; switch it to the `Lang.kt` number formatter once its name is confirmed.
- [x] `Tiles.kt` (`tile`): move "CONFLICT", "uncategorized" and the note count to resources via `tile.context`; show a translated name for `Drafts`.
- [x] `Ui.kt` (`fab`): move the "Add note" content description to resources.
- [x] `Biometric.kt`: move every user-visible literal to resources.
- [x] `Export.kt`: move every user-visible literal to resources, and lay out PDF labels right to left in Persian. Check the `askExport` callers in `NotesActivity.kt`. `Export.kt` has been read in full: `buildNoteLines` and `buildCategoryLines` need a `Context` parameter (labels "Category:", "Amount:", "Exported on", "Total:", "not counted", the note count plural, "(no title)", "uncategorized", and the `Could not ...` IOException messages), so every caller must change in the same round. Done: all labels use `p3_export_*` strings, both builders take a `Context`, both callers in `NotesActivity.kt` are updated, and the PDF text direction follows the layout direction (right to left in Persian). Digits in the exported amounts stay as formatted by `formatAmount`.
- [x] `NotesActivity.kt`, error toasts: translate "wrong passphrase", "vault is locked" and the control-character message from `notes-android/src/api.rs`; other Rust messages are shown as they are.
- [x] `android/app/src/main/AndroidManifest.xml`: no change needed, `supportsRtl` is already true. Verify only.

### Bank Debts screen

- [x] `NotesActivity.kt`: change the helpers the new file needs (`ui`, `notes`, `show`, `screen`, `scrolled`, `inBackground`, `toast`, note opening) from `private` to `internal`. `DebtsScreen.kt` also needs `p` (colors) and `onBack` (back button). Done: all except note opening, which is further down the file.
- [x] `NotesActivity.kt`, home screen: add an always visible "Bank Debts" entry next to the "New category" button, and leave `bank debts` out of the ordinary category tiles. A search result in that category opens the Bank Debts detail.
- [x] New `DebtsScreen.kt`, list: load bodies with `NativeVault.show` inside `inBackground`. Top card: due this month (unpaid, including delayed), total left, number of remaining debts. Each row: name, monthly payment, next due date, paid k of n, overdue or finished mark. `+` opens the form.
- [x] Same file, detail: one row per month with number, due date, amount and paid state; tap toggles paid and saves with `NativeVault.edit`. Buttons for edit and delete (with confirmation, then back to the list).
- [x] Same file, form: name, monthly payment, first due date (year, month, day fields in the calendar of the language), count. Validate all of them. When editing, keep the stored calendar and paid numbers, and drop paid numbers above the new count.
- [x] Same file, conflict: a conflicted debt opens the existing conflict screen.
- [x] `NotesActivity.kt`, note editor save: reject `bank debts` as a typed category, case-insensitive, as is done for `Drafts`.
- [x] `Tiles.kt` (`categoryIcon`): add `"bank debts" -> "🏦"`.

### Docs

- [x] `android/README.md`: describe Bank Debts, the language choice and the reserved category; list the new Kotlin files.

### Round 2: date picker and drafts (requested after v0.4.0)

- [x] Date fields in the debt form: always in the order year (left), month (middle), day (right), also in Persian right to left, so that row is forced left to right. Default (change if you disagree): the order is the same for both calendars.
- [x] Better date selection in the debt form: tap-to-pick selectors for year, month and day instead of typing numbers; month shows its name in the calendar of the language; the day list follows the month length (Jalali and Gregorian, leap years). Default (change if you disagree): three selectors in one row, today's date when the form is new.
- [x] Done in round 3 (0.6.0): Moved to the next release (0.6.0); needs `NotesActivity.part01` and `part02` pasted alone: Save a draft of a new debt like other notes: the form is kept as an encrypted draft in the `Drafts` category after 10 seconds of typing and when the screen is left, appears in the Drafts tile, and is removed when the debt is saved. Opening a debt draft returns to the debt form with the fields filled. Default (change if you disagree): same mechanism and delay as ordinary note drafts.
- [x] Strings for the new labels in both `strings.xml` files, with the same keys in both (checked by `android-apk.yml`).
- [x] Developer guide: `docs/DEVELOPER_GUIDE.md` and a short `AGENTS.md` at the repository root, saying that no local Rust or Android toolchain is needed because GitHub Actions builds and tests everything; linked from `README.md`.
- [x] Done: release v0.5.0 published (CI, Android APK and Release runs green; apk and .sha256 attached), without the debt draft (your request; the draft goes to 0.6.0). Bump to `0.5.0` in `Cargo.toml`, run through CI, tag `v0.5.0` (D15 to D17 apply again).

### Round 3: date format, people debts, Persian todo name (requested after v0.5.0)

Decisions taken in this round:

- [x] D18: person debts go both ways, chosen per receipt: money I owe a person and money a person owes me.
- [x] D19: the receipt editor gets a switch "record this in a person's account" above the amount, with one Save button.
- [x] D20: a new "People debts" button on the home screen next to Bank Debts, with its own list, totals and a settled mark.
- [x] D21: saving a receipt with the switch on is a payment to that person: their balance goes down and the receipt is saved as a normal receipt too.
- [x] D22: dates everywhere on screen and in exports are `yyyy/mm/dd` (Persian digits in Persian); storage stays `yyyy-mm-dd`, so old vaults open. Default (change if you disagree).
- [x] D23: the Persian name of the `todo` suggestion is «لیست کارها». Default (change if you disagree).
- [x] D24: each person account is a note in the reserved category `people debts` (encrypted, syncs, no Rust or format change): title = person name, body = direction, and a list of entries (debt added, payment received or made). Default (change if you disagree).
- [x] D25: an account with balance zero or below is marked settled; a payment above the balance is allowed and shown as settled. Default (change if you disagree).
- [x] D26: in the receipt editor the switch appears for new receipts only. Two choices: "I paid this person" is a payment on an account where I owe (balance goes down); "I paid for this person" is a debt entry on an account where they owe me (balance goes up). The account is found by name and direction, or created. Default (change if you disagree).
- [x] D27: inside a person account, "Add debt" and "Add payment" cover every other case; a wrong entry is removed by a long press. The debt draft is saved like other drafts (10 seconds after typing and when the app leaves the screen) in `Drafts`, and removed when the debt is saved. Default (change if you disagree).

Tasks:

- [x] Date display helper `JalaliDate.display` and the Bank Debts date texts use it.
- [x] Done (exports use `yyyy/mm/dd`, Jalali in Persian): Dates in exports and every other screen use `yyyy/mm/dd`. Needs `Export.kt` pasted.
- [x] Done (`values-fa/strings.xml` line 150, icon in `Tiles.kt`): Persian name of the `todo` suggestion changed to «لیست کارها». Needs `values-fa/strings.xml` pasted alone.
- [x] Done: New `PersonDebt.kt` (parser, writer, balance), reserved category `people debts`, rejected as a typed category.
- [x] Done: New `PeopleScreen.kt`: list with totals (I owe, owed to me), person detail with entries, add person, add debt, add payment, settled mark, conflict, delete.
- [x] Done (D26): Receipt editor: switch, person choice (existing or new, direction), payment entry added and receipt saved. Needs `NotesActivity.part01` pasted alone.
- [x] Done (no `Tiles.kt` change was needed, the account tile is hidden in `NotesActivity.kt`): Home screen button "People debts" next to Bank Debts; `Tiles.kt` icon and hidden tile. Needs `Tiles.kt` pasted.
- [x] Done: Strings for all new labels in both `strings.xml` files, same keys.
- [x] Done (D27): Debt draft from round 2 (still open, needs `NotesActivity.part01`).
- [ ] Release `0.6.0` after the round.

### Release

- [x] Done: latest tag is `v0.3.0`, so the next tag is `v0.4.0`; `Cargo.toml` and `Cargo.lock` already say 0.4.0. Found: `android-apk.yml` only builds development apks (no tag trigger). Releases are built by `.github/workflows/release.yml` from a Git tag; the version comes from the tag through `-PversionName` and `-PversionCode` (see `RELEASING.md`), not from `build.gradle.kts`. So there is no version file to patch: read `release.yml`, `RELEASING.md` and the latest tag, then pick the next minor tag (D17). Note: the manifest label `Secure Notes` is not translated (known, left as is).
- [x] Done: CI and Android APK were green for commit ad843bf, tag `v0.4.0` was pushed, the `release.yml` run is green, and the GitHub release (pre-release) has `snotes-v0.4.0.apk` and its `.sha256` file. Original task text: (D16); check with `gh run list --workflow android-apk.yml --limit 2` and `gh release view` that the apk is attached.

## Verification

- `git push`, then `gh run list --workflow android-apk.yml --limit 2`: the build is green.
- `cargo test --workspace`: still passes.
- Calendar: 1405-01-01 = 2026-03-21, 1406-01-01 = 2027-03-21, 1403-12-30 = 2025-03-20, 1405-09-26 = 2026-12-17.
- Debt entered in Persian, first due 1405-06-31: the next months are 1405-07-30 and 1405-08-30.
- Debt entered in English, first due 2027-01-31: the next months are 2027-02-28 and 2027-03-31.
- One delayed debt and one due this month: remaining count is 2, and the month total includes every unpaid due month.
- Mark a month paid, lock, unlock: it stays paid. Unmark it: totals return.
- Switch language on the first page: every screen and dialog changes, Persian is right to left, Jalali dates appear.
- Search and grep: `git grep -n -e "\"" -- android/app/src/main/kotlin` shows no user-visible English left.

## Risks and open questions

- [x] origin/main (Persian support, release v0.3.0) was merged and kept for all language work. Bank Debts was re-added on top of it (new `bd_*` strings, `DebtsScreen.kt` rewritten for the remote `Lang` API). Release is v0.4.0 (Cargo.toml must say 0.4.0 before tagging).

- [x] `Export.kt` and `NotesActivity.kt`: all edits are finished and the build is green, so nothing more needs to be pasted.
- [x] `NotesActivity.kt` is about 51,000 characters and long pastes get cut: no longer needed, the file edits are finished.
- [x] Function names confirmed: `showUnlock`, `showHome`, `fillHome`, `showCategory`, `fillCategory`, `showAbout`.
- [x] `recreate()` could drop a receipt that was shared and not yet saved. Default (change if you disagree): no code change; check by hand on the phone after installing v0.4.0: share a receipt, switch the language on the unlock screen, unlock and see whether the receipt is still offered.
- [x] Kotlin unit tests now run in `android-apk.yml` (`testDebugUnitTest`) and are green. The calendar values under Verification are still worth one check by hand on the phone.
- [x] The `Biometric.kt` paste was cut off partway; it has since been pasted in full.
- [x] `java.time` needs Android API 26 or core library desugaring: `minSdk` is 30, so nothing is needed.
- [x] Each mark-paid adds a record to the vault file, and there is no compaction yet. Default (change if you disagree): accepted for this release; compaction is already listed as not implemented in `README.md` and is a separate project.
- [ ] Waiting for the phone check: v0.4.0 apk is downloaded to `~/storage/downloads`, install it over the old app (never uninstall). Check by hand on the phone after installing v0.4.0 (`gh release download v0.4.0 --pattern '*.apk' --dir ~/storage/downloads`): the calendar values and the debt examples under Verification, the language switch on the first page, and that a shared receipt survives `recreate()`. Report any problem and it becomes a new task.
- [x] Local `cargo test` cannot run in Termux (its Rust install has no usable std). Tests and builds are done by GitHub Actions (`ci.yml`, `android-apk.yml`, `release.yml`), so Verification is checked from the CI results, not locally.
