# Secure Notes for Android

A thin Kotlin app around the Rust core. The app holds no rules and no secrets: it shows what the Rust library returns and passes the user's input back.

    Kotlin UI (plain Android views, no libraries)
            |  JNI
    notes-android   (Rust, cdylib, only translates calls)
            |
    notes-core      (Rust: encryption, file format, merge)
            |
    vault-<device>.log files in a folder  <--- Syncthing copies the folder

The Kotlin side is two files in `app/src/main/kotlin/app/snotes/`: `NativeVault.kt` (the bridge) and `MainActivity.kt` (the screens). The Rust bridge is in `../notes-android`.

## Status: not built yet

This code was written without a build environment. The Rust part has unit tests, but the Gradle project, the Kotlin code and the CI workflow have never been run. Expect to fix a few errors on the first build. Use fake data only (see the plan, Stage 10).

## Build with GitHub Actions

You do not build locally. In Termux, in the project folder:

    cargo test --workspace
    git add -A
    git commit -m "android app"
    git push

The test run updates `Cargo.lock` with the new dependencies; commit it. The workflow `.github/workflows/android-apk.yml` runs on every push that touches `android/`, `notes-core/`, `notes-android/` or the Cargo files, and by hand with `gh workflow run android-apk.yml`.

Download and install the debug APK (debug builds are signed automatically):

    gh run list
    gh run download -n snotes-apk
    termux-setup-storage
    cp snotes-apk/*.apk ~/storage/downloads/
    termux-open snotes-apk/app-debug.apk

If the installer asks, allow installing unknown apps for Termux or your file manager.

## Using the app

- First start: enter a vault folder, a device name and a passphrase, then tap "Create new vault".
- The default folder is private to the app, so nothing else can read it, and Syncthing cannot see it either.
- To sync with Syncthing, use a folder that Syncthing shares, for example `/storage/emulated/0/SecureNotes`. Android then asks for "All files access" for this app; allow it and tap the button again.
- Every device needs its own device name (for example `phone` and `desktop`). Two devices with the same name would write the same file.
- The app locks itself when it leaves the screen. To see notes that Syncthing delivered meanwhile, lock and unlock; unlocking reads all device files again.
- If a note was edited on two devices, it is marked `[CONFLICT]`. Open it and choose the version to keep.
- Screenshots and the recent-apps preview are blocked.

## Limits of this first version

- No biometric unlock, clipboard clearing or separate CVV2 prompt yet (planned in Stage 8 of the plan).
- No export, import or search in the app. Use the `snotes` command-line tool for those.
- The passphrase passes through a Java string, which cannot be wiped from memory. The Rust copy is wiped. This is a known weakness of a Kotlin front end.
- Only arm64 and 32-bit ARM phones are built. Android 11 or newer is required (minSdk 30).
- No app icon yet.
