use std::fs;
use std::path::{Path, PathBuf};

use notes_core::crypto::{random_bytes, KdfParams};
use notes_core::format::Problem;
use notes_core::vault::Vault;

const FAST: KdfParams = KdfParams {
    m_cost_kib: 8,
    t_cost: 1,
    parallelism: 1,
};
const PASS: &[u8] = b"correct horse battery";

struct TempDir(PathBuf);

impl TempDir {
    fn new() -> TempDir {
        let id: [u8; 8] = random_bytes().expect("random");
        let name: String = id.iter().map(|b| format!("{b:02x}")).collect();
        let path = std::env::temp_dir().join(format!("notes-core-foreign-{name}"));
        fs::create_dir_all(&path).expect("create temp dir");
        TempDir(path)
    }

    fn path(&self) -> &Path {
        &self.0
    }
}

impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[test]
fn a_damaged_file_that_sorts_first_does_not_block_opening() {
    let d = TempDir::new();
    {
        let mut v = Vault::create(d.path(), "desktop", PASS, FAST).unwrap();
        v.add("cards", "visa", "4111 1111 1111 1111").unwrap();
    }
    fs::write(d.path().join("vault-aaa.log"), b"not a vault").unwrap();

    let v = Vault::open(d.path(), "desktop", PASS).unwrap();
    assert_eq!(v.notes().len(), 1);
    assert!(v
        .problems()
        .iter()
        .any(|p| p.file == "vault-aaa.log" && p.problem == Problem::HeaderMismatch));
}

#[test]
fn a_new_device_skips_a_damaged_file_that_sorts_first() {
    let d = TempDir::new();
    {
        let mut v = Vault::create(d.path(), "desktop", PASS, FAST).unwrap();
        v.add("rent", "flat", "base").unwrap();
    }
    fs::write(d.path().join("vault-aaa.log"), b"not a vault").unwrap();

    let v = Vault::open(d.path(), "phone", PASS).unwrap();
    assert_eq!(v.notes().len(), 1);
}

#[test]
fn a_folder_with_only_unreadable_files_is_an_error() {
    let d = TempDir::new();
    fs::write(d.path().join("vault-aaa.log"), b"not a vault").unwrap();
    assert!(Vault::open(d.path(), "phone", PASS).is_err());
}
