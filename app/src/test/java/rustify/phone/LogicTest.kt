package rustify.phone

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.random.Random

class LogicTest {
    @Test fun `the sky is the one of the computer`() {
        val lines = File("src/test/resources/random.txt").readLines()
        for (line in lines.filter { it.isNotBlank() }) { val n = line.split(" "); if (n.size == 4 && n.take(3).all { it.toLongOrNull() != null }) assertEquals(n[3].toDouble(), chance(n[0].toLong(), n[1].toLong(), n[2].toLong()), 1e-12) }
    }

    @Test fun `lrc is read`() {
        assertEquals(listOf(Word(62_500, "la la"), Word(120_000, "la la")), parseLrc("[ar:X]\n[01:02.50][02:00.00] la la"))
        assertEquals("ab", parseLrc("[00:05.00]b\n[00:01.250]a").joinToString("") { it.text })
        assertEquals(Line(2000, 3000, emptyList()), timed(parseLrc("[00:01.00]a\n[00:02.00]\n[00:03]c"))[1])
        assertEquals(listOf(Line(0, 9000, emptyList())), withPauses(timed(parseLrc("[00:09.00]a"))).take(1))
    }

    private val file = "version: 1\nlines:\n- text: 'It''s me'\n  start_ms: 1000\n  end_ms: 2500\n  words:\n  - text: \"It's \"\n    start_ms: 1000\n  - text: me\n    start_ms: 1600\n- text: ♪\n  start_ms: 3000\n  end_ms: 9000\n"
    @Test fun `every word has its time`() {
        val lines = parseWords(file)
        assertEquals(listOf(Line(1000, 2500, listOf(Word(1000, "It's "), Word(1600, "me"))), Line(3000, 9000, emptyList())), lines)
        assertEquals(listOf(0f, 1f), listOf(sung(lines[0], 0, 900), sung(lines[0], 0, 1600)))
        assertEquals(0.5f, sung(lines[0], 1, 1750), 0.01f)
    }

    @Test fun `the best lyrics are chosen`() {
        fun one(seconds: Double, synced: String? = null, plain: String? = null, words: String? = null) = buildJsonObject { put("duration", seconds); put("syncedLyrics", synced); put("plainLyrics", plain); put("lyricsfile", words); put("hasWordSync", words != null) }
        assertTrue(choose(listOf(one(260.0, "[00:01]a")), 200.0).missing)
        assertEquals(2, choose(listOf(one(200.0, "[00:01]a"), one(200.0, words = file)), 200.0).timed[0].words.size)
        assertEquals(listOf("a", "b"), choose(listOf(one(200.0, plain = "a\nb")), 200.0).plain)
        val odd = one(200.0, "[00:11]a\n[00:15]b"); val good = one(200.5, "[00:01]a\n[00:05]b")
        assertEquals(1000L, choose(listOf(odd, good, good), 200.0).timed[0].from)
        assertTrue(choose(listOf(JsonNull, buildJsonObject { }), 200.0).missing)
    }

    @Test fun `a cut is entered only from before`() {
        val cuts = listOf(Cut(0, 5000), Cut(60_000, 80_000))
        assertEquals(cuts[0], entered(cuts, null, 0))
        assertNull(entered(cuts, 1000, 1100))
        assertEquals(cuts[1], entered(cuts, 59_800, 59_975))
        assertNull(entered(cuts, 59_800, 59_900))
        assertNull(entered(cuts, 70_000, 70_100))
        assertNull(entered(cuts, null, 70_000))
        assertEquals("the beginning is told late", Cut(300, 5000), entered(listOf(Cut(300, 5000)), null, 700)); assertNull(entered(listOf(Cut(9000, 12_000)), null, 10_000))
        assertEquals(940L, waitFor(cuts, 59_000)); assertNull(waitFor(cuts, 70_000))
        assertEquals(listOf(Cut(10, 50), Cut(60, 70)), added(added(listOf(Cut(10, 20), Cut(40, 50)), Cut(60, 70)), Cut(15, 40)))
    }

    @Test fun `marks attract and divide`() {
        val marks = listOf(10_000L, 30_000L)
        assertEquals(listOf(10_000L, 12_000L, 0L, 60_000L), listOf(9_500L, 12_000L, 300L, 59_900L).map { snap(marks, 60_000, it, 1000) })
        assertEquals(listOf(Cut(0, 10_000), Cut(10_000, 30_000), Cut(30_000, 60_000)), listOf(500L, 10_000L, 45_000L).map { partAt(marks, 60_000, it) })
        assertEquals(Cut(0, 8000), partAt(emptyList(), 60_000, 3000))
        fun line(from: Long, text: String) = Line(from, from + 1000, if (text.isEmpty()) emptyList() else listOf(Word(from, text)))
        assertEquals(listOf(9000L, 20_000L, 30_000L, 41_000L), marksOf(listOf(line(0, ""), line(9000, "a"), line(12_000, "b"), line(20_000, "La la"), line(23_000, "la la"), line(30_000, "c"), line(33_000, ""), line(41_000, "La la"))))
    }

