package rustify.phone

import kotlinx.serialization.json.*

const val MIX = "rustify:mix:" // then the id of an artist, or NEW
const val NEW = "rustify:mix:new"
/** A new album that is known only by its names: this, the artist, a new line, the title. */
const val RELEASE = "rustify:release:"
private const val NEWS = 60L // days: so long an album is new
/** The oldest day of an album that is still new. */
fun newSince() = java.time.LocalDate.now().minusDays(NEWS).toString()

/** Whether Spotify has made this list for one listener: the daily mixes, the radios, Discover Weekly. Its songs are read from the public widget page. */
fun isMade(uri: String) = uri.startsWith("spotify:playlist:37i9dQZF1E") || uri.startsWith("spotify:playlist:37i9dQZEVX")
/** Whether the order that is shown is not the one that Spotify would play. */
fun isShownOtherwise(uri: String) = uri.startsWith(MIX) || uri == FINDS || isMade(uri)

private val OFFERED = listOf("37i9dQZF1E3", "37i9dQZF1EP", "37i9dQZEVX", "37i9dQZF1Ep", "37i9dQZF1EV", "37i9dQZF1EQ")
fun rank(uri: String): Int { val id = uri.substringAfterLast(':'); return OFFERED.indexOfFirst { id.startsWith(it) }.let { if (it < 0) 9 else it * 2 } }

/** The address of a list or an artist that was copied in Spotify. */
fun fromLink(words: String): String? {
    val w = words.trim()
    val path = when { w.startsWith("spotify:") -> w.drop(8).replace(':', '/'); "open.spotify.com/" in w -> w.substringAfter("open.spotify.com/"); else -> return null }
    val parts = path.split('?', '#').first().split('/').dropWhile { it.startsWith("intl-") }
    val (kind, id) = parts.takeIf { it.size >= 2 } ?: return null
    return if (kind in listOf("playlist", "album", "artist") && id.length == 22 && id.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }) "spotify:$kind:$id" else null
}

/** What the page of the widget tells: the list with its songs, still without albums and covers. */
fun widget(page: String, uri: String): Tracks? = runCatching {
    val data = page.substringAfter("id=\"__NEXT_DATA__\"", "").substringAfter('>').substringBefore("</script>")
    val about = Json.parseToJsonElement(data)["props"]["pageProps"]["state"]["data"]["entity"]
    val cover = about["coverArt"]["sources"][0]["url"].str.ifEmpty { about["visualIdentity"]["image"][0]["url"].str }
    val tracks = about["trackList"].jsonArray.filter { it["entityType"].str == "track" }.map {
        Track(it["uri"].str, it["title"].str.replace('\u00a0', ' '), listOf(Named(it["subtitle"].str.replace('\u00a0', ' '))), cover = cover, coverLarge = cover,
            ms = it["duration"].num, explicit = it["isExplicit"].yes, playable = it["isPlayable"].str != "false")
    }
    Tracks(uri, about["name"].str, "Плейлист", cover = cover, by = about["subtitle"].str, tracks = tracks)
}.getOrNull()

fun same(a: String, b: String) = a.equals(b, ignoreCase = true)

/** The artists that are named most often, without the known ones. */
fun unheard(similar: List<List<String>>, known: List<String>, count: Int): List<String> {
    val names = LinkedHashMap<String, Pair<String, Int>>()
    for (name in similar.flatten()) if (known.none { same(it, name) }) names.compute(name.lowercase()) { _, old -> (old?.first ?: name) to (old?.second ?: 0) + 1 }
    return names.values.sortedByDescending { it.second }.take(count).map { it.first }
}

fun day(ms: Long) = (ms / 86_400_000).toString()

/** All songs by chance, the first one stays the first; an artist does not follow himself. */
fun shuffled(tracks: List<Track>, first: Track?, dice: kotlin.random.Random): List<Track> {
    val rest = tracks.distinctBy { it.uri }.filter { it.uri != first?.uri }.shuffled(dice).toMutableList()
    val order = mutableListOf<Track>().apply { first?.let { add(it) } }
    fun artist(t: Track) = t.artists.firstOrNull()?.name?.lowercase() ?: ""
    while (rest.isNotEmpty()) {
        val close = order.takeLast(2).map(::artist)
        val n = (0 until minOf(rest.size, 40)).firstOrNull { artist(rest[it]).let { a -> a.isEmpty() || a !in close } } ?: 0
        order += rest.removeAt(n)
    }
    return order
}

// JSON that may be anything
operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
operator fun JsonElement?.get(n: Int): JsonElement? = (this as? JsonArray)?.getOrNull(n)
val JsonElement?.str: String get() = (this as? JsonPrimitive)?.contentOrNull ?: ""
val JsonElement?.num: Long get() = (this as? JsonPrimitive)?.run { longOrNull ?: doubleOrNull?.toLong() } ?: 0
val JsonElement?.yes: Boolean get() = (this as? JsonPrimitive)?.booleanOrNull == true
val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray) ?: emptyList()
private val JsonElement?.jsonArray: JsonArray get() = this as JsonArray
