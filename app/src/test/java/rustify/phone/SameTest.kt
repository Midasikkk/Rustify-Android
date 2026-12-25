package rustify.phone

import org.junit.Assert.*
import org.junit.Test

class SameTest {
    private fun song(uri: String, name: String, artist: String, ms: Long = 100_000, at: String = "") = Track(uri, name, listOf(Named(artist)), ms = ms, addedAt = at)

    @Test fun versionsAreRecognised() {
        for ((name, core, kind) in listOf(Triple("FUNK SIGILO - ULTRA SLOWED", "funk sigilo", "Ultra slowed"), Triple("CRYSTALS (Slowed)", "crystals", "Slowed"), Triple("Goth (Sped up + Reverb)", "goth", "Sped up + reverb"),
            Triple("MTG - RITMO ZELDA - Super Slowed", "mtg ritmo zelda", "Super slowed"), Triple("Funk Super Slowed", "funk", "Super slowed"), Triple("Never Let Go (Of Me) - Slowed", "never let go of me", "Slowed"),
            Triple("Song (feat. Mira) [Remix]", "song", "Remix"), Triple("Live Another Day", "live another day", ""), Triple("FALL PT.2", "fall pt 2", ""), Triple("Slowed", "slowed", ""), Triple("(Slowed)", "(slowed)", ""), Triple("♥ - ♥", "♥ - ♥", ""), Triple("Ёж (замедленная версия)", "ёж", "Замедленная версия"), Triple("a (b", "a b", "")))
            assertEquals(name, core to kind, version(name))
    }

    @Test fun songsThatAreThereAlreadyAreFound() {
        val own = Own(sequenceOf(song("1", "Raya - Slowed", "a"), song("2", "Omen", "b"), song("3", "Vem", "c"), song("4", "Vem - Slowed + Reverb", "c")))
        val page = listOf(song("1", "Raya - Slowed", "a"), song("5", "RAYA", "A"), song("6", "Omen - Slowed", "x"), song("7", "Vem (Slowed & Reverb)", "c"), song("8", "Vem - Sped Up", "c"), song("9", "New", "a"))
        assertEquals(listOf(emptyList(), listOf("Slowed"), null, emptyList(), listOf("", "Slowed + reverb"), null), page.map(own::has))
    }

    @Test fun copiesAreFound() {
        val tracks = listOf(song("1", "Song 1", "a", at = "2026-02"), song("2", "Song 2", "a"), song("1", "Song 1", "a", at = "2026-01"), song("3", "Song 3", "b"), song("4", "song 2 ", "a", 101_000))
        assertEquals(listOf(listOf(2, 0), listOf(1, 4)), doubles(tracks))
        assertEquals(listOf(listOf(2, 0)), doubles(tracks.dropLast(1) + tracks.last().copy(ms = 150_000)))
    }

    @Test fun rowsGoAndComeBack() {
        val list = Tracks("p", tracks = (0..9).map { song("$it", "n$it", "a") })
        val (less, gone) = list.withoutRows(setOf(1, 2, 3, 7, 9, 40))
        assertEquals("04568", less.tracks.joinToString("") { it.uri })
        assertEquals(list.tracks, less.withRows(gone).tracks)
        assertEquals(listOf(1 to listOf("1", "2", "3"), 7 to listOf("7"), 9 to listOf("9")), runsOf(gone))
    }

    @Test fun rowsKeepTheirPlaces() {
        val (a, b) = song("1", "a", "x") to song("2", "b", "x")
        val all = listOf(b, a, b, song("1", "a", "x"))
        assertEquals(listOf(1, 3, 0, 2), placesOf(all, view(Tracks("p", tracks = all), Order.Name, "")))
    }

    @Test fun onlyALaterVersionIsOffered() {
        for (new in listOf("0.3.1", "0.10.0", "1", "0.3.0.1")) assertTrue(new, isNewer(new, "0.3.0"))
        for (new in listOf("0.3.0", "0.3", "0.2.9", "", "404", "x.y").minus("404")) assertFalse(new, isNewer(new, "0.3.0"))
    }

    @Test fun aThemeIsAFile() {
        val forest = THEMES.first { it.key == "forest" }
        val read = themeOf("sky_top = 000000 ; above\nsky_bottom = 14442b\ntext = ffffff\nsubtext = adb5bd\nbutton = c4c6ff\ncard = 011502\nrow = 7fd6a4\nstars = on\n", "Лес")!!
        assertEquals(forest.copy(key = "own Лес", ru = "Лес", en = "Лес"), read)
        val half = themeOf("\uFEFF; only the sky\nsky_bottom = #ff0000\r\nstars = off ; none", "x")!!
        assertEquals(listOf(0xff0000, false, THEMES[0].text), listOf(half.skyBottom, half.stars, half.text))
        for (bad in listOf("", "hello", "text = zzz", "stars = on", "{\"a\":1}")) assertNull(bad, themeOf(bad, "x"))
    }

    @Test fun cutsTravel() {
        val song = "spotify:track:1a"
        val told = cutsFor(listOf(song, "spotify:track:2b")) { if (it == song) listOf(Cut(0, 5000), Cut(7000, 8000)) else emptyList() }
        assertEquals("""{"spotify:track:1a":[[0,5000],[7000,8000]],"spotify:track:2b":[]}""", told.toString())
        val back = cutsIn(json.parseToJsonElement("""{"cuts":{"spotify:track:1a":[[0,5000],[9,3]],"x":[[1,2]],"spotify:track:2b":[]}}"""))
        assertEquals(mapOf(song to listOf(Cut(0, 5000)), "spotify:track:2b" to emptyList()), back)
        assertTrue(cutsIn(json.parseToJsonElement("{}")).isEmpty())
    }
}
