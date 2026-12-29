# Waghitech Docapp

Local-first document toolkit: a small Rust engine for PDF work on desktop and Android. Nothing runs in the cloud.

## Download

Get ready-to-use builds from the [latest release](https://github.com/Emmanue707/docapp/releases/latest), no build needed:

- **Android:** `docapp-<version>-universal.apk` (signed). Open it on the phone and allow installing from your browser or file manager.
- **Linux x86_64:** `docapp-<version>-linux-x86_64.tar.gz`. Extract, then run `./docapp-desktop` (app) or `./docapp` (command line). Keep `libpdfium.so` next to them.
- **Windows x86_64:** `docapp-<version>-windows-x86_64.zip`. Extract, then run `docapp-desktop.exe`. Keep `pdfium.dll` next to it.

OCR models download on first use (`docapp models fetch`, or the button in the apps).

## Feature status

| Area | Status |
| --- | --- |
| PDF info, split, merge, rotate, crop, reorder, delete | Done |
| Text/image stamps, visible signature block | Done |
| CLI field-type detection (OCR heuristics) | Done |
| Image → PDF (JPEG/PNG) | Done |
| Printed OCR (ocrs) | Done |
| Handwriting OCR | Done (optional model download) |
| ODT ↔ DOCX (shared document model) | Done |
| Word/ODT → PDF (Typst, CLI/desktop) | Done |
| Image → ODT/DOCX (fit page) | Done |
| DOCX/ODT → PNG (via PDF + pdfium) | Done (CLI/desktop) |
| Word/ODT → PDF (Android FFI) | Done (Typst in APK) |
| PDF → Word (exact-look & editable) | Done |
| Offline PDF compression (CLI, desktop, Android) | Done |
| Offline camera document scanner → PDF (Android) | Done |
| Auto-crop document scanner (Android) | Done |
| Offline camera OCR → copyable text (Android) | Done |
| Multi-page camera OCR & searchable PDF (Android) | Done |
| Verify PDF signatures (Android, desktop) | Done |
| PDF protect & unlock (CLI, desktop, Android) | Done |
| PDF → images (Android) | Done |
| Desktop Word/ODT → PDF, digital sign | Done |
| PKCS#12 & encrypted PEM signing | Done |

## Architecture

```mermaid
flowchart TB
  subgraph apps
    CLI[docsuite-cli / docapp]
    Desktop[docapp-desktop]
    Android[Android app]
  end
  subgraph crates
    Core[docsuite-core]
    PDF[docsuite-pdf]
    OCR[docsuite-ocr]
    Convert[docsuite-convert]
    Viewer[docsuite-viewer]
    FFI[docsuite-ffi]
  end
  CLI --> PDF
  CLI --> OCR
  CLI --> Convert
  Desktop --> Viewer
  Android --> FFI
  FFI --> PDF
  FFI --> OCR
  Viewer --> PDF
  Convert --> PDF
  PDF --> Core
  OCR --> Core
  Viewer --> Pdfium[pdfium dynamic / PdfRenderer]
```

Rendering: Android uses the system `PdfRenderer`; desktop loads pdfium dynamically when available.

## Quickstart

```bash
cargo build --release -p docsuite-cli
```

```bash
./target/release/docapp info sample.pdf
./target/release/docapp split in.pdf --ranges 1-3,5 -o parts/   # one file per comma group
./target/release/docapp split in.pdf --ranges 1-3,5 --single -o all.pdf
./target/release/docapp convert scan.png -o scan.pdf
./target/release/docapp convert in.pdf -o out.docx --mode exact --pages 1-3
./target/release/docapp convert doc.odt -o doc.docx
./target/release/docapp convert doc.docx -o doc.pdf
./target/release/docapp convert scan.png -o page.odt
./target/release/docapp detect-type "ek@example.com"
```

Desktop:

```bash
cargo run --release -p docapp-desktop
```

Android (after NDK + rustup Android targets):

```bash
./build-android.sh
```

## Size goals

Release profile uses `opt-level = "z"`, fat LTO, single codegen unit, and strip — favouring small binaries and low RAM over compile speed.

## License

MIT OR Apache-2.0