package com.simplecityapps.playback.exoplayer

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.Loader
import androidx.media3.exoplayer.util.ReleasableExecutor
import androidx.media3.test.utils.FakeDataSet
import androidx.media3.test.utils.FakeDataSource
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

// Robolectric: real DefaultBandwidthMeter/main-looper prep, exercising Media3's own source selection.
@RunWith(RobolectricTestRunner::class)
class StreamSniffingMediaSourceFactoryTest {
    private val server = FakeStreamServer()
    private val cache = emptyDownloadCache(ApplicationProvider.getApplicationContext())
    private val dataSourceFactory = downloadCacheDataSourceFactory(cache, DefaultHttpDataSource.Factory())

    // The probe loads on the test thread, so preparing a source makes its request before it returns. An HLS source
    // fetches its playlist as soon as it is prepared, so it gets no way to the server: only probes are counted.
    private val factory = StreamSniffingMediaSourceFactory(
        dataSourceFactory,
        DefaultMediaSourceFactory(dataSourceFactory),
        HlsMediaSource.Factory(PlaceholderDataSource.FACTORY),
        newProbeLoader = { Loader(ReleasableExecutor.from(Executor(Runnable::run)) {}) }
    )
    private val caller = MediaSource.MediaSourceCaller { _, _ -> }

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
        cache.release()
    }

    /** A remote song's queue item: a play id fragment on its URI, and its download keyed by the song's path. */
    private fun queuedItem(path: String) = item("$path#7").buildUpon().setCustomCacheKey(path).build()

    /** Puts [bytes] of a song [length] long into the cache under [path], as the DownloadManager does. */
    private fun download(
        path: String,
        length: Int = DOWNLOAD.size,
        bytes: Int = length
    ) {
        val source = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory {
            FakeDataSource(FakeDataSet().newData(path).appendReadData(DOWNLOAD.copyOf(length)).endData())
        }.createDataSource()
        CacheWriter(source, DataSpec.Builder().setUri(path).setKey(path).setLength(bytes.toLong()).build(), null, null).cache()
        // A partial download still knows how long the whole song is.
        val mutations = ContentMetadataMutations()
        ContentMetadataMutations.setContentLength(mutations, length.toLong())
        cache.applyContentMetadataMutations(path, mutations)
    }

    private fun item(
        uri: String,
        mimeType: String? = "Audio/*"
    ) = MediaItem.Builder().setUri(uri).setMimeType(mimeType).build()

    /** Prepares [source] on the main looper, then delivers the probe's result, which picks a child source. */
    private fun resolve(source: StreamSniffingMediaSource): MediaSource {
        source.prepareSource(caller, PlayerId.UNSET, DefaultBandwidthMeter.Builder(RuntimeEnvironment.getApplication()).build())
        shadowOf(Looper.getMainLooper()).idle()
        return checkNotNull(source.childSource).also { source.releaseSource(caller) }
    }

    @Test
    fun `local files and known mime types get the default source without a request`() {
        factory.createMediaSource(item("file:///storage/emulated/0/Music/a.flac", "audio/flac")).shouldBeInstanceOf<ProgressiveMediaSource>()
        factory.createMediaSource(item("${server.baseUrl}/Audio/1/hls", "audio/mpeg")).shouldBeInstanceOf<ProgressiveMediaSource>()
        factory.createMediaSource(item("content://media/external/audio/media/12")).shouldBeInstanceOf<ProgressiveMediaSource>()

        server.requestCount.get() shouldBe 0
    }

    @Test
    fun `creating a sniffing source makes no request until it is prepared`() {
        factory.createMediaSource(item("${server.baseUrl}/Audio/1/hls")).shouldBeInstanceOf<StreamSniffingMediaSource>()

        server.requestCount.get() shouldBe 0
    }

    @Test
    fun `transcoded stream plays through an hls source`() {
        val mediaItem = item("${server.baseUrl}/Audio/1/hls")
        val source = factory.createMediaSource(mediaItem) as StreamSniffingMediaSource

        resolve(source).shouldBeInstanceOf<HlsMediaSource>()
        source.mediaItem shouldBe mediaItem
    }

    @Test
    fun `an item for the same stream with other song data is taken in place, before and after the probe`() {
        val uri = "${server.baseUrl}/Audio/1/hls"
        val retagged = item(uri).buildUpon().setTag("other song data").build()
        val otherStream = item("${server.baseUrl}/Audio/2/hls")

        val unprobed = factory.createMediaSource(item(uri)) as StreamSniffingMediaSource
        unprobed.canUpdateMediaItem(retagged) shouldBe true
        unprobed.canUpdateMediaItem(otherStream) shouldBe false

        val probed = factory.createMediaSource(item(uri)) as StreamSniffingMediaSource
        resolve(probed)
        probed.canUpdateMediaItem(retagged) shouldBe true
        probed.canUpdateMediaItem(otherStream) shouldBe false
        probed.updateMediaItem(retagged)
        probed.mediaItem shouldBe retagged
    }

    @Test
    fun `direct stream plays through a progressive source`() {
        val source = factory.createMediaSource(item("${server.baseUrl}/Audio/1/direct")) as StreamSniffingMediaSource

        resolve(source).shouldBeInstanceOf<ProgressiveMediaSource>()
    }

    @Test
    fun `failed probe falls back to the progressive source`() {
        val source = factory.createMediaSource(item("${server.baseUrl}/Audio/1/rejected")) as StreamSniffingMediaSource

        resolve(source).shouldBeInstanceOf<ProgressiveMediaSource>()
    }

    @Test
    fun `a stream whose probe failed is probed again when it is next prepared`() {
        val source = factory.createMediaSource(item("${server.baseUrl}/Audio/1/hls")) as StreamSniffingMediaSource
        server.refusesToken = true
        resolve(source).shouldBeInstanceOf<ProgressiveMediaSource>()

        server.refusesToken = false

        resolve(source).shouldBeInstanceOf<HlsMediaSource>()
    }

    @Test
    fun `a stream whose probe answered is not probed again when it is next prepared`() {
        val source = factory.createMediaSource(item("${server.baseUrl}/Audio/1/hls")) as StreamSniffingMediaSource
        resolve(source)

        resolve(source).shouldBeInstanceOf<HlsMediaSource>()
        server.requestCount.get() shouldBe 1
    }

    @Test
    fun `a downloaded song plays as progressive without asking the server`() {
        val path = "${server.baseUrl}/Audio/1/hls"
        download(path)
        val source = factory.createMediaSource(queuedItem(path)) as StreamSniffingMediaSource

        resolve(source).shouldBeInstanceOf<ProgressiveMediaSource>()
        server.requestCount.get() shouldBe 0
    }

    @Test
    fun `a partly downloaded song is probed upstream`() {
        val path = "${server.baseUrl}/Audio/1/hls"
        download(path, bytes = DOWNLOAD.size / 2)
        val source = factory.createMediaSource(queuedItem(path)) as StreamSniffingMediaSource

        resolve(source).shouldBeInstanceOf<HlsMediaSource>()
        server.requestCount.get() shouldBe 1
    }

    @Test
    fun `a song that isn't downloaded is probed upstream`() {
        val source = factory.createMediaSource(queuedItem("${server.baseUrl}/Audio/1/hls")) as StreamSniffingMediaSource

        resolve(source).shouldBeInstanceOf<HlsMediaSource>()
        server.requestCount.get() shouldBe 1
    }

    private companion object {
        val DOWNLOAD = ByteArray(2048) { 1 }
    }
}
