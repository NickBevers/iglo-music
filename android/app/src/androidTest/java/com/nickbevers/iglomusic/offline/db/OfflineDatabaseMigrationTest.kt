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
            db.execSQL("INSERT INTO track VALUES ('song', 'Song', 'Artist', 'Album', 'album', 1, 12.5, 'flac', 4)")
            db.execSQL("INSERT INTO track VALUES ('other', 'Other', 'Artist', 'Album', 'album', 2, 15.0, 'flac', 5)")
            db.execSQL("INSERT INTO pin_track VALUES ('ALBUM', 'album', 'song', 0), ('ALBUM', 'album', 'other', 1)")
            db.execSQL("INSERT INTO download VALUES ('song', 'DONE', 4, 4, NULL, NULL, 21)")
            db.execSQL("INSERT INTO cover VALUES ('album', 320, 'DONE')")
        }

        helper.runMigrationsAndValidate(name, 3, true).use { db ->
            db.query("SELECT title, createdAt, lastResolvedAt, missingSince FROM pin").use {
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
            db.setForeignKeyConstraintsEnabled(true)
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
