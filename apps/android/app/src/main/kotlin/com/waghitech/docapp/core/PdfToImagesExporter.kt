package com.waghitech.docapp.core

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class PdfImageFormat(
    val ext: String,
    val mime: String,
    val compressFormat: Bitmap.CompressFormat,
    val quality: Int,
) {
    Png("png", "image/png", Bitmap.CompressFormat.PNG, 100),
    Jpeg("jpg", "image/jpeg", Bitmap.CompressFormat.JPEG, 92),
}

object PdfToImagesExporter {
    private const val TARGET_WIDTH_PX = 1600

    suspend fun export(
        pdf: File,
        pages: List<Int>,
        format: PdfImageFormat,
        workDir: File,
        stem: String,
        onProgress: (done: Int, total: Int, stage: String) -> Unit,
    ): List<ProducedFile> =
        withContext(Dispatchers.IO) {
            val total = pages.size
            val produced = mutableListOf<ProducedFile>()
            ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    pages.forEachIndexed { index, pageNum ->
                        ensureActive()
                        val human = index + 1
                        onProgress(
                            human,
                            total,
                            "Rendering page $human of $total",
                        )
                        val pageIndex = pageNum - 1
                        if (pageIndex < 0 || pageIndex >= renderer.pageCount) {
                            error("page $pageNum out of range")
                        }
                        renderer.openPage(pageIndex).use { page ->
                            val scale = (TARGET_WIDTH_PX.toFloat() / page.width.toFloat()).coerceAtLeast(1f)
                            val w = (page.width * scale).toInt().coerceAtLeast(1)
                            val h = (page.height * scale).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            val matrix = Matrix().apply { setScale(scale, scale) }
                            page.render(bmp, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            val publicName = OutputNames.pageImage(stem, pageNum, format.ext)
                            val out = File(workDir, publicName)
                            FileOutputStream(out).use { stream ->
                                if (!bmp.compress(format.compressFormat, format.quality, stream)) {
                                    error("encode failed")
                                }
                            }
                            bmp.recycle()
                            produced.add(ProducedFile(out, publicName, format.mime))
                        }
                    }
                }
            }
            produced
        }
}