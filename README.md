# Secure Notes

An encrypted notes vault written in Rust, with a command-line tool (`snotes`) and an Android app.

Open source and free to use, under the MIT licence (see `LICENSE`). The source code is at https://github.com/h-asadkhanipour/my-notes.

**Pre-release software. Nobody else has reviewed the crypto or the file format yet. Use fake data only (for example the test card number 4111 1111 1111 1111) until the security review in `secure-notes-plan.md` (Stage 10) is finished.**

## Usage guide

- English: [docs/USAGE.md](docs/USAGE.md)
- فارسی: [docs/USAGE.fa.md](docs/USAGE.fa.md)

The guides cover installing and updating the Android app, the language, categories, totals, sharing, drafts, fingerprint unlock, syncing and export. The command-line tool is described under "Usage of snotes" below.

## Goals

- As simple and as sure as possible, with few dependencies.
- Everything stored in plain files that are encrypted and authenticated, readable by anyone who follows `FORMAT.md`.
- Works on Linux, in Termux, and as an Android app.
- Sync between devices by letting a file-sync tool such as Syncthing copy the vault folder. There is no sync code in this project, and the Android app has no internet permission.
- Notes grouped by category (cards, household expenses, rent payments, to-do lists and so on).

## Status

Implemented:

- `notes-core`: vault format version 1, encryption, merge logic, conflict detection.
- `snotes`: command-line tool on top of the core.
- `notes-android` and `android/`: Android app (thin Kotlin shell around the Rust core) with one tile per category, a list of notes per category, fingerprint unlock, an automatic total for money categories, search, light and dark mode, and an About page. See `android/README.md`.
- Persian (فارسی) and English in the Android app. The language is chosen on the first screen, before a vault exists, and can be changed later. Persian screens are mirrored right to left and show Persian digits. Notes are never translated or changed: the language only affects what is shown. The `snotes` command-line tool and the core error texts stay English. The Persian translation has not been reviewed by a native reader yet.
- Automated tests, clippy with warnings as errors, and `cargo audit` in CI. The APK is built by GitHub Actions.

Not implemented yet: attachments, OCR of card photos, log compaction, tested Syncthing sync, clipboard clearing. See section 9 of `secure-notes-plan.md` for the full list.

## How it works

A vault is a folder. Each device writes only its own append-only log file, `vault-<device>.log`. A sync tool copies the folder between devices. Because no file is written from two places, the sync tool never has to resolve conflicts.

When the vault is opened, all logs are read and merged in memory:

- Every edit is a new record that names the version it replaces. Clocks are never used.
- Edits to different notes merge automatically.
- If two devices edit the same note from the same version, the note is marked as a conflict and you choose which version to keep.
- A delete is a record like any other, so it syncs.

Each record is encrypted on its own with XChaCha20-Poly1305 under a key derived from your passphrase with Argon2id (64 MiB, 3 passes by default). The vault header is authenticated data of every record. A flipped byte or a wrong passphrase is detected, and a damaged record is skipped and reported instead of crashing the program.

What someone who only has the files can see: the format version, the Argon2id parameters, the salt, the number and size of records, file sizes and the device names in the file names. Categories, titles, bodies, ids and the deleted flag are encrypted.

The exact layout is in `FORMAT.md`.

## Amounts and totals

In money categories (expenses, household expenses, rent, landlord payments, and their Persian names), a note has an amount. The app stores it as the first line of the note body, `Amount: 125000`, so the vault format does not change. The category screen adds the amounts up and shows the total; notes without an amount, and notes in conflict, are not counted. Persian digits and thousands separators are understood.

## Build and test

Coding agents and new contributors: read `docs/DEVELOPER_GUIDE.md` first. The project is built and tested by GitHub Actions, so you do not need to install Rust, the Android SDK or anything else on your own machine.

If you do want to build locally, you need a recent stable Rust toolchain.

```
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo install --path notes-cli
```

The last command installs the `snotes` binary. The Android app is built by GitHub Actions, see `android/README.md`.

## Usage of snotes

Every device needs its own name, and two devices must never share one. Set it once per shell:

```
export SNOTES_DEVICE=desktop
snotes init
snotes add cards visa --body "4111 1111 1111 1111"
snotes add todo shopping   # type the body, then press Ctrl-D
snotes list
snotes show <id>
snotes edit <id> --title "Visa (test)"
snotes search visa
snotes rm <id>
```

Commands:

| command | what it does |
|---|---|
| `init` | create a new vault |
| `add <category> <title> [--body TEXT]` | add a note (the body is read from stdin if `--body` is missing) |
| `list [category]` | list notes; conflicts are flagged |
| `show <id>` | show a note, or all versions if it is in conflict |
| `edit <id> [--category C] [--title T] [--body TEXT\|-]` | write a new version |
| `rm <id>` | delete a note |
| `search <text>` | search categories, titles and bodies |
| `resolve <id> <version-id>` | settle a conflict with the chosen version |
| `export <file>` | write all current notes into one portable file |
| `import <file>` | add the notes of an exported file |

Ids are the first characters printed by `list` (at least 4). The vault folder is set with `--dir`; the default is `$XDG_DATA_HOME/snotes` or `~/.local/share/snotes`. Each command asks for the passphrase on the terminal and exits afterwards, so nothing stays unlocked. The passphrase is read from the same input as a piped body, so use `--body` or type the body instead of piping it.

## Sync

Point your sync tool at the vault folder on every device and give each device its own device name. Syncing has not been tested end to end yet (Stage 6 of the plan). Until then, treat it as unproven and keep a backup made with `snotes export`.

## Termux notes

- Build in the Termux home folder, not in shared storage (`/storage/emulated/0/...`). Shared storage is mounted noexec, so cargo cannot run build scripts there.
- `/tmp` is not writable. Use a folder in your home directory for test vaults.

## Repository layout

```
notes-core/      library: crypto, file format, merge logic, vault
notes-cli/       the snotes command-line tool
notes-android/   JNI bridge between the Android app and notes-core
android/         the Android app (Kotlin, plain Android views)
FORMAT.md        specification of the vault file format
LICENSE          MIT licence
secure-notes-plan.md   decisions, features, learning checklist, status
.github/workflows/ci.yml           tests, clippy and cargo audit on every push
.github/workflows/android-apk.yml  builds the debug APK
.github/workflows/release.yml      builds the signed APK and publishes a GitHub release for a version tag
RELEASING.md                       how versions, tags and releases work
```

## Releases

Releases are published on GitHub from version tags such as `v0.2.0`. See `RELEASING.md`. While the major version is 0, every release is marked as a pre-release.

## Maintainer notes

The GitHub repository was created as private. To make the source code public, as the About page of the app says, run once:

```
gh repo edit h-asadkhanipour/my-notes --visibility public --accept-visibility-change-consequences
```

Check first that no real data and no secrets are in the history.

## License

MIT, see `LICENSE`.
