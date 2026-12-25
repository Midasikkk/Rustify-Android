package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class FilesTest {
    private fun mine(id: String, name: String, artist: String = "", stem: String = name, ms: Long = 60_000) = Mine(Track("rustify:local:$id", name, listOfNotNull(artist.takeIf { it.isNotEmpty() }?.let { Named(it) }), ms = ms, cover = "file:///$id", local = true), "content://$id", stem)
    private fun foreign(name: String, artist: String = "") = Track("spotify:local:$artist::$name:60", name, listOfNotNull(artist.takeIf { it.isNotEmpty() }?.let { Named(it) }), local = true)

    @Test fun `a file without tags is named by its name`() {
        assertEquals("Туман" to "Ёж", named("", "", "Ёж - Туман"))
        assertEquals("track01" to "", named(" ", "", "track01"))
        assertEquals("Real" to "Who", named("Real ", "Who", "x - y"))
    }
    @Test fun `a file of a playlist is found like on the computer`() {
        val files = Files(listOf(mine("a", "Real name", "Somebody", "track01"), mine("b", "Туман", "Ёж", "Ёж - Туман")))
        assertEquals("a", files.of(foreign("track01"))?.id)
        assertEquals("a", files.of(foreign("real NAME", "Somebody"))?.id)
        assertEquals("b", files.of(foreign("Туман", "Ёж"))?.id)
        assertNull(files.of(foreign("Туман", "Кто-то")))
        assertNull(files.of(Track("spotify:track:1", "track01")))
    }
    @Test fun `a file that plays on the computer is the one that lies here`() {
        val a = "ab".repeat(16); val files = Files(listOf(mine(a, "one")), mapOf(a to Dress(name = "Имя", cover = "file:///c")))
        val other = Track("rustify:there:" + "cd".repeat(16), "Other", local = true)
        val there = files.dress(There(1, Now(Track("rustify:there:$a", "one", local = true)), listOf(other), emptyList()), emptyList())
        assertEquals(listOf("rustify:local:$a", "Имя", "file:///c"), there.now.track!!.let { listOf(it.uri, it.name, it.cover) })
        assertEquals("one that is only there stays as it was told", listOf(other), there.before)
        assertEquals("rustify:there:$a", files.calledThere(there.now.track!!)); assertEquals("spotify:track:1", files.calledThere(Track("spotify:track:1", "x")))
        val shown = foreign("one"); val again = files.dress(There(1, Now(Track("rustify:there:$a", "one", local = true)), emptyList(), emptyList()), listOf(shown))
        assertEquals("it stays the row of the playlist that was touched", shown.uri, again.now.track!!.uri)
    }
    @Test fun `the player calls a file like the list does`() {
        val look = Dress(uri = "spotify:local:::A+-+song:60", file = "A - song ", ms = 60_000, name = "song", artist = "A", cover = "file:///c")
        val bare = foreign("A - song")
        for (files in listOf(Files(listOf(mine("a", "song", "A", "A - song")), mapOf("a" to look)), Files(looks = mapOf("a" to look))))
            assertEquals(listOf("song", "A", "file:///c"), files.dress(bare).let { listOf(it.name, it.by, it.cover) })
    }
    @Test fun `names and covers of the computer are shown`() {
        val far = foreign("Song", "X")
        val files = Files(listOf(mine("a", "one"), mine("b", "two", stem = "Two", ms = 61_000)), mapOf("a" to Dress(name = "Имя", artist = "Кто", cover = "file:///new"), "other" to Dress(file = "two", ms = 60_000, name = "Второй"), "c" to Dress(far.uri, name = "Там", artist = "")))
        val (one, two) = files.list.tracks
        assertEquals(listOf("Имя", "Кто", "file:///new"), listOf(one.name, one.by, one.coverLarge))
        assertEquals("the same file from elsewhere", listOf("Второй", "file:///b"), listOf(two.name, two.cover))
        assertEquals("Там" to "", files.dress(far).let { it.name to it.by })
        val spotify = Tracks("p", tracks = listOf(Track("spotify:track:1", "one")))
        assertSame(spotify, files.dress(spotify))
    }

    @Test fun `the picture of the music`() {
        // half a second of silence and half a second of a tone
        val meter = Meter(8000); for (i in 0 until 8000) meter.add(if (i < 4000) 0f else 0.5f * kotlin.math.sin(i * 0.3f))
        val curve = Curve(1000, loud = meter.letters())
        assertEquals(10, curve.loud.length)
        assertEquals("00000", curve.loud.take(5)); assertTrue(curve.level(600f, 1000f) > 0.7f)
        assertEquals(0f, curve.level(2000f, 3000f))
    }
    @Test fun `it comes nearer and stays inside of the song`() {
        val all = Span(0f, 100_000f)
        val near = all.zoom(4f, 0.5f, 100_000)
        assertEquals(Span(37_500f, 62_500f), near)
        assertEquals(near.at(0.25f), near.zoom(2f, 0.25f, 100_000).at(0.25f))
        assertEquals(Span(0f, 25_000f), near.look(0, 100_000))
        assertEquals(700f, all.zoom(1000f, 1f, 100_000).wide)
        assertEquals(all, near.zoom(0.01f, 0f, 100_000))
        assertEquals(listOf(100L, 10L, 1L), listOf(100_000f, 20_000f, 700f).map { Span(0f, it).step })
    }

    @Test fun `names from elsewhere are only names`() = assertEquals(
        listOf("Ёж - Туман.mp3", "_.._.._x_y.MP3", "_.wav", null, null, null),
        listOf("Ёж - Туман.mp3", "../../x/y.MP3", " .wav", "song.exe", "song", "old.wma").map(::songName))

    @Test fun `only what is new is told`() {
        val files = Files(listOf(mine("a", "one"), mine("b", "two")))
        assertEquals(listOf("a", "b") to emptySet<String>(), files.untold().let { (new, gone) -> new.map { it.id } to gone })
        assertEquals(listOf("b") to setOf("c"), files.copy(sent = setOf("a", "c")).untold().let { (new, gone) -> new.map { it.id } to gone })
    }
}
