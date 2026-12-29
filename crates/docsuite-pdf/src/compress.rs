use docsuite_core::{CancelToken, Error, ProgressSink, Result, ThrottleState};
use image::codecs::jpeg::JpegEncoder;
use image::{ColorType, ImageBuffer, Rgb, RgbImage};
use lopdf::{Dictionary, Object, ObjectId, Stream};

use crate::lopdf_map::{io_err, map_err};
use crate::pdf::Pdf;
use crate::progress::step;
use crate::prune::finalize_doc;

const MAX_DECODE_BYTES: usize = 64 * 1024 * 1024;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CompressPreset {
    Light,
    Balanced,
    Maximum,
}

impl CompressPreset {
    pub fn max_image_dimension(self) -> u32 {
        match self {
            Self::Light => 2400,
            Self::Balanced => 1680,
            Self::Maximum => 1200,
        }
    }

    pub fn jpeg_quality(self) -> u8 {
        match self {
            Self::Light => 85,
            Self::Balanced => 75,
            Self::Maximum => 60,
        }
    }
}

#[derive(Clone, Copy, Debug)]
pub struct CompressOptions {
    pub preset: CompressPreset,
}

impl Default for CompressOptions {
    fn default() -> Self {
        Self {
            preset: CompressPreset::Balanced,
        }
    }
}

#[derive(Clone, Copy, Debug, Default)]
pub struct CompressReport {
    pub original_bytes: u64,
    pub compressed_bytes: u64,
    pub images_reencoded: u32,
    pub streams_compressed: u32,
}

pub fn compress_pdf(
    pdf: &mut Pdf,
    options: &CompressOptions,
    cancel: &CancelToken,
    progress: &Option<ProgressSink>,
) -> Result<CompressReport> {
    let original_bytes = document_byte_len(&mut *pdf)? as u64;
    let ids: Vec<ObjectId> = pdf.document().objects.keys().copied().collect();
    let total = ids.len().max(1) as u64;
    let mut state = ThrottleState::new();
    let mut images_reencoded = 0u32;
    let mut streams_compressed = 0u32;
    let max_dim = options.preset.max_image_dimension();
    let quality = options.preset.jpeg_quality();

    for (i, id) in ids.iter().enumerate() {
        step(
            cancel,
            progress,
            &mut state,
            i as u64,
            total,
            "compress",
        )?;
        let doc = pdf.document_mut();
        let Some(Object::Stream(stream)) = doc.objects.get_mut(id) else {
            continue;
        };
        if is_image_xobject(stream) {
            if try_reencode_image(stream, max_dim, quality)? {
                images_reencoded += 1;
            }
        } else if try_better_flate(stream) {
            streams_compressed += 1;
        }
    }

    cleanup_document(pdf.document_mut());
    finalize_doc(pdf.document_mut());

    let compressed_bytes = document_byte_len(&mut *pdf)? as u64;
    Ok(CompressReport {
        original_bytes,
        compressed_bytes,
        images_reencoded,
        streams_compressed,
    })
}

fn document_byte_len(pdf: &mut Pdf) -> Result<usize> {
    let mut buf = Vec::new();
    pdf.document_mut()
        .save_to(&mut buf)
        .map_err(io_err)?;
    Ok(buf.len())
}

fn cleanup_document(doc: &mut lopdf::Document) {
    doc.delete_zero_length_streams();
    doc.prune_objects();
}

fn is_image_xobject(stream: &Stream) -> bool {
    let Ok(subtype) = stream.dict.get(b"Subtype").and_then(Object::as_name) else {
        return false;
    };
    subtype == b"Image"
}

fn image_should_skip(dict: &Dictionary) -> bool {
    if dict.get(b"ImageMask").and_then(Object::as_bool).unwrap_or(false) {
        return true;
    }
    if dict.get(b"SMask").is_ok() || dict.get(b"Mask").is_ok() {
        return true;
    }
    let bits = dict
        .get(b"BitsPerComponent")
        .and_then(Object::as_i64)
        .unwrap_or(8);
    if bits != 8 {
        return true;
    }
    if matches_color_space_skip(dict) {
        return true;
    }
    if filter_should_skip_image(dict) {
        return true;
    }
    false
}

