package com.reiniertutoriales.vireoexplorertv

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class TextViewerTest {
    @Test fun detectsSupportedTextFormats() {
        assertTrue(isTextViewable("notes.txt"))
        assertTrue(isTextViewable("config.json", "application/json"))
        assertTrue(isTextViewable("movie.srt"))
        assertTrue(isTextViewable("release.NFO"))
        assertFalse(isTextViewable("movie.mkv", "video/x-matroska"))
        assertFalse(isTextViewable("archive.zip", "application/zip"))
    }

    @Test fun readsBoundedLinesAndFlagsTruncation() {
        val text = "line1\nline2\nline3"
        val full = readBoundedText(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)), maxBytes = 64)
        assertEquals(listOf("line1", "line2", "line3"), full.lines)
        assertFalse(full.truncated)

        val truncated = readBoundedText(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)), maxBytes = 8)
        assertTrue(truncated.truncated)
    }
}
