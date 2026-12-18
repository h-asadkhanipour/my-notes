# Home tiles, pins, card numbers, amount separators, about checklist

**Status: IN PROGRESS. Coding started in round 7 (`Money.kt`, `Ui.kt`, `Tiles.kt`). Exploration is nearly finished.** `PeopleScreen.kt` (entry dialog and form) and parts of `DebtsScreen.kt` and the strings files are now seen. Still to read before coding: `Money.kt`, `Ui.kt`, `Tiles.kt`, the function list of `NotesActivity.kt` and the amount fields of `DebtsScreen.kt`. No decision is open (D6 answered in round 12). Items marked "blocked: not seen" must not be worked on until the file is seen. This file is updated at the end of every exploration round.

**Goal:** the home screen shows every category as a tile (also empty ones), Bank Debts and People debts are tiles like other categories, tiles can be pinned to the top, debit card numbers are saved as 4 groups of 4 digits in English digits, amount fields show 3-digit comma separation in English and Persian, a fast note comes from the plus button, and About shows the author name and GitHub.

**Task (my words):** "i want to bank debt, and people debt be like other categories as tile not seperate on top, also i want to be able to pin tile to be on top, next issue is that i want debit card numbers saved 4 part of 4 digit and always be english, next issue is that typing in persian and en for example a debt to another person make it hard to read zero's so i want 3 digit separation with comma both in English and persian, and also i about i want to show my name and my github for users" and "next issue i want to have tile of each category of notes even there is no note in there, next issue i want to have fast notes category as well when user click on a plus sign make a fast note that can chage it's category"

## Scope

In:
- Home screen tiles (`NotesActivity.kt` `fillHome`, `Tiles.kt`): Bank Debts and People debts as tiles in the same grid, pinned tiles first, tiles for categories with no notes.
- Pin: a way to pin and unpin a tile.
- Card numbers: input and storage as `dddd dddd dddd dddd`, ASCII digits.
- Live 3-digit comma grouping in amount fields (English and Persian digits).
- Fast note: plus button creates a note at once, category changeable afterwards.
- About screen: author name and GitHub link (`SOURCE_URL` is `https://github.com/h-asadkhanipour/my-notes` in `NotesActivity.kt`).

Out of scope:
- `notes-core`, `notes-android`, the vault format (no Rust change planned).
- Reminders, export changes, unrelated refactors.

## Findings so far (exploration round 2)

- No pin code exists anywhere (`git grep` for pinned/iban/sheba found nothing), so pin is new work.
- No debit card number code exists; "cards" is only an icon (`Tiles.kt`) and a suggested name in `strings.xml` line 146.
- No live thousands grouping exists. `formatAmount` (`Money.kt`) is used only for display. Amount typing already has a `TextWatcher` in `DebtsScreen.kt` line 42 (to be read) and the private `EditText.onChanged` helper in `NotesActivity.kt` line 56.
- Preferences: `prefs()` in `NotesActivity.kt` line 202 uses SharedPreferences `snotes`; `Lang.kt` and `Biometric.kt` use the same file.
- About: `showAbout(back)` at `NotesActivity.kt` line 745, opened from settings (line 479) and from the unlock screen (line 678). `SOURCE_URL` is `https://github.com/h-asadkhanipour/my-notes`. About strings are `about_*` in both `strings.xml` files.
- Home entries: strings `bd_title` (line 166) and `pd_title` (line 230) in `values/strings.xml`; `new_category_button` at line 99.
- `isDebtCategory` is defined in `DebtsScreen.kt` line 13 and `isPeopleCategory` in `PersonDebt.kt` line 9; both are used in `askNewCategory`.

## Findings so far (exploration round 3)