    @Test fun `links, mixes and the widget`() {
        val id = "37i9dQZF1E35inxxG3M2aK"
        for (link in listOf("https://open.spotify.com/playlist/$id?si=abc", " https://open.spotify.com/intl-ru/playlist/$id ", "spotify:playlist:$id")) assertEquals("spotify:playlist:$id", fromLink(link))
        for (other in listOf("daft punk", "https://open.spotify.com/track/$id", "https://open.spotify.com/playlist/../me", "spotify:")) assertNull(fromLink(other))
        assertEquals(listOf("B", "A"), unheard(listOf(listOf("A", "B", "Known"), listOf("C", "b")), listOf("known"), 2))
        val page = "<script id=\"__NEXT_DATA__\" type=\"x\">" + """{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Mix","subtitle":"Spotify","coverArt":{"sources":[{"url":"c"}]},"trackList":[{"entityType":"track","uri":"spotify:track:1","title":"A","subtitle":"B","duration":1000,"isPlayable":true},{"entityType":"episode"}]}}}}}}""" + "</script>"
        val list = widget(page, "u")!!
        assertEquals(listOf("Mix", "A", "B"), listOf(list.name, list.tracks.single().name, list.tracks.single().by)); assertNull(widget("nothing", "u"))
        val kept = Shelves().keepMixes(listOf("37i9dQZF1EQx" to "Trap Mix", "37i9dQZF1E4x" to "A Radio", "37i9dQZEVXb" to "Top 50 - Global", "37i9dQZF1E3b" to "Daily Mix 2", "37i9dQZF1E3a" to "Daily Mix 1").map { Card("spotify:playlist:${it.first}", it.second) })
        assertEquals(listOf("Daily Mix 1", "Daily Mix 2", "A Radio", "Trap Mix"), kept.mixes.map { it.name })
    }

    @Test fun `an artist does not follow himself`() {
        val all = (0 until 40).map { Track("t$it", "n", listOf(Named("a${it % 5}"))) }
        val order = shuffled(all, all[7], Random(1))
        assertEquals(40, order.size); assertEquals("t7", order[0].uri); assertEquals(40, order.toSet().size)
        assertTrue(order.take(25).zipWithNext().all { (a, b) -> a.by != b.by })
    }

    @Test fun `lists are sorted and searched`() {
        val list = Tracks(tracks = listOf(Track("1", "Б", listOf(Named("x")), addedAt = "2024"), Track("2", "а", listOf(Named("Y")), addedAt = "2025"), Track("3", "в", addedAt = "2025")))
        fun by(o: Order, w: String = "") = view(list, o, w).joinToString("") { it.uri }
        assertEquals(listOf("123", "321", "213", "2"), listOf(by(Order.Own), by(Order.Added), by(Order.Name), by(Order.Own, " y ")))
    }

    @Test fun `the clock of a song`() {
        val now = Now(Track(ms = 5000), true, 1000, 100)
        assertEquals(listOf(1900L, 5000L), listOf(now.position(1000), now.position(99_999)))
        assertEquals(1000L, now.copy(playing = false).position(99_999))
        assertEquals(listOf("1:05", "1:00:01", "1:02,4"), listOf(time(65_000), time(3_601_000), tenths(62_449)))
        assertEquals(listOf("1 трек", "3 трека", "12 треков", "21 трек"), listOf(1, 3, 12, 21).map { many(it, "трек", "трека", "треков", "song", "songs") })
    }

    @Test fun `a row goes to another place`() {
        val list = Tracks("l", snapshot = "s", tracks = listOf("a", "b", "c", "d").map { Track(it) })
        assertEquals("bcad", list.moved(0, 2).tracks.joinToString("") { it.uri }); assertEquals("dabc", list.moved(3, 0).tracks.joinToString("") { it.uri })
        assertEquals("https://open.spotify.com/album/x1", linkOf("spotify:album:x1"))
    }

    @Test fun `what was heard last and the numbers of the rows are kept`() {
        val now = Now(Track("spotify:track:a", "A", ms = 5000), false, 1200, 0, true, Repeat.One, "spotify:playlist:p")
        assertEquals(now, json.decodeFromString(Now.serializer(), json.encodeToString(Now.serializer(), now)))
        val rows = json.decodeFromString(Rows.serializer(), json.encodeToString(Rows.serializer(), rowsOf("s", listOf("a", "b", "a", "c"))))
        assertEquals("s", rows.snapshot); assertEquals(mapOf("a" to 0, "b" to 1, "c" to 3), rows.at) // the first copy of a song counts
    }
}
