use std::collections::BTreeMap;
use std::path::Path;
use std::sync::Arc;

use docsuite_core::{Error, Result};
use getrandom::fill;
use lopdf::encryption::crypt_filters::{Aes256CryptFilter, CryptFilter};
use lopdf::{EncryptionState, EncryptionVersion, Permissions};

use crate::info::pdf_info;
use crate::lopdf_map::{io_err, map_err};
use crate::pdf::Pdf;

fn default_permissions() -> Permissions {
    Permissions::PRINTABLE
        | Permissions::COPYABLE
        | Permissions::COPYABLE_FOR_ACCESSIBILITY
        | Permissions::PRINTABLE_IN_HIGH_QUALITY
}

fn resolve_owner_password<'a>(owner: Option<&'a str>, user_password: &'a str) -> &'a str {
    owner.filter(|s| !s.is_empty()).unwrap_or(user_password)
}

fn encryption_state(user_password: &str, owner_password: &str) -> Result<EncryptionState> {
    let mut file_encryption_key = [0u8; 32];
    fill(&mut file_encryption_key).map_err(|e| Error::Pdf(e.to_string()))?;
    let crypt_filter: Arc<dyn CryptFilter> = Arc::new(Aes256CryptFilter);
    let version = EncryptionVersion::V5 {
        encrypt_metadata: true,
        crypt_filters: BTreeMap::from([(b"StdCF".to_vec(), crypt_filter)]),
        file_encryption_key: &file_encryption_key,
        stream_filter: b"StdCF".to_vec(),
        string_filter: b"StdCF".to_vec(),
        owner_password,
        user_password,
        permissions: default_permissions(),
    };
    EncryptionState::try_from(version).map_err(map_err)
}

fn map_decrypt_err(err: lopdf::Error) -> Error {
    match &err {
        lopdf::Error::Decryption(lopdf::encryption::DecryptionError::IncorrectPassword)
        | lopdf::Error::InvalidPassword => {
            return Error::InvalidInput("incorrect pdf password".into());
        }
        lopdf::Error::NotEncrypted => {
            return Error::InvalidInput("pdf is not encrypted".into());
        }
        lopdf::Error::AlreadyEncrypted => {
            return Error::InvalidInput("pdf is already encrypted".into());
        }
        _ => {}
    }
    map_err(err)
}

pub fn offline_protect_pdf(
    input_bytes: &[u8],
    user_password: &str,
    owner_password: Option<&str>,
) -> Result<Vec<u8>> {
    if user_password.is_empty() {
        return Err(Error::InvalidInput(
            "user password must not be empty".into(),
        ));
    }
    let owner = resolve_owner_password(owner_password, user_password);
    let mut pdf = Pdf::load_bytes(input_bytes)?;
    if pdf.document().is_encrypted() {
        return Err(Error::InvalidInput("pdf is already encrypted".into()));
    }
    let state = encryption_state(user_password, owner)?;
    pdf.document_mut().encrypt(&state).map_err(map_err)?;
    let bytes = pdf.to_bytes()?;
    let check = Pdf::load_bytes(&bytes)?;
    if !check.document().is_encrypted() {
        return Err(Error::Pdf("protected pdf is not marked encrypted".into()));
    }
    Ok(bytes)
}

pub fn offline_unlock_pdf(input_bytes: &[u8], password: &str) -> Result<Vec<u8>> {
    let locked = Pdf::load_bytes(input_bytes)?;
    if !locked.document().is_encrypted() {
        return Err(Error::InvalidInput("pdf is not encrypted".into()));
    }
    let doc = lopdf::Document::load_mem_with_options(
        input_bytes,
        lopdf::LoadOptions::with_password(password),
    )
    .map_err(map_decrypt_err)?;
    if doc.is_encrypted() {
        return Err(Error::InvalidInput("incorrect pdf password".into()));
    }
    let mut pdf = Pdf::from_document(doc);
    let bytes = pdf.to_bytes()?;
    let check = Pdf::load_bytes(&bytes)?;
    if check.document().is_encrypted() || pdf_info(&check)?.encrypted {
        return Err(Error::Pdf("unlocked pdf is still marked encrypted".into()));
    }
    Ok(bytes)
}

pub fn protect_pdf_path(
    input: impl AsRef<Path>,
    output: impl AsRef<Path>,
    user_password: &str,
    owner_password: Option<&str>,
) -> Result<()> {
    let bytes = std::fs::read(input).map_err(io_err)?;
    let out = offline_protect_pdf(&bytes, user_password, owner_password)?;
    std::fs::write(output, out).map_err(io_err)
}

pub fn unlock_pdf_path(
    input: impl AsRef<Path>,
    output: impl AsRef<Path>,
    password: &str,
) -> Result<()> {
    let bytes = std::fs::read(input).map_err(io_err)?;
    let out = offline_unlock_pdf(&bytes, password)?;
    std::fs::write(output, out).map_err(io_err)
}

#[cfg(test)]
mod tests {
    use docsuite_core::Error;

    use crate::info::pdf_info;
    use crate::testutil::{extract_page_text, minimal_pdf};

    use super::{offline_protect_pdf, offline_unlock_pdf};

    #[test]
    fn protect_unlock_round_trip() {
        let mut pdf = minimal_pdf(3, None);
        let plain = pdf.to_bytes().unwrap();
        let user_pw = "view-secret";
        let owner_pw = "owner-secret";

        let protected = offline_protect_pdf(&plain, user_pw, Some(owner_pw)).unwrap();
        let locked = crate::Pdf::load_bytes(&protected).unwrap();
        assert!(locked.document().is_encrypted());

        let wrong = offline_unlock_pdf(&protected, "bad-password").unwrap_err();
        assert!(matches!(wrong, Error::InvalidInput(_)));
        assert!(wrong.to_string().to_lowercase().contains("incorrect"));

        let unlocked = offline_unlock_pdf(&protected, user_pw).unwrap();
        let open = crate::Pdf::load_bytes(&unlocked).unwrap();
        let info = pdf_info(&open).unwrap();
        assert!(!info.encrypted);
        assert_eq!(info.pages, 3);
        assert!(extract_page_text(&open, 2).contains("Page2"));
    }

    #[test]
    fn protect_rejects_empty_password() {
        let mut pdf = minimal_pdf(1, None);
        let plain = pdf.to_bytes().unwrap();
        let err = offline_protect_pdf(&plain, "", None).unwrap_err();
        assert!(matches!(err, Error::InvalidInput(_)));
    }

    #[test]
    fn unlock_rejects_plain_pdf() {
        let mut pdf = minimal_pdf(1, None);
        let plain = pdf.to_bytes().unwrap();
        let err = offline_unlock_pdf(&plain, "x").unwrap_err();
        assert!(matches!(err, Error::InvalidInput(_)));
    }
}
