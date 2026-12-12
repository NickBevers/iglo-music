package com.nickbevers.iglomusic.library

import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryClientPlaylistTest {
    @Test
    fun sendsEncodedNamesAndJsonAndReturnsTypedWriteResults() = runBlocking {
        val requests = LinkedBlockingQueue<List<String?>>()
        val saved = """{"name":"Été","id":"id","version":"abc","count":0}"""
        val changed = """
            {"name":"Été","id":"id","version":"def","count":0,"missing":1,
             "unavailable":[{"position":0,"id":"song","title":"Lost","artist":"Band","duration":12.5}]}
        """.trimIndent()
        FakeLibrary { exchange ->
            val path = exchange.requestURI.rawPath
            requests.add(listOf(exchange.method, path, exchange.header("If-Match"),
                exchange.header("X-Iglo-Request"), exchange.readBody()))
            when (exchange.method) {
                "GET" -> exchange.reply(200, if (path == "/api/playlists") "[$saved]" else changed)
                "POST" -> if (path.endsWith("/rename")) exchange.reply(409, """{"error":"Taken"}""")
                    else exchange.reply(201, saved)
                "PUT" -> exchange.reply(412, changed)
                else -> exchange.reply(404, """{"error":"Missing"}""")
            }
        }.use { library ->
            val client = LibraryClient(library.address, { null })
            val summary = client.playlists().single()
            assertEquals("id", summary.id)
            assertEquals("abc", summary.version)
            val detail = client.playlist("Été")
            assertEquals("def", detail.version)
            assertEquals("Lost", detail.unavailable.single().title)
            assertEquals(12.5, detail.unavailable.single().duration, 0.0)

            assertEquals(PlaylistWriteResult.Saved(summary), client.createPlaylist("Été"))
            assertEquals(PlaylistWriteResult.Changed(detail), client.putPlaylist("Été", "abc", listOf("song", "song")))
            assertEquals(PlaylistWriteResult.NameTaken, client.renamePlaylist("Été", "abc", "Other"))
            assertEquals(PlaylistWriteResult.Missing, client.deletePlaylist("Été", "abc"))

            val writes = requests.filter { it[0] != "GET" }
            assertEquals(listOf("POST", "PUT", "POST", "DELETE"), writes.map { it[0] })
            assertEquals(listOf("/api/playlists", "/api/playlists/%C3%89t%C3%A9",
                "/api/playlists/%C3%89t%C3%A9/rename", "/api/playlists/%C3%89t%C3%A9"), writes.map { it[1] })
            assertEquals(listOf(null, "\"abc\"", "\"abc\"", "\"abc\""), writes.map { it[2] })
            assertTrue(writes.all { it[3] == "1" })
            assertEquals("Été", JSONObject(writes.first()[4]!!).getString("name"))
            val put = JSONObject(writes[1][4]!!)
            assertTrue(put.getBoolean("exact"))
            assertEquals("""["song","song"]""", put.getJSONArray("tracks").toString())
        }
    }
}
