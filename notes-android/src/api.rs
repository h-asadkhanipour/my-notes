//! Plain-Rust API behind the JNI functions. It holds the unlocked vault and does
//! no JNI work, so it can be tested on any machine.
//!
//! Every method returns `Ok(payload)` or `Err(message)`. Lists are encoded with
//! two control characters that note text may not contain: `ROW` separates rows
//! and `FIELD` separates the fields of a row.

use std::path::Path;

use notes_core::crypto::KdfParams;
use notes_core::record::id_to_hex;
use notes_core::vault::Vault;

pub const FIELD: char = '\u{1f}';
pub const ROW: char = '\u{1e}';

fn es(error: notes_core::Error) -> String {
    error.to_string()
}

fn check_text(value: &str) -> Result<(), String> {
    if value.contains(FIELD) || value.contains(ROW) {
        Err("text must not contain the control characters U+001E or U+001F".to_owned())
    } else {
        Ok(())
    }
}

/// Notes written by other programs may contain the separators; show them as spaces.
fn clean(value: &str) -> String {
    value
        .chars()
        .map(|c| if c == FIELD || c == ROW { ' ' } else { c })
        .collect()
}

fn join_rows(rows: &[String]) -> String {
    let mut out = String::new();
    for (i, row) in rows.iter().enumerate() {
        if i > 0 {
            out.push(ROW);
        }
        out.push_str(row);
    }
    out
}

fn problems_text(vault: &Vault) -> String {
    vault
        .problems()
        .iter()
        .map(|p| format!("{}: {}", p.file, p.problem))
        .collect::<Vec<String>>()
        .join("\n")
}

/// The unlocked vault, or nothing while locked.
#[derive(Default)]
pub struct Session {
    vault: Option<Vault>,
}

impl Session {
    pub const fn new() -> Session {
        Session { vault: None }
    }

    fn vault(&self) -> Result<&Vault, String> {
        self.vault
            .as_ref()
            .ok_or_else(|| "vault is locked".to_owned())
    }

    fn vault_mut(&mut self) -> Result<&mut Vault, String> {
        self.vault
            .as_mut()
            .ok_or_else(|| "vault is locked".to_owned())
    }

    pub fn create(&mut self, dir: &str, device: &str, passphrase: &str) -> Result<String, String> {
        self.create_with(dir, device, passphrase, KdfParams::DEFAULT)
    }

    pub fn create_with(
        &mut self,
        dir: &str,
        device: &str,
        passphrase: &str,
        kdf: KdfParams,
    ) -> Result<String, String> {
        let vault = Vault::create(Path::new(dir), device, passphrase.as_bytes(), kdf).map_err(es)?;
        self.vault = Some(vault);
        Ok(String::new())
    }

    /// Opens the vault. The payload lists damaged or foreign files, one per line.
    pub fn open(&mut self, dir: &str, device: &str, passphrase: &str) -> Result<String, String> {
        let vault = Vault::open(Path::new(dir), device, passphrase.as_bytes()).map_err(es)?;
        let warnings = problems_text(&vault);
        self.vault = Some(vault);
        Ok(warnings)
    }

    /// Drops the vault. Key and note text are wiped from memory when it is dropped.
    pub fn lock(&mut self) {
        self.vault = None;
    }

    /// One row per live note: `id FIELD category FIELD title FIELD conflict(0|1)`.
    pub fn list(&self) -> Result<String, String> {
        let vault = self.vault()?;
        let mut rows: Vec<(String, String, String, bool)> = Vec::new();
        for note in vault.notes() {
            if note.is_deleted() {
                continue;
            }
            let Some(head) = note.heads.first() else {
                continue;
            };
            rows.push((
                clean(&head.category),
                clean(&head.title),
                id_to_hex(&note.note_id),
                note.is_conflict(),
            ));
        }
        rows.sort();
        let lines: Vec<String> = rows
            .into_iter()
            .map(|(category, title, id, conflict)| {
                format!("{id}{FIELD}{category}{FIELD}{title}{FIELD}{}", u8::from(conflict))
            })
            .collect();
        Ok(join_rows(&lines))
    }

