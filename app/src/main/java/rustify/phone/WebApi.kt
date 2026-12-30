package rustify.phone

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

sealed class ApiError(words: String) : Exception(words) {
    class SignIn : ApiError("sign in")
    class Offline : ApiError("offline")
    class Quota(val ms: Long) : ApiError("quota")
    class Http(val code: Int, val words: String) : ApiError("$code $words")

    fun told(): String = when (this) {
        is SignIn -> tr("Нужно снова войти в Spotify", "You need to log in to Spotify again")
        is Offline -> tr("Нет связи со Spotify", "No connection to Spotify")
        is Quota -> { val m = (ms + 59_999) / 60_000; if (m > 90) tr("Лимит запросов Spotify кончился, снова можно через ${(m + 59) / 60} ч.", "Spotify's request limit is used up, try again in ${(m + 59) / 60} h") else tr("Лимит запросов Spotify кончился, снова можно через $m мин.", "Spotify's request limit is used up, try again in $m min") }
        is Http -> when (code) {
            404 -> tr("Spotify этого не отдаёт", "Spotify doesn't share this")
            in 500..599 -> tr("У Spotify сейчас сбой, попробуй чуть позже", "Spotify is having trouble, try again a little later")
            else -> tr("Spotify ответил $code: $words", "Spotify answered $code: $words")
        }
    }
}

/** The addresses; the tests and the trial copy have everything at one. */
class Places(val api: String = "https://api.spotify.com/v1", val accounts: String = "https://accounts.spotify.com", val open: String = "https://open.spotify.com", val deezer: String = "https://api.deezer.com", val lyrics: String = "https://lrclib.net/api", val friends: String = "https://rustify-friends.rustify-friends.workers.dev/", val updates: String = "https://api.github.com/repos/Midasikkk/Rustify-Android/releases/latest", val words: String = "https://api.mymemory.translated.net") {
    companion object { fun all(base: String, friends: String? = null) = Places(base, base, base, base, base, friends ?: "$base/friends", "$base/releases/latest", "$base/words") }
}

fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
private val JSON = "application/json".toMediaType()

private const val SELDOM = 3 * 3_600_000L // the favourites of weeks and the saved albums hardly change

/** Spotify's Web API and the open pages around it. `keep` stores the refresh token whenever Spotify gives a new one. All calls block, see [io]. */
class WebApi(private val http: OkHttpClient, private val at: Places, private var client: String, private var refresh: String, private val clock: () -> Long = System::currentTimeMillis, private val keep: (String) -> Unit) {
    companion object {
        const val REDIRECT = "http://127.0.0.1:8989/login"
        const val SCOPES = "playlist-read-private playlist-read-collaborative user-read-playback-state user-modify-playback-state user-library-read user-library-modify playlist-modify-public playlist-modify-private user-read-recently-played user-follow-read user-top-read app-remote-control user-follow-modify user-read-playback-position"
        /** Counts up when [SCOPES] grow: an older sign-in does not allow the new things. */
        const val GRANT = 1
    }
    private val lock = Any()
    private var token = ""
    private var until = 0L
    private val spent = ConcurrentHashMap<String, Long>()

    /** Where the rows of a long list wait that could not be read to its end; null: they do not. */
    var half: File? = null

    val signedIn get() = refresh.isNotEmpty()
    fun signOut() = synchronized(lock) { refresh = ""; token = ""; until = 0; half?.deleteRecursively(); Unit }

