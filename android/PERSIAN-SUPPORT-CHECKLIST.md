# Persian (fa) language support: checklist

Goal: Persian is a supported app language. The user picks it on the very first screen, before any vault exists. Status: steps 1 to 6 are implemented (see section F). Only the manual tests on a phone, the Persian font check and the native review of the translations remain (step 7). Findings: the UI is built entirely in Kotlin (no layout XML, no res/values/strings.xml), there are no dependencies (no AndroidX AppCompat), minSdk is 30, and the manifest already has supportsRtl="true". User-visible English strings sit in NotesActivity.kt, Biometric.kt and Ui.kt, and more may be in Export.kt, Money.kt and the Rust bridge (to be checked).

## A. Decisions (defaults used unless changed)
- [x] Mechanism: no new dependency. Save the chosen language tag in SharedPreferences and wrap the base context with a Configuration for that locale in attachBaseContext of NotesActivity; recreate the activity after a change. (AppCompatDelegate.setApplicationLocales is not used because the project has no AndroidX dependencies, and LocaleManager needs API 33 while minSdk is 30.)
- [x] Languages offered: English (default) and Persian (fa). More can be added later by adding a values-xx folder.
- [x] Language is stored outside the vault in plain app preferences, because it must be known before any vault or passphrase exists. It is not secret.
- [x] The first-run picker is shown once, before vault creation. The language can be changed later in settings or on the About page.
- [x] Numbers: Persian digits in the UI when language is fa. Stored data (Amount: 125000) stays unchanged, so the vault format does not change.
- [x] Calendar: Gregorian only for now; Jalali dates are a separate feature.
- [x] Out of scope for now: the snotes command-line tool and the notes-core error texts stay English.
- [x] Existing installs (no saved language, but a vault or a "dir" preference already exists) keep English and do not see the picker. They can change the language from the unlock screen or Settings.
- [x] Data that lives in the vault is never translated: the "Amount: " first line (AMOUNT_PREFIX in Money.kt), the "Drafts" category, the "Draft category: " header and the "Untitled draft" title (NotesActivity.kt). Only what is shown on screen is translated, through a display function.
- [x] Built-in category names (cards, expenses, receipts, rent, todo) are ordinary user data stored as typed. In Persian the suggestion chips offer the Persian names that Money.kt already knows, stored as Persian text.

## B. Codebase exploration (what to find)
- [x] Files: NotesActivity.kt (all screens, about 1300 lines, one Activity extending android.app.Activity, not AppCompat), Ui.kt, Tiles.kt, Theme.kt, Biometric.kt, Money.kt, Export.kt, NativeVault.kt. No layout XML and no strings.xml; res has only themes.xml, colors.xml and launcher icons.
- [x] Find every hardcoded user-visible string in Kotlin (setText, text =, toast, dialog titles, menu titles).
- [x] Layout XML: none exists, the screens are built in Kotlin, so the work is in the .kt files (setContentDescription, hint and setText calls must be checked there too).
- [x] Find hardcoded strings in Kotlin that the first grep missed: hint =, contentDescription, string templates, button labels, labels passed to helper functions in Ui.kt.
- [x] Read res/values/strings.xml and see what already exists, including the Persian category names that the money-total logic understands.
- [x] First screen: showUnlock() (create mode when no vault-*.log exists in the folder). It is called from onCreate, from lockNow(), and therefore on every onStop and onNewIntent. The language gate must sit in front of showUnlock, including the calls from lockNow.
- [x] Manifest: supportsRtl is already true; android:label is hardcoded "Secure Notes"; one activity (singleTask) whose configChanges does not include locale or layoutDirection, so recreate() after a language change works; no locale config.
- [x] build.gradle.kts: minSdk 30, compileSdk 34, no dependencies at all (so no JUnit either), no resource filters.
- [x] Yes, English text crosses the bridge: api.rs returns "vault is locked", the control-character message, notes-core error texts (for example "wrong passphrase") and per-file warnings ("file: problem"). NativeVault.unwrap throws them as VaultException and NotesActivity shows them in toasts and banners. notes-core/src/error.rs also produces English texts: "i/o error: ...", "wrong passphrase", "not found: ...", "ambiguous id prefix: ...", "already exists: ...", "invalid input: ...", "bad vault header: ...", "unsupported vault format version N", a damaged-own-file message, and file problems in format.rs. Only the ones a user can realistically meet get a Persian string: wrong passphrase, vault is locked, damaged own file, unsupported version, i/o error prefix. Everything else is shown as it is.
- [x] Biometric.kt has about 11 strings (prompt title, subtitle, negative button, and the error messages). It uses the activity as context, so getString there follows the app locale.
- [x] About page: showAbout in NotesActivity.kt, about 10 strings, one block with bullets and "\n" line breaks.

