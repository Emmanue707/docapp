mod models;
mod ocr_cmd;
mod render_cmd;
mod util;

use std::path::{Path, PathBuf};

use anyhow::{Context, Result, bail};
use clap::{Args, Parser, Subcommand};
use docsuite_convert::{
    ConvertOptions, ImageToPdfOptions, PdfToWordMode, PdfToWordOptions, RecognizerPageOcr, convert,
};
use docsuite_core::CancelToken;
use docsuite_ocr::open_recognizer;
use docsuite_ocr::predict_type;
use docsuite_pdf::{
    CertKeyType, CompressOptions, CompressPreset, DigitalSignOptions, ImagePageFit, NewCertParams,
    PageRanges, Pdf, PdfSubFilter, Rgb, SignatureReport, SignatureStamp, add_image, add_text,
    compress_pdf, crop, delete_pages, generate_self_signed, load_identity_from_p12, merge,
    pdf_info, protect_pdf_path, reorder, rotate, sign_pdf_path, split, split_every,
    unlock_pdf_path, verify_pdf_bytes, visible_signature, write_cert_output,
};
use util::{
    ensure_output, ensure_output_dir, field_type_label, parse_order, parse_pages, parse_rect,
    part_path, progress_sink,
};

#[derive(Parser)]
#[command(name = "docapp", version, about = "Waghitech Docapp")]
struct Cli {
    #[arg(short, long, global = true)]
    quiet: bool,
    #[command(subcommand)]
    command: Commands,
}

#[derive(Subcommand)]
enum Commands {
    Info(InfoCmd),
    Split(SplitCmd),
    Merge(MergeCmd),
    Rotate(RotateCmd),
    Compress(CompressCmd),
    Crop(CropCmd),
    Reorder(ReorderCmd),
    Delete(DeleteCmd),
    StampText(StampTextCmd),
    StampImage(StampImageCmd),
    SignVisible(SignVisibleCmd),
    Cert(CertCmd),
    Sign(SignCmd),
    Verify(VerifyCmd),
    DetectType(DetectTypeCmd),
    Convert(ConvertCmd),
    Ocr(OcrCmd),
    Models(ModelsCmd),
    Render(RenderCmd),
    Protect(ProtectCmd),
    Unlock(UnlockCmd),
}

#[derive(Args)]
struct ForceOpt {
    #[arg(long)]
    force: bool,
}

#[derive(Args)]
struct InfoCmd {
    file: PathBuf,
}

