# Releasing Secure Notes

A release is a Git tag plus a signed APK published on GitHub. The tag is the single source of truth for the version of the Android app.

## Where things are built and tested

Nothing is compiled or tested on the development phone (Termux). Its Rust toolchain cannot build the workspace: `cargo test` and `cargo build` fail there with "crate `std` required to be available in rlib format". Do not run them locally and do not try to fix the local toolchain.

All compiling, testing and packaging happens in GitHub Actions:

- `ci.yml` runs `cargo test`, `cargo clippy` and `cargo audit` on every push to `main` and on pull requests.
- `android-apk.yml` builds a signed development APK and runs the Android unit tests (`testDebugUnitTest`) on every push that touches the app or the Rust crates.
- `release.yml` builds and publishes the signed release APK when a `v*` tag is pushed.

The workflow for any change is: edit files, commit, push to `main`, then check the run with `gh run watch` or `gh run list --workflow android-apk.yml --limit 2`. A failure is read from the run log (`gh run view --log-failed`), not reproduced locally. Local commands are limited to git, gh, sed and similar tools that do not need a compiler.

## Versions

- Versions look like `MAJOR.MINOR.PATCH`, for example `0.2.0`, and tags are the same with a `v`: `v0.2.0`.
- The version is set in one place, `version` in the `[workspace.package]` section of `Cargo.toml`. The release workflow refuses to run if the tag and `Cargo.toml` disagree.
- The Android `versionName` is that version, and the About page of the app shows it. The Android `versionCode`, which Android uses to decide what is newer, is `MAJOR * 1000000 + MINOR * 1000 + PATCH`, so `0.2.0` is `2000` and `1.0.5` is `1000005`.
- While the major version is 0, every release is marked "pre-release" on GitHub. This matches the plan: the crypto and the file format have not been reviewed yet, so use fake data only.
- Builds that are not releases show `<version>-dev.<run number>` in the About page, for example `0.1.0-dev.12`, so you can tell which build is installed.

## One-time setup: the signing key

Android installs an update over an installed app only if both are signed with the same key. Releases and development builds (android-apk.yml) use the same key, which you make once and keep. A build made with a random debug key cannot be updated in place and must never be installed.

In Termux:

    pkg install openjdk-17
    keytool -genkeypair -v -keystore ~/snotes-release.jks -alias snotes \
      -keyalg RSA -keysize 4096 -validity 10000

`keytool` asks for a password and for a few details. Use the same password when it asks for the key password, and remember it. Then give the key to GitHub as secrets (they are encrypted and are not shown in logs):

    cd ~/my-note
    base64 -w0 ~/snotes-release.jks | gh secret set ANDROID_KEYSTORE_BASE64
    gh secret set ANDROID_KEYSTORE_PASSWORD
    gh secret set ANDROID_KEY_ALIAS --body snotes
    gh secret set ANDROID_KEY_PASSWORD

`gh secret set` asks you to type the two passwords.

**Keep `~/snotes-release.jks` and its password in a safe place outside the repository, and keep a backup.** If you lose them, you can never publish an update that installs over an existing install: everyone would have to uninstall first, and that deletes their vault. `.gitignore` already excludes `*.jks`, `*.keystore` and `*.p12`, but check `git status` before every commit. Anyone who gets the key can publish apps that count as updates of yours.

## Making a release

1. Choose the new version and put it in `Cargo.toml`. The first release can use the current version, `0.1.0`, so skip this step for it.

        sed -i 's/^version = ".*"/version = "0.2.0"/' Cargo.toml

2. Update the versions in `Cargo.lock`, which must be committed. This does not compile anything, so it works on the phone. The tests are not run locally, they run in GitHub Actions (see "Where things are built and tested"): push to `main` first and wait for a green `android-apk.yml` run before tagging.

        cargo update --workspace --offline

3. Commit, tag and push the commit and the tag.

        git add -A
        git commit -m "release 0.2.0"
        git tag v0.2.0
        git push origin main v0.2.0

4. Follow the build. It takes a few minutes.

        gh run watch $(gh run list --workflow release.yml --limit 1 --json databaseId -q '.[0].databaseId')

5. When the run is green, the release is at `https://github.com/h-asadkhanipour/snotes/releases`. The owner downloads and installs the APK from GitHub himself. Agents must never download an APK to the phone: no `gh release download`, no `gh run download`, and no commands that ask the owner to run them. The commands below are for the owner only:

        gh release download v0.2.0 --pattern '*.apk' --dir ~/storage/downloads

   Open it from your file manager and install it. Installing a newer release over an older one keeps your vault, because both are signed with the same key. Fingerprint unlock may need to be set up again.

Anyone can check a download against the `.sha256` file in the release: `sha256sum -c snotes-v0.2.0.apk.sha256`.

## Rules that keep the vault safe across updates

- Never uninstall the app to update it. Uninstalling deletes the vault stored inside the app.
- Always keep the same signing key.
- Always raise the version in `Cargo.toml` for a release. The version code is computed from it, and Android refuses an update with a lower version code. Development builds use the version code of the version in `Cargo.toml`.
- Every version must open vaults written by all older versions, see the compatibility rule in `FORMAT.md`.

## If something goes wrong

- The run fails at the first step: the tag and the version in `Cargo.toml` differ, or a signing secret is missing. Fix it and make the release again, see below.
- To redo a release, delete it together with its tag, fix the problem, and tag again:

        gh release delete v0.2.0 --cleanup-tag --yes
        git tag -d v0.2.0

- The release workflow publishes only after the tests and the signature check pass, so a failed run does not leave a half-made release behind.

## Visibility

The repository was created as private. While it is private, only you can see the releases. Making the repository public is described in the maintainer notes of `README.md`. Check first that no real data and no secrets are in the history.
