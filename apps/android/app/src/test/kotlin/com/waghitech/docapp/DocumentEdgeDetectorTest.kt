package com.waghitech.docapp

import com.waghitech.docapp.core.DocumentEdgeDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentEdgeDetectorTest {
    @Test
    fun bright_rectangle_on_dark_background() {
        val width = 120
        val height = 80
        val lum = FloatArray(width * height) { 25f }
        val left = 20
        val top = 15
        val right = 95
        val bottom = 65
        for (y in top until bottom) {
            for (x in left until right) {
                lum[y * width + x] = 230f
            }
        }
        val rect = DocumentEdgeDetector.detectFromLuminance(lum, width, height)
        assertTrue(rect.left > 0.12f)
        assertTrue(rect.top > 0.08f)
        assertTrue(rect.right < 0.92f)
        assertTrue(rect.bottom < 0.92f)
        assertTrue((rect.right - rect.left) > 0.4f)
        assertTrue((rect.bottom - rect.top) > 0.4f)
    }

    @Test
    fun uniform_image_returns_full_frame() {
        val width = 64
        val height = 64
        val lum = FloatArray(width * height) { 128f }
        val rect = DocumentEdgeDetector.detectFromLuminance(lum, width, height)
        assertEquals(0f, rect.left)
        assertEquals(0f, rect.top)
        assertEquals(1f, rect.right)
        assertEquals(1f, rect.bottom)
    }
}