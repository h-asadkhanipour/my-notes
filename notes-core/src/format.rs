//! Header and frame layout of a vault file, see FORMAT.md.

use std::fmt;

use crate::crypto::{self, KdfParams, KEY_LEN, NONCE_LEN, SALT_LEN, TAG_LEN};
use crate::error::{Error, Result};
use crate::record::Record;

pub const MAGIC: [u8; 8] = *b"SNVAULT\0";
pub const FORMAT_VERSION: u16 = 1;
/// Bytes of the header that carry parameters (authenticated by the key check).
pub const PARAMS_LEN: usize = 8 + 2 + 4 + 4 + 4 + SALT_LEN;
pub const KEYCHECK_PLAIN: &[u8; 16] = b"SNVAULT-KEYCHECK";
pub const KEYCHECK_LEN: usize = NONCE_LEN + KEYCHECK_PLAIN.len() + TAG_LEN;
pub const HEADER_LEN: usize = PARAMS_LEN + KEYCHECK_LEN;
pub const MAX_RECORD_LEN: u32 = 16 * 1024 * 1024;

const MAX_M_COST_KIB: u32 = 4 * 1024 * 1024;
const MAX_T_COST: u32 = 64;
const MAX_PARALLELISM: u32 = 16;

pub struct ParsedHeader {
    pub kdf: KdfParams,
    pub salt: [u8; SALT_LEN],
    /// The exact header bytes. They are the associated data of every record.
    pub raw: Vec<u8>,
}

fn u32_at(b: &[u8], i: usize) -> u32 {
    u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]])
}

pub fn encode_header(
    kdf: KdfParams,
    salt: &[u8; SALT_LEN],
    key: &[u8; KEY_LEN],
) -> Result<Vec<u8>> {
    let mut out = Vec::with_capacity(HEADER_LEN);
    out.extend_from_slice(&MAGIC);
    out.extend_from_slice(&FORMAT_VERSION.to_le_bytes());
    out.extend_from_slice(&kdf.m_cost_kib.to_le_bytes());
    out.extend_from_slice(&kdf.t_cost.to_le_bytes());
    out.extend_from_slice(&kdf.parallelism.to_le_bytes());
    out.extend_from_slice(salt);
    let check = crypto::encrypt(key, &out, KEYCHECK_PLAIN)?;
    out.extend_from_slice(&check);
    if out.len() != HEADER_LEN {
        return Err(Error::BadHeader("internal header length mismatch"));
    }
    Ok(out)
}

pub fn parse_header(bytes: &[u8]) -> Result<ParsedHeader> {
    if bytes.len() < HEADER_LEN {
        return Err(Error::BadHeader("file is shorter than a header"));
    }
    let raw = &bytes[..HEADER_LEN];
    if raw[..8] != MAGIC {
        return Err(Error::BadMagic);
    }
    let version = u16::from_le_bytes([raw[8], raw[9]]);
    if version != FORMAT_VERSION {
        return Err(Error::UnsupportedVersion(version));
    }
    let kdf = KdfParams {
        m_cost_kib: u32_at(raw, 10),
        t_cost: u32_at(raw, 14),
        parallelism: u32_at(raw, 18),
    };
    if kdf.m_cost_kib > MAX_M_COST_KIB
        || kdf.t_cost > MAX_T_COST
        || kdf.parallelism > MAX_PARALLELISM
    {
        return Err(Error::BadHeader("key derivation parameters out of range"));
    }
    let mut salt = [0u8; SALT_LEN];
    salt.copy_from_slice(&raw[22..22 + SALT_LEN]);
    Ok(ParsedHeader {
        kdf,
        salt,
        raw: raw.to_vec(),
    })
}

/// Checks the key against the header. A wrong passphrase is reported as such.
pub fn verify_key(header: &ParsedHeader, key: &[u8; KEY_LEN]) -> Result<()> {
    let aad = &header.raw[..PARAMS_LEN];
    let check = &header.raw[PARAMS_LEN..];
    match crypto::decrypt(key, aad, check) {
        Ok(plain) if plain.as_slice() == KEYCHECK_PLAIN.as_slice() => Ok(()),
        _ => Err(Error::WrongPassphrase),
    }
}

/// One frame: `u32 length || nonce || ciphertext || tag`.
pub fn encode_record(header_raw: &[u8], key: &[u8; KEY_LEN], rec: &Record) -> Result<Vec<u8>> {
    let plain = rec.encode()?;
    let blob = crypto::encrypt(key, header_raw, &plain)?;
    let len = u32::try_from(blob.len()).map_err(|_| Error::BadRecord("record too large"))?;
    if len > MAX_RECORD_LEN {
        return Err(Error::BadRecord("record too large"));
    }
    let mut out = Vec::with_capacity(4 + blob.len());
    out.extend_from_slice(&len.to_le_bytes());
    out.extend_from_slice(&blob);
    Ok(out)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Problem {
    /// A frame failed authentication or held an invalid record. It was skipped.
    CorruptRecord { index: usize },
    /// The file ends inside a frame. Earlier records were read.
    TruncatedTail { bytes: usize },
    /// A frame length is out of range. Later records of this file were not read.
    BadFraming { offset: usize },
    /// The file header differs from the vault's header. The file was ignored.
    HeaderMismatch,
}

impl fmt::Display for Problem {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Problem::CorruptRecord { index } => write!(
                f,
                "record #{index} failed authentication or is malformed and was skipped"
            ),
            Problem::TruncatedTail { bytes } => write!(
                f,
                "file ends with an incomplete record ({bytes} bytes); earlier records were read"
            ),
            Problem::BadFraming { offset } => write!(
                f,
                "unreadable record length at byte {offset}; later records of this file were not read"
            ),
            Problem::HeaderMismatch => {
                f.write_str("header differs from the vault's header; file ignored")
            }
        }
    }
}

pub struct ReadResult {
    pub records: Vec<Record>,
    pub problems: Vec<Problem>,
    /// Offset in the record area where an incomplete final frame starts.
    pub torn_tail_at: Option<usize>,
}

/// Reads every frame of the record area (the bytes after the header).
pub fn read_records(header_raw: &[u8], key: &[u8; KEY_LEN], body: &[u8]) -> ReadResult {
    let mut records = Vec::new();
    let mut problems = Vec::new();
    let mut torn_tail_at = None;
    let mut pos = 0usize;
    let mut index = 0usize;

    while pos < body.len() {
        let remaining = body.len() - pos;
        if remaining < 4 {
            problems.push(Problem::TruncatedTail { bytes: remaining });
            torn_tail_at = Some(pos);
            break;
        }
        let frame_len = u32::from_le_bytes([body[pos], body[pos + 1], body[pos + 2], body[pos + 3]]);
        if frame_len > MAX_RECORD_LEN || (frame_len as usize) < NONCE_LEN + TAG_LEN {
            problems.push(Problem::BadFraming { offset: pos });
            break;
        }
        let len = frame_len as usize;
        if remaining - 4 < len {
            problems.push(Problem::TruncatedTail { bytes: remaining });
            torn_tail_at = Some(pos);
            break;
        }
        let blob = &body[pos + 4..pos + 4 + len];
        match crypto::decrypt(key, header_raw, blob).and_then(|plain| Record::decode(&plain)) {
            Ok(rec) => records.push(rec),
            Err(_) => problems.push(Problem::CorruptRecord { index }),
        }
        pos += 4 + len;
        index += 1;
    }

    ReadResult {
        records,
        problems,
        torn_tail_at,
    }

}
