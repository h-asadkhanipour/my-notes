//! A vault folder: one append-only log per device, merged in memory.

use std::collections::BTreeSet;
use std::fs::{self, File, OpenOptions};
use std::io::{self, Write};
use std::path::{Path, PathBuf};

use crate::crypto::{self, KdfParams, SecretKey, SALT_LEN};
use crate::error::{Error, Result};
use crate::format::{self, Problem, HEADER_LEN};
use crate::merge::{merge, Note};
use crate::record::{id_to_hex, match_prefix, Id, Record};

const FILE_PREFIX: &str = "vault-";
const FILE_SUFFIX: &str = ".log";

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FileProblem {
    pub file: String,
    pub problem: Problem,
}

pub struct Vault {
    dir: PathBuf,
    own_path: PathBuf,
    key: SecretKey,
    header: Vec<u8>,
    records: Vec<Record>,
    notes: Vec<Note>,
    problems: Vec<FileProblem>,
    write_blocked: bool,
}

fn validate_device(name: &str) -> Result<()> {
    let ok = !name.is_empty()
        && name.len() <= 32
        && name
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_');
    if ok {
        Ok(())
    } else {
        Err(Error::InvalidInput(
            "device name must be 1-32 characters of a-z, A-Z, 0-9, - or _",
        ))
    }
}

fn device_path(dir: &Path, device: &str) -> PathBuf {
    dir.join(format!("{FILE_PREFIX}{device}{FILE_SUFFIX}"))
}

fn list_vault_files(dir: &Path) -> Result<Vec<PathBuf>> {
    let mut files = Vec::new();
    for entry in fs::read_dir(dir)? {
        let entry = entry?;
        let os_name = entry.file_name();
        let Some(name) = os_name.to_str() else {
            continue;
        };
        if name.starts_with(FILE_PREFIX) && name.ends_with(FILE_SUFFIX) && entry.file_type()?.is_file()
        {
            files.push(entry.path());
        }
    }
    files.sort();
    Ok(files)
}

/// Creates a file that must not exist yet, readable by the owner only.
fn create_new_private(path: &Path) -> Result<File> {
    let mut opts = OpenOptions::new();
    opts.write(true).create_new(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        opts.mode(0o600);
    }
    match opts.open(path) {
        Ok(f) => Ok(f),
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {
            Err(Error::AlreadyExists(path.display().to_string()))
        }
        Err(e) => Err(e.into()),
    }
}

impl Vault {
    /// Creates a new vault with this device's first (empty) log file.
    pub fn create(dir: &Path, device: &str, passphrase: &[u8], kdf: KdfParams) -> Result<Vault> {
        validate_device(device)?;
        if passphrase.is_empty() {
            return Err(Error::InvalidInput("passphrase must not be empty"));
        }
        fs::create_dir_all(dir)?;
        if !list_vault_files(dir)?.is_empty() {
            return Err(Error::AlreadyExists(dir.display().to_string()));
        }
        let salt: [u8; SALT_LEN] = crypto::random_bytes()?;
        let key = crypto::derive_key(passphrase, &salt, kdf)?;
        let header = format::encode_header(kdf, &salt, &key)?;
        let own_path = device_path(dir, device);
        let mut file = create_new_private(&own_path)?;
        file.write_all(&header)?;
        file.sync_all()?;
        Ok(Vault {
            dir: dir.to_path_buf(),
            own_path,
            key,
            header,
            records: Vec::new(),
            notes: Vec::new(),
            problems: Vec::new(),
            write_blocked: false,
        })
    }