- `NativeVault.kt` has no category API. The only calls are `list`, `show`, `add`, `edit`, `delete` and `resolve`, and a category exists only as the `category` field of a note (`NoteRow`). A tile for an empty category therefore needs its own stored list (decision D2); the vault cannot return one.
- The note editor is `showEditor(id, category, title, body, draft, fromShare)` in `NotesActivity.kt`. Its fields are `cat` (category), `ttl`, `amt` (`ltr = true`, shown only for money categories) and `bod`. The category is already a text field, so a fast note can reuse it.
- Tapping a note goes through the opener that calls `people.openById`, `debts.openById`, `openDraft` or `showEditor`. This is where a pinned or reserved tile must open the right screen.
- `Ui.field(...)` has no grouping option. `DebtsScreen.kt` has its own private `EditText.watch` (line 42) and its own copies of the draft constants (`DD_*`). The grouping helper must live in `Money.kt` or `Ui.kt` and be shared.
- The Persian About strings exist (`about_open_*`, `about_private_*`, `about_prerelease`), so the author lines only need new keys in both files.
- `showHome` start (lines about 800 to 855) is still not seen; the output keeps only the tail, so ask in ranges of at most 60 lines.

## Findings so far (exploration round 5)

- `fillHome` (`NotesActivity.kt`, after line 856) is now seen. Facts that drive the work:
  - If `notes.isEmpty()` it shows the empty state and returns, so no tile can appear for an empty vault. This early return must change for the empty category tiles.
  - Tiles come from `notes.groupBy { it.category }`, minus `isDebtCategory` and `isPeopleCategory`, sorted with `Drafts` first, then alphabetical. Two tiles per row, each `dp(132)` high, built with `ui.tile(category, count, conflicts, displayName)`. A tile tap sets `openCategory = category` and calls `showBrowse()`.
  - `showBrowse()` opens a category only if `notes.any { it.category == cat }`, otherwise it goes home. So a tile for an empty category would bounce back home. `showBrowse` must change too.
  - Search (`query`) shows note cards instead of tiles; tiles are shown only when the query is empty.
- Bank Debts and People debts are two outline buttons above the grid: `debts.showList()` and `people.showList()`. The "New category" button and the search field (only when `notes.isNotEmpty()`) are next to them. These buttons are what moves into the tile grid. A tile count can use the number of notes in the reserved category from `notes`, so no body needs to be read.
- The plus button on home is `show(screen(col) { showEditor(null, "", "", "") })`, the same as a new empty note. In a category it is `showEditor(null, cat, "", "")` (empty category for Drafts). The fast note changes the home plus only.
- `showCategory` works for a category with no notes as long as `showBrowse` lets it through (`inCat` is just empty; the empty list view is in `fillCategory`, not seen).
- The unlock screen is seen: it has no amount fields, so nothing to change there for grouping.

## Findings so far (exploration round 4)

- `showAbout(back)` is at `NotesActivity.kt` line 745 and is now fully seen. It builds: header with back pill, app name, version (`appVersion()`), a card "open source" (`about_open_title`, `about_open_text`, a primary button `view_source` that opens `SOURCE_URL`, with a toast fallback), a card "private by design", and the pre-release banner. The author name and GitHub profile go in a new card between the open-source card and the privacy card, with a button that opens the GitHub profile.
- The unlock screen (`showUnlock`) also has the About button (line 678) and the language button, so the author card appears there too, because both use `showAbout`.
- Author data: the GitHub handle `hozhin899` is known from the owner profile; the repository URL in `SOURCE_URL` uses another account (`h-asadkhanipour`). The exact display name and profile URL are not in the code. This needs a decision (D5).
- The editor amount field is `amt = ui.field(split.amount, hint_amount, ltr = true)` inside `amtBox`, shown only for money categories. The receipt person switch is in the same function (`personName`, `personKind`).

## Findings so far (exploration round 6)

- `PeopleScreen.kt`: `askEntry` builds `amount = ui.field("", hint_amount, ltr = true)` and `note`; it validates with `parseAmount(...)`. `showForm` builds `name`, `amount` (`pd_first_amount`, `ltr = true`) and `note`, and validates with `parseAmount(...)`. Both amount fields need the grouping helper.
- `DebtsScreen.kt` (new debt dialog): has the fields `monthly` and `count` (default 12, `ltr = true`), a private `intOf` that uses `JalaliDate.asciiDigits`, and keeps a draft of a new debt (`draft.monthly`, `draft.count`). `monthly` needs the grouping helper; `count` does not. When restoring a draft, grouping must not break `setText`.
- Strings: `hint_amount` (line 117) and `pd_first_amount` (line 244) exist in both `values/strings.xml` and `values-fa/strings.xml`; the other keys checked exist too. `suggested_categories` (line 145) holds cards, expenses, receipts, rent, todo.
- Card number: the cards category exists only as a suggestion, so the card field is added in the editor only when the category is `cards`.

