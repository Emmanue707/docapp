package com.waghitech.docapp.core

import android.content.Context
import java.io.File

object ScanFiles {
    fun cameraDir(context: Context): File =
        File(context.cacheDir, "camera").also { it.mkdirs() }

    fun scansDir(context: Context): File =
        File(context.cacheDir, "scans").also { it.mkdirs() }

    fun newCameraCapture(context: Context): File {
        val dir = cameraDir(context)
        return File(dir, "capture-${System.nanoTime()}.jpg")
    }

    fun deleteIfEmpty(file: File) {
        if (file.exists() && file.length() == 0L) {
            file.delete()
        }
    }

    fun deleteQuietly(file: File) {
        runCatching { file.delete() }
    }

    fun cleanupPages(pages: List<ScanPage>) {
        pages.forEach { deleteQuietly(it.sourceFile()) }
    }

    fun cleanupFiles(files: Collection<File>) {
        files.forEach { deleteQuietly(it) }
    }
}