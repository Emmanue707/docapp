package com.waghitech.docapp

import com.waghitech.docapp.core.OutputNames
import com.waghitech.docapp.core.ScanCrop
import com.waghitech.docapp.core.ScanFilter
import com.waghitech.docapp.core.ScanPage
import com.waghitech.docapp.core.ScanSessionOps
import com.waghitech.docapp.core.ScanBitmapProcessor
import com.waghitech.docapp.core.ToolMime
import com.waghitech.docapp.ui.DocTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSessionTest {
    private fun page(id: Int) = ScanPage(sourcePath = "/tmp/scan-$id.jpg")

    @Test
    fun reorderMoveLeft() {
        val pages = listOf(page(1), page(2), page(3))
        val moved = ScanSessionOps.moveLeft(pages, 2)
        assertEquals(listOf("/tmp/scan-1.jpg", "/tmp/scan-3.jpg", "/tmp/scan-2.jpg"), paths(moved))
    }

    @Test
    fun reorderMoveRight() {
        val pages = listOf(page(1), page(2), page(3))
        val moved = ScanSessionOps.moveRight(pages, 0)
        assertEquals(listOf("/tmp/scan-2.jpg", "/tmp/scan-1.jpg", "/tmp/scan-3.jpg"), paths(moved))
    }

    @Test
    fun removePage() {
        val pages = listOf(page(1), page(2), page(3))
        val next = ScanSessionOps.removeAt(pages, 1)
        assertEquals(2, next.size)
        assertEquals("/tmp/scan-1.jpg", next[0].sourcePath)
        assertEquals("/tmp/scan-3.jpg", next[1].sourcePath)
    }

    @Test
    fun rotateClockwiseWraps() {
        val rotated = page(1).copy(rotationSteps = 3).rotateClockwise()
        assertEquals(0, rotated.rotationSteps)
        assertEquals(90, page(1).rotateClockwise().rotationDegrees())
    }

    @Test
    fun cropClampsAndNormalizes() {
        val tight = ScanCrop(0.6f, 0.6f, 0.1f, 0.1f).clamped()
        assertTrue(tight.left < tight.right)
        assertTrue(tight.top < tight.bottom)
        assertTrue(tight.right - tight.left >= ScanCrop.MIN_SPAN)
        assertTrue(tight.bottom - tight.top >= ScanCrop.MIN_SPAN)
    }

    @Test
    fun cropEdgeAdjustRespectsBounds() {
        val base = ScanCrop(0.2f, 0.2f, 0.8f, 0.8f)
        val shifted = ScanBitmapProcessor.adjustCropEdge(base, ScanBitmapProcessor.CropEdge.Left, 0.1f)
        assertTrue(shifted.left > base.left)
        assertTrue(shifted.left < shifted.right)
        assertTrue(shifted.bottom - shifted.top >= ScanCrop.MIN_SPAN)
    }

    @Test
    fun filterEnumValues() {
        assertEquals(4, ScanFilter.entries.size)
        assertEquals(ScanFilter.Original, ScanFilter.valueOf("Original"))
    }

    @Test
    fun scannedPdfOutputName() {
        val name = OutputNames.scannedPdf(1_700_000_000_000L)
        assertTrue(name.startsWith("scan-"))
        assertTrue(name.endsWith(".pdf"))
        assertTrue(name.contains("2023"))
    }

    @Test
    fun scanToolOnHomeGrid() {
        assertTrue(ToolMime.homeTools().contains(DocTool.ScanToPdf))
        assertEquals("tool_scan_pdf", ToolMime.testTag(DocTool.ScanToPdf))
        assertTrue(ToolMime.homeTools().contains(DocTool.CameraOcr))
    }

    @Test
    fun selectedAfterRemove() {
        val pages = listOf(page(1), page(3))
        assertEquals(0, ScanSessionOps.selectedAfterRemove(pages, 0, 1))
        assertEquals(0, ScanSessionOps.selectedAfterRemove(pages, 1, 1))
    }

    private fun paths(pages: List<ScanPage>) = pages.map { it.sourcePath }
}