## Round 7 (code done, not yet built)

- `Money.kt`: added `groupAmountInput` (groups the integer part, ASCII `,` for English digits, `٬` for Persian digits, digits kept as typed, non-numbers returned unchanged) and `groupedCursor` (cursor keeps its digit position).
- `Ui.kt`: `field(...)` has a new `groupAmount: Boolean = false`; it groups the initial text and attaches a watcher with a re-entry guard. Callers still to switch to `groupAmount = true`: editor `amt` (`NotesActivity.kt` line 1167), `DebtsScreen.kt` `monthly` (line 317), `PeopleScreen.kt` lines 180 and 294.
- `Tiles.kt`: `tile(...)` has a new `pinned` parameter (📌 in the top row) and `categoryIcon` knows `fast notes` (⚡). Icons for the Bank Debts and People debts tiles still to add once `isDebtCategory` and `isPeopleCategory` are seen.
- `LangAndMoneyTest.kt` is not seen yet; the grouping test is pending.

## Round 8 (code done, not yet built)

- Amount fields now use `groupAmount = true`: editor `amt` (`NotesActivity.kt`), `DebtsScreen.kt` `monthly`, both `PeopleScreen.kt` amount fields. `count` in `DebtsScreen.kt` is a plain number and is unchanged.
- `Money.kt`: added `normalizeAmount` (ASCII digits, no separators). The stored line must stay `Amount: 1234567` (see `amountLineStaysEnglishInTheVault`), so the editor save must call `normalizeAmount(amt.text)` before `joinAmount`. Pending: blocked until the save code of `showEditor` is seen.
- `LangAndMoneyTest.kt`: grouping, cursor and `normalizeAmount` tests added.
- New `HomeSettings.kt` (D1): pure logic for the reserved note, category `app settings`. Body format: first line `Home: 1`, then `Pin: <category>` lines in pin order and `Category: <name>` lines for empty-category tiles. Unknown lines are ignored. `FAST_CATEGORY` is `Fast notes` (D4). New `HomeSettingsTest.kt` covers it.
- Still to do for D1: load and save the reserved note through `NativeVault`; hide category `app settings` from `notes` use in `showHome` (counts), `fillHome`, search, `showBrowse` and the category list; reject it in `askNewCategory`. Blocked: the function that fills `notes` and `NoteRow` are not seen.
- `showHome` seen: the two debt buttons and "New category" are `outlineButton`s above the grid; the home plus is `showEditor(null, "", "", "")` and must become `showEditor(null, FAST_CATEGORY, "", "")`. The header counts use `notes` directly, so they must skip the reserved note too.
- Card number field (D3): blocked until `showEditor` is seen.

## Round 9 (code done, not yet built)

- Home plus now opens the editor with `FAST_CATEGORY` (D4 done for the home screen; the plus inside a category is unchanged).
- Draft save in `showEditor` (`flushDraft`) now stores `normalizeAmount(...)`, so a draft keeps ASCII digits without commas; restoring it groups again through the field.
- `Tiles.kt`: `categoryIcon` has `bank debts` (🏦) and `people debts` (👥).
- Constants seen: `DEBT_CATEGORY = "bank debts"` (`BankDebt.kt`), `PEOPLE_CATEGORY = "people debts"` (`PersonDebt.kt`), `DRAFT_CATEGORY` is private in `NotesActivity.kt` line 35. `notes` is `internal var notes: List<NoteRow>` (`NotesActivity.kt` line 103), loaded by `NotesActivity.kt` line 302 (`NativeVault.list()`); `DebtsScreen.kt` (lines 101, 487) and `PeopleScreen.kt` (lines 69, 340) also set `a.notes`. So the reserved note must be filtered where `notes` is assigned or at each use.
- Still pending (blocked: not seen): the final save code of `showEditor` (must call `normalizeAmount` before `joinAmount`), the load code around line 302, `askNewCategory`, `fillCategory`, and `NoteRow` fields.

## Round 10 (code done, not yet built)

