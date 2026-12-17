//! Compatibility guard: a vault written by format version 1 must open in every
//! future version of the software. The golden file is committed and never regenerated.

use std::fs;
use std::path::PathBuf;

use notes_core::crypto::KdfParams;
use notes_core::vault::Vault;

const PASSPHRASE: &[u8] = "golden-pass-۱".as_bytes();
const FAST: KdfParams = KdfParams {
    m_cost_kib: 8,
    t_cost: 1,
    parallelism: 1,
};

fn golden_path() -> PathBuf {
    PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("tests")
        .join("golden")
        .join("v1")
        .join("vault-golden.log")
}

fn temp_dir(tag: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!("snotes-golden-{tag}-{}", std::process::id()));
    let _ = fs::remove_dir_all(&dir);
    fs::create_dir_all(&dir).unwrap();
    dir
}

/// Run once with `--ignored` to write the golden file, then commit it.
#[test]
#[ignore]
fn generate_golden_v1() {
    let dest = golden_path();
    assert!(
        !dest.exists(),
        "the golden file exists already and must never be regenerated"
    );
    let dir = temp_dir("gen");
    let mut v = Vault::create(&dir, "golden", PASSPHRASE, FAST).unwrap();
    v.add("cards", "کارت", "fake card 1234").unwrap();
    let todo = v.add("todo", "buy bread", "first").unwrap();
    v.edit(&todo, None, None, Some("second")).unwrap();
    let gone = v.add("receipts", "temporary", "Amount: 125000").unwrap();
    v.delete(&gone).unwrap();
    drop(v);
    fs::create_dir_all(dest.parent().unwrap()).unwrap();
    fs::copy(dir.join("vault-golden.log"), &dest).unwrap();
    fs::remove_dir_all(&dir).unwrap();
}

#[test]
fn golden_v1_vault_still_opens() {
    let src = golden_path();
    assert!(src.exists(), "golden file is missing: {}", src.display());
    let dir = temp_dir("read");
    fs::copy(&src, dir.join("vault-golden.log")).unwrap();

    let mut v = Vault::open(&dir, "reader", PASSPHRASE).unwrap();
    assert!(v.problems().is_empty(), "problems: {:?}", v.problems());

    let live: Vec<_> = v
        .notes()
        .iter()
        .filter(|n| n.heads.len() == 1 && !n.heads[0].deleted)
        .collect();
    assert_eq!(live.len(), 2);
    assert_eq!(v.notes().len(), 3);

    let card = live.iter().find(|n| n.heads[0].category == "cards").unwrap();
    assert_eq!(card.heads[0].title, "کارت");
    assert_eq!(card.heads[0].body, "fake card 1234");
    let todo = live.iter().find(|n| n.heads[0].category == "todo").unwrap();
    assert_eq!(todo.heads[0].body, "second");

    // The old vault must also accept new writes from a new device.
    v.add("todo", "after update", "ok").unwrap();
    assert_eq!(v.notes().len(), 4);

    assert!(Vault::open(&dir, "reader", b"wrong").is_err());
    fs::remove_dir_all(&dir).unwrap();
}
