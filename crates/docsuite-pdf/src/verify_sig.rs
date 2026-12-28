use cms::cert::CertificateChoices;
use cms::content_info::ContentInfo;
use cms::signed_data::{SignedAttributes, SignedData, SignerIdentifier, SignerInfo};
use der::Decode;
use der::Encode;
use der::asn1::ObjectIdentifier;
use docsuite_core::{Error, Result};
use p256::ecdsa::{DerSignature, VerifyingKey as P256VerifyingKey};
use rsa::pkcs1v15::VerifyingKey as RsaPkcs1VerifyingKey;
use sha2::{Digest, Sha256, Sha384, Sha512};
use signature::Verifier;
use spki::DecodePublicKey;
use x509_cert::Certificate;
use x509_cert::ext::pkix::SubjectKeyIdentifier;

use crate::signature::build_digest_input;

#[derive(Clone, Debug)]
pub struct SignatureReport {
    pub signer_cn: String,
    pub signing_time: Option<String>,
    pub digest_ok: bool,
    pub signature_valid: bool,
    pub covers_document: bool,
    pub cert_trust: String,
}

pub fn verify_pdf_bytes(bytes: &[u8]) -> Result<Vec<SignatureReport>> {
    let mut reports = Vec::new();
    let mut search = 0usize;
    while let Some(rel) = bytes[search..]
        .windows(b"/Contents".len())
        .position(|w| w == b"/Contents")
    {
        let pos = search + rel;
        let prior = &bytes[pos.saturating_sub(4096)..pos];
        if !prior
            .windows(b"/SubFilter".len())
            .any(|w| w == b"/SubFilter")
        {
            search = pos + 1;
            continue;
        }
        if let Ok((contents_start, contents_end)) = find_contents_hex_at(bytes, pos)
            && let Ok(br) = parse_byte_range_near(bytes, pos)
        {
            let digest_input = match build_digest_input(bytes, (contents_start, contents_end)) {
                Ok(v) => v,
                Err(_) => {
                    search = pos + 1;
                    continue;
                }
            };
            let cms_der = match decode_contents_hex(bytes, contents_start, contents_end) {
                Ok(v) => v,
                Err(_) => {
                    search = pos + 1;
                    continue;
                }
            };
            if !cms_der.is_empty()
                && let Ok(report) = verify_one(&cms_der, &digest_input, &br, bytes.len())
            {
                reports.push(report);
            }
        }
        search = pos + 1;
    }
    Ok(reports)
}

fn verify_one(
    cms_der: &[u8],
    digest_input: &[u8],
    br: &[usize; 4],
    total_len: usize,
) -> Result<SignatureReport> {
    let content_info = ContentInfo::from_der(cms_der).map_err(|e| Error::Pdf(e.to_string()))?;
    let signed_data: SignedData = content_info
        .content
        .decode_as::<SignedData>()
        .map_err(|e| Error::Pdf(e.to_string()))?;
    let signer_info = signed_data
        .signer_infos
        .0
        .iter()
        .next()
        .ok_or_else(|| Error::Pdf("no signer info".into()))?;
    let expected = message_digest_bytes(&signer_info.digest_alg.oid, digest_input);
    let digest_ok = signed_attrs_digest_ok(signer_info, &expected)?;
    let crypto_sig_ok = verify_cryptographic_signature(signer_info, &signed_data);
    let signature_valid = digest_ok && crypto_sig_ok;
    let cert =
        signer_certificate(&signed_data, &signer_info.sid).or_else(|| leaf_cert(&signed_data).ok());
    let signer_cn = cert
        .as_ref()
        .map(common_name)
        .unwrap_or_else(|| String::new());
    let covers_document = br[0] == 0 && br[2] + br[3] == total_len;
    let self_signed = cert
        .as_ref()
        .is_some_and(|c| c.tbs_certificate().issuer() == c.tbs_certificate().subject());
    let cert_trust = if !digest_ok {
        "digest mismatch".to_owned()
    } else if !crypto_sig_ok {
        "invalid signature".to_owned()
    } else if self_signed {
        "valid signature, untrusted certificate (self-signed)".to_owned()
    } else {
        "valid signature, untrusted certificate".to_owned()
    };
    Ok(SignatureReport {
        signer_cn,
        signing_time: signing_time_from_pdf_or_cms(signer_info),
        digest_ok,
        signature_valid,
        covers_document,
        cert_trust,
    })
}