- Editor `save()` now stores `normalizeAmount(...)` before `joinAmount`, so the vault keeps `Amount: 1234567` (ASCII, no commas). `changed()` compares normalized amounts, so the grouped initial text does not count as an edit.
- `askNewCategory` and `save()` reject the reserved category `app settings` (new string `reserved_settings` in both strings files).
- Seen: `NoteRow(id, category, title, conflict)`; `openShared` uses `showEditor(null, category, ...)`; `save()` first part.
- Still pending (blocked: not seen): the rest of `save()` after the people check (the vault write and the person-record call), the `notes = NativeVault.list()` load code near line 302, `fillCategory`, `noteCard`, and `askNewCategory` end (what happens for a new empty category: it must call `withCategory` for the empty tile, D1/D2).
- Still to do: load/save the reserved note, filter it out of `notes` use, grid with pinned first plus Bank Debts, People debts and empty-category tiles, `showBrowse` allowing empty categories, long press pin menu, card number field (D3), About author card (D6 open), docs.

## Round 11 (code done, not yet built)

- `notes` in `NotesActivity.kt` now has a setter: it splits out the reserved `app settings` note into `settingsRow`, parses it into `homeSettings` (D1), and keeps `notes` free of it. All screens that set `a.notes` get this for free, so counts, search, suggestions and the grid never see it.
- `writeSettings` (create or edit the reserved note, off the UI thread), `askPin` (long press menu Pin / Unpin, new strings `pin_tile`, `unpin_tile`, D2) and `HomeSettings.pinIndex` added.
- `fillHome`: the empty-vault early return is gone; the grid is built from notes categories, saved empty categories, and always Bank Debts and People debts. Order: pinned (in pin order), Drafts, alphabetical. Bank Debts and People debts tiles open `debts.showList()` and `people.showList()`, with their own names and long press pin. D7 done: the two top buttons are removed from `showHome`.
- `save()` in the editor now remembers the category in the settings note (`withCategory`), so its tile stays after its last note is deleted.
- `showBrowse` lets a remembered empty category through.
- Assumption to verify on the build: `inBackground(work, onFail, done)` accepts these lambdas (the same shape as `save()`); `NativeVault.add` returns the new id.
- Still to do: `showCategory` for an empty category (not seen, lines 940 to 1018), `openList` (not seen), the new-category flow (empty category tile right after "New category"), card number field (D3), About author card (D6 open), docs (`android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`), then build and test.

## Round 12 (code done, not yet built)

- D6 decided: About shows the GitHub handle `h-asadkhanipour` as the name in both languages, with no personal name. The author card sits between the open-source card and the privacy card in `showAbout`, with a button that opens `https://github.com/h-asadkhanipour` (toast fallback). New strings `about_author_title` and `about_author_github` in both strings files. Both the settings and the unlock screen get it, because both use `showAbout`.

## Round 13 (exploration only, no code change)

- `showCategory` is now fully seen: it works for an empty category (`inCat` is just empty, subtitle uses the plurals count, export button and search field still build). Its plus button is `showEditor(null, cat, "", "")`, unchanged. Nothing to patch there.
- `openList` (`NotesActivity.kt` line 312) is only the vault load (`notes = NativeVault.list()`, then share handling, then `showBrowse`). The reserved note is already split out by the `notes` setter, so nothing to patch there. `showBrowse` already lets a remembered empty category through.
- Function lines: `askNewCategory` 411, `fillCategory` 1090, `noteCard` 1146, `showEditor` 1228, editor `save()` 1397.
- Still to do: read `askNewCategory` (what a new empty category does; it must call `withCategory` and show the tile), read `fillCategory` (empty list view for an empty category), read `showEditor` for the card number field (D3), docs (`android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`), then build and test.

## Round 14 (exploration only, no code change)

