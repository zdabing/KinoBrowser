use crate::error::CoreError;
use aes::Aes128;
use cbc::Decryptor;
use cipher::{block_padding::Pkcs7, BlockDecryptMut, KeyIvInit};

type Aes128CbcDec = Decryptor<Aes128>;

fn parse_iv(iv_hex: Option<&str>, media_sequence: i64) -> Result<[u8; 16], CoreError> {
    if let Some(raw) = iv_hex {
        let cleaned = raw
            .trim()
            .strip_prefix("0x")
            .or_else(|| raw.trim().strip_prefix("0X"))
            .unwrap_or(raw.trim());
        let padded = if cleaned.len() < 32 {
            format!("{:0>32}", cleaned)
        } else {
            cleaned.to_string()
        };
        if padded.len() != 32 {
            return Err(CoreError::CryptoError {
                detail: format!("Invalid AES-128 IV hex length: {}", raw),
            });
        }
        let mut iv = [0u8; 16];
        for i in 0..16 {
            let byte_str = &padded[i * 2..i * 2 + 2];
            iv[i] = u8::from_str_radix(byte_str, 16).map_err(|_| CoreError::CryptoError {
                detail: format!("Invalid AES-128 IV hex character in: {}", raw),
            })?;
        }
        return Ok(iv);
    }

    let mut iv = [0u8; 16];
    let seq_bytes = (media_sequence.max(0) as u64).to_be_bytes();
    iv[8..16].copy_from_slice(&seq_bytes);
    Ok(iv)
}

pub fn decrypt_aes128_cbc_internal(
    ciphertext: &[u8],
    key: &[u8],
    iv_hex: Option<&str>,
    media_sequence: i64,
) -> Result<Vec<u8>, CoreError> {
    if key.len() != 16 {
        return Err(CoreError::CryptoError {
            detail: format!("AES-128 key must be 16 bytes, got {}", key.len()),
        });
    }
    if ciphertext.is_empty() {
        return Ok(Vec::new());
    }
    let iv = parse_iv(iv_hex, media_sequence)?;
    let mut buf = ciphertext.to_vec();
    let dec = Aes128CbcDec::new_from_slices(key, &iv).map_err(|e| CoreError::CryptoError {
        detail: format!("AES init failed: {}", e),
    })?;
    let plain = dec
        .decrypt_padded_mut::<Pkcs7>(&mut buf)
        .map_err(|e| CoreError::CryptoError {
            detail: format!("AES-128 PKCS7 decrypt failed: {}", e),
        })?;
    Ok(plain.to_vec())
}