    private fun token(): String = synchronized(lock) {
        if (until > clock()) return token
        if (refresh.isEmpty()) throw ApiError.SignIn()
        accept(exchange(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh).add("client_id", client).build()))
        token
    }
    private fun exchange(form: FormBody): JsonElement {
        val (code, text) = send(Request.Builder().url("${at.accounts}/api/token").post(form).build())
        return when (code) { 200 -> parse(text); 400, 401 -> throw ApiError.SignIn(); else -> throw ApiError.Http(code, tr("вход", "login")) }
    }
    private fun accept(answer: JsonElement) {
        token = answer["access_token"].str.ifEmpty { throw ApiError.SignIn() }
        until = clock() + (answer["expires_in"].num.takeIf { it > 0 } ?: 3600).minus(60) * 1000
        answer["refresh_token"].str.let { if (it.isNotEmpty() && it != refresh) { refresh = it; keep(it) } }
    }

    private class Answer(val code: Int, val text: String, val retry: Long?) { operator fun component1() = code; operator fun component2() = text }
    private fun send(request: Request): Answer = try { http.newCall(request).execute().use { Answer(it.code, it.body.string(), it.header("retry-after")?.toLongOrNull()) } } catch (_: IOException) { throw ApiError.Offline() }
    private fun parse(text: String): JsonElement = runCatching { Json.parseToJsonElement(text) }.getOrDefault(JsonNull)

    /** The sign-in: opens Spotify's page with `open` and waits until the user has agreed there. */
    fun signIn(newClient: String, door: ServerSocket, open: (String) -> Unit) {
        fun random() = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(48).also { SecureRandom().nextBytes(it) })
        val (secret, state) = random() to random()
        val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()))
        open("${at.accounts}/authorize?response_type=code&client_id=${encode(newClient)}&redirect_uri=${encode(REDIRECT)}&code_challenge_method=S256&code_challenge=$challenge&state=$state&scope=${encode(SCOPES)}")
        var code: String? = null
        while (code == null) door.accept().use { guest ->
            runCatching {
                guest.soTimeout = 3000
                val path = guest.getInputStream().bufferedReader().readLine().orEmpty().split(' ').getOrElse(1) { "" }
                val parts = path.substringAfter("/login?", "").split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
                val good = parts["state"] == state
                val done = good && !parts["code"].isNullOrEmpty()
                val words = if (done) tr("Готово", "Done") else tr("Вход не удался", "Login failed")
                val page = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>Rustify</title><body style='font:24px sans-serif;background:#0b1626;color:#fff;display:grid;place-content:center;gap:24px;height:90vh;text-align:center'>$words<a href='rustify://open' style='color:#152238;background:#fff3c4;padding:14px 28px;border-radius:30px;text-decoration:none;font-size:18px'>${tr("Вернуться в Rustify", "Back to Rustify")}</a>${if (done) "<script>location='rustify://open'</script>" else ""}".toByteArray()
                guest.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(page); flush() }
                if (good) code = parts["code"] ?: ""
            }
        }
        if (code.isNullOrEmpty()) throw ApiError.SignIn()
        val answer = exchange(FormBody.Builder().add("grant_type", "authorization_code").add("code", code!!).add("redirect_uri", REDIRECT).add("client_id", newClient).add("code_verifier", secret).build())
        synchronized(lock) { client = newClient; spent.clear(); half?.deleteRecursively(); accept(answer) } // another app of Spotify may have a limit of its own, another account other lists
    }

    fun call(method: String, path: String, body: JsonElement? = null): JsonElement {
        // Spotify wants no more questions of a kind whose limit is used up; the other kinds still work
        val kind = method + " " + path.substringBefore('?').split('/').joinToString("/") { if (it.length == 22) "*" else it }
        spent[kind]?.let { if (it > clock()) throw ApiError.Quota(it - clock()) }
        var renewed = false; var tries = 0
        while (true) {
            val content = body?.toString()?.toRequestBody(JSON) ?: if (method == "GET") null else ByteArray(0).toRequestBody()
            val answer = send(Request.Builder().url(at.api + path).method(method, content).header("Authorization", "Bearer ${token()}").build())
            val wait = answer.retry ?: 1
            android.util.Log.i("rustify", "$kind ${answer.code}")
            when (answer.code) {
                in 200..299 -> return parse(answer.text)
                401 -> { if (renewed) throw ApiError.SignIn(); renewed = true; synchronized(lock) { until = 0 } }
                429 -> { if ("QUOTA_EXCEEDED" in answer.text || wait > 30 || tries == 3) { spent[kind] = clock() + wait * 1000; throw ApiError.Quota(wait * 1000) }; tries++; Thread.sleep(wait * 1000) }
                else -> throw ApiError.Http(answer.code, parse(answer.text)["error"]["message"].str)
            }
        }
    }
    private fun get(path: String) = call("GET", path)

    /** All rows of a list that comes in pages. `version` changes with the list, where Spotify tells one: what was read of another version is of no use. */
    private fun rows(path: String, page: Int, version: String = ""): List<JsonElement> {
        // a library of thousands of songs takes hundreds of requests: what was read before something failed is not asked for again
        val file = half?.let { File(it, path.replace(Regex("[^A-Za-z0-9]"), "_")) }
        // without a version only a fresh half is trusted: a list can change and keep its length
        val fresh = if (version.isEmpty()) 3_600_000L else 2 * 86_400_000L
        val kept = file?.takeIf { System.currentTimeMillis() - it.lastModified() < fresh }?.let { runCatching { Json.parseToJsonElement(it.readText()) }.getOrNull() }?.takeIf { it["version"].str == version }
        val rows = kept?.get("rows").list.toMutableList()
        var before = kept?.get("total")?.num
        var total = before ?: 0L
        while (true) {
            val answer = try { patient("$path${if ('?' in path) '&' else '?'}limit=$page&offset=${rows.size}") } catch (e: ApiError) {
                if (file != null && rows.isNotEmpty() && signedIn) /* not after a sign-out in the meantime */ runCatching { file.parentFile?.mkdirs(); file.writeText(buildJsonObject { put("version", version); put("total", total); put("rows", JsonArray(rows)) }.toString()) }
                throw e
            }
            total = answer["total"].num
            // the list has changed meanwhile, the places of its rows too: from the beginning
            val old = before; before = null
            if (old != null && old != total) { rows.clear(); continue }
            val items = answer["items"].list
            rows += items
            if (items.isEmpty() || rows.size >= total) { file?.delete(); return rows }
        }
    }
    /** A short failure of the net or of Spotify does not end the reading of a long list. */
    private fun patient(path: String): JsonElement {
        for (wait in listOf(1000L, 3000L)) try { return get(path) } catch (e: ApiError) {
            if (e !is ApiError.Offline && !(e is ApiError.Http && e.code in 500..504)) throw e
            Thread.sleep(wait)
        }
        return get(path)
    }

    /** The account: `uri` is its id, `below` the large picture. */
    fun me(): Card = get("/me").let { Card(it["id"].str, it["display_name"].str, image(it["images"], 160), image(it["images"], 64)) }
    fun playlists(): List<Card> = rows("/me/playlists", 50).filter { it["uri"].str.isNotEmpty() }.map(::card)
    fun tops(span: Int): Tops {
        val range = listOf("short_term", "medium_term", "long_term")[span]
        return Tops(get("/me/top/artists?time_range=$range&limit=20")["items"].list.map(::card), get("/me/top/tracks?time_range=$range&limit=20")["items"].list.map(::track))
    }

    /** What the home page shows, and whether Spotify has told all of it: what is missing stays as it was. `known` are lists whose names are known already. */
    fun shelves(known: List<Card>, old: Shelves): Pair<Shelves, Boolean> {
        var whole = true; val lately = wall() - old.seldom in 0 until SELDOM
        // what has come is not asked for again when another part is missing; and a used up limit does not come back in a few seconds
        fun <T> part(name: String, old: T, empty: Boolean, hold: Long, run: () -> T): T {
            if (!empty && (lately && hold == SELDOM || parts[name].let { it != null && clock() - it < hold })) return old
            return try { run().also { parts[name] = clock() } } catch (e: ApiError) { android.util.Log.i("rustify", "home: ${e.message}"); if (e !is ApiError.Quota) whole = false; old }
        }
        val (tracks, heard) = part("recent", old.recent to old.heard, old.recent.isEmpty(), 290_000) { recent(known) }
        val albums = part("albums", old.albums, old.albums.isEmpty(), SELDOM) { get("/me/albums?limit=20")["items"].list.map { card(it["album"]!!) } }
        val artists = part("artists", old.artists, old.artists.isEmpty(), SELDOM) { get("/me/top/artists?time_range=short_term&limit=12")["items"].list.map(::card) }
        val top = part("top", old.top, old.top.isEmpty(), SELDOM) { get("/me/top/tracks?time_range=short_term&limit=10")["items"].list.map(::track) }
        val seldom = if (!lately && listOf("albums", "artists", "top").all { parts.containsKey(it) }) wall() else old.seldom
        return old.copy(heard = heard, recent = tracks, artists = artists, albums = albums, top = top, seldom = seldom).keepMixes(heard) to whole
    }
    private val parts = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** The uris of the liked songs by the newest ones and those that are kept; null if that does not fit together. */
    fun liked(old: Tracks): Set<String>? {
        val first = get("/me/tracks?limit=50")
        return joined(first["items"].list.map(::row), first["total"].num.toInt(), old.tracks)?.mapTo(HashSet()) { it.uri }
    }
    private fun <T> attempt(old: T, run: () -> T): T = try { run() } catch (_: ApiError) { old }

    private fun recent(known: List<Card>): Pair<List<Track>, List<Card>> {
        val tracks = mutableListOf<Track>(); val heard = mutableListOf<Card>()
        for (row in get("/me/player/recently-played?limit=50")["items"].list) {
            val track = track(row["track"]); val uri = listUri(row["context"]["uri"].str)
            if (heard.size < 8 && canStart(uri) && heard.none { it.uri == uri }) {
                val card = known.find { it.uri == uri } ?: when (uri) { LIKED -> Card(LIKED); track.album.uri -> Card(uri, track.album.name, track.by, track.coverLarge); else -> public(uri) }
                if (card != null) heard += card
            }
            if (tracks.size < 30 && tracks.none { it.uri == track.uri }) tracks += track
        }
        return tracks to heard
    }

    /** The name and the cover as everybody can see them: Spotify tells other programs nothing else about the lists it has made itself. */
    private fun public(uri: String): Card? {
        val page = "https://open.spotify.com/" + uri.removePrefix("spotify:").replace(':', '/')
        val about = parse(attempt(null) { open("${at.open}/oembed?url=${encode(page)}") } ?: return null)
        return about["title"].str.takeIf { it.isNotEmpty() }?.let { Card(uri, it, "", about["thumbnail_url"].str, round = ":artist:" in uri) }
    }
    private fun visit(url: String) = send(Request.Builder().url(url).header("Accept-Language", tr("ru", "en")).header("User-Agent", "Mozilla/5.0").build())
    private fun open(url: String): String? = visit(url).let { if (it.code == 200) it.text else null }

    /** A playlist, an album, a mix or the liked songs. `old` is what is kept on the phone: it is given back while the snapshot is the same. */
    fun list(uri: String, old: Tracks?, me: String): Tracks = try { whole(uri, old, me) } catch (e: ApiError.Quota) {
        old?.takeIf { it.tracks.isNotEmpty() } ?: (if (":playlist:" in uri || ":album:" in uri) made(uri, null) else null) ?: throw e
    }
    private fun whole(uri: String, old: Tracks?, me: String): Tracks {
        val id = uri.substringAfterLast(':')
        if (uri == LIKED) {
            val first = get("/me/tracks?limit=50")
            val total = first["total"].num.toInt()
            val snapshot = "$total ${first["items"][0]["added_at"].str}"
            if (old != null && old.snapshot == snapshot) return old
            val top = first["items"].list.map(::row)
            return Tracks(LIKED, "Любимые треки", "Плейлист", mine = true, snapshot = snapshot, tracks = joined(top, total, old?.tracks ?: emptyList()) ?: rows("/me/tracks", 50, snapshot).map(::row))
        }
        if (":album:" in uri) {
            val album = get("/albums/$id")
            var rows = album["tracks"]["items"].list
            if (rows.size < album["tracks"]["total"].num) rows = rows("/albums/$id/tracks", 50)
            val name = album["name"].str
            val tracks = rows.map { track(it).copy(album = Named(name, uri), cover = image(album["images"], 60), coverLarge = image(album["images"], 242)) }
            return Tracks(uri, name, if (album["album_type"].str == "single") "Сингл" else "Альбом", album["release_date"].str.take(4), image(album["images"], 300), named(album["artists"]).joinToString(", ") { it.name }, tracks = tracks)
        }
        if (uri.startsWith(MIX)) return mix(uri, old)
        if (":show:" in uri) return podcast(uri, id, old)
        return try { playlist(uri, id, old, me) } catch (e: ApiError.Http) { (if (e.code == 403 || e.code == 404) made(uri, old) ?: old?.takeIf { isMade(uri) && it.tracks.isNotEmpty() } /* the songs of another day are better than none */ else null) ?: throw e }
    }
    fun shows(): List<Card> = rows("/me/shows", 50).map { card(it["show"]!!) }.filter { it.uri.isNotEmpty() }
    /** A podcast with its newest episodes. The older ones that were asked for already stay, and what was heard here. */
    private fun podcast(uri: String, id: String, old: Tracks?): Tracks {
        val about = get("/shows/$id")
        val show = Named(about["name"].str, uri)
        val page = get("/shows/$id/episodes?limit=50")
        var tracks = page["items"].list.filter { it["uri"].str.isNotEmpty() }.map { episode(it, show, about["images"]) }
        val heard = old?.tracks?.associate { it.uri to it.heard }.orEmpty()
        tracks = tracks.map { if (it.heard == 0L) it.copy(heard = heard[it.uri] ?: 0) else it }
        val at = old?.tracks?.indexOfFirst { it.uri == tracks.lastOrNull()?.uri } ?: -1
        if (at >= 0) tracks = tracks + old!!.tracks.drop(at + 1)
        return Tracks(uri, show.name, "Подкаст", about["description"].str, image(about["images"], 300), about["publisher"].str, tracks = tracks, total = page["total"].num.toInt())
    }
    /** The next fifty episodes. */
    fun older(list: Tracks): Tracks {
        val page = get("/shows/${list.uri.substringAfterLast(':')}/episodes?limit=50&offset=${list.tracks.size}")
        val show = Named(list.name, list.uri); val known = list.tracks.mapTo(HashSet()) { it.uri }
        val more = page["items"].list.filter { it["uri"].str.isNotEmpty() && it["uri"].str !in known }.map { episode(it, show, null) }
        return list.copy(tracks = list.tracks + more, total = if (more.isEmpty()) list.tracks.size else list.total)
    }
    private fun playlist(uri: String, id: String, old: Tracks?, me: String): Tracks {
        val about = get("/playlists/$id?fields=name,description,collaborative,owner(id,display_name),images,snapshot_id")
        val snapshot = about["snapshot_id"].str
        val tracks = old?.takeIf { snapshot.isNotEmpty() && it.snapshot == snapshot }?.tracks ?: rows("/playlists/$id/items", 100, snapshot).map(::row)
        return Tracks(uri, about["name"].str, "Плейлист", about["description"].str, image(about["images"], 300), about["owner"]["display_name"].str, about["owner"]["id"].str == me || about["collaborative"].yes, snapshot, tracks)
    }
    /** A list that Spotify has made itself, with its first songs as its widget shows them to everybody. */
    private fun made(uri: String, old: Tracks?): Tracks? {
        fun ask() = try { visit("${at.open}/embed/${uri.removePrefix("spotify:").replace(':', '/')}").takeIf { it.code < 500 } } catch (_: ApiError.Offline) { null }
        val page = (ask() ?: ask()) ?: return null // the public page has bad moments
        val list = widget(page.text.takeIf { page.code == 200 } ?: return null, uri) ?: return null
        return list.copy(kind = if (":album:" in uri) "Альбом" else "Плейлист", tracks = complete(fill(list.tracks, old?.tracks ?: emptyList())))
    }
    /** The widget names neither albums nor covers. */
    private fun complete(tracks: List<Track>): List<Track> {
        val full = HashMap<String, Track>()
        for (part in tracks.filter { it.bare }.chunked(50)) {
            val more = attempt(null) { get("/tracks?ids=${part.joinToString(",") { it.uri.substringAfterLast(':') }}")["tracks"].list } ?: break
            part.zip(more).forEach { (old, new) -> if (new["uri"].str.isNotEmpty()) full[old.uri] = track(new).copy(uri = old.uri) }
        }
        return tracks.map { full[it.uri] ?: it }
    }

    private fun deezer(path: String, refused: () -> Unit = {}): List<JsonElement> { val data = parse(open(at.deezer + path) ?: "")["data"]; if (data !is JsonArray) refused(); return data.list }
    /** The artist of this name on Deezer; several can have it: the one that most people listen to. */
    private fun onDeezer(name: String, refused: () -> Unit = {}): String? = deezer("/search/artist?limit=5&q=${encode(name)}", refused).filter { same(it["name"].str, name) }.maxByOrNull { it["nb_fan"].num }?.let { it["id"].str }
    private fun similar(name: String): List<String> = onDeezer(name)?.let { id -> deezer("/artist/$id/related?limit=10").map { it["name"].str } }.orEmpty()
    /** The new albums of these artists and of the ones the user follows, the newest first. The open catalogue of Deezer does not count against Spotify's limit. `false`: Deezer has refused a question, so something may be missing. */
    fun released(top: List<String>): Pair<List<Card>, Boolean> {
        var whole = true; val refused: () -> Unit = { whole = false }
        val names = (top + attempt(emptyList()) { followed().map { it.name } }).distinct().take(60)
        val first = newSince()
        val all = together(names) { name ->
            val found = onDeezer(name, refused)?.let { id -> deezer("/artist/$id/albums?limit=25", refused) }.orEmpty().filter { it["release_date"].str >= first }.map {
                val day = it["release_date"].str
                day to Card(RELEASE + name + "\n" + it["title"].str, it["title"].str, name + " • " + day.drop(5).split('-').reversed().joinToString("."), it["cover_medium"].str)
            }
            if (at.deezer.startsWith("https")) Thread.sleep(700) // Deezer answers fifty questions in five seconds
            found
        }.flatten()
        return all.sortedByDescending { it.first }.map { it.second }.distinctBy { it.name.lowercase() }.take(12) to whole
    }
    /** The address of such an album at Spotify. */
    fun release(artist: String, title: String): String? {
        val all = get("/search?q=${encode("$title $artist")}&type=album&limit=10")["albums"]["items"].list.filter { a -> named(a["artists"]).any { same(it.name, artist) } }
        return (all.find { same(it["name"].str, title) } ?: all.firstOrNull())?.let { it["uri"].str }?.ifEmpty { null }
    }
    /** Artists that the user may like: they sound like the ones that are heard most. */
    fun fresh(top: List<String>): List<Card> = together(unheard(together(top) { similar(it) }, top, 12)) { name -> get("/search?q=${encode(name)}&type=artist&limit=5")["artists"]["items"].list.firstOrNull { same(it["name"].str, name) }?.let(::card) }.filterNotNull()

    /** A mix of this client: songs of an artist and of similar ones, or only of artists that are new to the user. Another one every day. */
    private fun mix(uri: String, old: Tracks?): Tracks {
        val today = day(clock())
        if (old != null && old.snapshot == today) return old
        val names: List<String>; val name: String; var cover = ""
        // a radio is the mix of one artist under its own name; after a plus stands the song it starts with, or nothing for the artist itself
        val song = if ('+' in uri) uri.substringAfter('+') else null
        val first = song?.takeIf { it.isNotEmpty() }?.let { track(get("/tracks/$it")) }
        if (uri == NEW) {
            val known = get("/me/top/artists?time_range=short_term&limit=12")["items"].list.map { it["name"].str }
            names = unheard(together(known) { similar(it) }, known, 12); name = tr("Открытия дня", "Discoveries of the day")
        } else {
            val artist = artistCard("spotify:artist:" + uri.substringBefore('+').removePrefix(MIX))
            names = listOf(artist.name) + similar(artist.name).filter { !same(it, artist.name) }; name = if (song == null) tr("Микс: ${artist.name}", "${artist.name} Mix") else (first?.name ?: artist.name).let { tr("Радио: $it", "$it Radio") }; cover = artist.cover
        }
        val dice = Random((uri + today).hashCode())
        val tracks = together(names) { n -> get("/search?q=${encode("artist:\"$n\"")}&type=track&limit=10")["tracks"]["items"].list.map(::track).filter { t -> t.playable && t.artists.any { same(it.name, n) } } }
            .flatMapIndexed { i, songs -> songs.shuffled(dice).take(if (i == 0 && uri != NEW) 8 else 4) }
        var order = shuffled(tracks, tracks.firstOrNull(), dice)
        if (first != null) { order = listOf(first) + order.filter { it.uri != first.uri && !same(it.name, first.name) }; cover = "" }
        return Tracks(uri, name, "Плейлист", tr("Собран из похожей музыки, завтра будет другой", "Made of similar music, a new one comes tomorrow"), cover.ifEmpty { order.firstOrNull()?.coverLarge ?: "" }, "Rustify", snapshot = today, tracks = order)
    }
    /** Does it for all of them, four at a time. */
    private fun <T, R> together(items: List<T>, run: (T) -> R): List<R> = runBlocking(Dispatchers.IO) { items.chunked(4).flatMap { part -> part.map { async { run(it) } }.awaitAll() } }

    private fun artistCard(uri: String): Card = try { card(get("/artists/${uri.substringAfterLast(':')}")) } catch (e: ApiError.Quota) { public(uri) ?: throw e }
    fun albums(): List<Card> = rows("/me/albums", 50).map { card(it["album"]!!) }
    fun followed(): List<Card> {
        val all = mutableListOf<Card>(); var after = ""
        while (all.size < 1000) {
            val page = get("/me/following?type=artist&limit=50$after")["artists"]
            all += page["items"].list.map(::card)
            after = page["cursors"]["after"].str.ifEmpty { null }?.let { "&after=$it" } ?: break
        }
        return all
    }
    fun artist(uri: String): Band {
        val card = artistCard(uri)
        val cards = mutableListOf<Card>()
        while (cards.size < 50) {
            val page = get("/artists/${uri.substringAfterLast(':')}/albums?include_groups=album,single&limit=10&offset=${cards.size}")
            val new = page["items"].list.map(::card)
            cards += new
            if (new.isEmpty() || cards.size >= page["total"].num) break
        }
        // Spotify does not tell their best songs any more; its search puts them first
        val songs = attempt(emptyList()) { get("/search?q=${encode("artist:\"${card.name}\"")}&type=track&limit=10")["tracks"]["items"].list.map(::track).filter { t -> t.artists.any { it.uri == uri } } }
        return Band(card, songs.distinctBy { it.name.lowercase() }, cards)
    }
    fun search(words: String): Found = found(words, "track,album,playlist,artist,show", 0)
    /** Ten of each asked kind of what was searched; `from` is where Spotify goes on, not how many are shown. */
    fun found(words: String, kind: String, from: Int): Found {
        val answer = get("/search?q=${encode(words)}&type=$kind&limit=10" + if (from > 0) "&offset=$from" else "")
        fun rows(kind: String) = answer[kind]["items"].list.filter { it["uri"].str.isNotEmpty() }
        fun cards(kind: String) = rows(kind).map(::card).distinctBy { it.uri }
        val more = listOf("tracks", "artists", "albums", "playlists", "shows").map { if (answer[it]["next"].str.isNotEmpty()) from + 10 else 0 }
        return Found(words, rows("tracks").map(::track).distinctBy { it.uri }, cards("artists"), cards("albums"), cards("playlists"), cards("shows"), more)
    }

    /** Starts the song inside of its list, or the list from its beginning. Without a device it is the one that plays now. */
    fun play(context: String, uri: String?, device: String = "") { call("PUT", playAt(device), buildJsonObject { put("context_uri", context); if (uri != null) putJsonObject("offset") { put("uri", uri) }; put("position_ms", 0) }) }
    fun playTracks(uris: List<String>, device: String = "", ms: Long = 0) { call("PUT", playAt(device), buildJsonObject { putJsonArray("uris") { uris.take(100).forEach { add(it) } }; if (ms > 0) put("position_ms", ms) }) }
    private fun playAt(device: String) = "/me/player/play" + if (device.isEmpty()) "" else "?device_id=$device"
    fun steer(method: String, path: String) { call(method, "/me/player/$path") }
    fun devices(): List<Device> = get("/me/player/devices")["devices"].list.map(::device)
    fun moveTo(device: String) { call("PUT", "/me/player", buildJsonObject { putJsonArray("device_ids") { add(device) } }) }
    fun queue(): List<Track> = get("/me/player/queue?additional_types=episode")["queue"].list.map(::track).filter { it.name.isNotEmpty() }
    /** What plays now, and where; nothing at all gives null. */
    fun player(now: Long): Pair<Now, Device>? {
        val p = get("/me/player?additional_types=episode")
        if (p["item"]["uri"].str.isEmpty()) return null
        return Now(track(p["item"]), p["is_playing"].yes, p["progress_ms"].num, now, p["shuffle_state"].yes, when (p["repeat_state"].str) { "context" -> Repeat.All; "track" -> Repeat.One; else -> Repeat.Off }, p["context"]["uri"].str) to device(p["device"] ?: JsonNull)
    }
    private fun device(d: JsonElement) = Device(d["id"].str, d["name"].str, d["type"].str, d["is_active"].yes)

    /** Takes a song out of a playlist, every copy of it, and answers with the list's new snapshot. */
    fun remove(list: String, uri: String): String = remove(list, listOf(uri))
    fun remove(list: String, uris: List<String>): String = uris.chunked(100).map { part -> call("DELETE", items(list), buildJsonObject { putJsonArray("items") { part.forEach { addJsonObject { put("uri", it) } } } })["snapshot_id"].str }.lastOrNull().orEmpty()
    /** Adds songs to the end, or before the one that is at `place`. */
    fun add(list: String, uris: List<String>, place: Int? = null) { uris.chunked(100).forEachIndexed { n, part -> call("POST", items(list), buildJsonObject { putJsonArray("uris") { part.forEach { add(it) } }; if (place != null) put("position", place + n * 100) }) } }
    /** The row `from` goes to the place `to`. */
    fun move(list: String, from: Int, to: Int) { call("PUT", items(list), buildJsonObject { put("range_start", from); put("range_length", 1); put("insert_before", if (to > from) to + 1 else to) }) }
    fun create(name: String): Card = card(call("POST", "/me/playlists", buildJsonObject { put("name", name); put("public", false) }))
    fun edit(list: String, name: String, about: String) { call("PUT", "/playlists/${list.substringAfterLast(':')}", buildJsonObject { put("name", name); if (about.isNotEmpty()) put("description", about) }) }
    private fun items(list: String) = "/playlists/${list.substringAfterLast(':')}/items"
    fun isSaved(uri: String) = get("/me/library/contains?uris=${encode(uri)}")[0].yes
    /** A song goes to the liked ones, an album or a playlist to the library. Without it an own playlist is gone. */
    fun save(uris: List<String>, on: Boolean) = uris.chunked(40).forEach { save(it.joinToString(","), on) }
    fun save(uri: String, on: Boolean) { call(if (on) "PUT" else "DELETE", "/me/library?uris=${encode(uri)}") }

    /** One question to the open translator MyMemory: it gets nothing but these lines. */
    fun translate(words: String, to: String): Pair<Int, String> = send(Request.Builder().url("${at.words}/get?q=${encode(words)}&langpair=Autodetect%7C$to").header("User-Agent", "Rustify").build()).let { it.code to it.text }
    /** The words of a song, from the open collection LRCLIB. */
    fun lyrics(track: Track): Lyrics {
        val artist = track.artists.firstOrNull()?.name ?: return Lyrics()
        fun ask(path: String): JsonElement { val a = send(Request.Builder().url("${at.lyrics}/$path").header("User-Agent", "Rustify").build()); return when (a.code) { 200 -> parse(a.text); 404 -> JsonNull; else -> throw ApiError.Offline() } }
        val seconds = track.ms / 1000.0
        val first = ask("get?artist_name=${encode(artist)}&track_name=${encode(track.name)}&album_name=${encode(track.album.name)}&duration=${Math.round(seconds)}")
        val more = if (first["hasWordSync"].yes) emptyList() else ask("search?artist_name=${encode(artist)}&track_name=${encode(track.name)}").list
        return choose(listOf(first) + more, seconds)
    }
}

