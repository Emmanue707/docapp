package com.waghitech.docapp.core

import com.waghitech.docapp.ui.DocTool

object ToolMime {
    fun openTypes(tool: DocTool): Array<String> =
        when (tool) {
            DocTool.Merge,
            DocTool.Split,
            DocTool.Rotate,
            DocTool.Compress,
            DocTool.Delete,
            DocTool.Reorder,
            DocTool.Crop,
            DocTool.AddText,
            DocTool.AddImage,
            DocTool.Sign,
            DocTool.PdfToWord,
            DocTool.Ocr,
            DocTool.ExtractText,
            DocTool.ProtectPdf,
            DocTool.UnlockPdf,
            DocTool.VerifySignatures,
            DocTool.PdfToImages,
            -> arrayOf("application/pdf")
            DocTool.ScanToPdf,
            DocTool.CameraOcr,
            -> arrayOf("image/*")
            DocTool.ImagesToPdf -> arrayOf("image/*")
            DocTool.OdtToWord ->
                arrayOf(
                    "application/vnd.oasis.opendocument.text",
                    "application/octet-stream",
                )
            DocTool.WordToOdt,
            DocTool.WordToPdf,
            ->
                arrayOf(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/octet-stream",
                )
            DocTool.OdtToPdf ->
                arrayOf(
                    "application/vnd.oasis.opendocument.text",
                    "application/octet-stream",
                )
            DocTool.Share,
            DocTool.Save,
            -> arrayOf("*/*")
        }

    fun multiSelect(tool: DocTool): Boolean =
        tool == DocTool.Merge || tool == DocTool.ImagesToPdf

    fun testTag(tool: DocTool): String = "tool_${tagSlug(tool)}"

    private fun tagSlug(tool: DocTool): String =
        when (tool) {
            DocTool.PdfToWord -> "pdf_word"
            DocTool.ScanToPdf -> "scan_pdf"
            DocTool.CameraOcr -> "camera_ocr"
            DocTool.ImagesToPdf -> "images_pdf"
            DocTool.OdtToWord -> "odt_word"
            DocTool.WordToOdt -> "word_odt"
            DocTool.WordToPdf -> "word_pdf"
            DocTool.OdtToPdf -> "odt_pdf"
            DocTool.ExtractText -> "extract_text"
            DocTool.VerifySignatures -> "verify_signatures"
            DocTool.PdfToImages -> "pdf_images"
            else -> tool.name.lowercase()
        }

    fun homeTools(): List<DocTool> =
        listOf(
            DocTool.PdfToWord,
            DocTool.Merge,
            DocTool.Split,
            DocTool.Rotate,
            DocTool.Compress,
            DocTool.Delete,
            DocTool.Reorder,
            DocTool.Crop,
            DocTool.AddText,
            DocTool.AddImage,
            DocTool.Sign,
            DocTool.Ocr,
            DocTool.CameraOcr,
            DocTool.ScanToPdf,
            DocTool.ImagesToPdf,
            DocTool.OdtToWord,
            DocTool.WordToOdt,
            DocTool.WordToPdf,
            DocTool.OdtToPdf,
            DocTool.ExtractText,
            DocTool.ProtectPdf,
            DocTool.UnlockPdf,
            DocTool.VerifySignatures,
            DocTool.PdfToImages,
        )

    fun outputMime(path: String): String {
        val lower = path.lowercase()
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".docx") ->
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            lower.endsWith(".odt") -> "application/vnd.oasis.opendocument.text"
            lower.endsWith(".txt") -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}