- Seen in `showEditor`: the person switch and `syncPerson`, `syncAmount` (amount box shown for money categories), `syncHints`, the draft code (`sig()`, `flushDraft()` with `normalizeAmount`), the `onChanged` watchers, `changed()`, `leave()` and the start of `save()`. The first part of `showEditor` (lines 1228 to about 1270, where `cat`, `ttl`, `amt`, `amtBox` and `bod` are built) and the rest of `save()` were cut from the output, so they still need to be read before the card number field (D3) is patched.
- The output keeps only about 150 lines, so ask for at most about 150 lines per round.
- `askNewCategory` (line 411) and `fillCategory` (line 1090) were cut from the output and are still not seen.
- Still to do: read those three ranges, then D3 card number field, the new-category flow with the empty category tile, the empty list view, docs (`android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`), then build and test.

## Round 15 (code started, not yet built)

- Seen: first part of `showEditor` (the `cat`, `ttl`, `amt` and `bod` fields, `amtBox`, the person switch), `askNewCategory` (a new name goes to `showEditor(null, name, "", "")`; the category is added to the remembered list on the first save, so no change is needed there), and `save()` up to the vault write (it already calls `writeSettings(homeSettings.withCategory(c))` off the UI thread).
- D3 pure logic added as the new file `CardNumber.kt`: `cardDigits` (ASCII digits only, Persian and Arabic digits converted, at most 16), `formatCard` (groups of 4), `splitCard` and `joinCard` (first body line `Card: dddd dddd dddd dddd`), and `attachCardFormatting` (live spacing, cursor keeps its digit position).
- Plan for the editor patches (not applied yet, the layout code that adds `amtBox` has not been seen): the editor reads `splitCard(body)` before `splitAmount`, shows a "Card number" field (`ltr = true`) only for the category `cards`, and `save()` and `flushDraft()` store `joinCard(card, joinAmount(a, text))`. The card line is kept even if the category is changed, so it is never lost.
- Still to do: see the editor layout code and the end of `save()`, `fillCategory`, patch the editor for D3, add `CardNumberTest.kt` (test folder path not known yet), docs (`android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`), then build and test.

## Round 16 (code done, not yet built)

- D3 done in `showEditor` (`NotesActivity.kt`): the body is read with `splitCard` before `splitAmount`; a "Card number" field (`cardField`, `ltr = true`, live 4-digit grouping via `attachCardFormatting`) is shown only for the category `cards` (`syncAmount`). `save()` and `flushDraft()` store `joinCard(...)` in front of the amount line; `sig()`, the draft-empty check and `changed()` include the card digits. `loadAmounts` reads the amount from `splitCard(body).rest`. New string `field_card_number` in both strings files. The card line is kept even if the category is changed.
- Seen: editor layout (the card box sits between title and amount), end of `save()` (`openCategory = c`, `openList("")`), `fillCategory` (for an empty category the list shows the "no match" empty state; acceptable, a dedicated empty text is optional polish).
- Test folder: `android/app/src/test/kotlin/app/snotes/` (only `LangAndMoneyTest.kt` exists there).
- Still to do: check whether `isMoneyCategory` includes `cards` (card category must not rely on the amount field), `CardNumberTest.kt` (needs the test imports of `LangAndMoneyTest.kt`), docs (`android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`), then build and test.

## Round 17 (test imports seen, no code change)

- Test imports of `LangAndMoneyTest.kt` seen: package `app.snotes`, JUnit4 (`org.junit.Test`, `org.junit.Assert.*`). `CardNumberTest.kt` can use the same imports. The Android classes in `CardNumber.kt` (`EditText`, `TextWatcher`) are only used by `attachCardFormatting`, so the pure functions stay testable on the JVM.
- Still to do: check `isMoneyCategory` (the last grep failed because `-A6` was placed after `--`), `CardNumberTest.kt`, docs (`android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`, existence not yet checked), then build and test.

## Round 18 (exploration only, no code change)

- `isMoneyCategory` is `Money.kt` line 38: `category.trim().lowercase() in MONEY_CATEGORIES`. The contents of `MONEY_CATEGORIES` (above line 38) are not seen yet, so it is still unknown whether `cards` is in it.
- Docs exist: `android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`. Their structure is not read yet, so no doc patch is written.
- Still to do: read `MONEY_CATEGORIES`, read the doc headings, patch the three docs, find the build and test command, then build and test.

## Round 19 (exploration only, no code change)

