# Developer guide

This guide is for people and coding agents who change this project. Read it before you run any build or install command.

## The rule: do not install Rust or Android tools locally

All compiling, testing and packaging is done by GitHub Actions. You only edit files, commit and push. You do not need `rustc`, `cargo`, `rustup`, the Android SDK, the NDK, Java or Gradle on the machine where you work.

Do not try to fix a missing or broken local toolchain. In particular:

- Do not run `pkg install rust`, `apt install rust`, `rustup`, or reinstall or delete `rustlib` folders.
- Do not run `cargo test --workspace`, `cargo build`, `cargo clippy` or `gradle` locally as a way to check your work, and do not treat a failure of these commands on the local machine as a problem in the project.
- On the maintainer's phone (Debian or Termux on Android), the installed Rust has no usable standard library for building, so `cargo` fails with errors such as "crate `std` required to be available in rlib format". This is a property of that machine. It was investigated and is not worth fixing, because CI does the work.

## What builds what

- `.github/workflows/ci.yml`: on every push to `main` and on pull requests. Runs `cargo test --workspace`, `cargo clippy --workspace --all-targets -- -D warnings` and `cargo audit`.
- `.github/workflows/android-apk.yml`: on a push to `main` that touches `android/`, `notes-core/`, `notes-android/`, `Cargo.toml`, `Cargo.lock` or the workflow itself. It builds the Rust library for Android, checks that both `strings.xml` files have the same keys, runs the Kotlin unit tests (`testDebugUnitTest`), builds the signed debug apk and uploads it as an artifact.
- `.github/workflows/release.yml`: on a version tag such as `v0.5.0`. It checks that the tag equals the version in `Cargo.toml`, runs the tests, builds the apk signed with the release key and publishes a GitHub release with the apk and a `.sha256` file.

## How to check your work

1. Edit the files and keep the change small.
2. Commit and push to `main`.
3. Look at the results:

        gh run list --limit 4
        gh run watch <run id> --exit-status

4. If a run is red, read the failing step, fix the files, and push again.

A green `CI` run and a green `Android APK` run for your commit are the proof that the change works.

## Releasing

See `RELEASING.md`. In short: set the new version in `Cargo.toml` (this also changes `Cargo.lock`, and both are committed), push, wait for green CI, then create and push the tag.

    git tag v0.5.0
    git push origin v0.5.0

The tag is checked against `Cargo.toml`. The Android `versionName` and `versionCode` come from the version, not from `build.gradle.kts`.

## Rules that must not be broken

- Never uninstall the app to update it: that deletes the vault stored inside the app.
- Keep the same signing key for every build. Never commit `*.jks`, `*.keystore` or `*.p12` files or passwords.
- Always raise the version in `Cargo.toml` for a release.
- Every version must open vaults written by older versions (see `FORMAT.md`). Do not change the vault format for a UI feature.
- Both language files, `android/app/src/main/res/values/strings.xml` and `android/app/src/main/res/values-fa/strings.xml`, must have exactly the same string keys. CI fails otherwise. Every user-visible text goes into both files, not into Kotlin code.
- Stored values stay the same in every language: the reserved categories `Drafts` and `bank debts`, and the note body formats. Only what is shown is translated.
- The `snotes` command-line tool, `notes-core` and the vault format are English only and are not part of the Android translation work.

## Where things are

- `notes-core/`: crypto, file format, merge logic.
- `notes-cli/`: the `snotes` command-line tool.
- `notes-android/`: JNI bridge between Kotlin and `notes-core`.
- `android/`: the Android app. Kotlin files are in `android/app/src/main/kotlin/app/snotes/`; see `android/README.md` for what each file does.
- `FORMAT.md`: the vault file format specification.
- `docs/`: guides and checklists.

## Style of changes

- Prefer small patches to existing files. Do not rewrite a whole file unless more than half of it changes.
- Keep the Android app free of libraries: plain Android views.
- Update `docs/` and `android/README.md` when behaviour changes.
