package rustify.phone

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class FriendsTest {
    private val song = Track("spotify:track:1a", "Song", listOf(Named("A", "spotify:artist:b")), Named("Al", "spotify:album:c"), "https://i.scdn.co/image/1", ms = 200_000)
    @Test fun `only news are told`() {
        val now = Now(song, true, 1000, 50_000)
        assertNull("what lies there since the start", Told.news(now.copy(playing = false), 50_000, 9_000_000, null))
        val told = Told.news(now, 50_000, 9_000_000, null)!!
        assertNull("it only goes on", Told.news(now, 60_000, 9_010_000, told))
        assertNotNull("another place", Told.news(now.copy(ms = 30_000), 50_000, 9_000_000, told))
        assertNotNull("a pause", Told.news(now.copy(playing = false), 60_000, 9_010_000, told))
        assertNull(Told.news(Now(), 0, 0, told))
    }
    @Test fun `what others write does no harm`() {
        val bad = Track("spotify:track:1/../me", "Trap", album = Named("X", "http://trap"), cover = "https://i.scdn.co.trap.net/1")
        fun f(id: String, t: String, ago: Long, playing: Boolean) = buildJsonObject { put("id", id); put("name", id); put("cover", "https://trap.net/.scdn.co/"); put("track", t); put("playing", playing); put("ago", ago); put("ms", 0) }
        val c = circle(buildJsonObject { put("code", "K7M29QXP4T"); putJsonArray("friends") { add(f("z", "nonsense", 5, true)); add(f("b", json.encodeToString(Track.serializer(), bad), 5, true)); add(f("a", json.encodeToString(Track.serializer(), song), 9000, true)); add(7) } }, 100_000)
        assertEquals("K7M29-QXP4T", code(c.code))
        assertEquals(listOf("", "", ""), c.all[1].track!!.run { listOf(uri, album.uri, cover) }); assertFalse(c.all[1].track!!.playable); assertNull(c.all[0].track); assertEquals("", c.all[0].cover)
        assertEquals(song, c.all[2].track); assertTrue(c.all[2].plays(100_000)); assertFalse(c.all[2].plays(400_000))
        assertEquals("a", c.mates(100_000).first().id)
        val sent = Json.parseToJsonElement(songFor(Now(song, true, 1000, 0), 500)["track"].str).jsonObject.keys
        assertEquals("the computer reads it", setOf("uri", "name", "artists", "album", "cover", "cover_large", "ms", "explicit", "local", "playable", "added_by", "added_at", "released", "heard"), sent)
    }

    @Test fun `an episode of a podcast can be heard together`() {
        fun uri(u: String) = harmless(song.copy(uri = u)).run { uri to playable }
        assertEquals("spotify:episode:4a" to true, uri("spotify:episode:4a"))
        listOf("spotify:episode:4a/../me", "spotify:episode:", "spotify:show:4a").forEach { assertEquals(it, "" to false, uri(it)) }
    }

    @Test fun `the order of the computer is taken as it is`() {
        fun row(vararg more: Pair<String, JsonElement>) = JsonObject(mapOf("song" to json.encodeToJsonElement(Track.serializer(), song), "playing" to JsonPrimitive(true), "ms" to JsonPrimitive(5000), "ago" to JsonPrimitive(700), "at" to JsonPrimitive(9), "repeat" to JsonPrimitive("All")) + more)
        val file = json.encodeToJsonElement(Track.serializer(), song.copy(uri = "rustify:there:" + "ab".repeat(16), local = true)); val bad = json.encodeToJsonElement(Track.serializer(), song.copy(uri = "file:///C:/x"))
        val t = there(row("next" to JsonArray(listOf(file, bad))), 60_000)!!
        assertEquals(listOf(9L, 5700L, 60_000L), listOf(t.stamp, t.now.ms, t.now.at)); assertEquals(Repeat.All, t.now.repeat)
        assertEquals("a file is known by its name, the rest is left out", listOf("spotify:track:1a", "rustify:there:" + "ab".repeat(16)), t.all.map { it.uri }); assertTrue(t.next[0].local)
        fun named(name: String) = json.encodeToJsonElement(Track.serializer(), song.copy(uri = "spotify:track:2$name"))
        assertEquals("the way back is known too", listOf("spotify:track:2a", "spotify:track:2b", "spotify:track:1a"), there(row("prev" to JsonArray(listOf(named("b"), named("a")))), 0)!!.all.map { it.uri })
        fun mix(uri: String, cover: String) = buildJsonObject { put("uri", uri); put("name", "Daily Mix 1"); put("cover", cover) }
        val daily = "spotify:playlist:37i9dQZF1E36GRl2w8GB17"
        val mixes = there(row("mixes" to JsonArray(listOf(mix(daily, "https://pickasso.spotifycdn.com/1"), mix("$daily/../x", ""), mix("spotify:playlist:1a", ""), mix("spotify:playlist:37i9dQZEVXa", "https://trap.net/1")))), 0)!!.mixes
        assertEquals("only Spotify's mixes and its pictures", listOf(daily to "https://pickasso.spotifycdn.com/1", "spotify:playlist:37i9dQZEVXa" to ""), mixes.map { it.uri to it.cover })
        assertEquals("they stand on the home page once", 2, Shelves().keepMixes(mixes).keepMixes(mixes).mixes.size)
        assertEquals("an older computer tells none", emptyList<Card>(), there(row(), 0)!!.mixes)
        assertNull(there(JsonNull, 0)); assertNull(there(row("song" to bad), 0))
    }
}
