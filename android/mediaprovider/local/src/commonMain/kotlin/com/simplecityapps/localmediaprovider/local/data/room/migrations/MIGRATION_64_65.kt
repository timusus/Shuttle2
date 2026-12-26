package com.simplecityapps.localmediaprovider.local.data.room.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Gives favourite toggles a state. Those already queued are marked as the upgrade's: they were stored favourites rather
 * than taps, so sending them mustn't replace ratings on the server.
 */
val MIGRATION_64_65 =
    object : Migration(64, 65) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL("ALTER TABLE pending_favourites ADD COLUMN state TEXT NOT NULL DEFAULT 'Unsent'")
            connection.execSQL("UPDATE pending_favourites SET state = 'Upgrade'")
            connection.execSQL("ALTER TABLE removed_songs ADD COLUMN pendingState TEXT")
            connection.execSQL("UPDATE removed_songs SET pendingState = 'Upgrade' WHERE pendingChangedAt IS NOT NULL")
        }
    }
