package com.simplecityapps.localmediaprovider.local.data.room.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.simplecityapps.localmediaprovider.local.data.room.database.MediaDatabase
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "migration-63-64-test"

@RunWith(AndroidJUnit4::class)
class Migration63To64Test {
    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            MediaDatabase::class.java
        )

    @Test
    fun `migrate 63 to 64 adds usable tombstone tables`() {
        helper.createDatabase(TEST_DB, 63).apply {
            execSQL("INSERT INTO playlists (name, sortOrder, sortDescending, mediaProvider, externalId) VALUES ('Mix', 'Position', 0, 'Shuttle', NULL)")
            close()
        }

        val migrated = helper.runMigrationsAndValidate(TEST_DB, 64, true, MIGRATION_63_64)

        migrated.execSQL("INSERT INTO removed_playlist_entries (playlistId, mediaProvider, path, sortOrder) VALUES (1, 'Shuttle', '/a.mp3', 0)")
        migrated.query("SELECT COUNT(*) FROM removed_songs").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0) shouldBe 0
        }
        migrated.query("SELECT COUNT(*) FROM removed_playlist_entries").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0) shouldBe 1
        }
    }
}
