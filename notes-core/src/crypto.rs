//! Key derivation (Argon2id) and authenticated encryption (XChaCha20-Poly1305).

use argon2::{Algorithm, Argon2, Params, Version};
use chacha20poly1305::aead::{Aead, KeyInit, Payload};
use chacha20poly1305::{Key, XChaCha20Poly1305, XNonce};
use zeroize::Zeroizing;

use crate::error::{Error, Result};

pub const KEY_LEN: usize = 32;
pub const SALT_LEN: usize = 16;
pub const NONCE_LEN: usize = 24;
pub const TAG_LEN: usize = 16;

/// Decrypted bytes that are wiped from memory when dropped.
pub type Secret = Zeroizing<Vec<u8>>;
/// A derived key that is wiped from memory when dropped.
pub type SecretKey = Zeroizing<[u8; KEY_LEN]>;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct KdfParams {
    pub m_cost_kib: u32,
    pub t_cost: u32,
    pub parallelism: u32,
}

impl KdfParams {
    /// 64 MiB, 3 passes, 1 lane. Slow on purpose.
    pub const DEFAULT: KdfParams = KdfParams {
        m_cost_kib: 65_536,
        t_cost: 3,
        parallelism: 1,
    };
}

pub fn random_bytes<const N: usize>() -> Result<[u8; N]> {
    let mut buf = [0u8; N];
    getrandom::getrandom(&mut buf).map_err(|_| Error::Random)?;
    Ok(buf)
}

/// Derives the vault key. The passphrase is used as raw UTF-8 bytes, never truncated.
pub fn derive_key(
    passphrase: &[u8],
    salt: &[u8; SALT_LEN],
    params: KdfParams,
) -> Result<SecretKey> {
    let p = Params::new(
        params.m_cost_kib,
        params.t_cost,
        params.parallelism,
        Some(KEY_LEN),
    )
    .map_err(|e| Error::Kdf(e.to_string()))?;
    let argon = Argon2::new(Algorithm::Argon2id, Version::V0x13, p);
    let mut key = Zeroizing::new([0u8; KEY_LEN]);
    argon
        .hash_password_into(passphrase, salt, &mut key[..])
        .map_err(|e| Error::Kdf(e.to_string()))?;
    Ok(key)
}

/// Returns `nonce || ciphertext || tag`.
pub fn encrypt(key: &[u8; KEY_LEN], aad: &[u8], plaintext: &[u8]) -> Result<Vec<u8>> {
    let nonce_bytes: [u8; NONCE_LEN] = random_bytes()?;
    let cipher = XChaCha20Poly1305::new(Key::from_slice(key));
    let ct = cipher
        .encrypt(
            XNonce::from_slice(&nonce_bytes),
            Payload {
                msg: plaintext,
                aad,
            },
        )
        .map_err(|_| Error::Crypto("encryption failed"))?;
    let mut out = Vec::with_capacity(NONCE_LEN + ct.len());
    out.extend_from_slice(&nonce_bytes);
    out.extend_from_slice(&ct);
    Ok(out)
}

/// Inverse of [`encrypt`]. Fails if the key, the associated data or any byte is wrong.
pub fn decrypt(key: &[u8; KEY_LEN], aad: &[u8], blob: &[u8]) -> Result<Secret> {
    if blob.len() < NONCE_LEN + TAG_LEN {
        return Err(Error::Crypto("ciphertext too short"));
    }
    let (nonce, ct) = blob.split_at(NONCE_LEN);
    let cipher = XChaCha20Poly1305::new(Key::from_slice(key));
    let plain = cipher
        .decrypt(XNonce::from_slice(nonce), Payload { msg: ct, aad })
        .map_err(|_| Error::Crypto("authentication failed"))?;
    Ok(Zeroizing::new(plain))
}

#[cfg(test)]
mod tests {
    use super::*;

    const FAST: KdfParams = KdfParams {
        m_cost_kib: 8,
        t_cost: 1,
        parallelism: 1,
    };

    #[test]
    fn encrypt_then_decrypt_round_trips() {
        let key = [7u8; KEY_LEN];
        let blob = encrypt(&key, b"aad", b"hello").unwrap();
        let plain = decrypt(&key, b"aad", &blob).unwrap();
        assert_eq!(plain.as_slice(), b"hello");
    }

    #[test]
    fn wrong_key_fails() {
        let blob = encrypt(&[7u8; KEY_LEN], b"aad", b"hello").unwrap();
        assert!(decrypt(&[8u8; KEY_LEN], b"aad", &blob).is_err());
    }

    #[test]
    fn wrong_associated_data_fails() {
        let key = [7u8; KEY_LEN];
        let blob = encrypt(&key, b"aad", b"hello").unwrap();
        assert!(decrypt(&key, b"other", &blob).is_err());
    }

    #[test]
    fn every_flipped_byte_is_detected() {
        let key = [7u8; KEY_LEN];
        let blob = encrypt(&key, b"aad", b"hello world").unwrap();
        for i in 0..blob.len() {
            let mut bad = blob.clone();
            bad[i] ^= 1;
            assert!(decrypt(&key, b"aad", &bad).is_err(), "byte {i} not detected");
        }
    }

    #[test]
    fn nonces_are_fresh() {
        let key = [7u8; KEY_LEN];
        let a = encrypt(&key, b"", b"same").unwrap();
        let b = encrypt(&key, b"", b"same").unwrap();
        assert_ne!(a, b);
    }

    #[test]
    fn key_depends_on_salt_and_every_passphrase_byte() {
        let a = derive_key(b"pw", &[1u8; SALT_LEN], FAST).unwrap();
        let b = derive_key(b"pw", &[1u8; SALT_LEN], FAST).unwrap();
        let c = derive_key(b"pw", &[2u8; SALT_LEN], FAST).unwrap();
        assert_eq!(*a, *b);
        assert_ne!(*a, *c);

        let p1 = derive_key("پسورد۱".as_bytes(), &[1u8; SALT_LEN], FAST).unwrap();
        let p2 = derive_key("پسورد۲".as_bytes(), &[1u8; SALT_LEN], FAST).unwrap();
        assert_ne!(*p1, *p2);
    }

    #[test]
    fn random_bytes_differ() {
        let a: [u8; 16] = random_bytes().unwrap();
        let b: [u8; 16] = random_bytes().unwrap();
        assert_ne!(a, b);
    }

}