fn matches_color_space_skip(dict: &Dictionary) -> bool {
    let Ok(cs) = dict.get(b"ColorSpace") else {
        return false;
    };
    match cs {
        Object::Name(name) => matches!(
            name.as_slice(),
            b"Indexed" | b"Pattern" | b"Separation" | b"DeviceN"
        ),
        Object::Array(arr) => arr.first().and_then(|o| o.as_name().ok()).is_some_and(|n| {
            matches!(
                n,
                b"Indexed" | b"ICCBased" | b"Separation" | b"DeviceN" | b"Pattern"
            )
        }),
        _ => false,
    }
}

fn filter_should_skip_image(dict: &Dictionary) -> bool {
    let Ok(filter) = dict.get(b"Filter") else {
        return false;
    };
    let names = filter_names(filter);
    names.iter().any(|n| {
        matches!(
            n.as_slice(),
            b"CCITTFaxDecode" | b"JBIG2Decode" | b"JPXDecode" | b"RunLengthDecode"
        )
    })
}

fn filter_names(filter: &Object) -> Vec<Vec<u8>> {
    match filter {
        Object::Name(n) => vec![n.clone()],
        Object::Array(arr) => arr
            .iter()
            .filter_map(|o| o.as_name().ok().map(|n| n.to_vec()))
            .collect(),
        _ => Vec::new(),
    }
}

fn try_better_flate(stream: &mut Stream) -> bool {
    if !stream.allows_compression {
        return false;
    }
    let before = stream.content.len();
    if try_better_flate_inner(stream).unwrap_or(false) {
        return stream.content.len() < before;
    }
    if stream.dict.get(b"Filter").is_err() {
        let raw_len = stream.content.len();
        if raw_len < 32 {
            return false;
        }
        if stream.compress().is_ok() && stream.content.len() < raw_len {
            return true;
        }
    }
    false
}

fn try_better_flate_inner(stream: &mut Stream) -> Result<bool> {
    let has_flate = stream
        .dict
        .get(b"Filter")
        .ok()
        .is_some_and(|f| filter_names(f).iter().any(|n| n == b"FlateDecode"));
    if !has_flate {
        return Ok(false);
    }
    let compressed_len = stream.content.len();
    let raw = stream
        .decompressed_content_with_limit(MAX_DECODE_BYTES)
        .map_err(map_err)?;
    if raw.len() < 16 {
        return Ok(false);
    }
    let mut trial = Stream::new(stream.dict.clone(), raw);
    trial.dict.remove(b"Filter");
    trial.dict.remove(b"DecodeParms");
    trial.compress().map_err(map_err)?;
    if trial.content.len() + 8 < compressed_len {
        stream.dict = trial.dict;
        stream.set_content(trial.content);
        return Ok(true);
    }
    Ok(false)
}

fn try_reencode_image(stream: &mut Stream, max_dim: u32, quality: u8) -> Result<bool> {
    if image_should_skip(&stream.dict) {
        return Ok(false);
    }
    let width = stream
        .dict
        .get(b"Width")
        .and_then(Object::as_i64)
        .map_err(map_err)? as u32;
    let height = stream
        .dict
        .get(b"Height")
        .and_then(Object::as_i64)
        .map_err(map_err)? as u32;
    if width == 0 || height == 0 {
        return Ok(false);
    }
    let old_len = stream.content.len();
    let rgb = match decode_image_stream(stream, width, height) {
        Ok(img) => img,
        Err(_) => return Ok(false),
    };
    let rgb = downsample_if_needed(rgb, max_dim);
    let (w, h) = rgb.dimensions();
    let jpeg = encode_jpeg(&rgb, quality)?;
    if jpeg.len() >= old_len {
        return Ok(false);
    }
    stream.dict.set("Filter", Object::Name(b"DCTDecode".to_vec()));
    stream.dict.remove(b"DecodeParms");
    stream.dict.set("Width", Object::Integer(w as i64));
    stream.dict.set("Height", Object::Integer(h as i64));
    stream
        .dict
        .set("ColorSpace", Object::Name(b"DeviceRGB".to_vec()));
    stream.dict.set("BitsPerComponent", Object::Integer(8));
    stream.set_content(jpeg);
    Ok(true)
}

