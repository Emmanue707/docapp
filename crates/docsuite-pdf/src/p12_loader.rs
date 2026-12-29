use docsuite_core::{Error, Result};
use p12_keystore::{KeyStore, Pkcs12ImportPolicy};

use crate::keystore::{SigningIdentity, parse_pkcs8_der};

pub fn load_p12(bytes: &[u8], password: &str) -> Result<SigningIdentity> {
    if bytes.is_empty() {
        return Err(Error::Unsupported("empty pkcs12 data".into()));
    }
    let store = KeyStore::from_pkcs12(bytes, password, Pkcs12ImportPolicy::Strict)
        .map_err(map_p12_error)?;
    let (_alias, chain) = store
        .private_key_chain()
        .ok_or_else(|| Error::Unsupported("pkcs12 contains no private key".into()))?;
    let certs = chain.certs();
    if certs.is_empty() {
        return Err(Error::Unsupported("pkcs12 missing certificate".into()));
    }
    let cert_der = certs[0].as_der().to_vec();
    let chain_der = certs.iter().skip(1).map(|c| c.as_der().to_vec()).collect();
    let key = parse_pkcs8_der(chain.key().as_der())?;
    let key_pem = pem_block("PRIVATE KEY", chain.key().as_der());
    let cert_pem = pem_block("CERTIFICATE", &cert_der);
    Ok(SigningIdentity {
        cert_der,
        chain_der,
        key,
        key_pem: Some(key_pem),
        cert_pem: Some(cert_pem),
    })
}

fn map_p12_error(err: p12_keystore::error::Error) -> Error {
    match err {
        p12_keystore::error::Error::MacError(_) | p12_keystore::error::Error::Pkcs5Error(_) => {
            Error::Unsupported("incorrect pkcs12 password".into())
        }
        other => Error::Unsupported(format!("pkcs12: {other}")),
    }
}

fn pem_block(label: &str, der: &[u8]) -> Vec<u8> {
    let b64 = base64_encode(der);
    let body: String = b64
        .as_bytes()
        .chunks(64)
        .map(|chunk| std::str::from_utf8(chunk).unwrap_or(""))
        .collect::<Vec<_>>()
        .join("\n");
    format!("-----BEGIN {label}-----\n{body}\n-----END {label}-----\n").into_bytes()
}

fn base64_encode(data: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::new();
    for chunk in data.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = chunk.get(1).copied().unwrap_or(0) as u32;
        let b2 = chunk.get(2).copied().unwrap_or(0) as u32;
        let n = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((n >> 18) & 63) as usize] as char);
        out.push(TABLE[((n >> 12) & 63) as usize] as char);
        if chunk.len() > 1 {
            out.push(TABLE[((n >> 6) & 63) as usize] as char);
        } else {
            out.push('=');
        }
        if chunk.len() > 2 {
            out.push(TABLE[(n & 63) as usize] as char);
        } else {
            out.push('=');
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use docsuite_core::CancelToken;

    use crate::testutil::minimal_pdf;
    use crate::verify_pdf_bytes;

    use super::*;

    fn sample_p12(password: &str) -> Vec<u8> {
        use p12_keystore::{Certificate, KeyStore, KeyStoreEntry, PrivateKey, PrivateKeyChain};

        let generated = crate::generate_self_signed(&crate::NewCertParams {
            common_name: "P12 Test".to_owned(),
            email: None,
            key_type: crate::CertKeyType::P256,
        })
        .unwrap();
        let (_, key_doc) =
            pkcs8::SecretDocument::from_pem(std::str::from_utf8(&generated.key_pem).unwrap())
                .unwrap();
        let private_key = PrivateKey::from_der(key_doc.as_bytes()).unwrap();
        let cert = Certificate::from_der(&generated.cert_der).unwrap();
        let chain = PrivateKeyChain::new("test", private_key, [cert]);
        let mut keystore = KeyStore::new();
        keystore.add_entry("test", KeyStoreEntry::PrivateKeyChain(chain));
        keystore.writer(password).write().unwrap()
    }

    #[test]
    fn load_p12_password_round_trip() {
        let p12 = sample_p12("sekret");
        let id = load_p12(&p12, "sekret").unwrap();
        assert!(!id.cert_der.is_empty());
        assert!(matches!(id.key, crate::SigningKeyMaterial::P256(_)));

        let wrong = load_p12(&p12, "nope");
        assert!(wrong.is_err());
        let msg = wrong.err().unwrap().to_string();
        assert!(msg.contains("password"), "unexpected error: {msg}");
    }

    #[test]
    fn sign_pdf_with_p12_identity() {
        let p12 = sample_p12("sign-me");
        let identity = load_p12(&p12, "sign-me").unwrap();
        let mut pdf = minimal_pdf(1, None);
        let bytes = pdf.to_bytes().unwrap();
        let cancel = CancelToken::new();
        let signed = crate::sign_pdf_incremental(
            &bytes,
            &identity,
            &crate::DigitalSignOptions {
                field_name: "Sig1".to_owned(),
                sub_filter: crate::PdfSubFilter::Pades,
                reason: Some("p12 test".to_owned()),
                location: None,
                contact: None,
                visible: None,
            },
            &cancel,
            &None,
        )
        .unwrap();
        let reports = verify_pdf_bytes(&signed).unwrap();
        assert_eq!(reports.len(), 1);
        assert!(reports[0].signature_valid);
        assert!(reports[0].digest_ok);
    }
}
