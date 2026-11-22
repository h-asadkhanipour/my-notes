# Secure Notes

An encrypted notes vault written in Rust. The working name is "Secure Notes"; the command-line tool is called `snotes`.

**Pre-release software. Nobody else has reviewed the crypto or the file format yet. Use fake data only (for example the test card number 4111 1111 1111 1111) until the security review in `secure-notes-plan.md` (Stage 10) is finished.**

## Goals

- As simple and as sure as possible, with few dependencies.
- Everything stored in plain files that are encrypted and authenticated, readable by anyone who follows `FORMAT.md`.
- Works on Linux (and in Termux on Android).
- Sync between devices by letting a file-sync tool such as Syncthing copy the vault folder. There is no sync code in this project.
- Notes grouped by category (cards, household expenses, rent payments, to-do lists and so on).

## Status

Implemented:

- `notes-core`: vault format version 1, encryption, merge logic, conflict detection.
- `snotes`: command-line tool on top of the core.
- 32 automated tests, clippy with warnings as errors, and `cargo audit` in CI.

Not implemented yet: auto-lock, attachments, OCR of card photos, an Android app, log compaction, tested Syncthing sync. See section 9 of `secure-notes-plan.md` for the full list.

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

## Build and test

You need a recent stable Rust toolchain.

```
cargo test --workspace
cargo clippy --workspace --all-targets -- -D warnings
cargo install --path notes-cli
```

The last command installs the `snotes` binary.

## Usage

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

Ids are the first characters printed by `list` (at least 4). The vault folder is set with `--dir`; the default is `$XDG_DATA_HOME/snotes` or `~/.local/share/snotes`. Each command asks for the passphrase and exits afterwards, so nothing stays unlocked.

## Sync

Point your sync tool at the vault folder on every device and give each device its own `--device` name. Syncing has not been tested end to end yet (Stage 6 of the plan). Until then, treat it as unproven and keep a backup made with `snotes export`.

## Termux notes

- Build in the Termux home folder, not in shared storage (`/storage/emulated/0/...`). Shared storage is mounted noexec, so cargo cannot run build scripts there.
- `/tmp` is not writable. Use a folder in your home directory for test vaults.

## Repository layout

```
notes-core/    library: crypto, file format, merge logic, vault
notes-cli/     the snotes command-line tool
FORMAT.md      specification of the vault file format
secure-notes-plan.md   decisions, features, learning checklist, status
.github/workflows/ci.yml        tests, clippy and cargo audit on every push
.github/workflows/android.yml   manual-only, to be rewritten for Stage 8
```

## License

No license has been chosen yet, so all rights are reserved for now. The choice is listed as an open question in `secure-notes-plan.md`.
