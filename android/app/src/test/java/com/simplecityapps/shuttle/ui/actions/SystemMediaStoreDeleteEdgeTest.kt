package com.simplecityapps.shuttle.ui.actions

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SystemMediaStoreDeleteEdgeTest {

    class FakeMediaProvider : ContentProvider() {
        var rows = emptyList<Pair<Long, String>>()
        var failure: RuntimeException? = null

        override fun query(
            uri: Uri,
            projection: Array<String>?,
            selection: String?,
            selectionArgs: Array<String>?,
            sortOrder: String?,
        ): Cursor {
            failure?.let { throw it }
            // MediaStore's path column ignores case
            return MatrixCursor(projection).apply {
                rows.filter { it.second.equals(selectionArgs?.single(), ignoreCase = true) }.forEach { addRow(arrayOf<Any>(it.first, it.second)) }
            }
        }

        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
    }

    private lateinit var provider: FakeMediaProvider
    private val edge = SystemMediaStoreDeleteEdge(ApplicationProvider.getApplicationContext(), Dispatchers.Unconfined)

    @Before
    fun setUp() {
        provider = Robolectric.buildContentProvider(FakeMediaProvider::class.java).create(MediaStore.AUTHORITY).get()
    }

    @Test
    fun `only a row with the path in the same case is found`() = runTest {
        provider.rows = listOf(1L to "/storage/emulated/0/Music/Song.mp3", 2L to "/storage/emulated/0/Music/song.mp3")

        edge.urisAt("/storage/emulated/0/Music/song.mp3") shouldBe listOf(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, 2))
    }

    @Test
    fun `a query that throws finds nothing`() = runTest {
        provider.failure = IllegalStateException("volume gone")

        edge.urisAt("/storage/emulated/0/Music/song.mp3") shouldBe emptyList()
    }
}
