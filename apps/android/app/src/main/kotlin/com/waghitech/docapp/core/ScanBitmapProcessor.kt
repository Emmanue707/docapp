package com.waghitech.docapp.core

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ScanBitmapProcessor {
    const val EXPORT_MAX_EDGE = 2048
    const val PREVIEW_MAX_EDGE = 1024

    fun decodeSampled(file: File, maxEdge: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sample = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        return BitmapFactory.decodeFile(file.absolutePath, options)
            ?: error("decode failed: ${file.name}")
    }

    fun computeInSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        if (width <= 0 || height <= 0) {
            return 1
        }
        var sample = 1
        val longest = max(width, height)
        while (longest / sample > maxEdge * 2) {
            sample *= 2
        }
        return sample
    }

    fun readExifRotationSteps(file: File): Int {
        return runCatching {
            when (
                ExifInterface(file.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            ) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 1
                ExifInterface.ORIENTATION_ROTATE_180 -> 2
                ExifInterface.ORIENTATION_ROTATE_270 -> 3
                else -> 0
            }
        }.getOrDefault(0)
    }

    fun renderPageForEdit(page: ScanPage, maxEdge: Int): Bitmap {
        val decoded = decodeSampled(page.sourceFile(), maxEdge)
        val exifSteps = readExifRotationSteps(page.sourceFile())
        val totalSteps = (exifSteps + page.rotationSteps) % 4
        val rotated = rotateSteps(decoded, totalSteps, recycleInput = true)
        return applyFilter(rotated, page.filter, recycleInput = true)
    }

    fun renderPage(page: ScanPage, maxEdge: Int): Bitmap {
        val edited = renderPageForEdit(page, maxEdge)
        return cropNormalized(edited, page.crop.clamped(), recycleInput = true)
    }

    fun exportPageToJpeg(page: ScanPage, out: File, quality: Int = 92): File {
        val bitmap = renderPage(page, EXPORT_MAX_EDGE)
        try {
            FileOutputStream(out).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, quality, stream)
            }
        } finally {
            bitmap.recycle()
        }
        return out
    }

    private fun rotateSteps(source: Bitmap, steps: Int, recycleInput: Boolean): Bitmap {
        if (steps == 0) {
            return source
        }
        val matrix = Matrix().apply { postRotate(steps * 90f) }
        val out =
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (recycleInput && out !== source) {
            source.recycle()
        }
        return out
    }

    private fun cropNormalized(
        source: Bitmap,
        crop: ScanCrop,
        recycleInput: Boolean,
    ): Bitmap {
        val w = source.width
        val h = source.height
        val left = (crop.left * w).roundToInt().coerceIn(0, w - 1)
        val top = (crop.top * h).roundToInt().coerceIn(0, h - 1)
        val right = (crop.right * w).roundToInt().coerceIn(left + 1, w)
        val bottom = (crop.bottom * h).roundToInt().coerceIn(top + 1, h)
        val width = right - left
        val height = bottom - top
        val out = Bitmap.createBitmap(source, left, top, width, height)
        if (recycleInput && out !== source) {
            source.recycle()
        }
        return out
    }

    fun applyFilter(source: Bitmap, filter: ScanFilter, recycleInput: Boolean): Bitmap {
        return when (filter) {
            ScanFilter.Original -> source
            ScanFilter.Enhanced -> {
                val matrix =
                    ColorMatrix(
                        floatArrayOf(
                            1.2f, 0f, 0f, 0f, 12f,
                            0f, 1.2f, 0f, 0f, 12f,
                            0f, 0f, 1.2f, 0f, 12f,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    )
                filteredCopy(source, matrix, recycleInput)
            }
            ScanFilter.Grayscale -> {
                val matrix = ColorMatrix().apply { setSaturation(0f) }
                filteredCopy(source, matrix, recycleInput)
            }
            ScanFilter.BlackAndWhite -> {
                val gray = applyFilter(source, ScanFilter.Grayscale, recycleInput = false)
                val out = Bitmap.createBitmap(gray.width, gray.height, Bitmap.Config.ARGB_8888)
                val pixels = IntArray(gray.width * gray.height)
                gray.getPixels(pixels, 0, gray.width, 0, 0, gray.width, gray.height)
                gray.recycle()
                val threshold = 140
                for (i in pixels.indices) {
                    val c = pixels[i]
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)
                    val lum = (0.299 * r + 0.587 * g + 0.114 * b).roundToInt()
                    pixels[i] = if (lum >= threshold) Color.WHITE else Color.BLACK
                }
                out.setPixels(pixels, 0, out.width, 0, 0, out.width, out.height)
                if (recycleInput) {
                    source.recycle()
                }
                out
            }
        }
    }

    private fun filteredCopy(
        source: Bitmap,
        matrix: ColorMatrix,
        recycleInput: Boolean,
    ): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
        Canvas(out).drawBitmap(source, 0f, 0f, paint)
        if (recycleInput) {
            source.recycle()
        }
        return out
    }

    fun adjustCropEdge(
        crop: ScanCrop,
        edge: CropEdge,
        delta: Float,
    ): ScanCrop {
        val d = delta.coerceIn(-1f, 1f)
        val adjusted =
            when (edge) {
                CropEdge.Left -> crop.copy(left = crop.left + d)
                CropEdge.Right -> crop.copy(right = crop.right + d)
                CropEdge.Top -> crop.copy(top = crop.top + d)
                CropEdge.Bottom -> crop.copy(bottom = crop.bottom + d)
            }
        return adjusted.clamped()
    }

    fun detectAutoCrop(page: ScanPage): ScanCrop {
        val bitmap = renderPageForEdit(page, 256)
        try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return DocumentEdgeDetector.detectFromArgb(pixels, bitmap.width, bitmap.height).asScanCrop()
        } finally {
            bitmap.recycle()
        }
    }

    enum class CropEdge {
        Left,
        Right,
        Top,
        Bottom,
    }
}