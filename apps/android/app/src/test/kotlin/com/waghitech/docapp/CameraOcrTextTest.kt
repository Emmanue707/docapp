package com.waghitech.docapp

import com.waghitech.docapp.core.CameraOcrText
import org.junit.Assert.assertEquals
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

    @Test
    fun join_single_page_has_no_header() {
        assertEquals("hello", CameraOcrText.joinPageTexts(listOf("hello")))
    }

    @Test
    fun join_multi_page_uses_separators_from_page_two() {
        val joined = CameraOcrText.joinPageTexts(listOf("one", "two", "three"))
        assertTrue(joined.startsWith("one\n\n--- Page 2 ---\ntwo\n\n--- Page 3 ---\nthree"))
    }
}