use std::fs;
use std::path::{Path, PathBuf};

use notes_core::crypto::{random_bytes, KdfParams};
use notes_core::format::Problem;
use notes_core::merge::Note;
use notes_core::record::Id;
use notes_core::vault::Vault;
use notes_core::Error;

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
        let path = std::env::temp_dir().join(format!("notes-core-test-{name}"));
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

fn sync(from: &Path, to: &Path, file: &str) {
    fs::copy(from.join(file), to.join(file)).expect("copy vault file");
}

fn note<'a>(v: &'a Vault, id: &Id) -> &'a Note {
    v.note(id).expect("note exists")
}

fn body(v: &Vault, id: &Id) -> String {
    note(v, id).current().expect("single head").body.clone()
}

/// Two devices, "desktop" in dir `a` and "phone" in dir `b`, both holding two notes.
struct Fixture {
    a: TempDir,
    b: TempDir,
    n1: Id,
    n2: Id,
}

fn fixture() -> Fixture {
    let a = TempDir::new();
    let b = TempDir::new();
    let (n1, n2) = {
        let mut v = Vault::create(a.path(), "desktop", PASS, FAST).unwrap();
        (
            v.add("cards", "first", "base one").unwrap(),
            v.add("rent", "second", "base two").unwrap(),
        )
    };
    sync(a.path(), b.path(), "vault-desktop.log");
    drop(Vault::open(b.path(), "phone", PASS).unwrap());
    Fixture { a, b, n1, n2 }
}

fn sync_both_ways(f: &Fixture) {
    sync(f.a.path(), f.b.path(), "vault-desktop.log");
    sync(f.b.path(), f.a.path(), "vault-phone.log");
}

#[test]
fn create_then_open_round_trips() {
    let d = TempDir::new();
    let id = {
        let mut v = Vault::create(d.path(), "desktop", PASS, FAST).unwrap();
        v.add("cards", "visa", "4111 1111 1111 1111").unwrap()
    };
    let v = Vault::open(d.path(), "desktop", PASS).unwrap();
    assert_eq!(body(&v, &id), "4111 1111 1111 1111");
    assert!(v.problems().is_empty());
}

#[test]
fn persian_passphrase_and_text_round_trip() {
    let d = TempDir::new();
    let pass = "گذرواژه\u{200c}ی من".as_bytes();
    let text = "پرداخت اجاره\nتاریخ ۱۴۰۴/۰۱/۰۱";
    let id = {
        let mut v = Vault::create(d.path(), "desktop", pass, FAST).unwrap();
        v.add("خانه", "اجاره", text).unwrap()
    };
    let v = Vault::open(d.path(), "desktop", pass).unwrap();
    assert_eq!(body(&v, &id), text);
    assert!(matches!(
        Vault::open(d.path(), "desktop", "گذرواژه\u{200c}ی ما".as_bytes()),
        Err(Error::WrongPassphrase)
    ));
}

#[test]
fn wrong_passphrase_fails() {
    let d = TempDir::new();
    drop(Vault::create(d.path(), "desktop", PASS, FAST).unwrap());
    assert!(matches!(
        Vault::open(d.path(), "desktop", b"wrong"),
        Err(Error::WrongPassphrase)
    ));
}

#[test]
fn creating_twice_is_refused() {
    let d = TempDir::new();
    drop(Vault::create(d.path(), "desktop", PASS, FAST).unwrap());
    assert!(matches!(
        Vault::create(d.path(), "phone", PASS, FAST),
        Err(Error::AlreadyExists(_))
    ));
}

#[test]
fn a_flipped_byte_is_detected_and_does_not_crash() {
    let d = TempDir::new();
    let path = d.path().join("vault-desktop.log");
    {
        let mut v = Vault::create(d.path(), "desktop", PASS, FAST).unwrap();
        v.add("a", "first", "1").unwrap();
        v.add("a", "second", "2").unwrap();
    }
    let mut bytes = fs::read(&path).unwrap();
    let last = bytes.len() - 1;
    bytes[last] ^= 0x01;
    fs::write(&path, &bytes).unwrap();

    let v = Vault::open(d.path(), "desktop", PASS).unwrap();
    assert_eq!(v.notes().len(), 1);
    assert!(v
        .problems()
        .iter()
        .any(|p| matches!(p.problem, Problem::CorruptRecord { .. })));
}

#[test]
fn a_truncated_tail_keeps_earlier_records_and_is_repaired() {
    let d = TempDir::new();
    let path = d.path().join("vault-desktop.log");
    {
        let mut v = Vault::create(d.path(), "desktop", PASS, FAST).unwrap();
        v.add("a", "first", "1").unwrap();
        v.add("a", "second", "2").unwrap();
    }
    let len = fs::metadata(&path).unwrap().len();
    let file = fs::OpenOptions::new().write(true).open(&path).unwrap();
    file.set_len(len - 3).unwrap();
    drop(file);

    let mut v = Vault::open(d.path(), "desktop", PASS).unwrap();
    assert_eq!(v.notes().len(), 1);
    assert!(v
        .problems()
        .iter()
        .any(|p| matches!(p.problem, Problem::TruncatedTail { .. })));
    v.add("a", "third", "3").unwrap();
    drop(v);

    let v = Vault::open(d.path(), "desktop", PASS).unwrap();
    assert_eq!(v.notes().len(), 2);
    assert!(v.problems().is_empty());

}

