package com.simplecityapps.localmediaprovider.local.data.room.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.simplecityapps.localmediaprovider.local.data.room.database.MediaDatabase
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "migration-62-63-test"

@RunWith(AndroidJUnit4::class)
class Migration62To63Test {
    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            MediaDatabase::class.java
        )

    @Test
    fun `migrate 62 to 63 adds the server library id, empty for the songs already stored`() {
        helper.createDatabase(TEST_DB, 62).apply {
            execSQL(
                "INSERT INTO songs (name, track, disc, duration, year, genres, path, albumArtist, artists, album, size, mimeType, lastModified, playbackPosition, playCount, lastPlayed, blacklisted, mediaProvider, lyrics, grouping, bitRate, bitDepth, sampleRate, channelCount, favouritedAt) " +
                    "VALUES ('Song', 1, 1, 180000, NULL, '', 'jellyfin://item/a', 'Artist', 'Artist', 'Album', 0, 'audio/flac', 0, 0, 5, NULL, 0, 'Jellyfin', NULL, NULL, NULL, NULL, NULL, NULL, NULL)"
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 63, true, MIGRATION_62_63)

        migrated.query("SELECT path, playCount, serverLibraryId FROM songs").use { cursor ->
            cursor.moveToFirst() shouldBe true
            cursor.getString(0) shouldBe "jellyfin://item/a"
            cursor.getInt(1) shouldBe 5
            cursor.isNull(2) shouldBe true
        }
    }
}