    /// One row per current version of a note (several if it is in conflict):
    /// `version-id FIELD counter FIELD deleted(0|1) FIELD category FIELD title FIELD body`.
    pub fn show(&self, note_hex: &str) -> Result<String, String> {
        let vault = self.vault()?;
        let id = vault.find_note(note_hex).map_err(es)?;
        let note = vault.note(&id).map_err(es)?;
        let lines: Vec<String> = note
            .heads
            .iter()
            .map(|h| {
                format!(
                    "{}{FIELD}{}{FIELD}{}{FIELD}{}{FIELD}{}{FIELD}{}",
                    id_to_hex(&h.rec_id),
                    h.counter,
                    u8::from(h.deleted),
                    clean(&h.category),
                    clean(&h.title),
                    clean(&h.body),
                )
            })
            .collect();
        Ok(join_rows(&lines))
    }

    /// Returns the new note's id.
    pub fn add(&mut self, category: &str, title: &str, body: &str) -> Result<String, String> {
        check_text(category)?;
        check_text(title)?;
        check_text(body)?;
        let id = self
            .vault_mut()?
            .add(category, title, body)
            .map_err(es)?;
        Ok(id_to_hex(&id))
    }

    pub fn edit(
        &mut self,
        note_hex: &str,
        category: &str,
        title: &str,
        body: &str,
    ) -> Result<String, String> {
        check_text(category)?;
        check_text(title)?;
        check_text(body)?;
        let vault = self.vault_mut()?;
        let id = vault.find_note(note_hex).map_err(es)?;
        vault
            .edit(&id, Some(category), Some(title), Some(body))
            .map_err(es)?;
        Ok(String::new())
    }

    pub fn delete(&mut self, note_hex: &str) -> Result<String, String> {
        let vault = self.vault_mut()?;
        let id = vault.find_note(note_hex).map_err(es)?;
        vault.delete(&id).map_err(es)?;
        Ok(String::new())
    }

    pub fn resolve(&mut self, note_hex: &str, version_hex: &str) -> Result<String, String> {
        let vault = self.vault_mut()?;
        let id = vault.find_note(note_hex).map_err(es)?;
        let version = vault.find_version(&id, version_hex).map_err(es)?;
        vault.resolve(&id, &version).map_err(es)?;
        Ok(String::new())
    }

}

#[cfg(test)]
mod tests {
    use super::*;
    use notes_core::crypto::random_bytes;
    use std::fs;
    use std::path::PathBuf;

    const FAST: KdfParams = KdfParams {
        m_cost_kib: 8,
        t_cost: 1,
        parallelism: 1,
    };

    struct TempDir(PathBuf);

    impl TempDir {
        fn new() -> TempDir {
            let id: [u8; 8] = random_bytes().expect("random");
            let name: String = id.iter().map(|b| format!("{b:02x}")).collect();
            let path = std::env::temp_dir().join(format!("notes-android-test-{name}"));
            fs::create_dir_all(&path).expect("create temp dir");
            TempDir(path)
        }

        fn path(&self) -> &str {
            self.0.to_str().expect("utf-8 path")
        }

        fn file(&self, name: &str) -> PathBuf {
            self.0.join(name)
        }
    }

    impl Drop for TempDir {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn add_list_show_edit_delete_round_trip_with_persian_text() {
        let d = TempDir::new();
        let mut s = Session::new();
        s.create_with(d.path(), "phone", "گذرواژه", FAST).unwrap();
        let id = s.add("خانه", "اجاره", "پرداخت ماه اول").unwrap();

        let listing = s.list().unwrap();
        let fields: Vec<&str> = listing.split(FIELD).collect();
        assert_eq!(fields, vec![id.as_str(), "خانه", "اجاره", "0"]);

        let shown = s.show(&id).unwrap();
        let version: Vec<&str> = shown.splitn(6, FIELD).collect();
        assert_eq!(version[5], "پرداخت ماه اول");

