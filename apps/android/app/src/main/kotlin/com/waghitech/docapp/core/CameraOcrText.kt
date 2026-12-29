package com.waghitech.docapp.core

object CameraOcrText {
    fun normalize(raw: String): String = raw.trim()

    fun isEmptyResult(raw: String): Boolean = normalize(raw).isEmpty()

    fun joinPageTexts(pages: List<String>): String {
        if (pages.isEmpty()) {
            return ""
        }
        val normalized = pages.map { normalize(it) }
        if (normalized.size == 1) {
            return normalized[0]
        }
        return buildString {
            normalized.forEachIndexed { index, text ->
                if (index > 0) {
                    if (isNotEmpty()) {
                        append("\n\n")
                    }
                    append("--- Page ")
                    append(index + 1)
                    append(" ---")
                    if (text.isNotEmpty()) {
                        append("\n")
                        append(text)
                    }
                } else {
                    append(text)
                }
            }
        }
    }
}