suspend fun <T> io(run: () -> T): T = withContext(Dispatchers.IO) { runInterruptible { run() } }

private fun named(list: JsonElement?) = list.list.map { Named(it["name"].str, it["uri"].str) }.filter { it.name.isNotEmpty() }
/** The smallest picture that is at least `size` pixels wide, else the first one. */
internal fun image(images: JsonElement?, size: Int): String = (images.list.filter { it["width"].num >= size }.minByOrNull { it["width"].num } ?: images[0])["url"].str

/** An episode as a song: its podcast stands for the artist and the album. */
private fun episode(e: JsonElement?, show: Named, others: JsonElement?): Track {
    val images = if (e["images"].list.isNotEmpty()) e["images"] else others
    val point = e["resume_point"]
    return Track(e["uri"].str, e["name"].str, listOf(show), show, image(images, 60), image(images, 242), e["duration_ms"].num, e["explicit"].yes, playable = e["is_playable"].str != "false",
        released = e["release_date"].str, heard = if (point["fully_played"].yes) OVER else point["resume_position_ms"].num)
}
internal fun track(t: JsonElement?): Track {
    if (t["type"].str == "episode") return episode(t, Named(t["show"]["name"].str, t["show"]["uri"].str), t["show"]["images"])
    val images = t["album"]["images"]
    return Track(t["uri"].str, t["name"].str, named(t["artists"]), Named(t["album"]["name"].str, t["album"]["uri"].str), image(images, 60), image(images, 242), t["duration_ms"].num, t["explicit"].yes, t["is_local"].yes,
        t["uri"].str.isNotEmpty() && t["is_playable"].str != "false", released = t["album"]["release_date"].str)
}
/** A row of a playlist. A song that Spotify has lost stays as a row. */
private fun row(r: JsonElement): Track {
    val item = if (r["item"] is JsonObject) r["item"] else r["track"]
    val t = track(item)
    return t.copy(name = t.name.ifEmpty { tr("Недоступный трек", "Unavailable track") }, addedBy = r["added_by"]["id"].str, addedAt = r["added_at"].str, local = t.local || r["is_local"].yes)
}
/** The owner of a playlist that others may change too. */
const val EVERYBODY = "*"
private fun card(c: JsonElement): Card {
    val kind = c["type"].str
    val below = when (kind) { "show" -> c["publisher"].str; "playlist" -> c["owner"]["display_name"].str; "album" -> named(c["artists"]).joinToString(", ") { it.name }; else -> "" }
    return Card(c["uri"].str, c["name"].str, below, image(c["images"], 200), c["release_date"].str.take(4), kind == "artist", if (c["collaborative"].yes) EVERYBODY else c["owner"]["id"].str)
}
/** The liked songs, when only the newest ones of them had to be asked for: new ones come to the top, the ones below are known. */
internal fun joined(top: List<Track>, total: Int, old: List<Track>): List<Track>? {
    if (top.size == total) return top
    val new = total - old.size
    if (new !in 0 until top.size) return null
    val same = top.size - new
    return if (top.drop(new).map { it.uri } == old.take(same).map { it.uri }) top + old.drop(same) else null
}