## C. Implementation
- [x] android:supportsRtl="true" is already in the manifest.
- [x] No locales_config.xml: android:localeConfig works only on API 33+ and would add a second place to set the language. The in-app choice is the only source of truth.
- [x] Move all hardcoded strings into res/values/strings.xml (new file). Roughly 100 to 120 strings: NotesActivity.kt (screens, dialogs, toasts, banners, hints), Ui.kt ("Add note" content description, "+"), Tiles.kt ("uncategorized", "1 note"), Biometric.kt, Export.kt, and the manifest label.
- [x] Strings built from pieces become format strings with numbered placeholders (%1$s), so word order can change in Persian: note and category counts, "Version x · edit #n", "N of M notes are not counted", "Saved to X", "Total", "CONFLICT: version i of n", "Exported on".
- [x] Mixed-direction values (version ids, folder paths, numbers inside Persian sentences) are wrapped in Unicode isolates (U+2066 ... U+2069) so they do not reorder.
- [x] Add res/values-fa/strings.xml with the Persian translation of every string.
- [x] Biometric.kt, Export.kt (PDF and text headings) and the toasts and dialogs in NotesActivity.kt use getString too; strings used outside an activity get a Context parameter.
- [x] The hardcoded "Secure Notes" app label in the manifest moves to @string/app_name.
- [x] Use plurals (not string concatenation) for counts.
- [x] Add a language picker screen (or dialog) shown on first launch before vault creation. Show each language in its own name: English, فارسی.
- [x] The flag is the saved "lang" value in the existing "snotes" SharedPreferences; the picker is shown only when it is missing and this is a fresh install.
- [x] Language gate: one function decides between picker and showUnlock, and lockNow() goes through it. Otherwise onStop (app in background on the picker) would skip the picker and show the create-vault screen.
- [x] Apply the choice immediately: save the tag, then call recreate() so attachBaseContext applies the new locale.
- [x] Add a language entry to Settings (showSettings) and a "Language" text button on the unlock screen, because Settings is only reachable after unlocking.
- [x] recreate() runs onStop, which locks the vault, so changing the language from Settings means unlocking again. Accepted, to keep it simple.
- [x] Edge case: after recreate(), onCreate skips readShare because savedInstanceState is not null, so a receipt shared before the first-run choice would be lost. Keep pendingShare across the recreate (for example in a companion field) or read the intent again.
- [x] Replace left/right with start/end in Kotlin view code (setMarginStart, setPaddingRelative, Gravity.START/END, compound drawables start/end).
- [x] There are no icon drawables. The back button is the text glyph "‹" (header() and showAbout in NotesActivity.kt); show "›" when the layout direction is RTL.
- [ ] Already RTL-safe: Ui.lp uses marginStart/marginEnd, the FAB uses Gravity.END, the editor uses Gravity.START, tiles use start/end margins. Only the symmetric setPadding/setMargins calls remain, which need no change.
- [x] Ui.label and Ui.badge force TEXT_DIRECTION_FIRST_STRONG for every text. For interface text this is wrong when a Persian sentence starts with a Latin word, a digit or an emoji ("Secure Notes ..."). Add a parameter: interface text follows the locale direction, user content (titles, categories, note bodies, search field) keeps first-strong.
- [x] In Ui.field, force left-to-right for the passphrase, vault folder, device name and amount fields (all currently first-strong). Category, title and note fields stay first-strong.
- [x] Persian digits: formatAmount in Money.kt hardcodes ASCII digits and "," and is used by the total card, note cards and the export. Make the display locale-aware (NumberFormat for fa gives Persian digits with U+066C and U+066B, which parseAmount and asciiDigits already read). Counts in subtitles and tiles too.
- [x] Persian category names: categoryIcon in Tiles.kt knows only "رسید", "رسیدها" and "اجاره". Add the Persian names for cards, todo and expenses to it and to MONEY_CATEGORIES where missing.
- [ ] Persian font: check that the system font renders well; bundle one only if it does not (MIT/OFL licence only).
- [x] Date and number formatting uses the app locale, not hardcoded patterns. Export.kt now() uses Locale.US with a Gregorian pattern; keep the Latin date, translate only its label.
- [x] Export.kt: buildNoteLines and buildCategoryLines have no Context. Add a Context (or a small strings object) parameter for "Category:", "Amount:", "Exported on", "Total:", "(no title)", "uncategorized", notes counts and the CONFLICT label. Check the PDF in Persian (StaticLayout uses FIRSTSTRONG_LTR).
- [x] (Verified: Kotlin lowercase() already uses Locale.ROOT, and Lang.wrap calls Locale.setDefault.) The locale wrapper in attachBaseContext also calls Locale.setDefault, so SimpleDateFormat, lowercase() and NumberFormat use the same language. Search and category matching use lowercase(); check it is not locale-sensitive in a wrong way (use Locale.ROOT).
- [x] Rust core / JNI: English text does cross the bridge. Default: Kotlin maps the known fixed messages (vault is locked, wrong passphrase, the control-character message) by exact match to string resources and shows any other message as it is, so the Rust code and the vault format stay unchanged. Warnings ("file: problem") are shown as they are under a localized heading.
- [x] Also localize the fallback "Something went wrong" in inBackground.
- [x] Build config: nothing to filter (no libraries). Add a CI step that fails when values/strings.xml and values-fa/strings.xml do not have the same keys (lint MissingTranslation is not enforced because checkReleaseBuilds is false).

