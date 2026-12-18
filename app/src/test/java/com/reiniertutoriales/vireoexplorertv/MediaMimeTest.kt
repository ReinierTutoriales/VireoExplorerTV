package com.reiniertutoriales.vireoexplorertv
import org.junit.Test
import org.junit.Assert.assertEquals
class MediaMimeTest {
    @Test fun routing() {
        assertEquals("video/*", mediaMime("Movie.MKV", "application/octet-stream"))
        assertEquals("audio/*", mediaMime("Track.FLAC"))
        assertEquals("image/*", mediaMime("photo.avif"))
        assertEquals("audio/mp4", mediaMime("track.mp4", "audio/mp4"))
        assertEquals("application/zip", mediaMime("archive.zip", "application/zip"))
    }
    @Test fun portableFilesUseContainerSpecificTypes() {
        assertEquals("audio/aac", inferFileMime("recording.AAC"))
        assertEquals("audio/x-matroska", inferFileMime("album.MKA"))
        assertEquals("audio/*", mediaMime("book.m4b", "application/octet-stream"))
        assertEquals("video/*", mediaMime("camera.3GPP"))
        assertEquals("video/mp2t", inferFileMime("broadcast.M2T"))
        assertEquals("image/heif", inferFileMime("photo.heif"))
        assertEquals("application/pdf", externalFileMime("renamed.bin", "Application/PDF; charset=utf-8"))
    }

    @Test fun inferredMimeTypes() {
        assertEquals("video/x-matroska", inferFileMime("Film.MKV"))
        assertEquals("audio/flac", inferFileMime("Song.flac"))
        assertEquals("image/png", inferFileMime("Screen.PNG"))
        assertEquals("application/zip", inferFileMime("archive.zip"))
        assertEquals("application/vnd.android.package-archive", inferFileMime("app.apk"))
    }
}
