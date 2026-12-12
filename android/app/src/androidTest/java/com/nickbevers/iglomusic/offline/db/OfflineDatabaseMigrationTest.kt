package com.nickbevers.iglomusic.offline.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineDatabaseMigrationTest {
    @get:Rule val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        OfflineDatabase::class.java,
    )

    @Test
    fun migrationFromVersionOneKeepsRowsAndPinCascade() {
        val name = "offline-migration-test.db"
        helper.createDatabase(name, 1).use { db ->
            db.execSQL("INSERT INTO pin VALUES ('ALBUM', 'album', 'Album', 'Artist', 10, 20)")
            db.execSQL("INSERT INTO pin VALUES ('PLAYLIST', 'Mix', 'Mix', NULL, 11, NULL)")
            db.execSQL("INSERT INTO track VALUES ('song', 'Song', 'Artist', 'Album', 'album', 1, 12.5, 'flac', 4)")
            db.execSQL("INSERT INTO track VALUES ('other', 'Other', 'Artist', 'Album', 'album', 2, 15.0, 'flac', 5)")
            db.execSQL("INSERT INTO pin_track VALUES ('ALBUM', 'album', 'song', 0), ('ALBUM', 'album', 'other', 1)")
            db.execSQL("INSERT INTO download VALUES ('song', 'DONE', 4, 4, NULL, NULL, 21)")
            db.execSQL("INSERT INTO cover VALUES ('album', 320, 'DONE')")
        }

        helper.runMigrationsAndValidate(name, 4, true).use { db ->
            db.query("SELECT title, createdAt, lastResolvedAt, missingSince FROM pin WHERE kind = 'ALBUM'").use {
                assertTrue(it.moveToFirst())
                assertEquals("Album", it.getString(0))
                assertEquals(10L, it.getLong(1))
                assertEquals(20L, it.getLong(2))
                assertTrue(it.isNull(3))
                assertFalse(it.moveToNext())
            }
            db.query("SELECT id, albumArtist, disc FROM track ORDER BY id").use {
                for (id in listOf("other", "song")) {
                    assertTrue(it.moveToNext())
                    assertEquals(id, it.getString(0))
                    assertTrue(it.isNull(1))
                    assertTrue(it.isNull(2))
                }
                assertFalse(it.moveToNext())
            }
            db.query("SELECT trackId FROM pin_track ORDER BY position").use {
                assertTrue(it.moveToNext())
                assertEquals("song", it.getString(0))
                assertTrue(it.moveToNext())
                assertEquals("other", it.getString(0))
                assertFalse(it.moveToNext())
            }
            db.query("SELECT bytes FROM download WHERE trackId = 'song' AND state = 'DONE'").use {
                assertTrue(it.moveToFirst())
                assertEquals(4L, it.getLong(0))
            }
            db.query("SELECT size FROM cover WHERE albumId = 'album' AND state = 'DONE'").use {
                assertTrue(it.moveToFirst())
                assertEquals(320, it.getInt(0))
            }
            db.query("SELECT `key`, createdAt, localPlaylistId FROM pin WHERE kind = 'PLAYLIST'").use {
                assertTrue(it.moveToFirst())
                assertEquals("Mix", it.getString(0))
                assertEquals(11L, it.getLong(1))
                assertTrue(it.isNull(2))
            }
            db.setForeignKeyConstraintsEnabled(true)
            db.execSQL("""
                INSERT INTO playlist (localId, serverId, name, baseVersion, dirty, nameDirty, deleted, conflict, updatedAt)
                VALUES ('local', 'share', 'Mix', 'v1', 1, 0, 0, 'BOTH_CHANGED', 22)
            """)
            db.execSQL("""
                INSERT INTO playlist_entry
                    (localId, position, trackId, title, artist, album, albumId, durationSec, extension, unavailable, number, remote, entryId)
                VALUES ('local', 0, 'song', 'Song', 'Artist', 'Album', 'album', 12.5, 'flac', 0, 1, 0, 'local-entry'),
                       ('local', 0, 'missing', 'Missing', '', '', '', 0, '', 1, 0, 1, 'share-entry')
            """)
            db.execSQL("INSERT INTO playlist_remote (localId, name, version) VALUES ('local', 'Mix', 'v2')")
            db.execSQL("DELETE FROM playlist WHERE localId = 'local'")
            db.query("SELECT * FROM playlist_entry").use { assertFalse(it.moveToFirst()) }
            db.query("SELECT * FROM playlist_remote").use { assertFalse(it.moveToFirst()) }
            db.execSQL("DELETE FROM pin WHERE kind = 'ALBUM' AND `key` = 'album'")
            db.query("SELECT * FROM pin_track").use { assertFalse(it.moveToFirst()) }
            db.query("SELECT COUNT(*) FROM track").use {
                assertTrue(it.moveToFirst())
                assertEquals(2, it.getInt(0))
            }
            db.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        }
    }
}
