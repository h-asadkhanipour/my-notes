# Secure Notes: project plan

> Note: the command-line tool (`notes-cli`) described in this plan was dropped in version 0.7.0 because it had no real functionality. Mentions of it below are history. The repository was also renamed from `my-notes` to `snotes`.

Status: Stages 2 to 4 are done except the gaps listed in section 9, CI is green, and Stage 5 (daily use with fake data) is under way. This file records what was decided, what is only recommended, and what must be learned and proven at each stage.

---

## 1. Why this project

I reviewed the source of Safe Notes (Flutter/Dart, by keshav-space). Findings that shaped this plan:

- Key derivation is two rounds of SHA-256 with no stretching, so offline guessing is cheap.
- The passphrase hash is stored unsalted in SharedPreferences.
- AES-CBC has no authentication, so tampering is not detected.
- Passphrase bytes are truncated per character, which weakens Persian passphrases.
- The note editor recomputes text direction on every keystroke, which probably causes the Persian "Enter at end of line" bug.

Goal: my own app where these problems do not exist by design.

---

## 2. Decided by me (my requirements)

- As simple and as sure as possible. No layers glued together.
- Few libraries, because libraries may get bugs in the future.
- Everything saved in one secure, portable file.
- Works on Linux and Android.
- Sync between Android and Linux when both are on the same network, something like Syncthing.
- Notes are organised into labelled categories:
  - Credit cards (number, expiration date, CVV2 only; entered by hand, or extracted from a photo)
  - Household expenses
  - Payments to landlord
  - To-do lists
- OCR feature: scan a card photo or import an image and extract the number, expiry and CVV2.
- Build it manually, myself.
- Possibly build with GitHub Actions, no powerful computer needed for CI.

## 3. Recommended, and what became of each

- Start from scratch in a new repository (do not fork Safe Notes; it is GPL-3.0, so copied code would force GPL). Done.
- Language: Rust. Done.
- Do not write my own sync. Let Syncthing move the encrypted files. Chosen; not tested yet (Stage 6).
- No SQLite. Use an append-only record file. Done: one log file per device, see `FORMAT.md`.
- Crypto: Argon2id for key derivation, XChaCha20-Poly1305 for encryption (RustCrypto crates). Done. Versions are pinned by `Cargo.lock`; vendoring is still to do (Stage 10).
- Build order: core library, then Linux tool, then sync test, then Android, then OCR. Being followed.
- Linux UI: a command-line tool (`snotes`) for now. A small local web page stays an option (it would also fix Persian text direction with `dir="auto"`).

---

## 4. Architecture (simple on purpose)

```
UI (CLI or local web page, later Android shell)
        |
   notes-core (Rust library)
   - vault format reader/writer
   - encryption
   - merge logic
        |
   encrypted vault files in a folder  <--- Syncthing copies the folder
```

All logic lives in `notes-core`. The UI is thin and holds no secrets or business rules.

### 4.1 Vault file format (draft)

- Header: magic bytes, format version, random salt, Argon2id parameters.
- Then a list of records. Each record is encrypted on its own with its own random nonce.
- Record contents (inside the ciphertext): note ID, version counter, base version, category, title, body, attachments, deleted flag.
- A record is only ever appended. The newest version of each note wins when the file is read.
- Compaction rewrites a file without old versions.
- Write the format as `FORMAT.md` before writing code, so any language can read it later.

### 4.2 Sync and conflicts

- Each device writes only its own file: `vault-desktop.log`, `vault-phone.log`.
- Syncthing copies all files everywhere. No file is edited from two places, so no conflict copies.
- On open, the app reads every file and merges in memory.
- Merge rules:
  - Different notes edited on each device: merged automatically.
  - Same note edited on both (same base version): keep both versions, mark as conflict, let me choose.
  - Deletes are records too, so they sync.
  - Do not trust clocks. Use version counters and base-version links.
- An "export vault" command merges everything into one portable file.

### 4.3 Security design

- Master key from passphrase with Argon2id (slow on purpose).
- Authenticated encryption: tampering and wrong keys are detected per record.
- Random salt per vault, random nonce per record.
- Wipe keys and decrypted data from memory on lock (`zeroize`).
- Category names are inside the ciphertext, and filenames reveal nothing.
- Card CVV2 is a separate field that needs the passphrase again to reveal.
- Auto-lock timer, clipboard clearing, screenshot blocking on Android.
- Never log secrets.

---

## 5. Features

### MVP (Linux)
- Create, list, read, edit, delete notes
- Categories and labels
- Encrypted single-file vault
- Lock and unlock, auto-lock
- Export and import

### Version 2
- Sync via Syncthing with automatic merge and conflict marking
- Search (decrypts in memory only)
- To-do lists with done/undone state
- Expense and landlord-payment notes with date and amount fields