- `MONEY_CATEGORIES` (`Money.kt`) is seen from about line 20: it holds expense, household, rent, landlord, payments and Persian names, plus `RECEIPT_CATEGORIES`. Its first lines (1 to 19) and `RECEIPT_CATEGORIES` are not seen, so it is still unknown whether `cards` is in it. If it is, the amount box shows for cards too and must be excluded.
- Doc headings seen. `docs/USAGE.md` and `docs/USAGE.fa.md` have the same 79-line structure: Home screen (line 25), Notes and categories (line 31), Money categories and totals (line 38). `android/README.md` (169 lines) has "Using the app" (94), "New categories" (107) and already ends with "Bank Debts" (163) and "People debts" (167). No doc patch is written yet, because the section text is not read.
- Build: no `gradlew` is tracked; only `android/build.gradle.kts` and `android/app/build.gradle.kts`. `android/README.md` line 58 says builds run with GitHub Actions, so the build and the tests run there.
- Still to do: read `MONEY_CATEGORIES` start, read the doc sections, patch the three docs, find the CI workflow, then build and test.

## Round 20 (exploration only, no code change)

- `MONEY_CATEGORIES` is now fully seen (`Money.kt` lines 15 to 32): expenses, expense, household, household expenses, rent, landlord, payments, landlord payments, Persian names, plus `RECEIPT_CATEGORIES` (receipts, receipt, رسید, رسیدها). `cards` is NOT in it, so the amount box does not show for the cards category and the card number field is the only extra field there. The open check from round 16 is closed.
- Both sets are `private val` in `Money.kt`; the callers use `isMoneyCategory` and `isReceiptCategory`, so nothing else needs to change.
- The last command failed because `-A8` was placed after `--` again. Put options before `--`.
- Still to do: read the doc sections (USAGE.md, USAGE.fa.md, android/README.md), patch the three docs, find the CI workflow, then build and test.

## Round 21 (docs done, not yet built)

- Docs patched: `docs/USAGE.md`, `docs/USAGE.fa.md` and `android/README.md` now describe the tiles (also empty ones, Bank Debts and People debts in the grid), pins by long press, the fast note from the home plus, amount grouping, the card number field, the reserved `app settings` category and the About author line. The README Bank Debts and People debts sections say "tile" instead of "button".
- Workflows exist: `.github/workflows/ci.yml`, `android-apk.yml`, `release.yml`. No local `gradlew`, so the build and tests run in GitHub Actions.
- Still to do: read `ci.yml` and `android-apk.yml` to confirm they run the unit tests, then build and test; fix any compile errors (the assumptions about `inBackground` and `NativeVault.add` are unverified), then tick the checklist items. Optional polish: a dedicated empty-category text in `fillCategory`.

## Open decision added

- [x] (answered, see D5 in Decisions taken) D5 old text: author card content - a) name and GitHub profile link `https://github.com/hozhin899` b) name and the repository link already in `SOURCE_URL` - recommended: a, the profile link is what "my github" means; I also need the display name to show, in English and in Persian.

## Decisions taken

- [x] D1: where are pins and the list of empty categories stored - chosen: b) one reserved encrypted note in the vault (encrypted, syncs, no Rust change). The reserved category name `app settings` is a default (change if you disagree); it is hidden from tiles, rejected as a typed category, and never shown as a note.
- [x] D2: how pinning works - chosen: a) long press on a tile opens a small menu with Pin / Unpin; it works for Bank Debts and People debts tiles too.
- [x] D3: debit card numbers - chosen: a) in the cards category the editor gets a "Card number" field stored as the first line `Card: dddd dddd dddd dddd`, live spacing, ASCII digits only (Persian digits typed are converted).
- [x] D4: fast note - chosen: a) the plus on the home screen opens the editor with category `Fast notes`; the note is saved only when saved, and the category field stays editable. The plus inside a category is unchanged.
- [x] D5: About author card - chosen: name and GitHub profile `https://github.com/h-asadkhanipour` (the owner said the account is h-asadkhanipour, not hozhin899).
- [x] D6: author display name - chosen: b) show the GitHub handle `h-asadkhanipour` as the name in both languages, no personal name.
- [x] D7: Bank Debts and People debts tiles - default (change if you disagree): they sit in the same grid as the other tiles, always shown (also with no entries), with their own icons; the two outline buttons above the grid are removed; the "New category" button stays.