fn message_digest_bytes(digest_alg: &ObjectIdentifier, data: &[u8]) -> Vec<u8> {
    if *digest_alg == const_oid::db::rfc5912::ID_SHA_256 {
        Sha256::digest(data).to_vec()
    } else if *digest_alg == const_oid::db::rfc5912::ID_SHA_384 {
        Sha384::digest(data).to_vec()
    } else if *digest_alg == const_oid::db::rfc5912::ID_SHA_512 {
        Sha512::digest(data).to_vec()
    } else {
        Vec::new()
    }
}

fn signer_certificate(signed_data: &SignedData, sid: &SignerIdentifier) -> Option<Certificate> {
    let certs = signed_data.certificates.as_ref()?;
    for choice in certs.0.iter() {
        let cms::cert::CertificateChoices::Certificate(cert) = choice else {
            continue;
        };
        match sid {
            SignerIdentifier::IssuerAndSerialNumber(iasn) => {
                let tbs = cert.tbs_certificate();
                if tbs.issuer() == &iasn.issuer && tbs.serial_number() == &iasn.serial_number {
                    return Some(cert.clone());
                }
            }
            SignerIdentifier::SubjectKeyIdentifier(ski) => {
                if let Ok(Some((_, cert_ski))) = cert
                    .tbs_certificate()
                    .get_extension::<SubjectKeyIdentifier>()
                    && cert_ski == *ski
                {
                    return Some(cert.clone());
                }
            }
        }
    }
    None
}

fn verify_cryptographic_signature(signer_info: &SignerInfo, signed_data: &SignedData) -> bool {
    let Some(cert) = signer_certificate(signed_data, &signer_info.sid) else {
        return false;
    };
    let Some(signed_attrs) = &signer_info.signed_attrs else {
        return false;
    };
    let signed_attrs_der = match signed_attrs_der_for_verify(signed_attrs) {
        Ok(v) => v,
        Err(_) => return false,
    };
    let spki = cert.tbs_certificate().subject_public_key_info();
    let spki_der = match spki.to_der() {
        Ok(v) => v,
        Err(_) => return false,
    };
    verify_signature_over_attrs(
        &signer_info.signature_algorithm.oid,
        &spki.algorithm.oid,
        &spki_der,
        &signed_attrs_der,
        signer_info.signature.as_bytes(),
    )
}

fn signed_attrs_der_for_verify(attrs: &SignedAttributes) -> Result<Vec<u8>> {
    let der = attrs.to_der().map_err(|e| Error::Pdf(e.to_string()))?;
    if der.first() != Some(&0x31) {
        return Err(Error::Pdf("signed attrs not explicit SET".into()));
    }
    Ok(der)
}

fn verify_signature_over_attrs(
    signature_alg: &ObjectIdentifier,
    spki_alg: &ObjectIdentifier,
    spki_der: &[u8],
    signed_attrs_der: &[u8],
    sig_bytes: &[u8],
) -> bool {
    if *spki_alg == const_oid::db::rfc5912::RSA_ENCRYPTION
        || *spki_alg == const_oid::db::rfc5912::ID_RSASSA_PSS
    {
        return verify_rsa_pkcs1v15(signature_alg, spki_der, signed_attrs_der, sig_bytes);
    }
    if *spki_alg == const_oid::db::rfc5912::ID_EC_PUBLIC_KEY {
        return verify_ecdsa_p256(signature_alg, spki_der, signed_attrs_der, sig_bytes);
    }
    false
}

fn verify_rsa_pkcs1v15(
    signature_alg: &ObjectIdentifier,
    spki_der: &[u8],
    signed_attrs_der: &[u8],
    sig_bytes: &[u8],
) -> bool {
    let sig = match rsa::pkcs1v15::Signature::try_from(sig_bytes) {
        Ok(s) => s,
        Err(_) => return false,
    };
    if *signature_alg == const_oid::db::rfc5912::SHA_256_WITH_RSA_ENCRYPTION
        || *signature_alg == const_oid::db::rfc5912::ID_RSASSA_PSS
    {
        let vk = match RsaPkcs1VerifyingKey::<Sha256>::from_public_key_der(spki_der) {
            Ok(v) => v,
            Err(_) => return false,
        };
        return vk.verify(signed_attrs_der, &sig).is_ok();
    }
    if *signature_alg == const_oid::db::rfc5912::SHA_384_WITH_RSA_ENCRYPTION {
        let vk = match RsaPkcs1VerifyingKey::<Sha384>::from_public_key_der(spki_der) {
            Ok(v) => v,
            Err(_) => return false,
        };
        return vk.verify(signed_attrs_der, &sig).is_ok();
    }
    if *signature_alg == const_oid::db::rfc5912::SHA_512_WITH_RSA_ENCRYPTION {
        let vk = match RsaPkcs1VerifyingKey::<Sha512>::from_public_key_der(spki_der) {
            Ok(v) => v,
            Err(_) => return false,
        };
        return vk.verify(signed_attrs_der, &sig).is_ok();
    }
    false
}

