package com.simplecityapps.localmediaprovider.local.data.room.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** The server music library each song was listed in. Null until the next full sync of a server fills it in. */
val MIGRATION_62_63 =
    object : Migration(62, 63) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL("ALTER TABLE `songs` ADD COLUMN `serverLibraryId` TEXT")
        }
    }
