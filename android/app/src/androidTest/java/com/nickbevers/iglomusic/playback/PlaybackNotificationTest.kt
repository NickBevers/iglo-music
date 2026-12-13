package com.nickbevers.iglomusic.playback

import android.app.NotificationManager
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nickbevers.iglomusic.IgloMusicApplication
import com.nickbevers.iglomusic.offline.OfflineFileStore
import com.nickbevers.iglomusic.offline.db.DownloadEntity
import com.nickbevers.iglomusic.offline.db.DownloadState
import com.nickbevers.iglomusic.offline.db.OfflineDatabase
import com.nickbevers.iglomusic.offline.db.PinEntity
import com.nickbevers.iglomusic.offline.db.PinKind
import com.nickbevers.iglomusic.offline.db.PinTrackEntity
import com.nickbevers.iglomusic.offline.db.TrackEntity
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class PlaybackNotificationTest {
    @Test
    fun stopForHandoffRemovesTheDetachedMediaNotification() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as IgloMusicApplication
        val id = "notification-${UUID.randomUUID()}"
        val file = OfflineFileStore(app.filesDir).song(id, "wav")
        val database = OfflineDatabase.open(app)
        assertNull(database.openHelper.databaseName)
        val oldQueue = app.queueStore.load()
        val notifications = app.getSystemService(NotificationManager::class.java)
        val track = TrackEntity(id, "Notification test", "", "", "", 1, 25.0, "wav", null, "", 1)
        try {
            withContext(Dispatchers.IO) {
                file.parentFile?.mkdirs()
                file.writeBytes(silentWave())
                database.transaction {
                    database.tracks().upsert(listOf(track))
                    database.pins().upsert(PinEntity(PinKind.SONG, id, track.title, null, 0, 0))
                    database.pins().insertTracks(listOf(PinTrackEntity(PinKind.SONG, id, id, 0)))
                    database.downloads().upsert(DownloadEntity(id, DownloadState.DONE, updatedAt = 0))
                }
            }

            val queue = QueueSnapshot(
                listOf(QueueEntry(0, PlaybackTrack.from(track))), listOf(0), 0, 0,
                shuffle = false, repeat = PlaybackRepeat.OFF,
            )
            repeat(3) { run ->
                app.queueStore.save(queue)
                verifyStopForHandoff(app, notifications, id, run + 1)
            }
        } finally {
            app.queueStore.save(oldQueue)
            withContext(Dispatchers.IO) {
                database.pins().delete(PinKind.SONG, id)
                database.openHelper.writableDatabase.execSQL("DELETE FROM track WHERE id = ?", arrayOf(id))
                file.delete()
            }
        }
        Unit
    }

    private suspend fun verifyStopForHandoff(
        app: IgloMusicApplication,
        notifications: NotificationManager,
        id: String,
        run: Int,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val controller = LocalPlaybackController(app, scope, flowOf(setOf(id)), flowOf(false)) { null }
        var stopped = false
        try {
            coroutineScope {
                val observer = launch { controller.state.collect {} }
                try {
                    withTimeout(10_000) {
                        controller.state.first { it.currentTrack?.id == id && it.status == PlaybackStatus.PAUSED }
                    }
                    controller.resumeForHandoff()
                    withTimeout(10_000) {
                        controller.state.first { it.status == PlaybackStatus.PLAYING }
                        while (!notifications.hasMediaNotification()) delay(25)
                    }
                    controller.pauseForHandoff()
                    withTimeout(5_000) { controller.state.first { it.status == PlaybackStatus.PAUSED } }
                    delay(1_000)
                    assertTrue("Run $run: pausing playback removed the notification.", notifications.hasMediaNotification())
                } finally {
                    observer.cancelAndJoin()
                }
            }

            controller.stopForHandoff()
            stopped = true
            delay(1_000)
            assertFalse("Run $run: a notification remained or returned after handoff.", notifications.hasMediaNotification())
            assertEquals(listOf(id), app.queueStore.load().entries.map { it.track.id })
        } finally {
            if (!stopped) runCatching { controller.stopForHandoff() }
            scope.cancel()
        }
    }

    private fun NotificationManager.hasMediaNotification() =
        activeNotifications.any { it.id == DefaultMediaNotificationProvider.DEFAULT_NOTIFICATION_ID }

    private fun silentWave(): ByteArray {
        val sampleRate = 8_000
        val bytes = sampleRate * 25 * 2
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".encodeToByteArray())
            putInt(36 + bytes)
            put("WAVEfmt ".encodeToByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(sampleRate * 2)
            putShort(2)
            putShort(16)
            put("data".encodeToByteArray())
            putInt(bytes)
        }.array()
    }
}
