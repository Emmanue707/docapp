package com.waghitech.docapp

import com.waghitech.docapp.core.PageCacheKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PdfRenderHelperTest {
    @Test
    fun pageCacheKey_distinguishesIndexWidthAndScale() {
        val a = PageCacheKey(index = 0, widthPx = 1080, scalePercent = 100)
        val b = PageCacheKey(index = 0, widthPx = 1080, scalePercent = 150)
        val c = PageCacheKey(index = 1, widthPx = 1080, scalePercent = 100)
        val d = PageCacheKey(index = 0, widthPx = 720, scalePercent = 100)

        assertEquals(a, PageCacheKey(0, 1080, 100))
        assertNotEquals(a, b)
        assertNotEquals(a, c)
        assertNotEquals(a, d)
    }
}