# Secure Notes for Android

A thin Kotlin app around the Rust core. The app holds no rules and no secrets of its own: it shows what the Rust library returns and passes the user's input back.

    Kotlin UI (plain Android views, no libraries)
            |  JNI
    notes-android   (Rust, cdylib, only translates calls)
            |
    notes-core      (Rust: encryption, file format, merge)
            |
    vault-<device>.log files in a folder  <--- Syncthing copies the folder

Kotlin files in `app/src/main/kotlin/app/snotes/`:

- `NativeVault.kt`: the bridge to Rust.
- `NotesActivity.kt`: the screens (unlock, home tiles, category, editor, conflict, about).
- `Ui.kt`, `Tiles.kt`, `Theme.kt`: styled views and colors (light and dark).
- `Biometric.kt`: fingerprint unlock.
- `Money.kt`: amounts and totals for money categories.
- `Export.kt`: export of notes and categories as text and PDF.
- `Lang.kt`: the English / Persian choice, the layout direction and Persian digits.
- `JalaliDate.kt`: the Jalali and Gregorian calendars and date conversion.
- `BankDebt.kt`: the format of a debt note and the debt calculations.
- `DebtsScreen.kt`: the Bank Debts screens (list, months, form).

The Rust bridge is in `../notes-android`.

## Status

Early and only partly tested on a real phone. Use fake data only (see the plan, Stage 10).

## Build with GitHub Actions

You do not build locally. In Termux, in the project folder:

    cargo test --workspace
    git add -A
    git commit -m "android app"
    git push

The workflow `.github/workflows/android-apk.yml` runs on every push that touches `android/`, `notes-core/`, `notes-android/` or the Cargo files, and by hand with `gh workflow run android-apk.yml`.

Download and install the debug APK:

    gh run list --workflow android-apk.yml --limit 2
    gh run download -n snotes-apk
    mv app-debug.apk ~/storage/downloads/snotes.apk

Then open `snotes.apk` from your file manager. Every build is signed with a new debug key, so uninstall the old app before installing a new build (this deletes the vault stored inside the app).

## Sharing a receipt into the app

When you pay in an online payment app or gateway and tap its Share button, "Secure Notes" now appears in the list of apps.

- Text (for example a receipt shared as text): the app asks you to unlock, then opens a new note in the receipts category with the shared text filled in. Add the title, the amount and who it was for, then save. If you leave without saving, the text is kept as a draft.
- Pictures, screenshots and PDF files: the app appears in the list too, but it cannot store them yet, because the vault has no attachments. It says so and offers a blank receipt note, so you can type the details. If the gateway lets you share the receipt as text, choose that.
- The shared text is held only in memory until you unlock. If you do not unlock within two minutes, it is dropped.
- Nothing is sent anywhere: the app has no internet permission.

## Using the app

- Home screen: one tile per category (cards, expenses, receipts, rent, todo, or any name you choose), with the number of notes. Tap a tile to see its notes. The search box on the home screen searches all notes.
- The round + button adds a note. Inside a category it starts with that category filled in.
- First start: enter a passphrase twice and tap "Create vault". Folder and device name are under "Vault folder & device".
- The default folder is private to the app, so nothing else can read it, and Syncthing cannot see it either.
- To sync with Syncthing, use a folder that Syncthing shares, for example `/storage/emulated/0/SecureNotes`. Android then asks for "All files access" for this app; allow it and tap the button again.
- Every device needs its own device name (for example `phone` and `desktop`). Two devices with the same name would write the same file.
- The app locks itself when it leaves the screen. To see notes that Syncthing delivered meanwhile, lock and unlock; unlocking reads all device files again.
- If a note was edited on two devices, it is marked `[CONFLICT]`. Open it and choose the version to keep.
- Screenshots and the recent-apps preview are blocked.
- The gear button opens Settings (fingerprint on or off) and the About page, which says the app is open source and free to use.

## New categories

Tap "New category" on the home screen, type a name, and write the first note. A category exists only through its notes, so it appears on the home screen when you save that first note, and it disappears when its last note is deleted. This keeps category names inside the encrypted notes. You can also type any new name into the Category field of a note. Names are case-sensitive in the vault, but "New category" reuses an existing category whose name differs only in case. "Drafts" is reserved.

## Receipts for payments made for other people

"receipts" (and the Persian "رسید", "رسیدها") is a money category. Write a note for each receipt: the title says what it was (for example "pharmacy, for Sara"), the Amount field holds what you paid, and the note says who it was for and the date. The category screen adds the amounts up, so you can see what others owe you.

Photos of receipts cannot be stored yet. The vault format has no attachments, which is planned for version 3 of the plan.

## Totals for money categories

