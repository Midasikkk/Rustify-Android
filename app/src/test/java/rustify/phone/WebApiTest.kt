package rustify.phone

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.*
import java.util.Collections

class WebApiTest {
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val kept = mutableListOf<String>()
    private var clock = 1_000_000L
    private var server: HttpServer? = null
    private val TOKEN = """{"access_token":"a","expires_in":3600}"""

    private fun api(refresh: String = "old", answer: (String, Int) -> Pair<Int, String>): WebApi {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); server = s
        s.executor = java.util.concurrent.Executors.newCachedThreadPool()
        s.createContext("/") { e ->
            val what = "${e.requestMethod} ${e.requestURI} ${e.requestBody.readBytes().decodeToString()}".trim()
            val n = synchronized(asked) { asked += what; asked.count { it == what } }
            val (code, body) = if ("/api/token" in what) 200 to TOKEN else answer(what, n)
            if (code == 429) e.responseHeaders.add("Retry-After", body.ifEmpty { "0" })
            val bytes = body.toByteArray(); e.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong()); e.responseBody.use { it.write(bytes) }
        }
        s.start()
        return WebApi(OkHttpClient(), Places.all("http://127.0.0.1:${s.address.port}"), "client", refresh, { clock }) { kept += it }
    }
    @After fun stop() { server?.stop(0) }
    private fun song(n: Int) = """{"uri":"spotify:track:$n","name":"S$n","duration_ms":1000,"artists":[{"name":"A","uri":"a"}],"album":{"name":"B","uri":"b","images":[{"url":"big","width":640},{"url":"mid","width":300},{"url":"tiny","width":64}]}}"""

    @Test fun `a playlist comes in pages and is asked for again only after a change`() {
        val api = api { what, _ ->
            200 to if ("/items" !in what) """{"name":"L","snapshot_id":"s1","owner":{"id":"me","display_name":"anna"},"images":[{"url":"p","width":300}]}"""
            else { val from = Regex("offset=(\\d+)").find(what)!!.groupValues[1].toInt(); """{"total":150,"items":[${(from until minOf(from + 100, 150)).joinToString(",") { if (it == 4) """{"added_at":"2024","item":null}""" else """{"added_at":"2024","item":${song(it)}}""" }}]}""" }
        }
        val list = api.list("spotify:playlist:x", null, "me")
        assertEquals(listOf("L", "p", "anna", 150, true), listOf(list.name, list.cover, list.by, list.tracks.size, list.mine))
        assertEquals(listOf("tiny", "mid"), list.tracks[0].run { listOf(cover, coverLarge) }); assertEquals("Недоступный трек", list.tracks[4].name); assertFalse(list.tracks[4].playable)
        asked.clear()
        assertEquals(list, api.list("spotify:playlist:x", list, "me")); assertEquals(1, asked.size)
    }

    @Test fun `of the liked songs only the new ones are asked for`() {
        val api = api { _, _ -> 200 to """{"total":61,"items":[${(0 until 50).joinToString(",") { """{"added_at":"t$it","track":${song(it)}}""" }}]}""" }
        val old = Tracks(LIKED, snapshot = "x", tracks = (1..60).map { Track("spotify:track:$it") })
        assertEquals((0..60).map { "spotify:track:$it" }, api.list(LIKED, old, "me").tracks.map { it.uri })
        assertEquals(1, asked.count { "/me/tracks" in it })
    }

    @Test fun `a used up limit is not asked again, and the known list stays`() {
        val api = api { _, _ -> 429 to "3600" }
        val e = assertThrows(ApiError.Quota::class.java) { api.search("a") }
        assertEquals(3_600_000L, e.ms); assertTrue(e.told().contains("60 мин."))
        assertThrows(ApiError.Quota::class.java) { api.search("b") }; assertEquals(1, asked.count { "/search" in it })
        val old = Tracks("spotify:playlist:x", tracks = listOf(Track("1")))
        assertEquals(old, api.list(old.uri, old, "me"))
        clock += 3_600_001; assertThrows(ApiError.Quota::class.java) { api.search("b") }; assertEquals(2, asked.count { "/search" in it })
    }

    @Test fun `a short limit is waited for and an old token is renewed once`() {
        var n = 0
        val api = api { _, _ -> n++; when (n) { 1 -> 429 to ""; 2 -> 401 to ""; else -> 200 to """{"id":"me","display_name":"Anna"}""" } }
        assertEquals("Anna", api.me().name); assertEquals(2, asked.count { "token" in it })
    }

    @Test fun `spotify's own mixes come from the open page`() {
        val api = api { what, _ -> when {
            "/embed/" in what -> 200 to """<script id="__NEXT_DATA__" type="x">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Mix","trackList":[{"entityType":"track","uri":"spotify:track:7","title":"x","subtitle":"y","duration":1}]}}}}}}</script>"""
            "/tracks?ids=7" in what -> 200 to """{"tracks":[${song(7)}]}"""
            else -> 404 to "{}" } }
        assertEquals("S7", api.list("spotify:playlist:37i9dQZF1E35inxxG3M2aK", null, "me").tracks.single().name)
    }

    @Test fun `it starts a song in its list`() {
        val api = api { _, _ -> 204 to "" }
        api.play("spotify:playlist:x", "spotify:track:1"); api.playTracks(listOf("a", "b"), "d"); api.steer("PUT", "seek?position_ms=5"); api.save("spotify:track:1", false)
        assertEquals(listOf("""PUT /me/player/play {"context_uri":"spotify:playlist:x","offset":{"uri":"spotify:track:1"},"position_ms":0}""", """PUT /me/player/play?device_id=d {"uris":["a","b"]}""", "PUT /me/player/seek?position_ms=5", "DELETE /me/library?uris=spotify%3Atrack%3A1"), asked.drop(1))
        assertNull(api.player(0))
    }

    @Test fun `a song is taken out of a playlist and put back`() {
        val api = api { _, _ -> 200 to """{"snapshot_id":"s2"}""" }
        assertEquals("s2", api.remove("spotify:playlist:x", "spotify:track:1")); api.add("spotify:playlist:x", listOf("spotify:track:1"), 3)
        assertEquals(listOf("""DELETE /playlists/x/items {"items":[{"uri":"spotify:track:1"}]}""", """POST /playlists/x/items {"uris":["spotify:track:1"],"position":3}"""), asked.filter { "/items" in it })
        val list = Tracks("l", snapshot = "s", tracks = listOf("a", "b", "a", "c").map { Track(it) })
        val less = list.without("a")
        assertEquals(listOf("b", "c"), less.tracks.map { it.uri }); assertEquals("", less.snapshot)
        assertEquals(list.tracks, less.with(Track("a"), list.places("a")).tracks)
        assertEquals(listOf("b", "c", "z"), less.with(Track("z"), listOf(9)).tracks.map { it.uri })
    }

    @Test fun `a playlist is made, filled, sorted and renamed`() {
        val api = api { what, _ -> if ("POST /me/playlists" in what) 201 to """{"uri":"spotify:playlist:n","name":"N","owner":{"id":"me"},"collaborative":false}""" else 200 to "{}" }
        assertEquals(Card("spotify:playlist:n", "N", owner = "me"), api.create("N").copy(below = ""))
        api.add("spotify:playlist:n", (0 until 150).map { "t$it" }); api.move("spotify:playlist:n", 5, 2); api.move("spotify:playlist:n", 2, 5)
        api.edit("spotify:playlist:n", "M", ""); api.edit("spotify:playlist:n", "M", "about")
        val sent = asked.filter { "token" !in it }
        assertEquals("""POST /me/playlists {"name":"N","public":false}""", sent[0])
        assertEquals(listOf(100, 50), sent.subList(1, 3).map { Regex("\"t\\d+\"").findAll(it).count() }); assertTrue(sent.none { "position" in it })
        assertEquals(listOf("""PUT /playlists/n/items {"range_start":5,"range_length":1,"insert_before":2}""", """PUT /playlists/n/items {"range_start":2,"range_length":1,"insert_before":6}""", """PUT /playlists/n {"name":"M"}""", """PUT /playlists/n {"name":"M","description":"about"}"""), sent.drop(3))
    }

    @Test fun `an artist has their own songs, and all followed ones come`() {
        val api = api { what, _ -> 200 to when {
            "/search" in what -> """{"tracks":{"items":[${song(1)},${song(1)},${song(2).replace("\"uri\":\"a\"", "\"uri\":\"other\"")}]}}"""
            "/me/following" in what -> if ("after=x" in what) """{"artists":{"items":[{"type":"artist","uri":"2","name":"b"}],"cursors":{"after":null}}}""" else """{"artists":{"items":[{"type":"artist","uri":"1","name":"a"}],"cursors":{"after":"x"}}}"""
            "/albums" in what -> """{"total":0,"items":[]}"""
            else -> """{"type":"artist","uri":"a","name":"A"}""" } }
        assertEquals(listOf("S1"), api.artist("a").songs.map { it.name })
        assertEquals(listOf("1", "2"), api.followed().map { it.uri })
    }

    @Test fun `the sign-in takes only its own answer`() {
        val api = api("") { _, _ -> 200 to """{"id":"me"}""" }
        assertThrows(ApiError.SignIn::class.java) { api.me() }
        val door = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        fun visit(query: String) = URL("http://127.0.0.1:${door.localPort}/login?$query").readText()
        var pages = listOf<String>()
        api.signIn("c2", door) { url ->
            assertTrue("client_id=c2" in url && "code_challenge_method=S256" in url && "app-remote-control" in url)
            val state = Regex("state=([^&]+)").find(url)!!.groupValues[1]
            Thread { pages = listOf(visit("code=evil&state=other"), visit("code=good&state=$state")) }.start()
        }
        Thread.sleep(200)
        assertTrue("не удался" in pages[0] && "Готово" in pages[1])
        assertTrue(asked.single { "authorization_code" in it }.let { "code=good" in it && "code_verifier=" in it })
        assertEquals("me", api.me().uri)
    }

    @Test fun `new releases tell when Deezer has refused`() {
        var refuses = true
        val api = api { what, _ ->
            200 to when {
                "/me/following" in what -> """{"artists":{"items":[],"cursors":{}}}"""
                refuses -> """{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}"""
                "/search/artist" in what -> """{"data":[{"id":1,"name":"A","nb_fan":1}]}"""
                else -> """{"data":[{"title":"T","release_date":"9999-01-01","cover_medium":""}]}"""
            }
        }
        assertEquals(emptyList<Card>() to false, api.released(listOf("A")))
        refuses = false
        val (found, whole) = api.released(listOf("A"))
        assertTrue(whole); assertEquals("T", found.single().name)
    }

    @Test fun `a radio starts with its song`() {
        val api = api { what, _ ->
            when {
                "/tracks/s1" in what -> 200 to """{"uri":"spotify:track:s1","name":"One","artists":[{"name":"A","uri":"spotify:artist:a"}]}"""
                "/artists/a" in what -> 200 to """{"name":"A","uri":"spotify:artist:a"}"""
                "/search?" in what -> 200 to """{"tracks":{"items":[{"uri":"spotify:track:s2","name":"Two","artists":[{"name":"A"}]},{"uri":"spotify:track:s1","name":"One","artists":[{"name":"A"}]}]}}"""
                else -> 404 to "{}"
            }
        }
        val list = api.list("rustify:mix:a+s1", null, "me")
        assertEquals(listOf("spotify:track:s1", "spotify:track:s2"), list.tracks.map { it.uri })
        assertTrue(list.name, "One" in list.name)
        assertTrue("A" in api.list("rustify:mix:a+", null, "me").name)
    }

    @Test fun `the search goes on from where Spotify says`() {
        val api = api { what, _ ->
            200 to if ("offset=10" in what) """{"albums":{"items":[{"uri":"spotify:album:2","name":"B"},{"uri":"spotify:album:3","name":"C"}],"next":null}}"""
            else """{"tracks":{"items":[null],"next":null},"albums":{"items":[null,{"uri":"spotify:album:2","name":"B"}],"next":"there"}}"""
        }
        val first = api.search("w")
        assertEquals(listOf(0, 0, 10, 0, 0), first.more); assertEquals(1, first.albums.size); assertTrue(first.tracks.isEmpty())
        val all = first.plus(api.found("w", "album", first.more[2]), 2)
        assertEquals(listOf("spotify:album:2", "spotify:album:3"), all.albums.map { it.uri }); assertEquals(listOf(0, 0, 0, 0, 0), all.more)
        assertTrue(asked.any { "type=album&limit=10&offset=10" in it })
    }

    @Test fun `a long list goes on where it stopped`() {
        val folder = java.nio.file.Files.createTempDirectory("half").toFile()
        fun page(n: Int) = 200 to """{"total":2,"items":[{"album":{"uri":"spotify:album:$n","name":"A$n"}}]}"""
        val api = api { what, n -> if ("offset=0" in what) { if (n == 1) 503 to "" else page(1) } else if (n == 1) 429 to "QUOTA_EXCEEDED" else page(2) }
        api.half = folder
        assertTrue(runCatching { api.albums() }.exceptionOrNull() is ApiError.Quota)
        clock += 5000
        assertEquals(listOf("spotify:album:1", "spotify:album:2"), api.albums().map { it.uri })
        assertEquals(2, asked.count { "offset=0" in it }) // once failed for a moment, once read
        assertEquals(0, folder.list()!!.size)
        // a half of another version of the list, or an old one without a version, is thrown away
        val half = java.io.File(folder, "_me_albums")
        for ((version, age) in listOf("old" to 0L, "" to 7_200_000L)) {
            half.writeText("""{"version":"$version","total":2,"rows":[{"album":{"uri":"spotify:album:9","name":"Z"}}]}"""); half.setLastModified(System.currentTimeMillis() - age)
            assertEquals(listOf("spotify:album:1", "spotify:album:2"), api.albums().map { it.uri })
        }
        folder.deleteRecursively()
    }

    @Test fun `a public page that fails does not lose a mix`() {
        val page = """<script id="__NEXT_DATA__" type="x">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Mix","trackList":[{"entityType":"track","uri":"spotify:track:1","title":"One","subtitle":"A","duration":1000}]}}}}}}</script>"""
        var visits = 0 // fails once, answers once, then fails for good
        val api = api { what, _ -> if ("/embed/" in what) { if (++visits == 2) 200 to page else 504 to "" } else if ("/tracks?ids=" in what) 200 to """{"tracks":[]}""" else 404 to "{}" }
        val uri = "spotify:playlist:37i9dQZF1E35inxxG3M2aK"
        val list = api.list(uri, null, "me")
        assertEquals(1, list.tracks.size)
        assertEquals(1, api.list(uri, list.copy(snapshot = "another day"), "me").tracks.size)
    }

    @Test fun `without a net it says so`() { val api = api { _, _ -> 200 to "" }; server!!.stop(0); assertThrows(ApiError.Offline::class.java) { api.me() }; server = null }
}