#[test]
fn a_foreign_file_is_ignored_and_reported() {
    let d = TempDir::new();
    drop(Vault::create(d.path(), "desktop", PASS, FAST).unwrap());
    fs::write(d.path().join("vault-zzz.log"), b"not a vault").unwrap();
    let v = Vault::open(d.path(), "desktop", PASS).unwrap();
    assert!(v
        .problems()
        .iter()
        .any(|p| p.problem == Problem::HeaderMismatch));
}

#[test]
fn edits_to_different_notes_on_two_devices_merge_without_conflict() {
    let f = fixture();
    {
        let mut v = Vault::open(f.a.path(), "desktop", PASS).unwrap();
        v.edit(&f.n1, None, None, Some("one, edited on desktop")).unwrap();
    }
    {
        let mut v = Vault::open(f.b.path(), "phone", PASS).unwrap();
        v.edit(&f.n2, None, None, Some("two, edited on phone")).unwrap();
    }
    sync_both_ways(&f);

    let va = Vault::open(f.a.path(), "desktop", PASS).unwrap();
    let vb = Vault::open(f.b.path(), "phone", PASS).unwrap();
    assert_eq!(va.notes(), vb.notes());
    assert!(va.notes().iter().all(|n| !n.is_conflict()));
    assert_eq!(body(&va, &f.n1), "one, edited on desktop");
    assert_eq!(body(&va, &f.n2), "two, edited on phone");
}

#[test]
fn the_same_note_edited_on_both_devices_conflicts_until_resolved() {
    let f = fixture();
    {
        let mut v = Vault::open(f.a.path(), "desktop", PASS).unwrap();
        v.edit(&f.n1, None, None, Some("desktop version")).unwrap();
    }
    {
        let mut v = Vault::open(f.b.path(), "phone", PASS).unwrap();
        v.edit(&f.n1, None, None, Some("phone version")).unwrap();
    }
    sync_both_ways(&f);

    let mut va = Vault::open(f.a.path(), "desktop", PASS).unwrap();
    let vb = Vault::open(f.b.path(), "phone", PASS).unwrap();
    assert_eq!(va.notes(), vb.notes());
    assert_eq!(note(&va, &f.n1).heads.len(), 2);
    assert!(matches!(
        va.edit(&f.n1, None, None, Some("x")),
        Err(Error::Conflict(_))
    ));

    let keep = note(&va, &f.n1)
        .heads
        .iter()
        .find(|h| h.body == "phone version")
        .unwrap()
        .rec_id;
    va.resolve(&f.n1, &keep).unwrap();
    drop(va);

    sync(f.a.path(), f.b.path(), "vault-desktop.log");
    let vb = Vault::open(f.b.path(), "phone", PASS).unwrap();
    assert!(!note(&vb, &f.n1).is_conflict());
    assert_eq!(body(&vb, &f.n1), "phone version");

}

#[test]
fn delete_versus_edit_is_a_conflict_and_a_delete_can_win() {
    let f = fixture();
    {
        let mut v = Vault::open(f.a.path(), "desktop", PASS).unwrap();
        v.delete(&f.n1).unwrap();
    }
    {
        let mut v = Vault::open(f.b.path(), "phone", PASS).unwrap();
        v.edit(&f.n1, None, None, Some("edited on phone")).unwrap();
    }
    sync_both_ways(&f);

    let mut va = Vault::open(f.a.path(), "desktop", PASS).unwrap();
    assert!(note(&va, &f.n1).is_conflict());
    let deleted = note(&va, &f.n1)
        .heads
        .iter()
        .find(|h| h.deleted)
        .unwrap()
        .rec_id;
    va.resolve(&f.n1, &deleted).unwrap();
    assert!(note(&va, &f.n1).is_deleted());
}

#[test]
fn a_delete_syncs_to_the_other_device() {
    let f = fixture();
    {
        let mut v = Vault::open(f.a.path(), "desktop", PASS).unwrap();
        v.delete(&f.n2).unwrap();
    }
    sync(f.a.path(), f.b.path(), "vault-desktop.log");
    let vb = Vault::open(f.b.path(), "phone", PASS).unwrap();
    assert!(note(&vb, &f.n2).is_deleted());
    assert!(!note(&vb, &f.n1).is_deleted());
}

#[test]
fn an_exported_file_restores_on_a_fresh_device() {
    let f = fixture();
    let backup = f.a.path().join("backup.snv");
    {
        let v = Vault::open(f.a.path(), "desktop", PASS).unwrap();
        assert_eq!(v.export(&backup).unwrap(), 2);
    }

    let fresh = TempDir::new();
    fs::copy(&backup, fresh.path().join("vault-restored.log")).unwrap();
    let mut v = Vault::open(fresh.path(), "newphone", PASS).unwrap();
    assert_eq!(body(&v, &f.n1), "base one");
    assert_eq!(body(&v, &f.n2), "base two");
    assert_eq!(v.import(&backup).unwrap(), 0);
}