    /// Opens a vault folder as `device`, merging every device's log.
    /// If this device has no log yet, one is created with the vault's header.
    pub fn open(dir: &Path, device: &str, passphrase: &[u8]) -> Result<Vault> {
        validate_device(device)?;
        let files = list_vault_files(dir)?;
        if files.is_empty() {
            return Err(Error::NotFound(format!(
                "no vault files in {}",
                dir.display()
            )));
        }
        // Take the header from this device's own file if it exists, otherwise from
        // the first file with a readable header, so that a damaged or foreign file
        // which sorts first cannot lock us out of the vault.
        let own = device_path(dir, device);
        let mut candidates: Vec<&PathBuf> = files.iter().filter(|p| **p == own).collect();
        candidates.extend(files.iter().filter(|p| **p != own));
        let mut found = None;
        let mut first_error = None;
        for path in candidates {
            match format::parse_header(&fs::read(path)?) {
                Ok(parsed) => {
                    found = Some(parsed);
                    break;
                }
                Err(e) => {
                    first_error.get_or_insert(e);
                }
            }
        }
        let Some(parsed) = found else {
            return Err(first_error.unwrap_or(Error::BadHeader("no readable vault header")));
        };
        let key = crypto::derive_key(passphrase, &parsed.salt, parsed.kdf)?;
        format::verify_key(&parsed, &key)?;
        let header = parsed.raw;

        let own_path = device_path(dir, device);
        if !own_path.exists() {
            let mut file = create_new_private(&own_path)?;
            file.write_all(&header)?;
            file.sync_all()?;
        }

        let mut vault = Vault {
            dir: dir.to_path_buf(),
            own_path,
            key,
            header,
            records: Vec::new(),
            notes: Vec::new(),
            problems: Vec::new(),
            write_blocked: false,
        };
        vault.reload()?;
        Ok(vault)
    }

    fn reload(&mut self) -> Result<()> {
        let mut records = Vec::new();
        let mut problems = Vec::new();
        self.write_blocked = false;

        for path in list_vault_files(&self.dir)? {
            let name = path
                .file_name()
                .map(|n| n.to_string_lossy().into_owned())
                .unwrap_or_default();
            let bytes = fs::read(&path)?;
            if bytes.len() < HEADER_LEN || bytes[..HEADER_LEN] != self.header[..] {
                if path == self.own_path {
                    return Err(Error::BadHeader(
                        "this device's vault file has a damaged header",
                    ));
                }
                problems.push(FileProblem {
                    file: name,
                    problem: Problem::HeaderMismatch,
                });
                continue;
            }
            let body = &bytes[HEADER_LEN..];
            let result = format::read_records(&self.header, &self.key, body);

            if path == self.own_path {
                // We are the only writer of this file, so a cut-off last frame is
                // ours: remove it so that later appends stay readable.
                if let Some(at) = result.torn_tail_at {
                    let file = OpenOptions::new().write(true).open(&path)?;
                    file.set_len((HEADER_LEN + at) as u64)?;
                    file.sync_all()?;
                }
                self.write_blocked = result
                    .problems
                    .iter()
                    .any(|p| matches!(p, Problem::BadFraming { .. }));
            }

            for problem in result.problems {
                problems.push(FileProblem {
                    file: name.clone(),
                    problem,
                });
            }
            records.extend(result.records);
        }

        self.notes = merge(&records);
        self.records = records;
        self.problems = problems;
        Ok(())
    }

    pub fn notes(&self) -> &[Note] {
        &self.notes
    }

    pub fn problems(&self) -> &[FileProblem] {
        &self.problems
    }

    pub fn note(&self, note_id: &Id) -> Result<&Note> {
        self.notes
            .iter()
            .find(|n| &n.note_id == note_id)
            .ok_or_else(|| Error::NotFound(id_to_hex(note_id)))
    }

    pub fn find_note(&self, prefix: &str) -> Result<Id> {
        match_prefix(self.notes.iter().map(|n| n.note_id), prefix)
    }

    pub fn find_version(&self, note_id: &Id, prefix: &str) -> Result<Id> {
        let note = self.note(note_id)?;
        match_prefix(note.heads.iter().map(|h| h.rec_id), prefix)
    }

    fn append(&mut self, rec: Record) -> Result<()> {
        if self.write_blocked {
            return Err(Error::DamagedOwnFile);
        }
        let frame = format::encode_record(&self.header, &self.key, &rec)?;
        let mut file = OpenOptions::new().append(true).open(&self.own_path)?;
        if let Err(e) = file.write_all(&frame).and_then(|()| file.sync_all()) {
            // A partial frame may be on disk; stop writing until the next open repairs it.
            self.write_blocked = true;
            return Err(e.into());
        }
        self.records.push(rec);
        self.notes = merge(&self.records);
        Ok(())
    }

    /// The only version of a live note. Fails for conflicts and deleted notes.
    fn single_head(&self, note_id: &Id) -> Result<Record> {
        let note = self.note(note_id)?;
        match note.heads.as_slice() {
            [head] if !head.deleted => Ok(head.clone()),
            [_] => Err(Error::NotFound(format!("{} (deleted)", id_to_hex(note_id)))),
            _ => Err(Error::Conflict(id_to_hex(note_id))),
        }
    }

