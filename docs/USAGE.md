# Secure Notes: usage guide

[فارسی](USAGE.fa.md)

Secure Notes keeps your notes, cards, receipts and to-dos in an encrypted vault on your phone. Use fake data only for now: the security review is not finished.

## Installing and updating

- Install the signed APK from the GitHub releases page and open it from your file manager.
- To update, install the new APK over the old one and choose Update. Never uninstall the app to update it: uninstalling deletes the vault stored inside the app.
- Your vault, language and fingerprint setting stay after an update. A new version always opens vaults written by older versions.

## First start

1. Choose your language: English or فارسی. You can change it later.
2. Enter a passphrase twice and create the vault. There is no way to recover a forgotten passphrase, so choose one you will remember.
3. The folder and the device name are under "Vault folder & device". The default folder is private to the app.

## Language

- Change the language from the unlock screen, or from Settings (the gear button).
- Changing the language locks the app, so unlock again afterwards.
- The language never changes your notes. Persian shows Persian digits and a right-to-left layout.

## Home screen

- One tile per category (cards, expenses, receipts, rent, todo, or any name you choose), with the number of notes. A category you have used keeps its tile even when it has no notes.
- The Bank Debts and People debts tiles are in the same grid and are always shown.
- Long press a tile to pin it or unpin it. Pinned tiles come first, in the order you pinned them.
- The gear button opens Settings and the About page, which shows the author's GitHub profile.
- Tap a tile to see its notes. The search box searches titles and categories of all notes.
- The round + button on the home screen starts a fast note in the category "Fast notes". You can change the category before you save. Inside a category the + button starts with that category filled in.

## Notes and categories

- A category exists only through its notes. Tap "New category", type a name and write the first note.
- Names are case-sensitive, but "New category" reuses an existing category whose name differs only in case.
- "Drafts" and "app settings" are reserved.
- Deleting the last note of a category keeps its tile on the home screen. Pins and the list of such categories are kept in one hidden encrypted note.

## Money categories and totals

In money categories (expenses, receipts, rent and their Persian names) a note has an Amount field. The category screen shows the total of all notes, or of the notes that match the search. Notes without an amount, and notes in conflict, are not counted. Persian digits are understood. While you type an amount, the digits are grouped in threes (for example 1,250,000, or with the Persian separator when you type Persian digits). The vault keeps the plain number.

In the category "cards" a note has a Card number field. It is shown as 4 groups of 4 digits and is always saved with English digits, even if you type Persian digits.

For receipts of payments made for other people: write one note per receipt, put what you paid in Amount, and write who it was for in the note.

## Sharing a receipt into the app

Tap Share in a payment app and choose "Secure Notes". Shared text opens a new receipt note after you unlock. Pictures and PDFs cannot be stored yet: the app says so and offers a blank receipt note. The shared text is dropped if you do not unlock within two minutes.

## Drafts

If you leave a new note without saving it, the app keeps it as a draft, encrypted in the vault. Open the "Drafts" tile to continue. Pressing Back on an unsaved new note asks whether to keep it as a draft, discard it, or keep editing.

## Fingerprint unlock

After the first passphrase unlock the app offers fingerprint unlock. You can turn it on or off in Settings. The passphrase always keeps working. Adding a new fingerprint to the phone turns fingerprint unlock off, and then the passphrase is needed again.

## Locking

The app locks itself when it leaves the screen. Screenshots and the recent-apps preview are blocked.

## Syncing with Syncthing

1. Use a folder that Syncthing shares, for example `/storage/emulated/0/SecureNotes`. Android asks for "All files access"; allow it.
2. Give every device its own device name (for example `phone` and `desktop`). Two devices with the same name would write the same file.
3. To see notes that arrived meanwhile, lock and unlock the app.

If a note was edited on two devices it is marked `[CONFLICT]`. Open it and choose the version to keep.

## Export as PDF or text

- "Export this note" exports what is on the screen, including unsaved edits.
- "Export this category" exports all of its notes in one file. Money categories start with the total.
- Files go to `Downloads/SecureNotes`. Exported files are NOT encrypted: delete them when you no longer need them.

## Limits

- No attachments or photos yet.
- Search covers titles and categories, not note text.
- No clipboard clearing yet.
- Android 11 or newer, arm64 and 32-bit ARM phones only.