        s.edit(&id, "خانه", "اجاره", "پرداخت ماه دوم").unwrap();
        assert!(s.show(&id).unwrap().ends_with("پرداخت ماه دوم"));

        s.delete(&id).unwrap();
        assert_eq!(s.list().unwrap(), "");
    }

    #[test]
    fn data_survives_lock_and_unlock() {
        let d = TempDir::new();
        let mut s = Session::new();
        s.create_with(d.path(), "phone", "pw", FAST).unwrap();
        s.add("cards", "visa", "4111 1111 1111 1111").unwrap();
        s.lock();
        assert!(s.list().is_err());
        assert_eq!(s.open(d.path(), "phone", "pw").unwrap(), "");
        assert!(s.list().unwrap().contains("visa"));
    }

    #[test]
    fn wrong_passphrase_is_reported_and_leaves_the_session_locked() {
        let d = TempDir::new();
        let mut s = Session::new();
        s.create_with(d.path(), "phone", "right", FAST).unwrap();
        s.lock();
        assert_eq!(s.open(d.path(), "phone", "wrong"), Err("wrong passphrase".to_owned()));
        assert!(s.list().is_err());
    }

    #[test]
    fn a_locked_session_refuses_everything() {
        let mut s = Session::new();
        assert!(s.list().is_err());
        assert!(s.show("abcd").is_err());
        assert!(s.add("a", "b", "c").is_err());
        assert!(s.edit("abcd", "a", "b", "c").is_err());
        assert!(s.delete("abcd").is_err());
        assert!(s.resolve("abcd", "abcd").is_err());
    }

    #[test]
    fn the_separator_characters_are_rejected_in_input() {
        let d = TempDir::new();
        let mut s = Session::new();
        s.create_with(d.path(), "phone", "pw", FAST).unwrap();
        assert!(s.add("a", "b\u{1f}c", "d").is_err());
        assert!(s.add("a", "b", "c\u{1e}d").is_err());
        assert_eq!(s.list().unwrap(), "");
    }

    #[test]
    fn conflicts_are_flagged_and_can_be_resolved() {
        let a = TempDir::new();
        let b = TempDir::new();

        let mut desktop = Session::new();
        desktop.create_with(a.path(), "desktop", "pw", FAST).unwrap();
        let id = desktop.add("rent", "flat", "base").unwrap();
        desktop.lock();
        fs::copy(a.file("vault-desktop.log"), b.file("vault-desktop.log")).unwrap();

        let mut phone = Session::new();
        phone.open(b.path(), "phone", "pw").unwrap();
        phone.edit(&id, "rent", "flat", "phone edit").unwrap();
        phone.lock();

        desktop.open(a.path(), "desktop", "pw").unwrap();
        desktop.edit(&id, "rent", "flat", "desktop edit").unwrap();
        desktop.lock();

        fs::copy(b.file("vault-phone.log"), a.file("vault-phone.log")).unwrap();
        desktop.open(a.path(), "desktop", "pw").unwrap();

        assert!(desktop.list().unwrap().ends_with(&format!("{FIELD}1")));
        assert!(desktop.edit(&id, "rent", "flat", "x").is_err());

        let shown = desktop.show(&id).unwrap();
        let rows: Vec<&str> = shown.split(ROW).collect();
        assert_eq!(rows.len(), 2);
        let keep = rows[0].split(FIELD).next().unwrap().to_owned();
        desktop.resolve(&id, &keep).unwrap();

        assert!(desktop.list().unwrap().ends_with(&format!("{FIELD}0")));
        assert_eq!(desktop.show(&id).unwrap().split(ROW).count(), 1);
    }

    #[test]
    fn a_damaged_foreign_file_is_reported_as_a_warning() {
        let d = TempDir::new();
        let mut s = Session::new();
        s.create_with(d.path(), "phone", "pw", FAST).unwrap();
        s.lock();
        fs::write(d.file("vault-other.log"), b"not a vault").unwrap();
        let warnings = s.open(d.path(), "phone", "pw").unwrap();
        assert!(warnings.contains("vault-other.log"));
    }

}