fn verify_ecdsa_p256(
    signature_alg: &ObjectIdentifier,
    spki_der: &[u8],
    signed_attrs_der: &[u8],
    sig_bytes: &[u8],
) -> bool {
    let ecdsa_ok = *signature_alg == const_oid::db::rfc5912::ECDSA_WITH_SHA_256
        || *signature_alg == const_oid::db::rfc5912::ECDSA_WITH_SHA_384
        || *signature_alg == const_oid::db::rfc5912::ECDSA_WITH_SHA_512;
    if !ecdsa_ok {
        return false;
    }
    let vk = match P256VerifyingKey::from_public_key_der(spki_der) {
        Ok(v) => v,
        Err(_) => return false,
    };
    let sig = match DerSignature::from_bytes(sig_bytes) {
        Ok(s) => s,
        Err(_) => return false,
    };
    vk.verify(signed_attrs_der, &sig).is_ok()
}

fn signed_attrs_digest_ok(signer_info: &SignerInfo, expected: &[u8]) -> Result<bool> {
    let Some(attrs) = &signer_info.signed_attrs else {
        return Ok(false);
    };
    for attr in attrs.iter() {
        if attr.oid == const_oid::db::rfc5911::ID_MESSAGE_DIGEST {
            for val in attr.values.iter() {
                if let Ok(digest) = val.decode_as::<der::asn1::OctetString>() {
                    return Ok(digest.as_bytes() == expected);
                }
            }
        }
    }
    Ok(false)
}

fn leaf_cert(signed_data: &SignedData) -> Result<Certificate> {
    let Some(certs) = &signed_data.certificates else {
        return Err(Error::Pdf("no certificates".into()));
    };
    for choice in certs.0.iter() {
        if let CertificateChoices::Certificate(c) = choice {
            return Ok(c.clone());
        }
    }
    Err(Error::Pdf("no cert in cms".into()))
}

fn common_name(cert: &Certificate) -> String {
    cert.tbs_certificate().subject().to_string()
}

fn signing_time_from_pdf_or_cms(signer_info: &SignerInfo) -> Option<String> {
    let attrs = signer_info.signed_attrs.as_ref()?;
    for attr in attrs.iter() {
        if attr.oid == const_oid::db::rfc5911::ID_SIGNING_TIME {
            return Some("cms signing-time".to_owned());
        }
    }
    None
}

fn find_contents_hex_at(bytes: &[u8], contents_key_pos: usize) -> Result<(usize, usize)> {
    let mut i = contents_key_pos + b"/Contents".len();
    while i < bytes.len() && bytes[i].is_ascii_whitespace() {
        i += 1;
    }
    if bytes.get(i) != Some(&b'<') {
        return Err(Error::Pdf("contents not hex".into()));
    }
    let open = i;
    let close = bytes[open + 1..]
        .iter()
        .position(|&b| b == b'>')
        .ok_or_else(|| Error::Pdf("contents unterminated".into()))?
        + open
        + 1;
    Ok((open, close + 1))
}

fn parse_byte_range_near(bytes: &[u8], contents_pos: usize) -> Result<[usize; 4]> {
    let start = contents_pos.saturating_sub(4000);
    let slice = &bytes[start..contents_pos];
    let key = b"/ByteRange";
    let rel = slice
        .windows(key.len())
        .rposition(|w| w == key)
        .ok_or_else(|| Error::Pdf("byterange not found".into()))?;
    parse_byte_range(&bytes[start + rel..])
}

