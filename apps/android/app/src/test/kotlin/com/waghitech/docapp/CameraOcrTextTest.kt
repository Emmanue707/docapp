package com.waghitech.docapp

import com.waghitech.docapp.core.CameraOcrText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraOcrTextTest {
    @Test
    fun normalize_trims_whitespace() {
        assertTrue(CameraOcrText.normalize("  hello  \n") == "hello")
    }

    @Test
    fun empty_result_after_trim() {
        assertTrue(CameraOcrText.isEmptyResult("   \n"))
        assertFalse(CameraOcrText.isEmptyResult("x"))
    }
}