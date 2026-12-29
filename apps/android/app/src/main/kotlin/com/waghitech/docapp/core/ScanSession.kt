package com.waghitech.docapp.core

import java.io.File

enum class ScanFilter {
    Original,
    Enhanced,
    Grayscale,
    BlackAndWhite,
}

data class ScanCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    fun clamped(minSpan: Float = MIN_SPAN): ScanCrop {
        var l = left.coerceIn(0f, 1f)
        var t = top.coerceIn(0f, 1f)
        var r = right.coerceIn(0f, 1f)
        var b = bottom.coerceIn(0f, 1f)
        if (r - l < minSpan) {
            val mid = (l + r) / 2f
            l = (mid - minSpan / 2f).coerceIn(0f, 1f - minSpan)
            r = (l + minSpan).coerceAtMost(1f)
            l = r - minSpan
        }
        if (b - t < minSpan) {
            val mid = (t + b) / 2f
            t = (mid - minSpan / 2f).coerceIn(0f, 1f - minSpan)
            b = (t + minSpan).coerceAtMost(1f)
            t = b - minSpan
        }
        if (l > r) {
            val tmp = l
            l = r
            r = tmp
        }
        if (t > b) {
            val tmp = t
            t = b
            b = tmp
        }
        return ScanCrop(l, t, r, b)
    }

    companion object {
        const val MIN_SPAN = 0.05f
        val Full = ScanCrop()
    }
}

data class ScanPage(
    val sourcePath: String,
    val rotationSteps: Int = 0,
    val crop: ScanCrop = ScanCrop.Full,
    val filter: ScanFilter = ScanFilter.Original,
) {
    fun sourceFile(): File = File(sourcePath)

    fun rotateClockwise(): ScanPage = copy(rotationSteps = (rotationSteps + 1) % 4)

    fun rotationDegrees(): Int = (rotationSteps % 4) * 90
}

object ScanSessionOps {
    fun moveLeft(pages: List<ScanPage>, index: Int): List<ScanPage> {
        if (index <= 0 || index >= pages.size) {
            return pages
        }
        val next = pages.toMutableList()
        val page = next.removeAt(index)
        next.add(index - 1, page)
        return next
    }

    fun moveRight(pages: List<ScanPage>, index: Int): List<ScanPage> {
        if (index < 0 || index >= pages.size - 1) {
            return pages
        }
        val next = pages.toMutableList()
        val page = next.removeAt(index)
        next.add(index + 1, page)
        return next
    }

    fun removeAt(pages: List<ScanPage>, index: Int): List<ScanPage> {
        if (index !in pages.indices) {
            return pages
        }
        return pages.filterIndexed { i, _ -> i != index }
    }

    fun selectedAfterRemove(pages: List<ScanPage>, removedIndex: Int, previousSelected: Int): Int {
        if (pages.isEmpty()) {
            return 0
        }
        return when {
            previousSelected > removedIndex -> previousSelected - 1
            previousSelected == removedIndex ->
                (removedIndex - 1).coerceAtLeast(0).coerceAtMost(pages.lastIndex)
            previousSelected >= pages.size -> pages.lastIndex
            else -> previousSelected
        }.coerceIn(0, pages.lastIndex)
    }

    fun selectedAfterMove(pages: List<ScanPage>, from: Int, to: Int, previousSelected: Int): Int =
        when (previousSelected) {
            from -> to
            in (minOf(from, to) + 1)..maxOf(from, to) ->
                if (from < to) {
                    previousSelected - 1
                } else {
                    previousSelected + 1
                }
            else -> previousSelected
        }.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
}