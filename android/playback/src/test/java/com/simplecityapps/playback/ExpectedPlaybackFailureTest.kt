package com.simplecityapps.playback

import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.HttpDataSource
import com.simplecityapps.createSong
import com.simplecityapps.mediaprovider.ServerStreamDeniedException
import com.simplecityapps.playback.engine.MusicAccessException
import io.kotest.matchers.shouldBe
import java.io.FileNotFoundException
import java.io.IOException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExpectedPlaybackFailureTest {
    @Test
    fun `a missing file is expected`() {
        error(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `a bad http status is expected`() {
        error(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `an unsupported container is expected`() {
        error(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `no access to the device's music is expected`() {
        unspecified(MusicAccessException()).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `a lost folder grant is expected`() {
        unspecified(IOException(SecurityException("no grant"))).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `a refused stream is expected`() {
        unspecified(ServerStreamDeniedException(createSong())).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `a missing document is expected`() {
        val cause = IllegalArgumentException("Failed to determine if primary:a.mp3 is child of primary:Music")

        unspecified(IOException(cause)).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `a playback error wrapped by another is still expected`() {
        IllegalStateException(error(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)).isExpectedPlaybackFailure() shouldBe true
    }

    @Test
    fun `a decoder failure is reported`() {
        error(PlaybackException.ERROR_CODE_DECODING_FAILED).isExpectedPlaybackFailure() shouldBe false
    }

    @Test
    fun `a stuck player is reported`() {
        error(PlaybackException.ERROR_CODE_TIMEOUT, IllegalStateException("Player stuck buffering")).isExpectedPlaybackFailure() shouldBe false
    }

    @Test
    fun `a permission error with the permission held is reported`() {
        val cause = FileNotFoundException("open failed: EACCES").initCause(ErrnoException("open", OsConstants.EACCES))

        error(PlaybackException.ERROR_CODE_IO_NO_PERMISSION, cause).isExpectedPlaybackFailure() shouldBe false
    }

    @Test
    fun `another illegal argument is reported`() {
        unspecified(IllegalArgumentException("bad index")).isExpectedPlaybackFailure() shouldBe false
    }

    @Test
    fun `the same causes outside a playback error are reported`() {
        listOf(
            SecurityException("no grant"),
            FileNotFoundException("gone"),
            IllegalArgumentException("Failed to determine if a is child of b"),
            MusicAccessException()
        ).map { it.isExpectedPlaybackFailure() } shouldBe List(4) { false }
    }

    @Test
    fun `a cyclic cause chain ends`() {
        val first = IOException("first")
        first.initCause(IOException("second", first))

        first.isExpectedPlaybackFailure() shouldBe false
    }

    // The codes the rules rely on, as Media3's own exceptions carry them
    @Test
    fun `media3 gives a missing file and a failed request these codes`() {
        val missing = runCatching { FileDataSource().open(DataSpec(Uri.parse("file:///nowhere/a.mp3"))) }.exceptionOrNull()
        (missing as FileDataSource.FileDataSourceException).reason shouldBe PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND

        val dataSpec = DataSpec(Uri.parse("https://music.example.com/a.mp3"))
        listOf(404, 500).forEach { status ->
            HttpDataSource.InvalidResponseCodeException(status, null, null, emptyMap(), dataSpec, ByteArray(0)).reason shouldBe
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        }

        ParserException.createForUnsupportedContainerFeature("unrecognised").contentIsMalformed shouldBe false
    }

    private fun error(code: Int, cause: Throwable? = null) = PlaybackException("Source error", cause, code)

    private fun unspecified(cause: Throwable) = error(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, cause)
}