## Open decisions (D1 to D5 are answered above; only D6 is open, to be asked when exploration ends)

- [ ] D6: the display name to show in the About author card, in English and in Persian - a) give both spellings - recommended: a. Blocked: strings for the author card.

- [x] (obsolete, answered in Decisions taken) D1 old text: where is the pin stored - a) plain SharedPreferences `snotes` (not encrypted, not synced, holds only category names) b) inside the vault as a reserved note - recommended: a, no format change and the pin is only a view setting. Blocked: needs the rest of `fillHome` seen.
- [x] (obsolete, answered in Decisions taken) D2 old text: where do "tiles for categories with no notes" come from - a) a saved list of category names kept in the vault as a reserved note b) the suggested names (cards, receipts, expenses, rent, todo) always shown plus categories that have notes - recommended: needs `fillHome` and `NativeVault` seen first.
- [x] (obsolete, answered in Decisions taken) D3 old text: what is a debit card note - a) a normal note in the existing cards category with the number as first line `Card: dddd dddd dddd dddd` b) free text with live formatting only - recommended: a, same pattern as `Amount:` in `Money.kt`. Blocked: needs the editor seen.
- [x] (obsolete, answered in Decisions taken) D4 old text: fast note - a) plus on the home screen saves an empty note in category `Fast notes` and opens the editor with the category chip changeable b) a separate small dialog - recommended: a. Blocked: needs the editor and draft code seen.

## Tasks

### Seen files (planned)

- [ ] `Money.kt`: add a function that groups the digits of a typed amount with commas while typing (keeps Persian digits as typed, groups the integer part only, keeps cursor at the end). Reuse `asciiDigits`, `SEPARATORS`, `parseAmount` (parsing already ignores `,` and `٬`). Related: `LangAndMoneyTest.kt` must get a test; every amount field (editor, `DebtsScreen.kt`, `PeopleScreen.kt`) must call it. Callers blocked: not seen.
- [ ] `Ui.kt`: add an optional `groupAmount` flag to `field(...)` or a small `EditText` helper that attaches the grouping watcher; amount fields already pass `ltr = true`. Related: `NotesActivity.kt` has a private `EditText.onChanged` helper.
- [ ] `Tiles.kt`: add a pin marker (small 📌 in the tile top row) through a new `pinned: Boolean = false` parameter of `tile`; add `categoryIcon` entries for the new reserved tiles ("bank debts" already has an icon per the old checklist, check `people debts`). Callers: every `tile(...)` call in `NotesActivity.kt`.
- [ ] `Ui.kt` `fab`: no change expected; the fast note uses the existing plus. Check only.

### Blocked: not seen

- [ ] `NotesActivity.kt` `fillHome`/`showHome`: tile grid order (pinned, then others), Bank Debts and People debts as tiles instead of the top buttons, empty category tiles, long press to pin. Blocked: rest of file not seen.
- [ ] `NotesActivity.kt` editor: card number input, fast note, category change. Blocked: not seen.
- [ ] `NotesActivity.kt` `showAbout`: name and GitHub. Blocked: not seen.
- [ ] `DebtsScreen.kt`, `PeopleScreen.kt`: amount fields use the grouping helper; check what they use for the home entry. Blocked: not seen.
- [ ] `strings.xml` and `values-fa/strings.xml`: new keys with the same names in both. Blocked: not seen.
- [ ] `android/README.md`, `docs/USAGE.md`, `docs/USAGE.fa.md`: describe the new behaviour.

## Verification

- Push, then `gh run list --workflow android-apk.yml --limit 2`: green, including `testDebugUnitTest`.
- By hand on the phone: pin and unpin a tile and restart the app; empty category tiles; typing `1234567` in an amount shows `1,234,567` in English and `۱٬۲۳۴٬۵۶۷` in Persian; a card number shows as four groups of four ASCII digits; the plus makes a fast note; About shows the name and GitHub.

## Round 22 (release prepared, not yet built)

