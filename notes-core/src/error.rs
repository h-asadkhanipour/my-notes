use std::fmt;
use std::io;

#[derive(Debug)]
pub enum Error {
    Io(io::Error),
    Random,
    Kdf(String),
    Crypto(&'static str),
    BadMagic,
    UnsupportedVersion(u16),
    BadHeader(&'static str),
    BadRecord(&'static str),
    WrongPassphrase,
    NotFound(String),
    Ambiguous(String),
    AlreadyExists(String),
    Conflict(String),
    InvalidInput(&'static str),
    DamagedOwnFile,
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Io(e) => write!(f, "i/o error: {e}"),
            Error::Random => f.write_str("the system random number generator failed"),
            Error::Kdf(m) => write!(f, "key derivation failed: {m}"),
            Error::Crypto(m) => write!(f, "crypto error: {m}"),
            Error::BadMagic => f.write_str("not a vault file (wrong magic bytes)"),
            Error::UnsupportedVersion(v) => write!(f, "unsupported vault format version {v}"),
            Error::BadHeader(m) => write!(f, "bad vault header: {m}"),
            Error::BadRecord(m) => write!(f, "bad record: {m}"),
            Error::WrongPassphrase => f.write_str("wrong passphrase"),
            Error::NotFound(w) => write!(f, "not found: {w}"),
            Error::Ambiguous(w) => write!(f, "ambiguous id prefix: {w}"),
            Error::AlreadyExists(w) => write!(f, "already exists: {w}"),
            Error::Conflict(w) => {
                write!(f, "note {w} has conflicting versions; resolve it first")
            }
            Error::InvalidInput(m) => write!(f, "invalid input: {m}"),
            Error::DamagedOwnFile => f.write_str(
                "this device's vault file is damaged, so writing is disabled; \
                 restore it from another device or from a backup",
            ),
        }
    }
}

impl std::error::Error for Error {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            Error::Io(e) => Some(e),
            _ => None,
        }
    }
}

impl From<io::Error> for Error {
    fn from(e: io::Error) -> Self {
        Error::Io(e)
    }
}

pub type Result<T> = std::result::Result<T, Error>;
