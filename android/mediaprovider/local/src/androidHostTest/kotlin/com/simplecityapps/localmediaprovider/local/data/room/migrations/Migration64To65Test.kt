package com.simplecityapps.localmediaprovider.local.data.room.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.simplecityapps.localmediaprovider.local.data.room.database.MediaDatabase
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "migration-64-65-test"

@RunWith(AndroidJUnit4::class)
class Migration64To65Test {
    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            MediaDatabase::class.java
        )

    @Test
    fun `migrate 64 to 65 marks the favourites already queued as the upgrade's`() {
        helper.createDatabase(TEST_DB, 64).apply {
            execSQL(
                "INSERT INTO songs (id, name, track, disc, duration, genres, path, albumArtist, artists, album, size, mimeType, lastModified, playbackPosition, playCount, blacklisted, mediaProvider) " +
                    "VALUES (1, 'Song', 1, 1, 180000, '', 'plex:///library/metadata/1', 'Artist', 'Artist', 'Album', 0, 'audio/flac', 0, 0, 0, 0, 'Plex')"
            )
            execSQL("INSERT INTO pending_favourites (songId, favourite, changedAt) VALUES (1, 1, 1234)")
            execSQL(
                "INSERT INTO removed_songs (mediaProvider, path, removedAt, playCount, playbackPosition, blacklisted, pendingFavourite, pendingChangedAt) " +
                    "VALUES ('Plex', 'plex:///library/metadata/2', 1, 0, 0, 0, 1, 1234), ('Plex', 'plex:///library/metadata/3', 1, 0, 0, 0, NULL, NULL)"
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 65, true, MIGRATION_64_65)

        migrated.query("SELECT state FROM pending_favourites").use { cursor ->
            cursor.moveToFirst() shouldBe true
            cursor.getString(0) shouldBe "Upgrade"
        }
        migrated.query("SELECT pendingState FROM removed_songs ORDER BY path").use { cursor ->
            cursor.moveToFirst() shouldBe true
            cursor.getString(0) shouldBe "Upgrade"
            cursor.moveToNext() shouldBe true
            cursor.isNull(0) shouldBe true
        }
    }
}
