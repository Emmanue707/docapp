package com.waghitech.docapp.core

import kotlin.math.max
import kotlin.math.min

object DocumentEdgeDetector {
    data class NormalizedRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        fun asScanCrop(): ScanCrop = ScanCrop(left, top, right, bottom).clamped()
    }

    private const val MAX_GRID = 256
    private const val SAFETY_MARGIN = 0.012f
    private const val MIN_AREA_RATIO = 0.08f
    private const val MIN_CONTRAST = 8f
    private const val HIGH_CONFIDENCE_CONTRAST = 15f

    private val FULL = NormalizedRect(0f, 0f, 1f, 1f)

    fun detectFromArgb(pixels: IntArray, width: Int, height: Int): NormalizedRect {
        if (width < 4 || height < 4 || pixels.size < width * height) {
            return FULL
        }
        val (gridW, gridH, lum) = downscaleArgb(pixels, width, height, MAX_GRID)
        return detectFromLuminance(lum, gridW, gridH)
    }

    fun detectFromLuminance(luminance: FloatArray, width: Int, height: Int): NormalizedRect {
        if (width < 4 || height < 4 || luminance.size != width * height) {
            return FULL
        }
        val colMean = FloatArray(width)
        val rowMean = FloatArray(height)
        for (y in 0 until height) {
            var sum = 0f
            val row = y * width
            for (x in 0 until width) {
                sum += luminance[row + x]
            }
            rowMean[y] = sum / width
        }
        for (x in 0 until width) {
            var sum = 0f
            for (y in 0 until height) {
                sum += luminance[y * width + x]
            }
            colMean[x] = sum / height
        }

        val band = max(1, (min(width, height) * 0.08f).toInt())
        var borderSum = 0f
        var borderCount = 0
        for (y in 0 until band) {
            borderSum += rowMean[y]
            borderCount++
        }
        for (y in height - band until height) {
            borderSum += rowMean[y]
            borderCount++
        }
        for (x in 0 until band) {
            borderSum += colMean[x]
            borderCount++
        }
        for (x in width - band until width) {
            borderSum += colMean[x]
            borderCount++
        }
        val borderLum = borderSum / borderCount

        val peakLum = max(colMean.max(), rowMean.max())
        val contrast = peakLum - borderLum
        if (contrast < MIN_CONTRAST) {
            return FULL
        }

        val threshold = borderLum + contrast * 0.4f
        fun foreground(value: Float): Boolean = value > threshold

        var left = 0
        while (left < width && !foreground(colMean[left])) {
            left++
        }
        var right = width - 1
        while (right > left && !foreground(colMean[right])) {
            right--
        }
        var top = 0
        while (top < height && !foreground(rowMean[top])) {
            top++
        }
        var bottom = height - 1
        while (bottom > top && !foreground(rowMean[bottom])) {
            bottom--
        }

        val areaRatio = ((right - left + 1f) * (bottom - top + 1f)) / (width * height)
        if (areaRatio < MIN_AREA_RATIO || left >= right || top >= bottom) {
            return FULL
        }

        var l = left.toFloat() / width
        var t = top.toFloat() / height
        var r = (right + 1f) / width
        var b = (bottom + 1f) / height

        if (contrast >= HIGH_CONFIDENCE_CONTRAST) {
            l = (l - SAFETY_MARGIN).coerceAtLeast(0f)
            t = (t - SAFETY_MARGIN).coerceAtLeast(0f)
            r = (r + SAFETY_MARGIN).coerceAtMost(1f)
            b = (b + SAFETY_MARGIN).coerceAtMost(1f)
        }

        return NormalizedRect(l, t, r, b)
    }

    private fun downscaleArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxEdge: Int,
    ): Triple<Int, Int, FloatArray> {
        val longest = max(width, height)
        if (longest <= maxEdge) {
            return Triple(width, height, pixels.toLuminance())
        }
        val scale = maxEdge.toFloat() / longest
        val outW = max(4, (width * scale).toInt())
        val outH = max(4, (height * scale).toInt())
        val lum = FloatArray(outW * outH)
        for (y in 0 until outH) {
            val sy = (y.toFloat() / outH * height).toInt().coerceIn(0, height - 1)
            for (x in 0 until outW) {
                val sx = (x.toFloat() / outW * width).toInt().coerceIn(0, width - 1)
                lum[y * outW + x] = argbLuminance(pixels[sy * width + sx])
            }
        }
        return Triple(outW, outH, lum)
    }

    private fun IntArray.toLuminance(): FloatArray =
        FloatArray(size) { i -> argbLuminance(this[i]) }

    private fun argbLuminance(pixel: Int): Float {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        return (0.299f * r + 0.587f * g + 0.114f * b)
    }
}