    pub fn add(&mut self, category: &str, title: &str, body: &str) -> Result<Id> {
        let rec = Record {
            rec_id: crypto::random_bytes()?,
            note_id: crypto::random_bytes()?,
            parents: Vec::new(),
            counter: 1,
            deleted: false,
            category: category.to_owned(),
            title: title.to_owned(),
            body: body.to_owned(),
        };
        let note_id = rec.note_id;
        self.append(rec)?;
        Ok(note_id)
    }

    /// Writes a new version. Fields that are `None` keep their current value.
    pub fn edit(
        &mut self,
        note_id: &Id,
        category: Option<&str>,
        title: Option<&str>,
        body: Option<&str>,
    ) -> Result<()> {
        let head = self.single_head(note_id)?;
        let rec = Record {
            rec_id: crypto::random_bytes()?,
            note_id: *note_id,
            parents: vec![head.rec_id],
            counter: head.counter.saturating_add(1),
            deleted: false,
            category: category.map_or_else(|| head.category.clone(), str::to_owned),
            title: title.map_or_else(|| head.title.clone(), str::to_owned),
            body: body.map_or_else(|| head.body.clone(), str::to_owned),
        };
        self.append(rec)
    }

    /// Deletes are records too, so they sync like edits.
    pub fn delete(&mut self, note_id: &Id) -> Result<()> {
        let head = self.single_head(note_id)?;
        let rec = Record {
            rec_id: crypto::random_bytes()?,
            note_id: *note_id,
            parents: vec![head.rec_id],
            counter: head.counter.saturating_add(1),
            deleted: true,
            category: String::new(),
            title: String::new(),
            body: String::new(),
        };
        self.append(rec)
    }

    /// Settles a conflict: a new version, replacing all current heads, with the
    /// content (and deleted flag) of the chosen head.
    pub fn resolve(&mut self, note_id: &Id, chosen: &Id) -> Result<()> {
        let rec = {
            let note = self.note(note_id)?;
            if note.heads.len() < 2 {
                return Err(Error::InvalidInput("note has no conflict"));
            }
            let chosen_rec = note
                .heads
                .iter()
                .find(|h| &h.rec_id == chosen)
                .ok_or_else(|| Error::NotFound(id_to_hex(chosen)))?;
            let counter = note
                .heads
                .iter()
                .map(|h| h.counter)
                .max()
                .unwrap_or(0)
                .saturating_add(1);
            Record {
                rec_id: crypto::random_bytes()?,
                note_id: *note_id,
                parents: note.heads.iter().map(|h| h.rec_id).collect(),
                counter,
                deleted: chosen_rec.deleted,
                category: chosen_rec.category.clone(),
                title: chosen_rec.title.clone(),
                body: chosen_rec.body.clone(),
            }
        };
        self.append(rec)
    }

    /// Writes all current versions of all notes (conflicts and deletes included)
    /// into one new portable file. Returns the number of records written.
    pub fn export(&self, path: &Path) -> Result<usize> {
        let mut file = create_new_private(path)?;
        let mut data = self.header.clone();
        let mut count = 0usize;
        for note in &self.notes {
            for head in &note.heads {
                data.extend_from_slice(&format::encode_record(&self.header, &self.key, head)?);
                count += 1;
            }
        }
        file.write_all(&data)?;
        file.sync_all()?;
        Ok(count)
    }

    /// Adds the records of an exported (or copied) vault file that this vault does
    /// not have yet. The file must belong to the same vault. Returns how many were added.
    pub fn import(&mut self, path: &Path) -> Result<usize> {
        let bytes = fs::read(path)?;
        if bytes.len() < HEADER_LEN || bytes[..HEADER_LEN] != self.header[..] {
            return Err(Error::BadHeader("file belongs to a different vault"));
        }
        let result = format::read_records(&self.header, &self.key, &bytes[HEADER_LEN..]);
        let mut known: BTreeSet<Id> = self.records.iter().map(|r| r.rec_id).collect();
        let mut added = 0usize;
        for rec in result.records {
            if !known.insert(rec.rec_id) {
                continue;
            }
            self.append(rec)?;
            added += 1;
        }
        Ok(added)
    }

}