In money categories (expenses, household expenses, receipts, rent, landlord payments, and their Persian names) a note has an Amount field. The amount is stored as the first line of the note body (`Amount: 125000`), so the vault format does not change. The category screen shows the total of all notes, or of the notes that match the search. Notes without an amount, and notes in conflict, are not counted. Persian digits and thousands separators are understood.

## Export as PDF or text

- Open a note and tap "Export this note" to export it. It exports what is on the screen, including edits you have not saved yet.
- Open a category and tap "Export this category" to export all of its notes in one file. For money categories the file starts with the total.
- Choose PDF or Text. The file is written to `Downloads/SecureNotes`, where any file manager can open it. No storage permission is needed.
- The PDF is A4. Persian and English paragraphs each run in their own direction. It uses the phone's own fonts, so Persian text needs a phone font that supports it, which Android phones normally have.
- Exported files are not encrypted. Anyone who can open your Downloads folder can read them, and so can apps that have access to it. The app asks you to confirm every time. Delete exported files when you no longer need them, and do not export real card numbers until the security review in the plan is finished.
- A note in conflict is exported with all of its versions, each marked.

## Drafts

If you leave a new note without saving it (a phone call, another app, the screen turning off), the app keeps what you wrote as a draft:

- The draft is saved a few seconds after your last keystroke, and again when the app leaves the screen, before it locks. It is stored in the vault, so it is encrypted like every other note.
- After the next unlock, the home screen shows a "Drafts" tile and a banner. Open a draft to continue it. Saving it creates the real note and removes the draft.
- Pressing Back on an unsaved new note asks: keep as draft, discard, or keep editing. "Delete draft" removes a draft for good.
- "Drafts" is a reserved category name.
- Only new notes get drafts. Unsaved changes to an existing note are not kept.
- Each autosave adds a small record to your device's vault file, and old versions of a draft stay in the file (encrypted). There is no compaction yet.
- A draft is not saved while the vault is locked, so nothing typed after the app locks is kept.

## Fingerprint unlock

After you unlock with the passphrase, the app offers to turn on fingerprint unlock. It can also be turned on or off later under the gear button.

How it works: the passphrase is encrypted with an AES key that lives in the Android Keystore and can be used only right after a fingerprint check (a new check for every use). The app stores only the encrypted passphrase. Adding a new fingerprint to the phone destroys the key, so fingerprint unlock turns itself off and the passphrase is needed again.

What this means:

- The passphrase always keeps working, and it is the only way to unlock on a new phone or after the fingerprint key is lost.
- Anyone who can make your finger touch the sensor can open the vault. Without fingerprint unlock, they would also need the passphrase.
- A device with a compromised operating system can attack the Keystore. Leave fingerprint unlock off if your threat model includes that.
- Fingerprint unlock is tied to one vault folder. If you switch folders, set it up again.

## Language

On the first page (the unlock or create-vault screen) tap `English` or `فارسی`. The choice is saved on the phone and the whole app changes: every screen and dialog, Persian digits, and right to left layout in Persian. In Persian, dates use the Jalali calendar. Names you typed yourself (categories, titles) are never translated. Messages that come from the Rust library are shown as they are, except "wrong passphrase", "vault is locked" and the control character message.

## Bank Debts

The "Bank Debts" button on the home screen opens a list of your bank debts.

- Tap + to add a debt: name, monthly payment, first due date (year, month, day, in the calendar of the current language) and the number of monthly payments.
- The card on top shows what is due this month and unpaid (delayed months included), the total left to pay, and the number of remaining debts (debts with something due this month or earlier).
- Each row shows the monthly payment, the next due date, how many months are paid, and a mark if the debt is overdue or finished.
- Open a debt to see one row per month. Tap a month to mark it paid, and tap again to unmark it. Edit and Delete are on the same screen.
- Due dates keep the calendar they were entered in and are converted for display. If a month is shorter than the due day, the last day of that month is used.
- Each debt is an ordinary encrypted note in the reserved category `bank debts`, so it syncs like other notes and the vault format does not change. You cannot type `bank debts` as a category in the note editor, and the category has no tile on the home screen.
- A debt edited on two devices is marked CONFLICT, opens the conflict screen, and is left out of the totals.
- Each mark-paid adds a small record to the vault file. There is no compaction yet.
- Bank Debts are not part of the export.

## Limits of this version

- No clipboard clearing or separate CVV2 prompt yet (planned in Stage 8 of the plan).
- No import in the app, and the app searches titles and categories only, not note text. Use the `snotes` command-line tool for import.
- No attachments or photos.
- The passphrase passes through a Java string, which cannot be wiped from memory. The Rust copy is wiped. This is a known weakness of a Kotlin front end.
- Only arm64 and 32-bit ARM phones are built. Android 11 or newer is required (minSdk 30).
