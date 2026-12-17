# Notes for coding agents

Read `docs/DEVELOPER_GUIDE.md` before doing anything.

Short version:

- Do NOT install or repair Rust (`rustc`, `cargo`, `rustup`) or the Android SDK on the machine you are working on. Compiling, testing and packaging the apk are done by GitHub Actions.
- Do not run `cargo test`, `cargo build` or `gradle` locally to check your work. Push, then read the CI result with `gh run list` and `gh run watch`.
- Never rewrite a whole existing file when a small patch is enough.
