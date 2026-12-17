package com.reiniertutoriales.vireoexplorertv

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackErrorTest {
    @Test fun distinguishesSmbReadFromLocalReadAndDecoderFailure() {
        assertEquals(R.string.player_error_remote_read, playbackErrorMessage(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, true))
        assertEquals(R.string.player_error_read, playbackErrorMessage(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, false))
        assertEquals(R.string.player_error_codec, playbackErrorMessage(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, true))
        assertEquals(R.string.player_error_container_malformed, playbackErrorMessage(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, true))
    }
}