- Checked: `cards` is not in `MONEY_CATEGORIES` or `RECEIPT_CATEGORIES` (`Money.kt`), and `isCardCategory` is only in `CardNumber.kt`, so the card category shows the card field and not the amount field. Nothing to change.
- Release version: 0.7.0 (new features; the last tag is `v0.6.0`). Nothing is built or tested locally (the Termux Rust toolchain is broken; see `RELEASING.md`, "Where things are built and tested"): everything runs in GitHub Actions. Steps: bump `Cargo.toml`, `cargo update --workspace --offline` (updates `Cargo.lock` only), commit, push `main`, wait for a green `android-apk.yml` run (it runs `testDebugUnitTest`), do the manual phone check below, then tag `v0.7.0` and follow `release.yml`.

## Round 23 (built and tested on GitHub, release tag pending)

- Pushed to `main`: `CI` and `Android APK` runs are both green, including `testDebugUnitTest` and the string key check. The build problems feared in Risks did not appear.
- Remaining before the release: the by-hand phone check listed under "Verification" (install the dev APK from the `Android APK` run artifact over the current app, do not uninstall). Then tag `v0.7.0` and watch `release.yml`.

## Round 24 (dev APK downloaded, phone check pending)

- The dev APK of run 50323676960 is in `~/storage/downloads`. Install it over the current app (never uninstall, that deletes the vault) and do the by-hand check from "Verification". When it passes, tag `v0.7.0`.

## Round 25 (dev APK located)

- The dev APK is `~/storage/downloads/snotes-apk/app-debug.apk` (the artifact of run 50323676960). Open it from the file manager and install it over the current app. It is signed with the release key, so it updates in place and keeps the vault.

## Round 26 (new tasks, exploration first)

- New task from the owner: rename the repository from `my-notes` to `snotes` (Safe Notes), and remove the CLI version that has no functionality. Both go in before tagging `v0.7.0`, because `SOURCE_URL` in `NotesActivity.kt` and the About page point to the repository URL.
- [x] Code and doc URLs changed to `https://github.com/h-asadkhanipour/snotes` (`NotesActivity.kt` `SOURCE_URL`, `README.md`, `RELEASING.md`). Old URLs in earlier rounds above are history. The local folder name `~/my-note` in `RELEASING.md` is left as is.
- [x] Repository renamed on GitHub with `gh repo rename snotes`, git remote updated. GitHub redirects the old URL.
- [x] Removed the `notes-cli` crate and its workspace member in `Cargo.toml`.
- [x] Repository renamed and `notes-cli` removed, pushed in commit 3e0587b (`Cargo.lock` has no `notes-cli` left).
- [x] CLI mentions removed from `README.md` (intro, docs line, crate list, notes about English texts, folder list), `android/README.md` and `docs/DEVELOPER_GUIDE.md`. `RELEASING.md`, `docs/USAGE.md`, `AGENTS.md` and the workflows have no CLI mention (the grep only matched "clippy").
- [x] `README.md`: removed the install line `cargo install --path notes-cli`, the section "Usage of snotes", and the `snotes export` backup advice in "Sync".
- [x] `secure-notes-plan.md`: added a note at the top that the CLI was dropped in 0.7.0 and the repository renamed; the old mentions stay as history.
- [x] `CI` and `Android APK` runs of the rename and CLI removal pushes are green (run 50326370474 is the newest dev APK).
- [ ] Phone check of the newest dev APK (run 50326370474), then tag `v0.7.0`.
- [ ] Rename the repository on GitHub (`gh repo rename snotes`), then update the git remote.
- [ ] Find the CLI crate and everything that refers to it (workspace members in `Cargo.toml`, workflows, docs), then remove it.

## Round 27 (release v0.7.0 published)

- Owner decision: publish `v0.7.0` now. The owner downloads and installs the APK from GitHub himself, so agents must not download APKs to the phone (recorded in `RELEASING.md`, step 5).
- Release steps done in this round: commit and push `main`, tag `v0.7.0`, push the tag, watch `release.yml`, check the release with `gh release view`.
- This checklist is finished. Any problem found on the phone becomes a new item (and a patch release 0.7.1).

## Risks

- [ ] `NotesActivity.kt` is about 51,000 characters; long pastes get cut, so ask for it by line ranges.
- [ ] Live comma grouping and the cursor position in `TextWatcher`: easy to loop; the watcher must guard against re-entry.
