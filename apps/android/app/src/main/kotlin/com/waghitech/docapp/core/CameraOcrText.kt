package com.waghitech.docapp.core

object CameraOcrText {
    fun normalize(raw: String): String = raw.trim()

    fun isEmptyResult(raw: String): Boolean = normalize(raw).isEmpty()
}