### Version 3
- Android app (thin shell around the Rust core, biometrics, screenshot block)
- OCR for card photos (see below)
- Encrypted image attachments

### OCR (card photo or imported image)
- Extract number, expiry; CVV2 is on the back, so a second photo or manual entry.
- Candidates: ML Kit on Android (closed source, offline), Tesseract (C++), `ocrs` (pure Rust, newer). Test on my own cards before choosing.
- Validate with the Luhn checksum and an MM/YY pattern. Always show the result for correction.
- Delete the photo after extraction unless I choose to keep it, and then store it encrypted.

### Persian language support (added during Stage 8)
- Status: implemented in the Android app, waiting for the manual tests on a phone and a review by a native Persian reader. The detailed checklist is `android/PERSIAN-SUPPORT-CHECKLIST.md`.
- English and Persian, chosen on the first screen and changeable later. Right-to-left layout, Persian digits, localized PDF and text export, localized error messages.
- The vault format does not change: stored data is never translated. The `snotes` tool and the core error texts stay English.
- Jalali dates are a separate feature, not done.

---

## 6. Estimate

About 4,000 to 6,000 lines of code, 300 to 500 hours. Part-time (10 to 15 hours a week) that is about 4 to 7 months. A daily-usable Linux version should take about 2 months. Android is where schedules slip.

---

## 7. Learning checklist and "done" criteria

Rule for every stage: it is done only when its tests pass **and** I can run a demo of it. Do not start the next stage until then.

### Stage 1: Rust basics
- [ ] Ownership, borrowing, `Result` and `?`, structs, enums, traits, modules
- [ ] Cargo workspace, `cargo test`, `cargo clippy`
- Done when: I wrote a small command-line tool that reads and writes a file, handles errors with `Result` (no `unwrap` outside tests), passes `clippy` with no warnings, and I can explain ownership using my own code.

### Stage 2: Crypto concepts and use
- [ ] Salt, nonce, key derivation, authenticated encryption
- [ ] Argon2id parameters (memory, iterations) and how to tune them
- Done when: encrypt then decrypt round-trips, a wrong passphrase fails, one flipped byte is detected, and known-answer test vectors pass.

### Stage 3: File format and records
- [ ] Write `FORMAT.md`
- [ ] Reader and writer for header and records
- Done when: round-trip tests pass, a truncated file still opens with all earlier records, a corrupted record is reported without crashing, and a version number lets old files be read.

### Stage 4: Merge logic
- [ ] Version counters, base versions, deletes, conflict marking
- Done when: tests pass for disjoint edits, same-note conflict, delete versus edit, and `merge(a, b) == merge(b, a)`.

### Stage 5: Linux tool
- [ ] Command-line or local web UI on top of `notes-core`
- [ ] Categories, lock and auto-lock, export
- Done when: I use it daily for one week with fake data and lose nothing.

### Stage 6: Sync test with Syncthing
- [ ] Install Syncthing on Linux and Android, share the vault folder
- Done when: I edit on both devices while offline, reconnect, and the merged result is correct with no Syncthing conflict files.

### Stage 7: GitHub Actions
- [ ] Workflow runs `cargo test`, `cargo clippy`, `cargo audit`
- [ ] Later: builds Linux package and Android APK, signed with my own key
- Done when: every push runs CI, a failed test blocks merging, and I can download a working build from the run page.

### Stage 8: Android app
- [ ] Rust core builds for Android targets
- [ ] Thin UI shell, biometrics, screenshot blocking, file access
- Done when: the APK installs on my phone, I can unlock, edit, lock automatically, and sync with Linux.

### Stage 9: OCR
- [ ] Try `ocrs` or another engine on my own cards
- [ ] Luhn check, expiry parsing, correction screen
- Done when: on at least 8 of 10 real card photos (my own cards, tested on a safe device) the number is correct after the Luhn check plus a manual correction, and the photo is deleted afterwards.

### Stage 10: Security review and release
- [ ] Write a short threat model (lost phone, stolen laptop, malware, someone watching the screen)
- [ ] `cargo audit` clean, dependencies pinned and vendored
- [ ] Someone else reads the crypto and file-format code
- [ ] Restore-from-backup tested on a fresh device
- Done when: all boxes above are ticked.

**Rule:** use only fake data (for example the Luhn-valid test number 4111 1111 1111 1111) until Stage 10 is finished. Do not store real card details earlier.

---

## 8. Open questions

- Linux first, or Android first? (Recommendation: Linux first.)
- CLI, or local web page for the Linux UI?
- Which OCR engine? (Decide after testing on real cards.)
- License for the new project (MIT, Apache-2.0 or GPL)?
