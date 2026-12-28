package com.waghitech.docapp

import android.content.Intent
import android.net.Uri
import com.waghitech.docapp.core.UriFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UriFilesTest {
    @Test
    fun isWord_matches_mime_and_docx_extension() {
        assertTrue(
            UriFiles.isWord(
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            ),
        )
        assertTrue(UriFiles.isWord("application/octet-stream", "Report.DOCX"))
        assertTrue(!UriFiles.isWord("application/pdf", "file.pdf"))
    }

    @Test
    fun isOdt_matches_mime_and_odt_extension() {
        assertTrue(UriFiles.isOdt("application/vnd.oasis.opendocument.text"))
        assertTrue(UriFiles.isOdt("application/octet-stream", "notes.odt"))
        assertTrue(!UriFiles.isOdt("text/plain", "notes.txt"))
    }

    @Test
    fun uniqueCacheName_distinct_inputs_preserve_extension() {
        val a = UriFiles.uniqueCacheName("document.pdf", "abc12345")
        val b = UriFiles.uniqueCacheName("document.pdf", "def67890")
        assertNotEquals(a, b)
        assertTrue(a.endsWith(".pdf"))
        assertTrue(b.endsWith(".pdf"))
        assertEquals("abc12345_document.pdf", a)
        assertEquals("def67890_document.pdf", b)
    }

    @Test
    fun extractIntentUri_view_returns_data() {
        val uri = Uri.parse("content://example/doc.pdf")
        val intent =
            Intent(Intent.ACTION_VIEW).apply {
                data = uri
            }
        assertEquals(uri, UriFiles.extractIntentUri(intent))
    }

    @Test
    fun extractIntentUri_send_returns_extra_stream() {
        val uri = Uri.parse("content://example/shared.pdf")
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_STREAM, uri)
            }
        assertEquals(uri, UriFiles.extractIntentUri(intent))
    }

    @Test
    fun extractIntentUri_null_for_unknown_action() {
        assertNull(UriFiles.extractIntentUri(Intent(Intent.ACTION_MAIN)))
        assertNull(UriFiles.extractIntentUri(null))
    }
}