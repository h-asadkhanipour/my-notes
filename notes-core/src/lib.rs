//! notes-core: encrypted, append-only, mergeable note vault.
//!
//! The file format is specified in `FORMAT.md` at the repository root.

#![forbid(unsafe_code)]

pub mod crypto;
pub mod error;
pub mod format;
pub mod merge;
pub mod record;
pub mod vault;

pub use error::{Error, Result};