fn downsample_if_needed(img: RgbImage, max_dim: u32) -> RgbImage {
    let (w, h) = img.dimensions();
    let longest = w.max(h);
    if longest <= max_dim {
        return img;
    }
    let scale = max_dim as f32 / longest as f32;
    let nw = ((w as f32 * scale).round() as u32).max(1);
    let nh = ((h as f32 * scale).round() as u32).max(1);
    image::imageops::resize(
        &img,
        nw,
        nh,
        image::imageops::FilterType::Triangle,
    )
}

fn encode_jpeg(rgb: &RgbImage, quality: u8) -> Result<Vec<u8>> {
    let mut buf = Vec::new();
    let mut enc = JpegEncoder::new_with_quality(&mut buf, quality);
    let (w, h) = rgb.dimensions();
    enc.encode(rgb.as_raw(), w, h, ColorType::Rgb8.into())
        .map_err(|e| Error::Pdf(e.to_string()))?;
    Ok(buf)
}

fn is_dct_jpeg_stream(stream: &Stream) -> bool {
    let filters = stream
        .dict
        .get(b"Filter")
        .ok()
        .map(filter_names)
        .unwrap_or_default();
    if filters.len() == 1 && filters[0] == b"DCTDecode" {
        return true;
    }
    filters.iter().any(|n| n == b"DCTDecode") && looks_like_jpeg(&stream.content)
}

fn decode_image_stream(stream: &Stream, width: u32, height: u32) -> Result<RgbImage> {
    if is_dct_jpeg_stream(stream) {
        let dyn_img = image::load_from_memory(&stream.content)
            .map_err(|e| Error::Pdf(e.to_string()))?;
        return Ok(dyn_img.to_rgb8());
    }
    let data = stream
        .decompressed_content_with_limit(MAX_DECODE_BYTES)
        .map_err(map_err)?;
    if looks_like_jpeg(&data) {
        let dyn_img = image::load_from_memory(&data).map_err(|e| Error::Pdf(e.to_string()))?;
        return Ok(dyn_img.to_rgb8());
    }
    let cs = stream.dict.get(b"ColorSpace").ok();
    match cs {
        Some(Object::Name(name)) if name == b"DeviceGray" => {
            gray_to_rgb(&data, width, height)
        }
        Some(Object::Name(name)) if name == b"DeviceRGB" => {
            rgb_raw_to_image(&data, width, height, 3)
        }
        Some(Object::Array(arr)) => {
            if arr.first().and_then(|o| o.as_name().ok()) == Some(b"DeviceRGB") {
                rgb_raw_to_image(&data, width, height, 3)
            } else if arr.first().and_then(|o| o.as_name().ok()) == Some(b"DeviceGray") {
                gray_to_rgb(&data, width, height)
            } else {
                try_load_raw_image(&data)
            }
        }
        None | Some(Object::Name(_)) => {
            if data.len() == (width * height * 3) as usize {
                rgb_raw_to_image(&data, width, height, 3)
            } else if data.len() == (width * height) as usize {
                gray_to_rgb(&data, width, height)
            } else {
                try_load_raw_image(&data)
            }
        }
        _ => try_load_raw_image(&data),
    }
}

fn looks_like_jpeg(data: &[u8]) -> bool {
    data.len() >= 2 && data[0] == 0xFF && data[1] == 0xD8
}

fn try_load_raw_image(data: &[u8]) -> Result<RgbImage> {
    let dyn_img = image::load_from_memory(data).map_err(|e| Error::Pdf(e.to_string()))?;
    Ok(dyn_img.to_rgb8())
}

fn gray_to_rgb(data: &[u8], width: u32, height: u32) -> Result<RgbImage> {
    let expected = (width * height) as usize;
    if data.len() < expected {
        return Err(Error::Pdf("short gray image data".to_owned()));
    }
    let mut out = RgbImage::new(width, height);
    for (i, p) in out.pixels_mut().enumerate() {
        let g = data[i];
        *p = Rgb([g, g, g]);
    }
    Ok(out)
}

