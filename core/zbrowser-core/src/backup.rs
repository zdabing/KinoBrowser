use crate::error::CoreError;
use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Nonce};
use pbkdf2::pbkdf2_hmac;
use rand::RngCore;
use sha2::Sha256;

const MAGIC: &[u8; 4] = b"ZBK1";
const SALT_LEN: usize = 16;
const NONCE_LEN: usize = 12;
const PBKDF2_ROUNDS: u32 = 100_000;

pub fn encrypt_backup_internal(plaintext_json: &str, passphrase: &str) -> Result<Vec<u8>, CoreError> {
    if passphrase.trim().is_empty() {
        return Err(CoreError::CryptoError {
            detail: "Backup passphrase cannot be empty".to_string(),
        });
    }

    let mut salt = [0u8; SALT_LEN];
    let mut nonce_bytes = [0u8; NONCE_LEN];
    rand::thread_rng().fill_bytes(&mut salt);
    rand::thread_rng().fill_bytes(&mut nonce_bytes);

    let mut key = [0u8; 32];
    pbkdf2_hmac::<Sha256>(passphrase.as_bytes(), &salt, PBKDF2_ROUNDS, &mut key);

    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|e| CoreError::CryptoError {
        detail: format!("AES-256-GCM key init failed: {e}"),
    })?;
    let ciphertext = cipher
        .encrypt(Nonce::from_slice(&nonce_bytes), plaintext_json.as_bytes())
        .map_err(|e| CoreError::CryptoError {
            detail: format!("Backup encryption failed: {e}"),
        })?;

    let mut out = Vec::with_capacity(MAGIC.len() + SALT_LEN + NONCE_LEN + ciphertext.len());
    out.extend_from_slice(MAGIC);
    out.extend_from_slice(&salt);
    out.extend_from_slice(&nonce_bytes);
    out.extend_from_slice(&ciphertext);
    Ok(out)
}

pub fn decrypt_backup_internal(encrypted: &[u8], passphrase: &str) -> Result<String, CoreError> {
    if passphrase.trim().is_empty() {
        return Err(CoreError::CryptoError {
            detail: "Backup passphrase cannot be empty".to_string(),
        });
    }
    let header_len = MAGIC.len() + SALT_LEN + NONCE_LEN;
    if encrypted.len() <= header_len || &encrypted[..4] != MAGIC {
        return Err(CoreError::CryptoError {
            detail: "Invalid ZBrowser backup header".to_string(),
        });
    }

    let salt = &encrypted[4..4 + SALT_LEN];
    let nonce_bytes = &encrypted[4 + SALT_LEN..header_len];
    let ciphertext = &encrypted[header_len..];

    let mut key = [0u8; 32];
    pbkdf2_hmac::<Sha256>(passphrase.as_bytes(), salt, PBKDF2_ROUNDS, &mut key);

    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|e| CoreError::CryptoError {
        detail: format!("AES-256-GCM key init failed: {e}"),
    })?;
    let plain = cipher
        .decrypt(Nonce::from_slice(nonce_bytes), ciphertext)
        .map_err(|_| CoreError::CryptoError {
            detail: "Wrong passphrase or corrupted backup file".to_string(),
        })?;

    String::from_utf8(plain).map_err(|e| CoreError::CryptoError {
        detail: format!("Decoded backup is not valid UTF-8: {e}"),
    })
}