fn parse_byte_range(bytes: &[u8]) -> Result<[usize; 4]> {
    let key = b"/ByteRange";
    let pos = bytes
        .windows(key.len())
        .position(|w| w == key)
        .ok_or_else(|| Error::Pdf("ByteRange not found".into()))?;
    let mut i = pos + key.len();
    while i < bytes.len() && bytes[i].is_ascii_whitespace() {
        i += 1;
    }
    if bytes.get(i) != Some(&b'[') {
        return Err(Error::Pdf("ByteRange not array".into()));
    }
    let after = i + 1;
    let end = bytes[after..]
        .iter()
        .position(|&b| b == b']')
        .ok_or_else(|| Error::Pdf("ByteRange open".into()))?
        + after;
    let text = std::str::from_utf8(&bytes[after..end]).map_err(|e| Error::Pdf(e.to_string()))?;
    let values: Vec<usize> = text
        .split_whitespace()
        .filter_map(|v| v.parse().ok())
        .collect();
    if values.len() != 4 {
        return Err(Error::Pdf("ByteRange len".into()));
    }
    Ok([values[0], values[1], values[2], values[3]])
}

fn decode_contents_hex(bytes: &[u8], open: usize, close: usize) -> Result<Vec<u8>> {
    let inner = &bytes[open + 1..close - 1];
    if inner.iter().all(|&b| b == b'0') {
        return Ok(Vec::new());
    }
    let mut out = Vec::with_capacity(inner.len() / 2);
    let mut chars = inner.iter().copied().filter(|b| !b.is_ascii_whitespace());
    while let Some(hi) = chars.next() {
        let lo = chars.next().unwrap_or(b'0');
        out.push((hex_val(hi) << 4) | hex_val(lo));
    }
    while out.last() == Some(&0) {
        out.pop();
    }
    Ok(out)
}