fn rgb_raw_to_image(data: &[u8], width: u32, height: u32, components: usize) -> Result<RgbImage> {
    let expected = (width * height) as usize * components;
    if data.len() < expected {
        return Err(Error::Pdf("short rgb image data".to_owned()));
    }
    if components == 3 {
        ImageBuffer::from_raw(width, height, data[..expected].to_vec())
            .ok_or_else(|| Error::Pdf("bad rgb dimensions".to_owned()))
    } else {
        Err(Error::Pdf("unsupported component count".to_owned()))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::testutil::{extract_page_text, minimal_pdf};
    use docsuite_core::CancelToken;
    use lopdf::content::{Content, Operation};

    fn large_uncompressed_image_pdf() -> Pdf {
        let mut doc = lopdf::Document::with_version("1.5");
        let pages_id = doc.new_object_id();
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font",
            "Subtype" => "Type1",
            "BaseFont" => "Courier",
        });
        let resources_id = doc.new_object_id();
        let img = RgbImage::from_fn(400, 400, |x, y| {
            Rgb([
                ((x * 255 / 400) % 256) as u8,
                ((y * 255 / 400) % 256) as u8,
                128,
            ])
        });
        let raw = img.into_raw();
        let image_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject",
                "Subtype" => "Image",
                "Width" => 400,
                "Height" => 400,
                "ColorSpace" => "DeviceRGB",
                "BitsPerComponent" => 8,
            },
            raw,
        ));
        doc.objects.insert(
            resources_id,
            Object::Dictionary(dictionary! {
                "Font" => dictionary! { "F1" => font_id },
                "XObject" => dictionary! { "Im1" => image_id },
            }),
        );
        let content = Content {
            operations: vec![
                Operation::new("q", vec![]),
                Operation::new(
                    "cm",
                    vec![400.into(), 0.into(), 0.into(), 400.into(), 50.into(), 50.into()],
                ),
                Operation::new("Do", vec![Object::Name(b"Im1".to_vec())]),
                Operation::new("Q", vec![]),
                Operation::new("BT", vec![]),
                Operation::new("Tf", vec!["F1".into(), 12.into()]),
                Operation::new("Td", vec![72.into(), 700.into()]),
                Operation::new("Tj", vec![Object::string_literal("CompressTest")]),
                Operation::new("ET", vec![]),
            ],
        };
        let content_id =
            doc.add_object(Stream::new(dictionary! {}, content.encode().unwrap()));
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page",
            "Parent" => pages_id,
            "MediaBox" => vec![0.into(), 0.into(), 595.into(), 842.into()],
            "Resources" => resources_id,
            "Contents" => content_id,
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => "Pages",
                "Kids" => vec![page_id.into()],
                "Count" => 1,
                "Resources" => resources_id,
                "MediaBox" => vec![0.into(), 0.into(), 595.into(), 842.into()],
            }),
        );
        let catalog_id = doc.add_object(dictionary! {
            "Type" => "Catalog",
            "Pages" => pages_id,
        });
        doc.trailer.set("Root", catalog_id);
        Pdf::from_document(doc)
    }

    fn report_for(pdf: &mut Pdf, preset: CompressPreset) -> CompressReport {
        let cancel = CancelToken::new();
        compress_pdf(
            pdf,
            &CompressOptions { preset },
            &cancel,
            &None,
        )
        .unwrap()
    }

    #[test]
    fn compress_preserves_pages_and_text() {
        let mut pdf = large_uncompressed_image_pdf();
        assert_eq!(pdf.page_count(), 1);
        let report = report_for(&mut pdf, CompressPreset::Balanced);
        assert_eq!(pdf.page_count(), 1);
        let bytes = pdf.to_bytes().unwrap();
        let loaded = Pdf::load_bytes(&bytes).unwrap();
        assert_eq!(loaded.page_count(), 1);
        assert!(extract_page_text(&loaded, 1).contains("CompressTest"));
        assert!(report.compressed_bytes <= report.original_bytes);
    }

    fn large_dctdecode_jpeg_image_pdf() -> Pdf {
        let mut doc = lopdf::Document::with_version("1.5");
        let pages_id = doc.new_object_id();
        let font_id = doc.add_object(dictionary! {
            "Type" => "Font",
            "Subtype" => "Type1",
            "BaseFont" => "Courier",
        });
        let resources_id = doc.new_object_id();
        const W: u32 = 3200;
        const H: u32 = 2400;
        let img = RgbImage::from_fn(W, H, |x, y| {
            Rgb([
                ((x * 255 / W) % 256) as u8,
                ((y * 255 / H) % 256) as u8,
                ((x ^ y) % 256) as u8,
            ])
        });
        let jpeg = encode_jpeg(&img, 92).unwrap();
        let image_id = doc.add_object(Stream::new(
            dictionary! {
                "Type" => "XObject",
                "Subtype" => "Image",
                "Width" => W as i64,
                "Height" => H as i64,
                "ColorSpace" => "DeviceRGB",
                "BitsPerComponent" => 8,
                "Filter" => "DCTDecode",
            },
            jpeg,
        ));
        doc.objects.insert(
            resources_id,
            Object::Dictionary(dictionary! {
                "Font" => dictionary! { "F1" => font_id },
                "XObject" => dictionary! { "Im1" => image_id },
            }),
        );
        let content = Content {
            operations: vec![
                Operation::new("q", vec![]),
                Operation::new(
                    "cm",
                    vec![W.into(), 0.into(), 0.into(), H.into(), 0.into(), 0.into()],
                ),
                Operation::new("Do", vec![Object::Name(b"Im1".to_vec())]),
                Operation::new("Q", vec![]),
            ],
        };
        let content_id =
            doc.add_object(Stream::new(dictionary! {}, content.encode().unwrap()));
        let page_id = doc.add_object(dictionary! {
            "Type" => "Page",
            "Parent" => pages_id,
            "MediaBox" => vec![0.into(), 0.into(), (W as i32).into(), (H as i32).into()],
            "Resources" => resources_id,
            "Contents" => content_id,
        });
        doc.objects.insert(
            pages_id,
            Object::Dictionary(dictionary! {
                "Type" => "Pages",
                "Kids" => vec![page_id.into()],
                "Count" => 1,
                "MediaBox" => vec![0.into(), 0.into(), (W as i32).into(), (H as i32).into()],
            }),
        );
        let catalog_id = doc.add_object(dictionary! {
            "Type" => "Catalog",
            "Pages" => pages_id,
        });
        doc.trailer.set("Root", catalog_id);
        Pdf::from_document(doc)
    }

    #[test]
    fn compress_reencodes_dctdecode_jpeg_image() {
        let mut pdf = large_dctdecode_jpeg_image_pdf();
        let before = document_byte_len(&mut pdf).unwrap();
        for preset in [CompressPreset::Balanced, CompressPreset::Maximum] {
            let mut pdf = large_dctdecode_jpeg_image_pdf();
            let report = report_for(&mut pdf, preset);
            assert!(
                report.images_reencoded >= 1,
                "preset {:?}: expected JPEG re-encode",
                preset
            );
            assert!(
                report.compressed_bytes < before as u64,
                "preset {:?}: before={before} after={}",
                preset,
                report.compressed_bytes
            );
        }
    }

    #[test]
    fn compress_shrinks_large_image_pdf() {
        let mut pdf = large_uncompressed_image_pdf();
        let before = document_byte_len(&mut pdf).unwrap();
        let report = report_for(&mut pdf, CompressPreset::Maximum);
        assert!(report.images_reencoded >= 1 || report.streams_compressed >= 1);
        assert!(
            report.compressed_bytes < before as u64,
            "before={before} after={}",
            report.compressed_bytes
        );
        let pct = (before as f64 - report.compressed_bytes as f64) / before as f64 * 100.0;
        assert!(pct > 5.0, "expected meaningful savings, got {pct:.1}%");
    }

    #[test]
    fn all_presets_on_small_pdf() {
        for preset in [
            CompressPreset::Light,
            CompressPreset::Balanced,
            CompressPreset::Maximum,
        ] {
            let mut pdf = minimal_pdf(2, None);
            let pages = pdf.page_count();
            let report = report_for(&mut pdf, preset);
            assert_eq!(pdf.page_count(), pages);
            let reload = Pdf::load_bytes(&pdf.to_bytes().unwrap()).unwrap();
            assert_eq!(reload.page_count(), pages);
            assert!(report.compressed_bytes > 0);
            assert!(report.original_bytes > 0);
        }
    }
}