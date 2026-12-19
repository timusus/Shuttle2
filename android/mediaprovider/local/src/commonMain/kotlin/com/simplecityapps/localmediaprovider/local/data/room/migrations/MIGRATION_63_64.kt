package com.simplecityapps.localmediaprovider.local.data.room.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** Adds the tombstones that keep a removed song's history, and its places in local playlists, for 30 days. */
val MIGRATION_63_64 =
    object : Migration(63, 64) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `removed_songs` (`mediaProvider` TEXT NOT NULL, `path` TEXT NOT NULL, `externalId` TEXT, `removedAt` INTEGER NOT NULL, `playCount` INTEGER NOT NULL, " +
                    "`lastPlayed` INTEGER, `lastCompleted` INTEGER, `playbackPosition` INTEGER NOT NULL, `blacklisted` INTEGER NOT NULL, `favouritedAt` INTEGER, `dateAdded` INTEGER, " +
                    "`pendingFavourite` INTEGER, `pendingChangedAt` INTEGER, PRIMARY KEY(`mediaProvider`, `path`))"
            )
            connection.execSQL(
                "CREATE TABLE IF NOT EXISTS `removed_playlist_entries` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, `mediaProvider` TEXT NOT NULL, " +
                    "`path` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )"
            )
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_removed_playlist_entries_playlistId` ON `removed_playlist_entries` (`playlistId`)")
            connection.execSQL("CREATE INDEX IF NOT EXISTS `index_removed_playlist_entries_mediaProvider_path` ON `removed_playlist_entries` (`mediaProvider`, `path`)")
        }
    }