## D. Tests
- [ ] Builds run only in CI: the repo has no gradlew and there is no local gradle, so every step is verified by the "Android APK" workflow run after pushing. Check the run is green before the next step.
- [ ] Dev APK install (run 21 of Android APK failed, cause not known yet; the phone gets the signed release v0.3.0 instead, then the dev workflow is fixed from its log): development builds are signed with the release key (ANDROID_KEYSTORE_* secrets) and use the version code from Cargo.toml, so they install over the 0.2.0 release and over each other without uninstalling. The vault is in app-private storage (/data/user/0/app.snotes/files/vault), so the old random debug key had to be replaced. The one APK built before this change cannot be updated, do not install it.
- [x] There is no Android test setup and CI runs only cargo plus the APK build. Default: put the pure logic (should the picker show, digit formatting) in plain Kotlin functions and add one test-only dependency, JUnit, in build.gradle.kts; if that is unwanted, rely on the manual tests below.
- [x] Unit test: first-run decision (fresh install shows the picker, saved language or existing vault skips it).
- [x] Unit test: digit formatting for en and fa, and amount parsing with Persian digits.
- [ ] Manual: fresh install shows the picker before vault creation.
- [ ] Manual: choose Persian, then the whole create-vault, unlock, category tiles, note list, note edit, search, conflict screen and About page are Persian and mirrored.
- [ ] Manual: switch back to English at runtime, then restart the app and check the choice is remembered.
- [ ] Manual: biometric prompt text is localized.
- [ ] Manual: dark and light mode in RTL.
- [ ] Manual: long Persian titles, mixed Persian/English text, and card numbers display correctly.
- [ ] Manual: total for money categories shows the right sum in Persian digits.
- [ ] Manual: an existing vault created in English still opens after the language changes (language never touches the vault).

## E. Docs
- [x] README.md: mention Persian support under Status.
- [x] android/README.md: how to add a language, translation rules, RTL rules.
- [x] secure-notes-plan.md: add this feature and its status.
- [ ] Ask for review of the Persian translations by a native reader before release.
- [x] Usage guides written: docs/USAGE.md (English) and docs/USAGE.fa.md (Persian).
- [x] README.md links to both guides (new "Usage guide" section before "Goals").
- [ ] Native reader reviews docs/USAGE.fa.md together with the app translations.
- [ ] Keep both guides in step with the app: when a feature changes, change both files in the same round.