fn hex_val(b: u8) -> u8 {
    match b {
        b'0'..=b'9' => b - b'0',
        b'a'..=b'f' => b - b'a' + 10,
        b'A'..=b'F' => b - b'A' + 10,
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use cms::content_info::ContentInfo;
    use cms::signed_data::{SignatureValue, SignedData, SignerInfos};
    use der::asn1::SetOfVec;
    use der::{Decode, Encode};
    use docsuite_core::CancelToken;

    use crate::cms_builder::PdfSubFilter;
    use crate::signature::{encode_hex_for_test, find_contents_hex, patch_contents_hex};
    use crate::testutil::minimal_pdf;
    use crate::{
        CertKeyType, DigitalSignOptions, NewCertParams, generate_self_signed,
        identity_from_generated,
    };

    fn identity_for(key_type: CertKeyType) -> crate::SigningIdentity {
        let params = NewCertParams {
            common_name: "Test Signer".to_owned(),
            email: Some("test@example.com".to_owned()),
            key_type,
        };
        let generated = generate_self_signed(&params).unwrap();
        identity_from_generated(&generated).unwrap()
    }

    fn sign_opts(sub_filter: PdfSubFilter) -> DigitalSignOptions {
        DigitalSignOptions {
            field_name: "Sig1".to_owned(),
            sub_filter,
            reason: Some("test".to_owned()),
            location: None,
            contact: None,
            visible: None,
        }
    }

    fn sign_minimal(key_type: CertKeyType, sub_filter: PdfSubFilter) -> Vec<u8> {
        let cancel = CancelToken::new();
        let mut pdf = minimal_pdf(1, None);
        let bytes = pdf.to_bytes().unwrap();
        let identity = identity_for(key_type);
        crate::sign_pdf_incremental(&bytes, &identity, &sign_opts(sub_filter), &cancel, &None)
            .unwrap()
    }

    fn decode_cms_from_pdf(pdf: &[u8]) -> SignedData {
        let (open, close) = find_contents_hex(pdf).unwrap();
        let cms_der = super::decode_contents_hex(pdf, open, close).unwrap();
        let ci = ContentInfo::from_der(&cms_der).unwrap();
        ci.content.decode_as::<SignedData>().unwrap()
    }

    fn mutate_first_signer(
        sd: &mut SignedData,
        mut f: impl FnMut(&mut cms::signed_data::SignerInfo),
    ) {
        let mut infos: Vec<_> = sd.signer_infos.0.iter().cloned().collect();
        f(&mut infos[0]);
        sd.signer_infos = SignerInfos::try_from(infos).unwrap();
    }

    fn reencode_cms_to_pdf(pdf: &mut Vec<u8>, sd: SignedData) {
        let sd_der = sd.to_der().unwrap();
        let content = der::Any::from_der(&sd_der).unwrap();
        let ci = ContentInfo {
            content_type: const_oid::db::rfc5911::ID_SIGNED_DATA,
            content,
        };
        let cms_der = ci.to_der().unwrap();
        let (open, close) = find_contents_hex(pdf).unwrap();
        let hex = encode_hex_for_test(&cms_der).unwrap();
        patch_contents_hex(pdf, (open, close), &hex).unwrap();
    }

    #[test]
    fn valid_rsa_self_signed_pdf_signature() {
        let signed = sign_minimal(CertKeyType::Rsa3072, PdfSubFilter::Pades);
        let reports = super::verify_pdf_bytes(&signed).unwrap();
        assert_eq!(reports.len(), 1);
        assert!(reports[0].digest_ok);
        assert!(reports[0].signature_valid);
    }

    #[test]
    fn valid_p256_self_signed_pdf_signature_pure_rust() {
        for sub_filter in [PdfSubFilter::Pades, PdfSubFilter::AdbePkcs7] {
            let signed = sign_minimal(CertKeyType::P256, sub_filter);
            let reports = super::verify_pdf_bytes(&signed).unwrap();
            assert_eq!(reports.len(), 1, "{sub_filter:?}");
            assert!(reports[0].digest_ok, "{sub_filter:?}");
            assert!(reports[0].signature_valid, "{sub_filter:?}");
        }
    }

    #[test]
    fn tampered_rsa_signature_bytes_rejects_crypto() {
        let mut signed = sign_minimal(CertKeyType::Rsa3072, PdfSubFilter::Pades);
        let mut sd = decode_cms_from_pdf(&signed);
        mutate_first_signer(&mut sd, |si| {
            let mut tampered = si.signature.as_bytes().to_vec();
            let mid = tampered.len() / 2;
            tampered[mid] ^= 0x55;
            si.signature = SignatureValue::new(tampered.as_slice()).unwrap();
        });
        reencode_cms_to_pdf(&mut signed, sd);
        let reports = super::verify_pdf_bytes(&signed).unwrap();
        assert_eq!(reports.len(), 1);
        assert!(reports[0].digest_ok);
        assert!(!reports[0].signature_valid);
    }

    #[test]
    fn tampered_p256_signature_bytes_rejects_crypto() {
        let mut signed = sign_minimal(CertKeyType::P256, PdfSubFilter::Pades);
        let mut sd = decode_cms_from_pdf(&signed);
        mutate_first_signer(&mut sd, |si| {
            let mut tampered = si.signature.as_bytes().to_vec();
            tampered_sig_flip(&mut tampered);
            si.signature = SignatureValue::new(tampered.as_slice()).unwrap();
        });
        reencode_cms_to_pdf(&mut signed, sd);
        let reports = super::verify_pdf_bytes(&signed).unwrap();
        assert!(reports[0].digest_ok);
        assert!(!reports[0].signature_valid);
    }

    fn tampered_sig_flip(sig: &mut [u8]) {
        let idx = sig.len().saturating_sub(8);
        sig[idx] ^= 0x01;
    }

    #[test]
    fn wrong_certificate_in_cms_rejects_signature() {
        let signed = sign_minimal(CertKeyType::Rsa3072, PdfSubFilter::Pades);
        let other = identity_for(CertKeyType::Rsa3072);
        let wrong_cert: x509_cert::Certificate =
            der::Decode::from_der(other.cert_der.as_slice()).unwrap();
        let mut pdf = signed;
        let mut sd = decode_cms_from_pdf(&pdf);
        let mut cert_set = SetOfVec::new();
        cert_set
            .insert(cms::cert::CertificateChoices::Certificate(wrong_cert))
            .unwrap();
        sd.certificates = Some(cms::signed_data::CertificateSet(cert_set));
        reencode_cms_to_pdf(&mut pdf, sd);
        let reports = super::verify_pdf_bytes(&pdf).unwrap();
        assert!(!reports[0].signature_valid);
    }

    #[test]
    fn tampered_document_bytes_fail_digest() {
        let mut signed = sign_minimal(CertKeyType::Rsa3072, PdfSubFilter::Pades);
        if let Some(i) = signed.iter().position(|&b| b == b'1') {
            signed[i] ^= 0x10;
        }
        let reports = super::verify_pdf_bytes(&signed).unwrap();
        assert!(!reports.is_empty());
        assert!(!reports[0].digest_ok);
        assert!(!reports[0].signature_valid);
    }
}
