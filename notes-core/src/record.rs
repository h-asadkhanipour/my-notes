//! One version of one note, and its plaintext encoding.

use std::fmt;

use zeroize::{Zeroize, Zeroizing};

use crate::crypto::Secret;
use crate::error::{Error, Result};

pub type Id = [u8; 16];

pub fn id_to_hex(id: &Id) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut s = String::with_capacity(32);
    for &b in id {
        s.push(char::from(HEX[usize::from(b >> 4)]));
        s.push(char::from(HEX[usize::from(b & 0x0f)]));
    }
    s
}

/// Finds the single id whose hex form starts with `prefix` (at least 4 hex characters).
pub fn match_prefix(ids: impl Iterator<Item = Id>, prefix: &str) -> Result<Id> {
    let prefix = prefix.to_ascii_lowercase();
    if prefix.len() < 4 || !prefix.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(Error::InvalidInput("id must be at least 4 hex characters"));
    }
    let mut found: Option<Id> = None;
    for id in ids {
        if id_to_hex(&id).starts_with(&prefix) {
            if found.is_some() {
                return Err(Error::Ambiguous(prefix));
            }
            found = Some(id);
        }
    }
    found.ok_or(Error::NotFound(prefix))
}

#[derive(Clone, PartialEq, Eq)]
pub struct Record {
    /// Random id of this version.
    pub rec_id: Id,
    /// Random id of the note this version belongs to.
    pub note_id: Id,
    /// Versions this one replaces. Empty for the first version of a note.
    pub parents: Vec<Id>,
    /// 1 for a new note, otherwise max(parent counters) + 1.
    pub counter: u64,
    pub deleted: bool,
    pub category: String,
    pub title: String,
    pub body: String,
}

impl Drop for Record {
    fn drop(&mut self) {
        self.category.zeroize();
        self.title.zeroize();
        self.body.zeroize();
    }
}

// Never print note text: a stray debug print must not leak secrets.
impl fmt::Debug for Record {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Record")
            .field("rec_id", &id_to_hex(&self.rec_id))
            .field("note_id", &id_to_hex(&self.note_id))
            .field("counter", &self.counter)
            .field("deleted", &self.deleted)
            .finish_non_exhaustive()
    }
}

fn put_string(out: &mut Vec<u8>, s: &str) -> Result<()> {
    let len = u32::try_from(s.len()).map_err(|_| Error::InvalidInput("text too long"))?;
    out.extend_from_slice(&len.to_le_bytes());
    out.extend_from_slice(s.as_bytes());
    Ok(())
}

struct Reader<'a> {
    buf: &'a [u8],
}

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> Result<&'a [u8]> {
        if self.buf.len() < n {
            return Err(Error::BadRecord("unexpected end of record"));
        }
        let (head, tail) = self.buf.split_at(n);
        self.buf = tail;
        Ok(head)
    }

    fn id(&mut self) -> Result<Id> {
        let mut out = [0u8; 16];
        out.copy_from_slice(self.take(16)?);
        Ok(out)
    }

    fn u8(&mut self) -> Result<u8> {
        Ok(self.take(1)?[0])
    }

    fn u32(&mut self) -> Result<u32> {
        let mut b = [0u8; 4];
        b.copy_from_slice(self.take(4)?);
        Ok(u32::from_le_bytes(b))
    }

    fn u64(&mut self) -> Result<u64> {
        let mut b = [0u8; 8];
        b.copy_from_slice(self.take(8)?);
        Ok(u64::from_le_bytes(b))
    }

    fn string(&mut self) -> Result<String> {
        let len = self.u32()? as usize;
        let bytes = self.take(len)?;
        String::from_utf8(bytes.to_vec()).map_err(|_| Error::BadRecord("invalid utf-8"))
    }

}

impl Record {
    /// Plaintext encoding, see FORMAT.md.
    pub fn encode(&self) -> Result<Secret> {
        let parent_count = u8::try_from(self.parents.len())
            .map_err(|_| Error::InvalidInput("too many parents"))?;
        let mut out = Zeroizing::new(Vec::with_capacity(
            64 + 16 * self.parents.len() + self.category.len() + self.title.len() + self.body.len(),
        ));
        out.extend_from_slice(&self.rec_id);
        out.extend_from_slice(&self.note_id);
        out.push(parent_count);
        for p in &self.parents {
            out.extend_from_slice(p);
        }
        out.extend_from_slice(&self.counter.to_le_bytes());
        out.push(u8::from(self.deleted));
        put_string(&mut out, &self.category)?;
        put_string(&mut out, &self.title)?;
        put_string(&mut out, &self.body)?;
        Ok(out)
    }

    pub fn decode(bytes: &[u8]) -> Result<Record> {
        let mut r = Reader { buf: bytes };
        let rec_id = r.id()?;
        let note_id = r.id()?;
        let parent_count = r.u8()?;
        let mut parents = Vec::with_capacity(usize::from(parent_count));
        for _ in 0..parent_count {
            parents.push(r.id()?);
        }
        let counter = r.u64()?;
        let deleted = match r.u8()? {
            0 => false,
            1 => true,
            _ => return Err(Error::BadRecord("invalid deleted flag")),
        };
        let category = r.string()?;
        let title = r.string()?;
        let body = r.string()?;
        if !r.buf.is_empty() {
            return Err(Error::BadRecord("trailing bytes"));
        }
        Ok(Record {
            rec_id,
            note_id,
            parents,
            counter,
            deleted,
            category,
            title,
            body,
        })
    }

}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample() -> Record {
        Record {
            rec_id: [1; 16],
            note_id: [2; 16],
            parents: vec![[3; 16], [4; 16]],
            counter: 7,
            deleted: false,
            category: "cards".into(),
            title: "کارت".into(),
            body: "سلام\nدنیا".into(),
        }
    }

    #[test]
    fn encode_then_decode_round_trips() {
        let r = sample();
        let enc = r.encode().unwrap();
        assert_eq!(Record::decode(&enc).unwrap(), r);
    }

    #[test]
    fn every_truncation_is_rejected() {
        let enc = sample().encode().unwrap();
        for n in 0..enc.len() {
            assert!(Record::decode(&enc[..n]).is_err(), "prefix {n} accepted");
        }
    }

    #[test]
    fn trailing_bytes_are_rejected() {
        let mut enc = sample().encode().unwrap().to_vec();
        enc.push(0);
        assert!(Record::decode(&enc).is_err());
    }

    #[test]
    fn debug_output_hides_text() {
        let shown = format!("{:?}", sample());
        assert!(!shown.contains("سلام"));
        assert!(!shown.contains("cards"));
    }

    #[test]
    fn prefix_matching() {
        let a: Id = [0xab; 16];
        let b: Id = [0xcd; 16];
        assert_eq!(match_prefix([a, b].into_iter(), "ABAB").unwrap(), a);
        assert!(match_prefix([a, b].into_iter(), "ab").is_err());
        assert!(match_prefix([a, b].into_iter(), "ffff").is_err());
        assert!(matches!(
            match_prefix([a, a].into_iter(), "abab"),
            Err(Error::Ambiguous(_))
        ));
    }

}