#[derive(Args)]
struct SplitCmd {
    input: PathBuf,
    #[arg(long)]
    ranges: Vec<String>,
    #[arg(long)]
    every: Option<u32>,
    #[arg(long, help = "Keep all selected pages in one output file")]
    single: bool,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct MergeCmd {
    inputs: Vec<PathBuf>,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct RotateCmd {
    input: PathBuf,
    #[arg(long)]
    pages: String,
    #[arg(long)]
    degrees: i32,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct ProtectCmd {
    input: PathBuf,
    #[arg(short, long)]
    output: PathBuf,
    #[arg(long)]
    password: Option<String>,
    #[arg(long)]
    owner_password: Option<String>,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct UnlockCmd {
    input: PathBuf,
    #[arg(short, long)]
    output: PathBuf,
    #[arg(long)]
    password: Option<String>,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct CompressCmd {
    input: PathBuf,
    #[arg(short, long)]
    output: PathBuf,
    #[arg(
        long,
        value_parser = ["light", "balanced", "maximum"],
        default_value = "balanced"
    )]
    preset: String,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct CropCmd {
    input: PathBuf,
    #[arg(long)]
    pages: String,
    #[arg(long, value_name = "X,Y,W,H")]
    r#box: String,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct ReorderCmd {
    input: PathBuf,
    #[arg(long)]
    order: String,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct DeleteCmd {
    input: PathBuf,
    #[arg(long)]
    pages: String,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct StampTextCmd {
    input: PathBuf,
    #[arg(long)]
    page: u32,
    #[arg(long, value_name = "X,Y")]
    at: String,
    #[arg(long, default_value_t = 12.0)]
    size: f64,
    #[arg(long)]
    text: String,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct StampImageCmd {
    input: PathBuf,
    #[arg(long)]
    page: u32,
    #[arg(long, value_name = "X,Y,W,H")]
    rect: String,
    #[arg(long)]
    image: PathBuf,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Subcommand)]
enum CertSub {
    New(CertNewCmd),
}

#[derive(Args)]
struct CertCmd {
    #[command(subcommand)]
    command: CertSub,
}

#[derive(Args)]
struct CertNewCmd {
    #[arg(long)]
    name: String,
    #[arg(long)]
    email: Option<String>,
    #[arg(long, value_parser = ["p256", "rsa3072"], default_value = "p256")]
    key: String,
    #[arg(short, long)]
    output: PathBuf,
}

#[derive(Args)]
struct SignCmd {
    input: PathBuf,
    #[arg(long)]
    p12: PathBuf,
    #[arg(long)]
    password_env: Option<String>,
    #[arg(long)]
    page: Option<u32>,
    #[arg(long, value_name = "X,Y,W,H")]
    rect: Option<String>,
    #[arg(long)]
    name: Option<String>,
    #[arg(long)]
    reason: Option<String>,
    #[arg(long)]
    location: Option<String>,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct VerifyCmd {
    input: PathBuf,
}

#[derive(Args)]
struct SignVisibleCmd {
    input: PathBuf,
    #[arg(long)]
    page: u32,
    #[arg(long, value_name = "X,Y,W,H")]
    rect: String,
    #[arg(long)]
    name: String,
    #[arg(long)]
    reason: String,
    #[arg(long)]
    image: Option<PathBuf>,
    #[arg(short, long)]
    output: PathBuf,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct DetectTypeCmd {
    text: String,
}

#[derive(Args)]
struct ModelsCmd {
    #[command(subcommand)]
    command: ModelsSub,
    #[arg(long)]
    dir: Option<PathBuf>,
}

#[derive(Subcommand)]
enum ModelsSub {
    Fetch,
    FetchHandwriting,
    Status,
}

#[derive(Args)]
struct OcrCmd {
    input: PathBuf,
    #[arg(short, long)]
    output: Option<PathBuf>,
    #[arg(long)]
    pages: Option<String>,
    #[arg(long, value_name = "X,Y,W,H")]
    region: Option<String>,
    #[arg(long)]
    types: bool,
    #[arg(long)]
    models_dir: Option<PathBuf>,
    #[arg(long, help = "Use handwriting recognition model")]
    handwriting: bool,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct RenderCmd {
    input: PathBuf,
    #[arg(short, long)]
    output: PathBuf,
    #[arg(long)]
    pages: Option<String>,
    #[arg(long, default_value_t = 150.0)]
    dpi: f32,
    #[command(flatten)]
    force: ForceOpt,
}

#[derive(Args)]
struct ConvertCmd {
    input: PathBuf,
    #[arg(short, long)]
    output: PathBuf,
    #[arg(long)]
    fit_a4: bool,
    #[arg(long)]
    fit_letter: bool,
    #[arg(long, value_parser = ["exact", "editable"])]
    mode: Option<String>,
    #[arg(long)]
    no_embed_fonts: bool,
    #[arg(long)]
    pages: Option<String>,
    #[arg(long)]
    ocr: bool,
    #[arg(long)]
    models_dir: Option<PathBuf>,
    #[command(flatten)]
    force: ForceOpt,
}

fn parse_xy(spec: &str) -> Result<(f64, f64)> {
    let mut parts = spec.split(',');
    let x: f64 = parts.next().context("x")?.trim().parse().context("x")?;
    let y: f64 = parts.next().context("y")?.trim().parse().context("y")?;
    Ok((x, y))
}

fn load_pdf(path: &Path) -> Result<Pdf> {
    Pdf::load(path).map_err(|e| anyhow::anyhow!("{e}"))
}

fn copy_pdf_workflow<F>(
    input: &Path,
    output: &Path,
    force: bool,
    quiet: bool,
    work: F,
) -> Result<()>
where
    F: FnOnce(&mut Pdf, &CancelToken, &Option<docsuite_core::ProgressSink>) -> Result<()>,
{
    ensure_output(output, &[input], force)?;
    let cancel = CancelToken::new();
    let progress = progress_sink(quiet);
    let mut pdf = load_pdf(input)?;
    work(&mut pdf, &cancel, &progress)?;
    pdf.save(output).context("save pdf")?;
    Ok(())
}

fn main() -> Result<()> {
    let cli = Cli::parse();
    match cli.command {
        Commands::Info(cmd) => cmd_info(cmd),
        Commands::Split(cmd) => cmd_split(cmd, cli.quiet),
        Commands::Merge(cmd) => cmd_merge(cmd, cli.quiet),
        Commands::Rotate(cmd) => cmd_rotate(cmd, cli.quiet),
        Commands::Compress(cmd) => cmd_compress(cmd, cli.quiet),
        Commands::Crop(cmd) => cmd_crop(cmd, cli.quiet),
        Commands::Reorder(cmd) => cmd_reorder(cmd, cli.quiet),
        Commands::Delete(cmd) => cmd_delete(cmd, cli.quiet),
        Commands::StampText(cmd) => cmd_stamp_text(cmd, cli.quiet),
        Commands::StampImage(cmd) => cmd_stamp_image(cmd, cli.quiet),
        Commands::SignVisible(cmd) => cmd_sign_visible(cmd, cli.quiet),
        Commands::Cert(cmd) => cmd_cert(cmd),
        Commands::Sign(cmd) => cmd_sign(cmd, cli.quiet),
        Commands::Verify(cmd) => cmd_verify(cmd),
        Commands::DetectType(cmd) => cmd_detect_type(cmd),
        Commands::Convert(cmd) => cmd_convert(cmd, cli.quiet),
        Commands::Ocr(cmd) => cmd_ocr(cmd, cli.quiet),
        Commands::Models(cmd) => cmd_models(cmd),
        Commands::Render(cmd) => cmd_render(cmd, cli.quiet),
        Commands::Protect(cmd) => cmd_protect(cmd),
        Commands::Unlock(cmd) => cmd_unlock(cmd),
    }
}

fn pdf_password_from_cli(flag: &Option<String>) -> Result<String> {
    if let Some(pw) = flag {
        return Ok(pw.clone());
    }
    std::env::var("DOCAPP_PDF_PASSWORD")
        .context("password required: pass --password or set DOCAPP_PDF_PASSWORD")
}

fn cmd_protect(cmd: ProtectCmd) -> Result<()> {
    let password = pdf_password_from_cli(&cmd.password)?;
    ensure_output(&cmd.output, &[&cmd.input], cmd.force.force)?;
    protect_pdf_path(
        &cmd.input,
        &cmd.output,
        &password,
        cmd.owner_password.as_deref(),
    )
    .map_err(|e| anyhow::anyhow!("{e}"))?;
    Ok(())
}

fn cmd_unlock(cmd: UnlockCmd) -> Result<()> {
    let password = pdf_password_from_cli(&cmd.password)?;
    ensure_output(&cmd.output, &[&cmd.input], cmd.force.force)?;
    unlock_pdf_path(&cmd.input, &cmd.output, &password).map_err(|e| anyhow::anyhow!("{e}"))?;
    Ok(())
}

fn cmd_render(cmd: RenderCmd, quiet: bool) -> Result<()> {
    render_cmd::cmd_render(render_cmd::RenderOptions {
        input: cmd.input,
        output: cmd.output,
        pages: cmd.pages,
        dpi: cmd.dpi,
        quiet,
        force: cmd.force.force,
    })
}

fn cmd_info(cmd: InfoCmd) -> Result<()> {
    let pdf = load_pdf(&cmd.file)?;
    let info = pdf_info(&pdf).map_err(|e| anyhow::anyhow!("{e}"))?;
    println!("version: {}", info.version);
    println!("pages: {}", info.pages);
    println!("encrypted: {}", info.encrypted);
    for (i, size) in info.page_sizes.iter().enumerate() {
        println!("page {}: {:.1}x{:.1} pt", i + 1, size.width, size.height);
    }
    Ok(())
}

fn cmd_split(cmd: SplitCmd, quiet: bool) -> Result<()> {
    if cmd.ranges.is_empty() == cmd.every.is_none() {
        bail!("use --ranges and/or --every");
    }
    if !cmd.ranges.is_empty() && cmd.every.is_some() {
        bail!("use only one of --ranges or --every");
    }
    ensure_output_dir(&cmd.output, &cmd.input, cmd.force.force)?;
    let pdf = load_pdf(&cmd.input)?;
    let cancel = CancelToken::new();
    let progress = progress_sink(quiet);
    let stem = cmd
        .input
        .file_stem()
        .and_then(|s| s.to_str())
        .unwrap_or("doc");
    let parts = if let Some(n) = cmd.every {
        split_every(&pdf, n, &cancel, &progress).map_err(|e| anyhow::anyhow!("{e}"))?
    } else if cmd.single {
        let ranges: Vec<PageRanges> = cmd
            .ranges
            .iter()
            .map(|r| PageRanges::parse(r).map_err(|e| anyhow::anyhow!("{e}")))
            .collect::<Result<_>>()?;
        split(&pdf, &ranges, &cancel, &progress).map_err(|e| anyhow::anyhow!("{e}"))?
    } else {
        let mut groups = Vec::new();
        for r in &cmd.ranges {
            groups.extend(PageRanges::parse_groups(r).map_err(|e| anyhow::anyhow!("{e}"))?);
        }
        split(&pdf, &groups, &cancel, &progress).map_err(|e| anyhow::anyhow!("{e}"))?
    };
    for (i, mut part) in parts.into_iter().enumerate() {
        let path = part_path(&cmd.output, stem, i + 1);
        part.save(&path).context("save split part")?;
        if !quiet {
            println!("{}", path.display());
        }
    }
    Ok(())
}

fn cmd_merge(cmd: MergeCmd, quiet: bool) -> Result<()> {
    if cmd.inputs.len() < 2 {
        bail!("merge needs at least two inputs");
    }
    let input_refs: Vec<&Path> = cmd.inputs.iter().map(|p| p.as_path()).collect();
    ensure_output(&cmd.output, &input_refs, cmd.force.force)?;
    let pdfs = cmd
        .inputs
        .iter()
        .map(|p| load_pdf(p))
        .collect::<Result<Vec<_>>>()?;
    let cancel = CancelToken::new();
    let progress = progress_sink(quiet);
    let mut merged = merge(pdfs, &cancel, &progress).map_err(|e| anyhow::anyhow!("{e}"))?;
    merged.save(&cmd.output).context("save merge")?;
    Ok(())
}

fn cmd_rotate(cmd: RotateCmd, quiet: bool) -> Result<()> {
    copy_pdf_workflow(
        &cmd.input,
        &cmd.output,
        cmd.force.force,
        quiet,
        |pdf, cancel, progress| {
            let pages = parse_pages(&cmd.pages, pdf.page_count())?;
            rotate(pdf, &pages, cmd.degrees, cancel, progress).map_err(|e| anyhow::anyhow!("{e}"))
        },
    )
}

fn parse_compress_preset(s: &str) -> Result<CompressPreset> {
    match s {
        "light" => Ok(CompressPreset::Light),
        "balanced" => Ok(CompressPreset::Balanced),
        "maximum" => Ok(CompressPreset::Maximum),
        other => bail!("unknown preset '{other}'"),
    }
}

fn format_bytes(n: u64) -> String {
    if n >= 1_048_576 {
        format!("{:.2} MB", n as f64 / 1_048_576.0)
    } else if n >= 1024 {
        format!("{:.1} KB", n as f64 / 1024.0)
    } else {
        format!("{n} bytes")
    }
}

fn cmd_compress(cmd: CompressCmd, quiet: bool) -> Result<()> {
    ensure_output(&cmd.output, &[cmd.input.as_path()], cmd.force.force)?;
    let preset = parse_compress_preset(&cmd.preset)?;
    let cancel = CancelToken::new();
    let progress = progress_sink(quiet);
    let mut pdf = load_pdf(&cmd.input)?;
    let report = compress_pdf(&mut pdf, &CompressOptions { preset }, &cancel, &progress)
        .map_err(|e| anyhow::anyhow!("{e}"))?;
    pdf.save(&cmd.output).context("save pdf")?;
    if !quiet {
        let saved_pct = if report.original_bytes > 0 {
            (report
                .original_bytes
                .saturating_sub(report.compressed_bytes)) as f64
                / report.original_bytes as f64
                * 100.0
        } else {
            0.0
        };
        println!(
            "size: {} -> {} ({:.1}% saved)",
            format_bytes(report.original_bytes),
            format_bytes(report.compressed_bytes),
            saved_pct
        );
        println!(
            "images re-encoded: {}, streams compressed: {}",
            report.images_reencoded, report.streams_compressed
        );
    }
    Ok(())
}

fn cmd_crop(cmd: CropCmd, quiet: bool) -> Result<()> {
    let rect = parse_rect(&cmd.r#box)?;
    copy_pdf_workflow(
        &cmd.input,
        &cmd.output,
        cmd.force.force,
        quiet,
        |pdf, cancel, progress| {
            let pages = parse_pages(&cmd.pages, pdf.page_count())?;
            crop(pdf, &pages, rect, false, cancel, progress).map_err(|e| anyhow::anyhow!("{e}"))
        },
    )
}

fn cmd_reorder(cmd: ReorderCmd, quiet: bool) -> Result<()> {
    copy_pdf_workflow(
        &cmd.input,
        &cmd.output,
        cmd.force.force,
        quiet,
        |pdf, cancel, progress| {
            let order = parse_order(&cmd.order)?;
            reorder(pdf, &order, cancel, progress).map_err(|e| anyhow::anyhow!("{e}"))
        },
    )
}

fn cmd_delete(cmd: DeleteCmd, quiet: bool) -> Result<()> {
    copy_pdf_workflow(
        &cmd.input,
        &cmd.output,
        cmd.force.force,
        quiet,
        |pdf, cancel, progress| {
            let pages = parse_pages(&cmd.pages, pdf.page_count())?;
            delete_pages(pdf, &pages, cancel, progress).map_err(|e| anyhow::anyhow!("{e}"))
        },
    )
}

fn cmd_stamp_text(cmd: StampTextCmd, quiet: bool) -> Result<()> {
    let (x, y) = parse_xy(&cmd.at)?;
    copy_pdf_workflow(
        &cmd.input,
        &cmd.output,
        cmd.force.force,
        quiet,
        |pdf, cancel, progress| {
            add_text(
                pdf,
                cmd.page,
                x,
                y,
                cmd.size,
                &cmd.text,
                Rgb(0.0, 0.0, 0.0),
                cancel,
                progress,
            )
            .map_err(|e| anyhow::anyhow!("{e}"))
        },
    )
}

fn cmd_stamp_image(cmd: StampImageCmd, quiet: bool) -> Result<()> {
    let rect = parse_rect(&cmd.rect)?;
    let image_bytes = std::fs::read(&cmd.image).context("read stamp image")?;
    copy_pdf_workflow(
        &cmd.input,
        &cmd.output,
        cmd.force.force,
        quiet,
        |pdf, cancel, progress| {
            add_image(pdf, cmd.page, rect, &image_bytes, cancel, progress)
                .map_err(|e| anyhow::anyhow!("{e}"))
        },
    )
}

fn cmd_cert(cmd: CertCmd) -> Result<()> {
    match cmd.command {
        CertSub::New(c) => cmd_cert_new(c),
    }
}

fn cmd_cert_new(cmd: CertNewCmd) -> Result<()> {
    let key_type = match cmd.key.as_str() {
        "p256" => CertKeyType::P256,
        "rsa3072" => CertKeyType::Rsa3072,
        other => bail!("unknown key type '{other}'"),
    };
    let params = NewCertParams {
        common_name: cmd.name,
        email: cmd.email,
        key_type,
    };
    let generated = generate_self_signed(&params).map_err(|e| anyhow::anyhow!("{e}"))?;
    write_cert_output(&cmd.output, &generated).map_err(|e| anyhow::anyhow!("{e}"))?;
    println!("wrote identity material for {}", cmd.output.display());
    Ok(())
}

fn sign_password(env_var: &Option<String>) -> Result<String> {
    match env_var {
        Some(name) => std::env::var(name).with_context(|| format!("read password env ${name}")),
        None => Ok(String::new()),
    }
}

fn cmd_sign(cmd: SignCmd, quiet: bool) -> Result<()> {
    ensure_output(&cmd.output, &[cmd.input.as_path()], cmd.force.force)?;
    let password = sign_password(&cmd.password_env)?;
    let identity =
        load_identity_from_p12(&cmd.p12, &password).map_err(|e| anyhow::anyhow!("{e}"))?;
    let visible = match (cmd.page, cmd.rect.as_deref()) {
        (Some(page), Some(rect_spec)) => {
            let rect = parse_rect(rect_spec)?;
            let stamp = SignatureStamp {
                name: cmd.name.clone().unwrap_or_else(|| "Signed".to_owned()),
                reason: cmd.reason.clone().unwrap_or_default(),
                date: String::new(),
                image: None,
            };
            Some((page, rect, stamp))
        }
        (None, None) => None,
        _ => bail!("sign with visible stamp needs both --page and --rect"),
    };
    let opts = DigitalSignOptions {
        field_name: "Signature1".to_owned(),
        sub_filter: PdfSubFilter::Pades,
        reason: cmd.reason,
        location: cmd.location,
        contact: cmd.name,
        visible,
    };
    let cancel = CancelToken::new();
    let progress = progress_sink(quiet);
    sign_pdf_path(
        &cmd.input,
        &cmd.output,
        &identity,
        &opts,
        &cancel,
        &progress,
    )
    .map_err(|e| anyhow::anyhow!("{e}"))
}

fn cmd_verify(cmd: VerifyCmd) -> Result<()> {
    let bytes = std::fs::read(&cmd.input).context("read pdf")?;
    let reports = verify_pdf_bytes(&bytes).map_err(|e| anyhow::anyhow!("{e}"))?;
    if reports.is_empty() {
        println!("no digital signatures");
        return Ok(());
    }
    for (i, r) in reports.iter().enumerate() {
        print_signature_report(i + 1, r);
    }
    Ok(())
}

fn print_signature_report(index: usize, r: &SignatureReport) {
    println!("signature {index}:");
    println!("  signer: {}", r.signer_cn);
    if let Some(t) = &r.signing_time {
        println!("  time: {t}");
    }
    println!("  digest ok: {}", r.digest_ok);
    println!("  signature valid: {}", r.signature_valid);
    println!("  covers document: {}", r.covers_document);
    println!("  trust: {}", r.cert_trust);
}

fn cmd_sign_visible(cmd: SignVisibleCmd, quiet: bool) -> Result<()> {
    let rect = parse_rect(&cmd.rect)?;
    let image = match &cmd.image {
        Some(path) => Some(std::fs::read(path).context("read signature image")?),
        None => None,
    };
    let name = cmd.name.clone();
    let reason = cmd.reason.clone();
    let page = cmd.page;
    copy_pdf_workflow(
        &cmd.input,
        &cmd.output,
        cmd.force.force,
        quiet,
        move |pdf, cancel, progress| {
            let stamp = SignatureStamp {
                name,
                reason,
                date: String::new(),
                image,
            };
            visible_signature(pdf, page, rect, stamp, cancel, progress)
                .map_err(|e| anyhow::anyhow!("{e}"))
        },
    )
}

fn cmd_detect_type(cmd: DetectTypeCmd) -> Result<()> {
    let guess = predict_type(&cmd.text);
    print!("{}", field_type_label(guess.field_type));
    if let Some(norm) = guess.normalized {
        println!(" {norm}");
    } else {
        println!();
    }
    Ok(())
}

fn cmd_models(cmd: ModelsCmd) -> Result<()> {
    let dir = models::models_dir(cmd.dir);
    match cmd.command {
        ModelsSub::Fetch => models::cmd_models_fetch(&dir),
        ModelsSub::FetchHandwriting => models::cmd_models_fetch_handwriting(&dir),
        ModelsSub::Status => models::cmd_models_status(&dir),
    }
}

fn cmd_ocr(cmd: OcrCmd, quiet: bool) -> Result<()> {
    if let Some(out) = &cmd.output {
        ensure_output(out, &[cmd.input.as_path()], cmd.force.force)?;
    }
    let models_dir = ocr_cmd::default_models_dir(cmd.models_dir);
    ocr_cmd::cmd_ocr(ocr_cmd::OcrRunOptions {
        input: cmd.input,
        output: cmd.output,
        pages: cmd.pages,
        region: cmd.region,
        types: cmd.types,
        handwriting: cmd.handwriting,
        models_dir,
        quiet,
    })
}

fn cmd_convert(cmd: ConvertCmd, quiet: bool) -> Result<()> {
    ensure_output(&cmd.output, &[cmd.input.as_path()], cmd.force.force)?;
    let fit = if cmd.fit_letter {
        ImagePageFit::Letter
    } else if cmd.fit_a4 {
        ImagePageFit::A4
    } else {
        ImagePageFit::Natural72
    };
    let mode = match cmd.mode.as_deref() {
        Some("editable") => PdfToWordMode::Editable,
        Some("exact") | None => PdfToWordMode::ExactLook,
        Some(other) => bail!("unknown mode '{other}'"),
    };
    let pages = match &cmd.pages {
        Some(p) => Some(PageRanges::parse(p).map_err(|e| anyhow::anyhow!("{e}"))?),
        None => None,
    };
    let page_ocr = if cmd.ocr {
        let dir = models::models_dir(cmd.models_dir);
        let rec = open_recognizer(&dir, false).map_err(|e| anyhow::anyhow!("{e}"))?;
        Some(std::sync::Arc::new(RecognizerPageOcr {
            recognizer: rec,
            highlight_low_confidence: false,
        }) as std::sync::Arc<dyn docsuite_convert::PageOcr>)
    } else {
        None
    };
    let opts = ConvertOptions {
        image: ImageToPdfOptions { fit },
        pdf_to_word: PdfToWordOptions {
            mode,
            embed_fonts: !cmd.no_embed_fonts,
            pages,
            ocr_scanned: cmd.ocr,
            page_ocr,
            ..PdfToWordOptions::default()
        },
    };
    let cancel = CancelToken::new();
    let progress = progress_sink(quiet);
    convert(&cmd.input, &cmd.output, &opts, &cancel, &progress).map_err(|e| anyhow::anyhow!("{e}"))
}