## F. Implementation order (one step per reply, each step builds and runs on its own)
- [x] 1. Added res/values/strings.xml, res/values-fa/strings.xml and Lang.kt (saved language, locale wrapper for attachBaseContext, first-run decision, digit localizing, isolate helper); the manifest label uses @string/app_name. The strings files start with the app name and the language strings only: every later step adds the strings it uses, inserted before </resources> in both files. Nothing calls Lang yet, so there is no behaviour change.
- [x] 2. NotesActivity: attachBaseContext, language gate in front of showUnlock and lockNow, the picker screen, the Language buttons (unlock screen and Settings).
- [x] 3. Replaced hardcoded strings with getString in NotesActivity.kt (all screens, dialogs, toasts, banners, hints; displayCategory() shows the translated "uncategorized" and "Drafts" names), Ui.kt, Tiles.kt, Biometric.kt and the manifest label. Money.kt digits and amount display belong to step 5. The Export.kt calls in NotesActivity (buildNoteLines, buildCategoryLines) still have no Context and are fixed in step 4. The editor suggestion chips now come from the string-array suggested_categories in both strings files.
- [x] 4. Export.kt labels and Rust error mapping. Done: Export.kt labels, date label and file errors use string resources (buildNoteLines and buildCategoryLines take a Context); friendlyMessage() in NativeVault.kt maps "vault is locked", "wrong passphrase", "i/o error: ..." and "unsupported vault format version N" and is used in inBackground, openList and showNote. Also done: the control-character message and the damaged-own-file message are mapped in friendlyMessage and have strings in both files (err_control_chars, err_damaged_own_file). Export.kt PDF direction in Persian is checked in step 5 (StaticLayout uses FIRSTSTRONG_LTR).
- [x] 5. RTL polish: back glyph, label and field directions, Persian digits, Persian category icons. Progress: Ui.label and Ui.badge have a userText parameter (default false: interface text follows the app language; user text passes userText = true), Ui.field has an ltr parameter, and banner, emptyState and the tile subtitle and conflict badge are already interface text. Tiles.kt: categoryIcon knows the Persian names (with and without the zero-width non-joiner) and uses Locale.ROOT, and ui.tile has an optional displayName for the Drafts tile. Done this round: user text (note titles, category names, conflict content) passes userText = true and everything else follows the app language, ltr = true on the passphrase, folder, device name and amount fields, the Drafts tile shows the translated name, the back glyph flips in RTL (backGlyph()), formatAmount(value, tag) gives Persian digits and separators in the total and the note cards, MONEY_CATEGORIES already contains the Persian names of the suggestion chips (هزینه‌ها, رسیدها, اجاره). Export.kt is done too: the total uses formatAmount with the app language, category and amount values are wrapped in isolates, and the PDF lays interface (META) lines out right to left in Persian while titles, headings and bodies keep first-strong. Only the visual check of the PDF and the Persian font check remain, as manual tests in step 7. Also: the Drafts tile in fillHome still passes the raw category name to ui.tile, so it shows "Drafts" in Persian (show the translated name there without changing the icon and accent lookup); Money.kt MONEY_CATEGORIES and Tiles.kt categoryIcon must recognize exactly the Persian names in R.array.suggested_categories (values-fa: کارت‌ها, هزینه‌ها, رسیدها, اجاره, کارها, with the zero-width non-joiner as written there), otherwise the amount field and total do not appear for the Persian chips.
- [x] 6. (Check that the first CI run after this push is green: key compare, unit tests, APK.) CI key-compare step in .github/workflows/android-apk.yml, then docs (section E).
- [ ] 7. Manual tests (section D) on a phone, then native review of the translations.

## G. Updates keep the vault (no uninstall, nothing lost)
- [x] Decision: development builds and releases use the same release key; the vault is in app-private storage and survives an update only with the same key and a version code that does not go down.
- [x] android-apk.yml fails when the ANDROID_KEYSTORE_BASE64 secret is missing (no random debug key).
- [x] android/README.md no longer tells to uninstall before installing a new build.
- [x] Checked: release.yml and android-apk.yml both use MAJOR * 1000000 + MINOR * 1000 + PATCH, so a release is never lower than a development build of the same version (same code is accepted as a reinstall).
- [x] RELEASING.md and FORMAT.md now state the update rules and the compatibility rule.
- [x] Format rule: every version reads all older vault format versions; a change of FORMAT_VERSION (notes-core/src/format.rs) needs a migration that keeps the old data, and a test. Written in FORMAT.md.
- [x] Golden vault test: notes-core/tests/golden_v1.rs opens the committed notes-core/tests/golden/v1/vault-golden.log (fake data, format version 1). Run the ignored generator test once, commit the file, never regenerate it. When FORMAT_VERSION changes, keep this file and add a new golden file for the new version.
- [x] The generator was run once and the golden file is staged; all workspace tests pass (golden_v1_vault_still_opens included).
- [x] The golden file is committed and pushed, and the Android APK run (key compare, unit tests, signed debug APK) is green.
- [x] The ci.yml run (cargo tests, clippy, cargo audit) of the same push is green too.
- [x] setup-java moved from v4 to v5 in android-apk.yml and release.yml (the CI warning). Check that the next Android APK run is green.
- [ ] Open: the same run warns that Node.js 20 is deprecated for actions/checkout@v4, upload-artifact@v4, setup-android@v3 and setup-gradle@v4; GitHub forces Node 24 for now, so only a warning. Update those actions in a later round when newer major versions exist.
- [ ] Manual: install a new build over the old one without uninstalling; the vault, the language and fingerprint unlock still work.
