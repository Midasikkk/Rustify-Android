package rustify.phone

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.math.abs
import java.net.InetAddress
import java.net.ServerSocket
import java.net.InetSocketAddress
import java.io.File
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed interface Page {
    data object Home : Page
    data object Search : Page
    data object Library : Page
    data object Profile : Page
    data object Setup : Page
    data class ListOf(val uri: String) : Page
    data class Artist(val uri: String) : Page
}
/** The page that is open at start: the word or the list that stands in the settings. */
fun pageOf(start: String): Page = when (start) { "home" -> Page.Home; "search" -> Page.Search; "library" -> Page.Library; "profile" -> Page.Profile; else -> Page.ListOf(start) }
sealed interface Sheet { data class Song(val track: Track, val from: String?) : Sheet; data object Devices : Sheet; data object Listen : Sheet; data object Queue : Sheet; data object Cutter : Sheet; data class Sorting(val uri: String) : Sheet; data class Of(val uri: String) : Sheet; data class Pick(val tracks: List<Track>) : Sheet; data class Naming(val uri: String?, val tracks: List<Track> = emptyList()) : Sheet; data object Sleep : Sheet; data object Under : Sheet; data object AddFriend : Sheet; data object Join : Sheet; data object Paint : Sheet }

/** Rows of a list that are chosen, by their places in its [tracks]; `doubles`: only the songs that are there more than once are shown. */
@Immutable data class Picks(val uri: String, val tracks: List<Track>, val rows: Set<Int>, val doubles: Boolean = false)

fun clock() = SystemClock.elapsedRealtime()
fun wall() = System.currentTimeMillis()

private const val STAY = 900L // so long before its end a song stops while its parts are chosen

/** What the program knows and does. Everything here happens on the main thread. */
class Core(private val context: Context, private val places: Places, private val remote: Remote, private val trial: Boolean) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = Store(context)
    private var secrets = store.secrets()
    val http: OkHttpClient = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()

    var settings by mutableStateOf(store.read("settings", Settings.serializer()) ?: Settings()); private set
    internal val api = WebApi(http, places, settings.client, secrets.refresh) { fresh -> scope.launch { secrets = secrets.copy(refresh = fresh); val now = secrets; io { store.keep(now) } } }.also { it.half = java.io.File(context.filesDir, "half") }

    var signedIn by mutableStateOf(api.signedIn); private set
    var signing by mutableStateOf(false); private set
    var me by mutableStateOf(store.read("me", Card.serializer()) ?: Card()); private set
    var cards by mutableStateOf(store.read("cards", ListSerializer(Card.serializer())) ?: emptyList()); private set
    var shelves by mutableStateOf(store.read("shelves", Shelves.serializer()) ?: Shelves()); private set
    /** The lists that were opened last, the latest at the end. */
    val lists = mutableStateMapOf<String, Tracks>()
    private val used = ArrayDeque<String>()
    val artists = mutableStateMapOf<String, Band>()
    /** The whole library: the saved albums and the followed artists; asked for when they are looked at. */
    var albums by mutableStateOf<List<Card>?>(null); private set
    var followed by mutableStateOf<List<Card>?>(null); private set
    /** The podcasts in the library. */
    var shows by mutableStateOf<List<Card>?>(null); private set
    /** Whether the sign-in allows to follow artists and tells where episodes were left. */
    val renewed get() = settings.grant >= WebApi.GRANT
    fun signInAgain() = signIn(settings.client)
    var found by mutableStateOf(Found()); private set
    var searching by mutableStateOf(false); private set
    var tops by mutableStateOf(mapOf<Int, Tops>()); private set
    val loading = mutableStateMapOf<String, Boolean>()

    var now by mutableStateOf(Now()); private set
    var lyrics by mutableStateOf<Lyrics?>(null); private set
    private var cutsOf: Map<String, List<Cut>> = store.read("cuts", CUTS) ?: emptyMap()
    var cuts by mutableStateOf(emptyList<Cut>()); private set
    val saved = mutableStateMapOf<String, Boolean>()
    var queue by mutableStateOf<List<Track>?>(null); private set
    var devices by mutableStateOf<List<Device>?>(null); private set
    var linked by mutableStateOf(false); private set
    /** Why the Spotify app cannot be reached, if the user can do something about it. */
    var trouble by mutableStateOf<String?>(null); private set
    /** The Spotify app wants the user to agree in its own window. */
    var unasked by mutableStateOf(false); private set
    fun agreed(yes: Boolean, why: String?) { Log.i("rustify", "consent: $yes $why"); if (yes) { unasked = false; trouble = null; connect() } else if (why != null) say("Spotify: $why") }
    val consent get() = consent(settings.client)

    var circle by mutableStateOf(Circle()); private set
    private var told: Told? = null
    private var socket: WebSocket? = null

    val pages = mutableStateListOf<Page>(Page.Home)
    var playerOpen by mutableStateOf(false)
    var lyricsOpen by mutableStateOf(false)
    var sheet by mutableStateOf<Sheet?>(null)
    /** The playlist whose songs are being put in another order. */
    var moving by mutableStateOf<String?>(null)
    /** The songs that are chosen in the open list. */
    var picks by mutableStateOf<Picks?>(null); private set
    var note by mutableStateOf<String?>(null); private set
    /** What can be done about the note, and how that is called. */
    var undo by mutableStateOf<(() -> Unit)?>(null); private set
    var undoes = ""; private set
    var visible = false; private set
    private var noted: Job? = null

    init {
        english = settings.english ?: (java.util.Locale.getDefault().language != "ru")
        scope.launch { io { store.tidy() } }
        if (signedIn && settings.start != "home") pages += pageOf(settings.start)
    }

    fun say(words: String, back: (() -> Unit)? = null) = say(words, tr("Вернуть", "Undo"), back)
    private fun say(words: String, name: String, back: (() -> Unit)?) { undoes = name; note = words; undo = back; noted?.cancel(); noted = scope.launch { delay(if (back == null) 3500 else 6000); hush() } }
    fun hush() { note = null; undo = null }
    private fun change(new: Settings) { settings = new; scope.launch { io { store.keep("settings", Settings.serializer(), new) } } }
    fun language(on: Boolean) { english = on; change(settings.copy(english = on)) }
    /** Whether the light around the cover may listen to the music; null: was not asked yet. */
    fun listen(on: Boolean) = change(settings.copy(ring = on))
    fun startAt(page: String) = change(settings.copy(start = page))
    fun around(what: Around) = change(settings.copy(around = what))

    // --- what stands under the lines of the lyrics

    var under by mutableStateOf(emptyMap<String, String>()); private set
    private var underOf: Any? = null
    /** Whether this phone can write other letters in Latin ones: Android 10 and newer. */
    val canRead = android.os.Build.VERSION.SDK_INT >= 29
    private fun letters(way: String, text: String): String? = if (canRead && android.os.Build.VERSION.SDK_INT >= 29) runCatching { android.icu.text.Transliterator.getInstance(way).transliterate(text) }.getOrNull() else null
    fun meaning(on: Boolean) { change(settings.copy(meaning = on)); underneath() }
    fun reading(on: Boolean) { change(settings.copy(reading = on)); underneath() }
    /** Is asked while the lyrics are seen: nothing goes to the translator for songs that nobody reads. */
    fun underneath() {
        val words = lyrics ?: return
        val track = now.track ?: return
        val russian = !english; val (meaning, reading) = settings.meaning to (settings.reading && canRead)
        val want = listOf(track.uri, meaning, reading, russian)
        if (underOf == want) return
        underOf = want; under = emptyMap()
        val lines = (if (words.timed.isEmpty()) words.plain else words.timed.map { it.text }).map { it.trim() }
        if (lines.isEmpty() || !meaning && !reading) return
        scope.launch {
            val read = if (reading) io { readings(lines, russian, ::letters) } else emptyList()
            if (underOf == want) under = under(lines, read, emptyList())
            if (!meaning) return@launch
            val name = store.named("under", "${track.uri} $russian"); val kind = ListSerializer(String.serializer())
            val meant = try {
                io { store.read(name, kind)?.takeIf { it.size == lines.size } ?: meanings(lines, russian, api::translate).also { store.keep(name, kind, it) } }
            } catch (e: Refusal) {
                return@launch say(if (e.limit) tr("Перевод на сегодня кончился, завтра снова заработает", "No more translations today, try again tomorrow") else tr("Переводчик не отвечает", "The translator doesn't answer"))
            } catch (_: ApiError) { underOf = null; return@launch say(tr("Переводчик не отвечает", "The translator doesn't answer")) }
            if (underOf == want) under = under(lines, read, meant)
        }
    }

    // --- themes

    /** A theme that is being made: it is seen at once everywhere. */
    var trying by mutableStateOf<Theme?>(null)
    fun snow(on: Boolean) { change(settings.copy(snow = on)) }
    val themes get() = settings.themes + THEMES
    val theme get() = trying ?: themes.find { it.key == settings.theme } ?: THEMES[0]
    fun theme(key: String) = change(settings.copy(theme = key))
    fun newTheme() { val name = generateSequence(1) { it + 1 }.map { tr("Моя тема", "My theme") + if (it > 1) " $it" else "" }.first { n -> settings.themes.none { it.ru == n } }; trying = theme.copy(key = "", ru = name, en = name); sheet = Sheet.Paint }
    fun editTheme(theme: Theme) { trying = theme; sheet = Sheet.Paint }
    fun keepTheme() {
        val new = (trying ?: return).run { val name = ru.trim().ifEmpty { tr("Моя тема", "My theme") }; copy(key = key.ifEmpty { OWN_THEME + java.util.UUID.randomUUID() }, ru = name, en = name) }
        trying = null
        val at = settings.themes.indexOfFirst { it.key == new.key }
        change(settings.copy(theme = new.key, themes = if (at < 0) settings.themes + new else settings.themes.toMutableList().apply { set(at, new) }))
    }
    fun dropTheme(theme: Theme) { trying = null; change(settings.copy(theme = if (settings.theme == theme.key) "night" else settings.theme, themes = settings.themes.filter { it.key != theme.key })) }
    private val clipboard get() = context.getSystemService(android.content.ClipboardManager::class.java)
    fun copyTheme() {
        val t = theme
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Rustify", themeCode(t, tr(t.ru, t.en))))
        say(tr("Код темы скопирован", "The theme code is copied"))
    }
    fun pasteTheme() {
        val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        val new = themeFromCode(text) ?: return say(tr("Сначала скопируй строку, которая начинается с rustify:theme:", "Copy the line that begins with rustify:theme: first"))
        val old = themes.find { it.copy(key = "", ru = "", en = "") == new.copy(ru = "", en = "") } // the same colours are there already
        if (old != null) theme(old.key) else { trying = new; keepTheme() }
        say(tr("Тема включена", "The theme is on"))
    }
    /** A theme from a file of the computer. */
    fun readTheme(file: Uri) { scope.launch {
        val theme = io { runCatching {
            val name = context.contentResolver.query(file, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty().substringBeforeLast('.').take(40)
            val bytes = context.contentResolver.openInputStream(file)!!.use { val part = ByteArray(20_000); val n = it.read(part); part.copyOf(n.coerceAtLeast(0)) }
            themeOf(bytes.decodeToString(), name.ifEmpty { tr("Моя тема", "My theme") })
        }.getOrNull() } ?: return@launch say(tr("Это не файл темы Rustify", "This is not a theme file of Rustify"))
        trying = theme.copy(key = ""); sheet = null; keepTheme(); say(tr("Тема добавлена", "Theme added"))
    } }

    fun sort(uri: String, order: Order) = change(settings.copy(orders = settings.orders + (uri to order)))

    /** Asks Spotify and tells what went wrong. */
    private fun ask(key: String? = null, quiet: Boolean = false, run: suspend () -> Unit): Job? {
        if (key != null && loading[key] == true) return null
        if (key != null) loading[key] = true
        return scope.launch {
            try { run() } catch (e: ApiError) { Log.i("rustify", "$key: ${e.message}"); asked.remove(key); if (!quiet) say(e.told()) } finally { if (key != null) loading.remove(key) }
        }
    }

    // --- sign-in

    private var signIn: Job? = null
    private var door: ServerSocket? = null
    fun signIn(client: String) {
        if (!Regex("[0-9a-f]{32}").matches(client) && !trial) return say(tr("Ключ состоит из 32 цифр и букв a–f", "The key is 32 digits and letters a–f"))
        door?.close(); signIn?.cancel()
        signing = true
        signIn = scope.launch {
            try {
                // while the browser is in front the phone would put this program to sleep
                Waiting.start(context)
                val mine = io { ServerSocket().apply { reuseAddress = true; soTimeout = 170_000; bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 8989)) } }
                door = mine
                mine.use { io { api.signIn(client, it) { url -> scope.launch { open(url) } } } }
                change(settings.copy(client = client, grant = WebApi.GRANT))
                signedIn = true; asked.clear()
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                refresh()
            } catch (e: ApiError) { say(e.told()) } catch (e: java.io.IOException) { if (door?.isClosed != true) say(tr("Вход не закончен, попробуй ещё раз", "The login wasn't finished, try again")) } finally { if (signIn == coroutineContext[Job]) { signing = false; Waiting.stop(context) } }
        }
    }
    fun signOut() {
        api.signOut(); remote.close(); linked = false; signedIn = false; secrets = secrets.copy(refresh = "")
        val now = secrets
        scope.launch { io { store.keep(now); store.forget() } }
        albums = null; followed = null; shows = null; episodeAt = null; mate = null; keeping?.cancel(); me = Card(); cards = emptyList(); shelves = Shelves(); lists.clear(); artists.clear(); tops = emptyMap(); saved.clear(); found = Found(); finds = Finds(); avoid = "" to emptySet(); line = emptyList(); lineOf = ""; thinned = false; turnedAt = ""; fresh = null; opened = emptyList(); discs.clear(); numbers.clear(); this.now = Now()
        asked.clear(); liked = null; likedAt = 0
        pages.clear(); pages += Page.Home; playerOpen = false
    }
    private fun open(url: String) { if (trial) Log.i("rustify", "open $url"); runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { say(tr("На телефоне нет браузера", "There is no browser on the phone")) } }
    fun openSite(url: String) = open(url)

    // --- pages

    fun go(page: Page) {
        // whatever of the search results is opened, by a tile or by the menu of a song
        if (pages.last() == Page.Search && !playerOpen) when (page) { is Page.Artist -> page.uri; is Page.ListOf -> page.uri; else -> null }?.let { found.card(it) }?.let { remember(Opened(it)) }
        playerOpen = false; sheet = null; moving = null; picks = null
        if (pages.last() == page) return
        if (page is Page.Home || page is Page.Search || page is Page.Library || page is Page.Profile) { pages.clear(); if (page != Page.Home) pages += Page.Home }
        pages += page
        load(page)
    }
    /** True if there was somewhere to go back to. */
    fun back(): Boolean = when {
        sheet != null -> { sheet = null; true }
        moving != null -> { moving = null; true }
        picks != null && !playerOpen -> { picks = null; true }
        playerOpen && lyricsOpen && now.track?.episode != true -> { lyricsOpen = false; true }
        playerOpen -> { playerOpen = false; true }
        pages.size > 1 -> { pages.removeAt(pages.lastIndex); true }
        else -> false
    }
    private fun load(page: Page) { when (page) {
        Page.Home -> loadShelves()
        Page.Library -> loadCards()
        Page.Profile -> loadTops(0)
        is Page.ListOf -> { if (":show:" in page.uri) learnKept(page.uri); if (old(page.uri, 60_000) || page.uri == MINE || page.uri == FINDS || page.uri !in lists) loadList(page.uri) else { used.remove(page.uri); used.addLast(page.uri) } }
        is Page.Artist -> { learnKept(page.uri); if (page.uri !in artists) ask(page.uri) { artists[page.uri] = io { api.artist(page.uri) } } }
        else -> {}
    } }
    /** Whether an artist is followed or a podcast is in the library. */
    private fun learnKept(uri: String) { if (uri !in saved) ask(quiet = true) { saved[uri] = io { api.isSaved(uri) } } }
    fun loadShows() { if (old("shows", 600_000)) ask("shows", quiet = shows != null) { shows = io { api.shows() } } }
    /** The next older episodes of a podcast. */
    fun older(uri: String) { val list = lists[uri] ?: return; ask("older") { keep(io { api.older(list) }) } }
    /** Where an episode was left, for the next time. */
    private var episodeAt: Now? = null
    private fun keepPlace() {
        val at = episodeAt ?: return
        val track = at.track ?: return
        val ms = at.position(clock())
        val heard = if (ms > track.ms - 30_000) OVER else ms
        val list = lists[track.album.uri] ?: return
        if (list.tracks.none { it.uri == track.uri && abs(it.heard - heard) > 1000 }) return
        keep(list.copy(tracks = list.tracks.map { if (it.uri == track.uri) it.copy(heard = heard) else it }))
    }
    /** Words that led to something are kept. */
    /** What was opened or played from the search, the newest first. */
    var opened by mutableStateOf(store.read("opened", ListSerializer(Opened.serializer())) ?: emptyList()); private set
    private fun opened(new: List<Opened>) { opened = new; scope.launch { io { store.keep("opened", ListSerializer(Opened.serializer()), new) } } }
    fun remember(one: Opened) = opened(remembered(opened, one))
    fun unremember(uri: String) = opened(opened.filter { it.card.uri != uri })
    fun forgetOpened() = opened(emptyList())
    fun reopen(one: Opened) { remember(one); val track = one.track; if (track != null) play(track, null, listOf(track)) else openCard(one.card) }
    fun openCard(card: Card) { if (card.uri.startsWith(RELEASE)) openRelease(card) else go(if (card.round) Page.Artist(card.uri) else Page.ListOf(card.uri)) }
    private fun openRelease(card: Card) { ask("release") {
        val artist = card.uri.removePrefix(RELEASE).substringBefore('\n')
        val uri = io { api.release(artist, card.name) } ?: return@ask say(tr("Этого альбома в Spotify не нашлось", "This album wasn't found on Spotify"))
        shelves = shelves.copy(released = shelves.released.map { if (it.uri == card.uri) it.copy(uri = uri) else it }); val all = shelves
        io { store.keep("shelves", Shelves.serializer(), all) }
        go(Page.ListOf(uri))
    } }

    private var asked = HashMap<String, Long>()
    private fun old(key: String, ms: Long): Boolean { val last = asked[key]; if (last != null && clock() - last < ms) return false; asked[key] = clock(); return true }

    fun refresh() {
        if (!signedIn) return
        connect(true); remember()
        if (old("me", 6 * 3_600_000L) || me.uri.isEmpty()) ask(quiet = true) { val new = io { api.me().also { store.keep("me", Card.serializer(), it) } }; me = new; friendsNews() } else friendsNews()
        loadCards(); loadShelves()
        load(pages.last())
    }
    private fun loadCards() { if (old("cards", 300_000)) ask("cards", quiet = cards.isNotEmpty()) { cards = io { api.playlists().also { store.keep("cards", ListSerializer(Card.serializer()), it) } }; learn() } }
    private var missed = 0
    private fun loadShelves() { if (old("shelves", 300_000)) ask("shelves", quiet = true) {
        val (known, last) = cards to shelves
        val (new, whole) = io { api.shelves(known, last).also { store.keep("shelves", Shelves.serializer(), it.first) } }
        shelves = new.keepMixes(shelves.mixes) // some may have come meanwhile
        // what Spotify has not told is asked again soon, later and later
        if (whole) missed = 0 else scope.launch { delay(5000L shl missed.coerceAtMost(6)); missed++; asked.remove("shelves"); if (visible && pages.last() == Page.Home) loadShelves() }
        freshen(); releases()
    } }
    /** Once a day other artists are found that sound like the own ones. */
    private suspend fun freshen() {
        val top = shelves.artists.map { it.name }; val today = day(wall())
        if (shelves.day == today || top.isEmpty()) return
        val found = io { api.fresh(top) }
        shelves = shelves.copy(fresh = found, day = today); val new = shelves
        io { store.keep("shelves", Shelves.serializer(), new) }
    }
    /** Once a day new albums are looked for. */
    private fun releases() {
        val top = shelves.artists.map { it.name }; val today = day(wall())
        if (shelves.asked == today || top.isEmpty()) return
        ask("released", quiet = true) {
            val (new, whole) = io { api.released(top) }
            // where Deezer has refused it is asked again soon, not tomorrow
            shelves = shelves.copy(released = if (whole) new else new.ifEmpty { shelves.released }, asked = if (whole) today else shelves.asked); val all = shelves
            io { store.keep("shelves", Shelves.serializer(), all) }
        }
    }
    fun loadAlbums() { if (old("albums", 600_000)) ask("albums", quiet = albums != null) { albums = io { api.albums() } } }
    fun loadFollowed() { if (old("followed", 600_000)) ask("followed", quiet = followed != null) { followed = io { api.followed() } } }
    fun loadTops(span: Int) { if (span !in tops) ask("tops") { val new = io { api.tops(span) }; tops = tops + (span to new) } }

    /** The numbers of the songs in the playlists, as the Spotify app counts them: with them it starts a song at once. */
    private val numbers = HashMap<String, Rows>()
    private fun row(uri: String, track: Track) = numbers[uri]?.takeIf { it.snapshot == lists[uri]?.snapshot }?.at?.get(track.uri) ?: -1
    /** Spotify needs more than a second to tell them, so they are kept. */
    private fun number(uri: String) {
        val snapshot = lists[uri]?.snapshot.orEmpty()
        if (!remote.connected || snapshot.isEmpty() || !uri.startsWith("spotify:playlist:") || isShownOtherwise(uri) || numbers[uri]?.snapshot == snapshot) return
        remote.order(uri) { all ->
            if (all.isEmpty() || lists[uri]?.snapshot != snapshot) return@order
            if (numbers.size > 8) numbers.clear()
            val new = rowsOf(snapshot, all); numbers[uri] = new
            if (listUri(now.context) == uri) { beside(1); beside(-1) }
            scope.launch { io { store.keep(store.named("rows", uri), Rows.serializer(), new) } }
        }
    }
    /** What waits for a list: a second wish for it while it loads must not be lost. */
    private val awaited = Awaited<Tracks>()
    /** Counts what was wished to be played: of the lists that are still on their way only the last one asked for plays. */
    private var wish = 0
    /** The list whose ▶ was pressed before it was there. */
    private var pressed = ""
    private fun loadList(uri: String, then: ((Tracks) -> Unit)? = null) {
        if (uri == FINDS) { val list = finds.list(); lists[FINDS] = list; then?.invoke(list); return }
        if (uri == MINE) { val list = files.list; lists[MINE] = list; then?.invoke(list); return }
        used.remove(uri); used.addLast(uri)
        while (used.size > 8) lists.remove(used.removeFirst()) // the memory of the phone is not for lists that nobody looks at
        if (then != null) awaited.add(uri, then)
        ask(uri, quiet = uri in lists) {
          var there = false
          try {
            val file = store.named("lists", uri)
            val kept = lists[uri] ?: io { store.read(file, Tracks.serializer()) }
            if (uri !in numbers) io { store.read(store.named("rows", uri), Rows.serializer()) }?.let { numbers[uri] = it }
            if (kept != null && uri !in lists) lists[uri] = files.dress(kept)
            number(uri)
            val list = io { api.list(uri, kept, me.uri).also { if (it !== kept) store.keep(file, Tracks.serializer(), it) } }
            lists[uri] = files.dress(list)
            if (uri == LIKED) { liked = list.tracks.mapTo(HashSet()) { it.uri }; likedAt = clock() }
            if (list.tracks !== kept?.tracks) changed(uri)
            number(uri)
            there = true; awaited.came(uri, list)
          } finally { if (!there) awaited.failed(uri) }
        }
    }
    private var look: Job? = null
    fun search(words: String) {
        look?.cancel()
        fromLink(words)?.let { return go(if (":artist:" in it) Page.Artist(it) else Page.ListOf(it)) }
        if (words.isBlank()) { found = Found(); only = 0; searching = false; return }
        if (words.trim() == found.words) { searching = false; return }
        only = 0
        look = scope.launch {
            delay(450); searching = true
            try { found = io { api.search(words.trim()) } } catch (e: ApiError) { say(e.told()) } finally { searching = false }
        }
    }

    /** One kind of the results alone (a number in [KINDS] plus one), 0 for all of them. */
    var only by mutableIntStateOf(0); private set
    var seeking by mutableStateOf(false); private set
    fun showOnly(kind: Int) { only = kind }
    fun moreFound() {
        val kind = only - 1; val had = found
        if (seeking || kind < 0 || had.more[kind] == 0) return
        seeking = true
        scope.launch {
            try { val new = io { api.found(had.words, KINDS[kind], had.more[kind]) }; if (found.words == had.words) found = found.plus(new, kind) } catch (e: ApiError) { say(e.told()) } finally { seeking = false }
        }
    }

    // --- artists that are never played

    fun blocked(track: Track) = track.artists.any { it.uri in settings.blocked }
    fun block(uri: String) { change(settings.copy(blocked = if (uri in settings.blocked) settings.blocked - uri else settings.blocked + uri)); skipBlocked() }
    /** The last song that was gone past, and how many in a row. */
    private var skipped = "" to 0
    private var doubt: Job? = null
    private var doubted = ""
    /** Goes past a song of such an artist, when this phone plays it on its own account. */
    private fun skipBlocked() {
        val track = now.track ?: return
        if (!blocked(track)) { skipped = "" to 0; return }
        if (!maySkip(track)) return
        if (audio.isMusicActive) return goPast(track)
        // what is not heard here may play on another device, of which the app on this phone tells nothing: Spotify is asked first
        if (doubt?.isActive == true && doubted == track.uri) return
        doubt?.cancel(); doubted = track.uri
        doubt = scope.launch { delay(700); glance(); if (now.track?.uri == track.uri && maySkip(track)) goPast(track) }
    }
    // another device and a friend choose for themselves, and a skip would end the listening together
    private fun maySkip(track: Track) = blocked(track) && now.playing && expected == null && away == null && there == null && mate == null && skipped.first != track.uri
    private fun goPast(track: Track) {
        skipped = track.uri to skipped.second + 1
        // a list of nothing but them would go on for ever
        if (skipped.second > 10) { skipped = track.uri to 0; return playPause() }
        say(tr("Этого исполнителя ты не включаешь, пропускаю", "You don't play this artist, skipping"))
        next()
    }

    // --- the player

    fun shown(on: Boolean) {
        visible = on
        if (on) { connect(); watchFriends(); look(); lookForUpdate(); if (now.playing) Playing.start(context) } else { keepNow(); if (!now.playing) leave() }
    }
    /** The phone's own memory and battery: nothing goes on when nobody looks and nothing plays. The link to the Spotify app stays: it costs nothing while both are asleep, and to make it anew takes up to three seconds. */
    fun leave() { if (visible || mate != null) return; socket?.cancel(); socket = null }

    /** What was heard last, so that it is there at once the next time. */
    private var keptNow: Any? = null
    private fun keepNow() { val last = now.copy(playing = false, ms = now.position(clock()), at = 0); if (last.track != null) scope.launch { io { store.keep("last", Now.serializer(), last) } } }
    private fun remember() {
        if (now.track != null) return
        now = store.read("last", Now.serializer()) ?: return
        entered()
        val uri = listUri(now.context)
        val mine = now.track?.takeIf(files::has)
        if (mine != null) { onDisk = true; row = listOf(mine) }
        if (mine != null && uri in listOf(MINE, LIKED) || mine != null && uri.startsWith("spotify:playlist:")) return loadList(uri) { if (onDisk && row.size == 1) { row = view(it, settings.orders[uri] ?: ownOrder(uri), "", ::playsOf).distinctBy { t -> t.uri }; if (now.shuffle) mixRow(); beside(1); beside(-1) } }
        if (uri == LIKED || uri.startsWith("spotify:playlist:") && !isShownOtherwise(uri) || uri.startsWith("spotify:album:")) loadList(uri) { if (listUri(now.context) == uri) { beside(1); beside(-1) } }
    }

    private var linking: Job? = null
    private var ready = CompletableDeferred<Boolean>()
    /** `first`: the program is only just starting, there is no window yet. */
    fun connect(first: Boolean = false) {
        if (!signedIn || remote.connected || linking?.isActive == true) return
        ready = CompletableDeferred()
        linking = scope.launch {
            var pause = 1000L; val from = clock()
            while (isActive && !remote.connected && (first || visible || now.playing)) {
                val answer = CompletableDeferred<Boolean>()
                remote.connect(settings.client, ::heard, { answer.complete(true) }, { why, ask -> answer.complete(false); linked = false; if (why != null) trouble = why; unasked = ask; if (!ask && linking?.isActive != true) { linking = null; connect() } })
                if (withTimeoutOrNull(20_000) { answer.await() } == true) { Log.i("rustify", "linked in ${clock() - from} ms"); linked = true; trouble = null; ready.complete(true); (pages.last() as? Page.ListOf)?.let { number(it.uri) }; return@launch }
                ready.complete(false); ready = CompletableDeferred()
                if (unasked) return@launch // it stays so until the user agrees
                delay(pause); pause = (pause * 2).coerceAtMost(30_000)
            }
            ready.complete(false)
        }
    }
    /** The Spotify app is often just being reached; without the user's yes it never will be. */
    private suspend fun reach(): Boolean { if (!remote.connected) { connect(); if (!unasked) withTimeoutOrNull(6000) { ready.await() } }; return remote.connected }

    private var looking: Job? = null
    /** Without the Spotify app its site is asked; with it, only now and then, because the clocks drift. */
    private fun look() {
        looking?.cancel()
        looking = scope.launch {
            var next = 0L // Spotify counts every question to its site, and answers only so many a day
            while (visible) {
                if (remote.connected) remote.refresh()
                if (remote.connected && away == null && now.playing && audio.isMusicActive) next = 0 // it plays here: there is nothing to ask
                else if (clock() >= next) { glance(); next = clock() + if (now.playing) ((now.track?.ms ?: 0) - now.position(clock()) + 1200).coerceIn(2500, 30_000) else if (remote.connected) 60_000 else 30_000 }
                delay(if (next == 0L) 20_000 else (next - clock()).coerceIn(500, 20_000))
            }
        }
    }

    /** The device on which the music plays, if that is not this phone. */
    var away by mutableStateOf<Device?>(null); private set
    private val audio = context.getSystemService(android.media.AudioManager::class.java)
    private val names = listOfNotNull(android.provider.Settings.Global.getString(context.contentResolver, "device_name"), android.os.Build.MODEL, "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}").map { it.lowercase() }
    /** Another phone is told from this one by its name, or by the silence here. */
    private fun isHere(d: Device, playing: Boolean) = d.name.isEmpty() || d.kind in listOf("Smartphone", "Tablet") && (!playing || d.name.lowercase() in names || audio.isMusicActive)
    /** Asks Spotify's site what plays and where: the app on this phone tells nothing of other devices. */
    private suspend fun glance() {
        if (!signedIn || onDisk && now.playing || expected != null && away == null) return
        val there = there
        if (there != null && away != null) return heard(there.now, true) // it tells by itself
        val answer = try { io { api.player(clock()) } } catch (_: ApiError) { return }
        if (onDisk && now.playing || expected != null && away == null) return // meanwhile something was started here
        val old = away
        away = answer?.second?.takeIf { !isHere(it, answer.first.playing) } ?: there?.takeIf { it.now.playing }?.let { Device("", "Rustify", "Computer", true) } // a file there: Spotify knows nothing of it
        if (there != null && away != null) heard(there.now, true)
        else if (answer != null && (away != null || !remote.connected)) heard(answer.first, true)
        else if (old != null && remote.connected) remote.refresh()
    }

    /** What Rustify on the computer has told, as long as it surely still holds. Then its order counts, not the one of Spotify. */
    private val there: There? get() = circle.there?.takeIf { t ->
        t.stamp != gone && !(onDisk && (now.playing || !t.now.playing)) && clock() - t.now.at < (if (t.now.playing) (t.now.track!!.ms - t.now.ms).coerceAtLeast(0) + 10_000 else 600_000) && !(away == null && now.playing && audio.isMusicActive)
    }
    private var gone = 0L
    private var seen = 0L
    private fun thereCame() {
        val new = circle.there
        if (new?.stamp == seen || new == null && seen == 0L) return
        seen = new?.stamp ?: 0
        if (new != null) { val with = shelves.keepMixes(new.mixes); if (with != shelves) { shelves = with; scope.launch { io { store.keep("shelves", Shelves.serializer(), with) } } } }
        if (new != null && new.now.playing && onDisk && now.playing && clock() - diskAt > 4000) { offDisk(); now = now.copy(playing = false) } // something was started there: only one of them plays
        if (new == null || there == null || away == null) { if (away != null || new?.now?.playing == true) scope.launch { glance() }; return }
        val same = new.now.track?.uri == now.track?.uri
        heard(new.now, true)
        if (same && now.track?.uri == new.now.track?.uri) { beside(1); beside(-1); if (sheet == Sheet.Queue) loadQueue() }
    }
    private val orders = kotlinx.coroutines.sync.Mutex()
    /** Asks the computer itself, one wish after the other; if it does not hear, then over Spotify. */
    private fun order(otherwise: suspend () -> Unit, wish: JsonObjectBuilder.() -> Unit) {
        val stamp = circle.there?.stamp ?: 0
        val body = buildJsonObject { put("key", secrets.friend); put("name", me.name); put("cover", me.cover); putJsonObject("do", wish) }.toString()
        scope.launch {
            orders.lock()
            val done = try { runCatching { io { http.newCall(Request.Builder().url(places.friends).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { it.code == 200 && Json.parseToJsonElement(it.body.string())["done"].yes } } }.getOrDefault(false) } finally { orders.unlock() }
            if (!done) { Log.i("rustify", "the computer does not hear"); gone = stamp; ask { otherwise() } }
        }
    }
    private fun overSpotify(method: String, path: String): suspend () -> Unit = { io { api.steer(method, path) }; for (wait in if ("next" in path || "previous" in path) listOf(700L, 1800L) else listOf(900L)) { delay(wait); glance() } }
    /** Another song there: exactly the one that is shown here, however often it is pressed. */
    private fun stepThere(by: Int) {
        val to = discs[place + by]?.takeIf { t -> there?.all?.any { it.uri == t.uri } == true }
        step(by)
        order(overSpotify("POST", if (by > 0) "next" else "previous")) { if (to != null) put("to", files.calledThere(to)) else put("skip", by) }
    }

    /** The song that was asked for, until it is heard. */
    private var wanted by mutableStateOf<String?>(null)
    private var expected: String? get() = wanted; set(new) { wanted = new }
    /** What is heard meanwhile. */
    private var other by mutableStateOf<String?>(null)
    private var expectedAt = 0L
    private var heardAt: Long? = null

    /** What Spotify tells. */
    private fun heard(new: Now) = heard(new, false)
    /** `site`: Spotify's site has told it, which knows of all devices. */
    private fun heard(told: Now, site: Boolean) {
        val new = told.copy(track = told.track?.let(files::dress)) // Spotify knows only the bare name of a file
        if (away != null && !site) {
            if (new.playing && audio.isMusicActive) { away = null; gone = circle.there?.stamp ?: 0 } // it was started on this phone
            else if (!new.playing && new.track?.uri != now.track?.uri) return // what lies in the app here since its last song
        }
        // while an own file plays Spotify is silent; when it is heard again somebody has started it there
        if (onDisk) {
            if (new.playing && !site && clock() - diskAt < 2500) remote.pause() // it has gone on to its next song meanwhile
            if (!new.playing || now.playing || clock() - diskAt < 2500) return
            offDisk()
        }
        if (new.playing) sounds.complete(true) else if (waking?.isActive == true || new.track == null && now.track != null && !now.playing) return
        val wanted = expected
        // until the wanted song plays, what is heard still belongs to the one before
        if (wanted != null && clock() - expectedAt < 6000 && new.track?.uri != wanted && (passed.isEmpty() || new.track?.uri in passed)) { other = new.track?.uri; return }
        expected = null; passed.clear()
        val same = new.track != null && new.track.uri == now.track?.uri
        if (!same && new.playing && away == null && there == null) {
            // Spotify cannot play the user's files: it has come to one, or would leave one out
            if (new.track != null && new.track.local && files.has(new.track)) { now = now.copy(context = new.context.ifEmpty { now.context }); if (!ours()) takeRow(new.track); return goTo(new.track) }
            val old = now.track; val to = if (old == null || queued) null else besides(sequence(), old.uri, now.repeat == Repeat.All, 1)
            if (to != null && to.local && now.playing && now.position(clock()) > old!!.ms - 3000) { if (!ours()) takeRow(to); return goTo(to) }
            // by chance: what Spotify has chosen comes next here too
            if (now.shuffle && ours() && new.track != null && row.any { it.uri == new.track.uri }) row = row.filter { it.uri != new.track.uri }.toMutableList().apply { add(indexOfFirst { it.uri == old?.uri } + 1, new.track) }
        }
        if (!site && now.playing && !new.playing && away == null) scope.launch { delay(800); if (!now.playing) glance() } // perhaps it goes on elsewhere
        // the list is over and Spotify has stopped by itself
        val over = if (!site && away == null && ranOut(now, new, clock())) mixAfter() else null
        // a pause from outside takes back the mix that is still being made
        if (now.playing && !new.playing && !ranOut(now, new, clock())) mixWanted = null
        val order = now.shuffle to now.repeat; val context = now.context
        // a song from a list is known better than the player tells it; while songs flow into each other it leaves the last seconds out of the length
        now = if (same) new.copy(track = now.track!!.copy(ms = maxOf(new.track!!.ms, now.track!!.ms), coverLarge = now.track!!.coverLarge.ifEmpty { new.track.coverLarge })) else new.copy(track = new.track?.let { t -> t.copy(ms = maxOf(t.ms, discs.values.find { it.uri == t.uri }?.ms ?: 0)) })
        if (!same) entered() else if (order != now.shuffle to now.repeat || context != now.context) { beside(1); beside(-1); askNext() }
        followed()
        over?.let(::listOver)
        if (!site) skipBlocked()
        keepNew()
    }
    /** The songs in the row in which they play: the one that plays stands at [place], those around it are known if Spotify's order is. */
    val discs = mutableStateMapOf<Int, Track>()
    var place by mutableIntStateOf(0); private set
    /** What was started without a list of its own, and of which list it is: Spotify forgets that, it gets the songs one by one. */
    private var line = emptyList<Track>(); private var lineOf = ""
    /** Something was put in the queue here: only Spotify knows when its turn comes. */
    private var queued = false
    private var placing: Job? = null

    /** The songs in Spotify's order, or none if that is not known. */
    private fun sequence(): List<Track> {
        if (onDisk || there == null && ours()) return row.filter(::can)
        there?.let { return it.all }
        val uri = listUri(now.context); val list = lists[uri]
        if (list == null || isShownOtherwise(uri)) return line
        return inOrder(list, numbers[uri]?.takeIf { it.snapshot == list.snapshot }?.at).filter { if (away == null) can(it) else it.playable && !it.local }
    }
    /** Own files stand among the songs that play: then the order is the one of [row], for Spotify leaves the files out. */
    private fun ours() = !onDisk && away == null && row.any { it.uri == now.track?.uri }
    private fun takeRow(to: Track) {
        val uri = listUri(now.context); val list = lists[uri]
        val all = sequence().ifEmpty { list?.let { view(it, settings.orders[uri] ?: ownOrder(uri), "", ::playsOf) } ?: emptyList() }.distinctBy { it.uri }
        row = if (all.any { it.uri == to.uri }) all else listOfNotNull(now.track, to); plain = row; later = 0
        if (now.shuffle) mixRow()
    }
    private fun goTo(track: Track) = if (track.local) playFile(track, listUri(now.context)) else play(track, listUri(now.context).takeIf { it != MINE }, row, true)
    /** Goes to the song beside if Spotify would go elsewhere. */
    private fun stepOwn(by: Int): Boolean {
        val to = discs[place + by]; val from = now.track
        if (to == null || from == null || away != null) return false
        if (!to.local) {
            if (!ours()) return false
            val uri = listUri(now.context); val list = lists[uri]
            val its = if (list == null || now.shuffle) emptyList() else inOrder(list, numbers[uri]?.takeIf { it.snapshot == list.snapshot }?.at)
            if (besides(its, from.uri, now.repeat == Repeat.All, by)?.uri == to.uri) return false // it does the same, and sooner
        } else if (!files.has(to)) return false else if (!ours()) takeRow(to)
        goTo(to); return true
    }
    /** Puts the song that has just begun into the row; the one that leaves is seen until it is gone. */
    private fun placed(track: Track?) {
        placing?.cancel()
        if (track == null) return discs.clear()
        val from = place
        val to = when { discs.isEmpty() -> from; discs[from + 1]?.uri == track.uri -> from + 1; discs[from - 1]?.uri == track.uri -> from - 1; else -> from + 1 }
        val onward = to >= from
        discs[to] = track; place = to
        discs.keys.filter { it !in to - 2..to + 2 }.forEach(discs::remove)
        beside(if (onward) 1 else -1)
        placing = scope.launch { delay(600); beside(if (onward) -1 else 1, true); askNext() }
    }
    /** Sets the song on one side of the one that plays. An unknown one before it stays the one that was heard before. */
    private fun beside(side: Int, keep: Boolean = false) {
        val track = now.track ?: return
        val there = there
        val new = if (!onDisk && there == null && (now.shuffle && !ours() || queued && side > 0)) null else besides(sequence(), track.uri, there == null && now.repeat == Repeat.All, side)
        if (new != null) discs[place + side] = new else if (side > 0 && !keep) discs.remove(place + 1)
    }
    /** Where the order is not known, Spotify is asked what comes next, but only while the player is looked at. */
    fun askNext() {
        val uri = now.track?.uri ?: return
        if (onDisk || there != null || !playerOpen || !visible || discs[place + 1] != null) return
        ask(quiet = true) {
            val next = io { api.queue() }.firstOrNull() ?: return@ask
            if (now.track?.uri == uri && next.uri != uri) discs[place + 1] = next
        }
    }
    /** Goes to a song beside at once if it is known, before Spotify has done it. */
    private fun step(by: Int) {
        val old = now.track; val to = discs[place + by] ?: return
        if (old == null || to.uri == old.uri) return
        starting?.cancel(); if (expected == null) passed.clear(); passed += old.uri
        expected = to.uri; expectedAt = clock(); other = null
        now = now.copy(track = to, ms = 0, at = clock())
        entered(); followed()
    }
    /** The songs that were stepped over and may still be told of. */
    private val passed = HashSet<String>()

    /** Another song. */
    private fun entered() {
        keepHeard(); ear = null; partly = null
        heardAt = null; queue = null; trialCut = null; curve = null
        val track = now.track
        placed(track)
        cuts = track?.let { cutsOf[it.uri] } ?: emptyList()
        lyrics = null
        if (track == null) return
        learnSaved(track)
        if (track.episode) lyrics = Lyrics() else ask(quiet = true) {
            val file = store.named("lyrics", track.uri)
            val new = io { store.read(file, Lyrics.serializer())?.takeIf { !it.missing } ?: api.lyrics(track).also { store.keep(file, Lyrics.serializer(), it) } }
            if (now.track?.uri == track.uri) lyrics = new
        }
        if (sheet == Sheet.Queue) loadQueue()
    }
    private var cutting: Job? = null
    private var trialCut: Cut? = null; private var trialOld: Cut? = null
    private fun followed() {
        cutting?.cancel()
        count(); watchEnd()
        if (sleep == 0L) watchSleep()
        if (episodeAt?.track?.uri != now.track?.uri || !now.playing) keepPlace()
        episodeAt = now.takeIf { it.track?.episode == true }
        Triple(now.track?.uri, now.playing, now.context).let { if (it != keptNow) { keptNow = it; keepNow() } }
        if (now.playing) Playing.start(context)
        // Rustify on the computer jumps by itself, but knows nothing of what is only tried out
        val cuts = if (mate != null) emptyList() else (if (away?.name == "Rustify") emptyList() else cuts.filter { trialCut == null || it != trialOld }) + listOfNotNull(trialCut)
        // a song that was asked for but does not play yet cannot be jumped in: that would hit the one before
        if (now.playing && expected == null && (cuts.isNotEmpty() || sheet == Sheet.Cutter)) cutting = scope.launch {
            while (true) {
                val at = now.position(clock()); val end = now.track?.ms ?: 0; val choosing = sheet == Sheet.Cutter
                // the song stays while its parts are chosen
                if (choosing && end > 2 * STAY && at >= end - STAY) return@launch playPause()
                val cut = entered(cuts, heardAt, at)
                heardAt = at
                if (cut != null) { if (cut.to < end - 700) jump(cut) else if (choosing) { playPause(); say(tr("Здесь трек закончится", "The song will end here")) } else next(); return@launch }
                delay(listOfNotNull(waitFor(cuts, at), (end - STAY - at).takeIf { choosing && it > 0 }).minOrNull()?.coerceIn(15, 1000) ?: return@launch)
            }
        }
        tellFriends()
    }
    private var landing: Job? = null
    /** Leaves out a part. Spotify does not always hear it while a song begins: then once more. */
    private fun jump(cut: Cut, tries: Int = 0) {
        val song = now.track?.uri
        seek(cut.to)
        if (away == null && !onDisk) landing = scope.launch {
            delay(900); remote.refresh(); delay(400)
            if (now.track?.uri == song && now.playing && tries < 2 && now.position(clock()) in cut.from until cut.to - 500) { Log.i("rustify", "the jump was not heard"); jump(cut, tries + 1) }
        }
    }

    private fun set(new: Now) { now = new; followed() }
    /** Does it on the phone's Spotify, or where the music plays if that cannot be reached. */
    private fun steer(near: Remote.() -> Unit, method: String, path: String) { if (onDisk) return; if (away != null) ask { overSpotify(method, path)() } else if (remote.connected) remote.near() else ask { if (reach()) remote.near() else io { api.steer(method, path) } } }

    private var waking: Job? = null
    private var sounds = CompletableDeferred<Boolean>()

    /** How often the user has paused: a start that still fails does not go on after that. */
    private var stops = 0
    fun playPause() {
        val at = now.position(clock())
        if (now.track == null) return
        mixWanted = null
        if (pairHeld()) return
        val playing = !now.playing
        if (!playing) stops++
        waking?.cancel()
        set(now.copy(playing = playing, ms = at, at = clock()))
        if (onDisk) { diskAt = clock(); return if (!playing) sound.pause() else if (sound.loaded) sound.resume() else playFile(now.track!!, now.context, at) }
        if (there != null) return order(overSpotify("PUT", if (playing) "play" else "pause")) { put("play", playing) }
        if (!playing) return steer({ pause() }, "PUT", "pause")
        val (track, context) = now.track!! to now.context
        if (away == null && files.has(track)) { row = files.list.tracks; plain = row; return playFile(track, MINE, at) } // the computer has played it and is gone
        waking = ask {
            if (away != null || !reach()) return@ask io { api.steer("PUT", "play") }
            sounds = CompletableDeferred(); remote.resume()
            if (withTimeoutOrNull(3000) { sounds.await() } == true) return@ask
            // the Spotify app was closed meanwhile and has forgotten what it played
            Log.i("rustify", "nothing to go on with")
            // a mix from before the app was closed: with «only new» it is started as the list it is
            val mixed = listUri(context)
            if (lineOf.isEmpty() && wantsNew(mixed)) return@ask loadList(mixed) { list ->
                if (list.tracks.none { it.uri == track.uri }) playList(mixed) else play(track, mixed, view(list, settings.orders[mixed] ?: ownOrder(mixed), "", ::playsOf).filter(::can))
            }
            start(track, context, if (listUri(context) in lists) row(context, track) else -1) { device ->
                // of a mix the songs that were sent go again: its context would bring all of it back, or Spotify does not know it
                val rest = if (isShownOtherwise(lineOf)) line.dropWhile { it.uri != track.uri }.map { it.uri } else emptyList()
                if (rest.isNotEmpty()) api.playTracks(rest, device) else if (canStart(listUri(context)) && !context.startsWith("rustify:")) api.play(context, track.uri, device) else api.playTracks(listOf(track.uri), device)
            }
        }
    }
    fun next() { alone(); if (onDisk) return stepFile(1); if (there != null) return stepThere(1); if (stepOwn(1)) return; step(1); steer({ next() }, "POST", "next") }
    fun previous() { alone(); if (now.position(clock()) > 3000) seek(0) else before() }
    /** The song before this one, however far this one is. */
    fun before() { alone(); if (onDisk) return stepFile(-1); if (there != null) return stepThere(-1); if (stepOwn(-1)) return; val far = now.position(clock()) > 2500; step(-1); steer({ if (far) seek(0); previous() }, "POST", "previous") } // from the middle of a song Spotify may only go to its beginning
    fun seek(ms: Long, before: Long? = ms.takeIf { it >= 1000 }) { landing?.cancel(); heardAt = before; // from the very beginning a part there is left out again
        set(now.copy(ms = ms, at = clock())); if (onDisk) sound.seek(ms); if (there != null) return order(overSpotify("PUT", "seek?position_ms=$ms")) { put("ms", ms) }; steer({ seek(ms) }, "PUT", "seek?position_ms=$ms") }
    fun shuffle() { val on = !now.shuffle; now = now.copy(shuffle = on); if (onDisk || ours()) { if (on) mixRow() else row = plain; beside(-1) }; beside(1); askNext(); steer({ shuffle(on) }, "PUT", "shuffle?state=$on") }
    fun repeat() { val to = Repeat.entries[(now.repeat.ordinal + 1) % 3]; now = now.copy(repeat = to); steer({ repeat(to) }, "PUT", "repeat?state=" + when (to) { Repeat.Off -> "off"; Repeat.All -> "context"; Repeat.One -> "track" }) }
    fun addToQueue(track: Track) { if (onDisk || track.local) return queueFiles(listOf(track)); queued = true; discs.remove(place + 1); steer({ queue(track.uri) }, "POST", "queue?uri=${encode(track.uri)}"); say(tr("Добавлено в очередь", "Added to queue")) }

    /** Starts a song in its list, or (from the search and the home page) this one and the ones below it. */
    fun play(track: Track, uri: String?, rows: List<Track>) {
        alone()
        if (uri != null && wantsNew(uri) && !track.local) withHad(uri, rows) { play(track, uri, rows, false) } else play(track, uri, rows, false)
    }
    /** `going`: it is only another song of [row]. */
    private fun play(track: Track, uri: String?, rows: List<Track>, going: Boolean) {
        if (track.local) {
            if (!files.has(track)) return say(tr("Этого файла нет на телефоне. Добавь его в «Локальные треки» в медиатеке", "This file isn't on the phone. Add it to “Local tracks” in the library"))
            fun here() {
                row = rows.distinctBy { it.uri }; plain = row; later = 0
                if (now.shuffle) { now = now.copy(track = track); mixRow() }
                playFile(track, uri ?: MINE)
            }
            return if (there != null && away != null) fileThere(files.dress(track), uri, ::here) else here()
        }
        if (!track.playable) return say(tr("Этот трек сейчас недоступен в Spotify", "This track isn't available on Spotify right now"))
        if (track.episode) return playEpisode(track, rows)
        // only what is new: the songs that the user has are not sent along
        val skips = uri != null && wantsNew(uri) && uri == avoid.first
        val rows = if (skips) rows.filter { it.uri == track.uri || it.uri !in avoid.second } else rows
        val whole = uri != null && !isShownOtherwise(uri)
        val following = rows.dropWhile { it.uri != track.uri }.filter { it.playable && !it.local }.distinctBy { it.uri }
        val songs = following.map { it.uri }
        line = if (whole) emptyList() else following; lineOf = uri.orEmpty(); thinned = skips; turnedAt = ""; queued = false
        val order = if (going) Triple(row, plain, later) else if (uri != null && rows.any { it.local && can(it) }) rows.distinctBy { it.uri }.let { Triple(it, it, 0) } else null
        start(track, if (whole) contextOf(uri, me.uri) else uri ?: "", when { !whole -> -1; ":album:" in uri!! -> lists[uri]?.tracks?.indexOfFirst { it.uri == track.uri } ?: -1; else -> row(uri, track) }, { if (order != null) { row = order.first; plain = order.second; later = order.third; if (!going && now.shuffle) mixRow() } }) { device -> if (whole) api.play(contextOf(uri, me.uri), track.uri, device) else api.playTracks(songs, device) }
    }
    /** An episode goes on where it was left. Only Spotify's site can start it at a place. */
    private fun playEpisode(track: Track, rows: List<Track>) {
        val following = rows.dropWhile { it.uri != track.uri }.filter { it.episode && it.playable }.ifEmpty { listOf(track) }
        line = following; lineOf = ""; queued = false
        val from = track.resume
        start(track, track.album.uri, -1, ms = from) { device -> api.playTracks(following.map { it.uri }, device, from) }
    }
    /** An own file while the computer plays: it plays there, and only here if nobody hears. */
    private fun fileThere(track: Track, list: String?, here: () -> Unit) {
        starting?.cancel(); offDisk(); passed.clear(); now.track?.let { passed += it.uri }
        expected = track.uri; expectedAt = clock(); other = null
        now = now.copy(track = track, playing = true, ms = 0, at = clock(), context = list ?: MINE); entered(); followed()
        order({ here() }) { put("to", files.calledThere(track) + " " + (list?.takeIf { it.startsWith("spotify:playlist:") } ?: MINE)) }
        starting = scope.launch {
            delay(5000)
            if (expected != track.uri) return@launch
            expected = null; there?.let { heard(it.now, true) }
            say(tr("Компьютер не включил этот файл: он ещё не дошёл туда, больше 50 МБ или там старый Rustify", "The computer didn't start this file: it hasn't arrived there yet, is larger than 50 MB, or Rustify there is old"))
        }
    }
    /** Starts a list: a song by chance with the shuffle, else the first one that is shown. */
    fun playList(uri: String, shuffle: Boolean = now.shuffle) {
        if (shuffle != now.shuffle) shuffle()
        val list = lists[uri]
        if (list == null || list.tracks.isEmpty() || isShownOtherwise(uri) && list.snapshot != day(wall()) && uri.startsWith(MIX)) {
            if (uri.startsWith(MIX)) say(tr("Собираю микс", "Making the mix"))
            val mine = ++wish; pressed = uri
            return loadList(uri) { when { wish != mine -> {}; it.tracks.isEmpty() -> say(tr("Здесь пока нечего играть", "Nothing to play here yet")); else -> playList(uri, shuffle) } }
        }
        if (wantsNew(uri)) withHad(uri, list.tracks) { startList(uri, list, shuffle) } else startList(uri, list, shuffle)
    }
    private fun startList(uri: String, list: Tracks, shuffle: Boolean) {
        val new = wantsNew(uri)
        val rows = view(list, settings.orders[uri] ?: ownOrder(uri), "", ::playsOf).filter { can(it) && !(new && it.uri in avoid.second) }
        if (rows.isEmpty()) return say(if (new && list.tracks.isNotEmpty()) tr("Здесь всё уже у тебя", "You have all of these already") else tr("Здесь пока нечего играть", "Nothing to play here yet"))
        alone()
        if (":show:" in uri) return play(rows.find { it.resume > 0 } ?: rows.first(), uri, rows, false) // the one that was begun, else the newest
        // a mix does not begin with the song that was just heard
        val others = rows.filter { it.uri != now.track?.uri }.ifEmpty { rows }
        val track = if (shuffle) others.random() else if (uri.startsWith(MIX)) others.first() else rows.first()
        play(track, uri, if (shuffle && isShownOtherwise(uri)) shuffled(rows, track, kotlin.random.Random) else rows, false)
    }
    // --- only what is new

    private fun wantsNew(uri: String) = settings.onlyNew && uri != FINDS && isShownOtherwise(uri)
    /** Of which list which songs the user has already, as they were when it was started. */
    private var avoid = "" to emptySet<String>()
    /** Whether the list that Spotify has was sent without them; the song during which the switch was turned stays as it is. */
    private var thinned = false; private var turnedAt = ""
    /** What the user has of a mix is looked up before it starts. */
    private fun withHad(uri: String, rows: List<Track>, then: () -> Unit) {
        val mine = ++wish
        scope.launch { val had = had(lists[uri]?.tracks ?: rows); if (wish == mine) { avoid = uri to had; then() } }
    }
    /** The switch holds for every mix and is remembered. What plays goes on; Spotify gets another list from the next song on. */
    fun switchNew(uri: String) {
        change(settings.copy(onlyNew = !settings.onlyNew))
        turnedAt = now.track?.uri.orEmpty()
        if (turnedAt == line.lastOrNull()?.uri && !settings.onlyNew) turnedAt = "" // nothing would follow the short list
        if (!settings.onlyNew) { avoid = "" to emptySet(); return keepNew() }
        if (!now.playing && listUri(now.context) != uri) return playList(uri)
        // the mix that plays, also one that was started before the app was closed
        val playing = lineOf.ifEmpty { if (listUri(now.context) == uri) uri else return }
        val list = lists[playing]?.takeIf { wantsNew(playing) } ?: return
        if (lineOf.isEmpty()) { line = view(list, settings.orders[playing] ?: ownOrder(playing), "", ::playsOf).filter(::can); lineOf = playing; thinned = false }
        scope.launch { avoid = playing to had(list.tracks) }
    }
    /** The switch was turned while a mix played: now that another song plays, Spotify gets the list as the switch says. */
    private fun keepNew() {
        val track = now.track ?: return
        if (track.uri == turnedAt || expected != null || !now.playing || there != null || mate != null || onDisk) return
        turnedAt = ""
        val wanted = wantsNew(lineOf)
        if (wanted == thinned || !isShownOtherwise(lineOf) || line.none { it.uri == track.uri }) return
        if (!wanted) { if (wholeAgain(lineOf)) thinned = false; return }
        if (avoid.first != lineOf || track.uri !in avoid.second) return
        val rest = (if (now.shuffle) line.shuffled() else line.dropWhile { it.uri != track.uri }).filter { it.uri !in avoid.second }
        if (rest.isEmpty()) { say(tr("Новых в этом миксе больше нет", "There are no more new songs in this mix")); return playPause() }
        line = rest; thinned = true; queued = false
        start(rest.first(), lineOf, -1) { device -> api.playTracks(rest.map { it.uri }, device) }
    }
    /** Spotify has the short queue: the whole one goes there, the song stays where it is. */
    private fun wholeAgain(uri: String): Boolean {
        val track = now.track ?: return false
        val all = lists[uri]?.let { view(it, settings.orders[uri] ?: ownOrder(uri), "", ::playsOf) }?.filter(::can).orEmpty()
        if (lineOf != uri || all.none { it.uri == track.uri }) return false
        val following = (if (now.shuffle) shuffled(all, track, kotlin.random.Random) else all.dropWhile { it.uri != track.uri }).filter { it.playable && !it.local }.distinctBy { it.uri }
        line = following; queued = false
        val at = now.position(clock())
        start(track, uri, -1, ms = at) { device -> api.playTracks(following.map { it.uri }, device, at) }
        return true
    }
    /** Spotify itself chooses the songs of an artist. */
    fun playArtist(uri: String) = ask {
        alone(); offDisk()
        if (reach()) remote.play(uri) else io { api.play(uri, null) }
    }
    fun playsOf(uri: String) = plays[uri] ?: 0
    fun ownOrder(uri: String) = if (uri == LIKED || !isShownOtherwise(uri) && ":playlist:" in uri) Order.Added else Order.Own

    private var starting: Job? = null
    /** `row` is the number of the song in its list, as the Spotify app counts, or -1. `ms`: it does not begin at its beginning. */
    private fun start(track: Track, context: String, row: Int, order: () -> Unit = {}, ms: Long = 0, run: (String) -> Unit) {
        offDisk(); starting?.cancel(); waking?.cancel(); wish++; pressed = ""
        val elsewhere = now.playing; val before = now.track?.uri; other = null
        expected = track.uri; expectedAt = clock(); passed.clear()
        now = now.copy(track = track, playing = true, ms = ms, at = clock(), context = context)
        order(); entered(); followed()
        val stopped = stops
        starting = ask {
            if (!remote.connected && away == null) { reach(); expectedAt = clock() }
            // the app on this phone starts a little sooner than over Spotify's site
            if (remote.connected && away == null && row >= 0) {
                remote.play(context, row)
                if (withTimeoutOrNull(2000) { snapshotFlow { wanted == null || other != null && other != before }.first { it }; wanted == null } == true) return@ask
                Log.i("rustify", "the app played $other"); numbers.remove(context); number(context) // the list was sorted in another way there
            }
            if (remote.connected && !elsewhere && away == null) remote.here()
            var tries = 0
            while (true) {
                try { io { run("") }; break } catch (e: ApiError) {
                    if (stops != stopped) { expected = null; break } // paused meanwhile: what Spotify has is shown again
                    if (e is ApiError.Http && e.code in listOf(404, 500, 502, 503) && tries < 4) {
                        tries++
                        // it was asleep: then it is only now being woken
                        if (!remote.connected && !unasked) withTimeoutOrNull(5000) { ready.await() }
                        if (remote.connected) remote.here()
                        delay(if (tries == 1) 300 else 700)
                        if (stops != stopped) { expected = null; break }
                        // after a lost net the device that is listed may be a dead one: then it is not the end, the app itself is told below
                        if (tries == 2) try { val phone = io { api.devices() }.let { all -> all.find { it.active } ?: all.find { it.kind == "Smartphone" } }; if (phone != null) { io { run(phone.id) }; break } } catch (f: ApiError) { Log.i("rustify", "start by name: ${f.message}") }
                    } else if (remote.connected) { Log.i("rustify", "start: ${e.message}"); remote.play(track.uri); if (ms > 0) remote.seek(ms); break } // at least the song itself
                    else { expected = null; set(now.copy(playing = false)); if (e is ApiError.Http && e.code == 404) return@ask say(tr("Spotify на телефоне спит. Открой его один раз и вернись", "Spotify on this phone is asleep. Open it once and come back")); throw e }
                }
            }
            expectedAt = clock()
            if (!remote.connected || away != null) { delay(1200); io { api.player(clock()) }?.let { heard(it.first, true) } }
        }
    }

    // --- the user's own files

    var files by mutableStateOf(store.read("files", Files.serializer()) ?: Files()); private set
    var taking by mutableStateOf(false); private set
    private val sound = Sound(context, { stepFile(1, true) }, {
        set(now.copy(playing = false)); say(tr("Файл не открылся. Если его переместили, добавь его ещё раз", "The file didn't open. If it was moved, add it again"))
    }, { held -> if (onDisk && now.playing == held) playPause() })
    /** An own file plays, or is held, instead of Spotify. */
    private var onDisk = false
    private var diskAt = 0L
    /** The songs among which the file plays, and the same before they were mixed; so many after it were put in the queue. */
    private var row = emptyList<Track>(); private var plain = emptyList<Track>(); private var later = 0
    /** Whether a song can be played here. */
    fun can(track: Track) = if (track.local) files.has(track) else track.playable

    private fun offDisk() { if (onDisk) { onDisk = false; sound.stop() }; row = emptyList(); plain = emptyList() }
    private fun mixRow() { val first = now.track ?: return; if (plain.isEmpty()) plain = row; later = 0; row = listOf(first) + row.filter { it.uri != first.uri }.shuffled() }
    private fun playFile(track: Track, list: String, ms: Long = 0) {
        val file = files.of(track) ?: return
        wish++; pressed = ""
        starting?.cancel(); waking?.cancel(); expected = null; passed.clear(); other = null
        if (!onDisk && remote.connected && away == null) remote.pause() else if (!onDisk && now.playing) ask(quiet = true) { io { api.steer("PUT", "pause") } }
        val same = now.track?.uri == track.uri && ms > 0
        onDisk = true; diskAt = clock(); queued = false; away = null
        now = now.copy(track = files.dress(track), playing = true, ms = ms, at = clock(), context = list)
        if (!same) entered()
        followed()
        sound.play(Uri.parse(file.file), ms)
    }
    /** The song beside the file in its row; `end`: the file is over. */
    private fun stepFile(by: Int, end: Boolean = false) {
        val track = now.track ?: return
        if (end && now.repeat == Repeat.One) return playFile(track, now.context)
        val all = row.filter(::can)
        val to = all.indexOfFirst { it.uri == track.uri } + by
        val next = all.getOrNull(to) ?: if (now.repeat == Repeat.All && all.isNotEmpty()) all[to.mod(all.size)] else null
        if (next == null) { if (by < 0) return seek(0); sound.pause(); sound.seek(0); return set(now.copy(playing = false, ms = 0, at = clock())) }
        if (by > 0 && later > 0) later--
        goTo(next)
    }
    /** Files stand in no queue of Spotify: they get their place here, while one plays. */
    private fun queueFiles(songs: List<Track>) {
        if (!onDisk) return say(tr("Свой файл можно поставить в очередь, пока играет другой свой файл", "An own file can be queued while another own file plays"))
        val at = row.indexOfFirst { it.uri == now.track?.uri } + 1 + later; val new = songs.filter(::can)
        row = row.toMutableList().apply { addAll(at.coerceIn(0, size), new) }; later += new.size
        beside(1); say(tr("Добавлено в очередь", "Added to queue"))
    }
    fun take(chosen: List<Uri>) {
        if (chosen.isEmpty() || taking) return
        taking = true
        scope.launch {
            val known = files.songs.map { it.id }.toSet()
            // Android lets a program keep 512 files open for itself
            val found = io { chosen.take(500 - known.size).mapNotNull { take(context, it) } }.distinctBy { it.id }
            val new = found.filter { it.id !in known }
            // one that was moved is found at its new place
            val moved = files.songs.map { old -> found.find { it.id == old.id }?.let { old.copy(file = it.file) } ?: old }
            taking = false; keep(files.copy(songs = moved + new))
            val lost = chosen.size - found.size
            say(when { new.isNotEmpty() -> tr("Добавлено: ", "Added: ") + many(new.size, "трек", "трека", "треков", "song", "songs"); found.isNotEmpty() -> tr("Эти файлы уже здесь", "These files are here already"); else -> tr("Музыки там не нашлось", "No music found there") } + if (lost > 0 && found.isNotEmpty()) tr(", не получилось: $lost", ", failed: $lost") else "")
        }
    }
    private fun keep(new: Files) {
        files = new; scope.launch { io { store.keep("files", Files.serializer(), new) } }
        lists.keys.toList().forEach { uri -> lists[uri] = if (uri == MINE) new.list else new.dress(lists.getValue(uri)) }
        now.track?.takeIf { it.local }?.let { t -> val track = new.dress(t); if (track != t) { now = now.copy(track = track); discs[place] = track } }
        carry()
    }
    init { scope.launch { io { tidySongs(context, files) } } }
    private var carrying = false
    /** What was added here goes to the user's other devices, and what was added there comes here. */
    private fun carry() {
        if (carrying || circle.devices == 0 || secrets.friend.isEmpty()) return
        if (files.sent != null && !circle.todo && files.untold().let { it.first.isEmpty() && it.second.isEmpty() }) return
        carrying = true; circle = circle.copy(todo = false)
        val carrier = Carrier(context, http.newBuilder().callTimeout(2, TimeUnit.MINUTES).readTimeout(1, TimeUnit.MINUTES).writeTimeout(1, TimeUnit.MINUTES).build(), places.friends, secrets.friend, me); val old = files
        scope.launch {
            val done = io { carrier.go(old) }
            carrying = false
            if (done == null || circle.devices == 0) return@launch // the next news tries it again
            val new = done.came.filter { n -> files.songs.none { it.id == n.id } }
            if (new.isNotEmpty()) say(if (new.size == 1) tr("С другого устройства пришёл трек: ", "A song came from your other device: ") + new[0].track.name else tr("С другого устройства пришло: ", "Came from your other device: ") + many(new.size, "трек", "трека", "треков", "song", "songs"))
            if (done.more) circle = circle.copy(todo = true)
            keep(files.copy(songs = files.songs + new, sent = done.sent)) // and tells the server that they are here
        }
    }
    private fun forgetFiles(uris: Set<String>) {
        val old = files
        keep(old.copy(songs = old.songs.filter { it.track.uri !in uris }))
        val ours = old.songs.any { it.track.uri in uris && it.file.startsWith("file:") } // came from the computer: it lies only in Rustify and goes with the next start
        say(if (ours) tr("Убрано с этого телефона", "Removed from this phone") else tr("Убрано из списка, сами файлы на месте", "Removed from the list, the files stay where they are")) { hush(); keep(files.copy(songs = old.songs + files.songs.filter { n -> old.songs.none { it.id == n.id } })) }
    }
    /** The names and covers that the user has given to files on the computer. */
    private var dressing = false
    private fun syncLooks() {
        if (dressing || circle.file <= files.at) return
        dressing = true
        askFriends({ putJsonObject("files") { put("since", files.at) } }, { dressing = false }) { answer -> scope.launch {
            val old = files; val new = io { old.told(context, answer) }
            dressing = false
            if (new.at > old.at) { keep(files.copy(looks = new.looks, at = new.at)); syncLooks() }
        } }
    }

    fun like(track: Track) {
        if (track.local) return say(tr("Свой файл нельзя добавить в любимые Spotify", "An own file can't go to Spotify's Liked Songs"))
        if (saved[track.uri] == true) return remove(track, LIKED, false)
        saved[track.uri] = true
        say(tr("Добавлено в любимые", "Added to Liked Songs"))
        scope.launch { try { io { api.save(track.uri, true) }; again(LIKED) } catch (e: ApiError) { saved[track.uri] = false; say(e.told()) } }
    }
    /** The liked songs as they were an hour ago at most; null: they are not known as a whole. */
    private var liked: Set<String>? = null; private var likedAt = 0L
    private val learning = HashSet<String>()
    /** Whether a song is liked. One question an hour for all of them, not one for every song. */
    private fun learnSaved(track: Track) {
        if (track.uri in saved || !track.uri.startsWith("spotify:track:") || !learning.add(track.uri)) return
        ask(quiet = true) { try {
            if (likedAt == 0L || clock() - likedAt > 3_600_000) {
                likedAt = clock()
                liked = io { (lists[LIKED] ?: store.read(store.named("lists", LIKED), Tracks.serializer()))?.let { try { api.liked(it) } catch (_: ApiError) { null } } }
            }
            val all = liked
            val on = if (all != null) track.uri in all else io { api.isSaved(track.uri) }
            if (track.uri !in saved) saved[track.uri] = on
        } finally { learning -= track.uri } }
    }
    /** Spotify answers with the old list for a second after a change. */
    private suspend fun again(uri: String) { if (uri == LIKED) likedAt = 0; delay(2500); asked.remove(uri); if (uri in lists) loadList(uri) }
    private fun keep(list: Tracks) { numbers.remove(list.uri); lists[list.uri] = list; changed(list.uri); scope.launch { io { store.keep(store.named("lists", list.uri), Tracks.serializer(), list) } } }
    fun mayRemove(uri: String?) = uri == LIKED || uri == MINE || uri != null && ":playlist:" in uri && lists[uri]?.mine == true

    /** Takes a song out of the liked ones or of an own playlist. */
    fun remove(track: Track, uri: String, skip: Boolean = true) {
        if (uri == MINE) return forgetFiles(setOf(track.uri))
        val places = lists[uri]?.places(track.uri) ?: emptyList()
        fun back() { lists[uri]?.let { keep(it.with(track, places)) }; if (uri == LIKED) saved[track.uri] = true }
        lists[uri]?.let { keep(it.without(track.uri)) }
        if (uri == LIKED) saved[track.uri] = false
        scope.launch {
            // Spotify finds the next song by the place of this one, so it has to go on before the song is gone
            if (skip && now.playing && now.track?.uri == track.uri && listUri(now.context) == uri) { next(); withTimeoutOrNull(2500) { snapshotFlow { now.track?.uri }.first { it != track.uri } } }
            try {
                if (uri == LIKED) io { api.save(track.uri, false) } else { val fresh = io { api.remove(uri, track.uri) }; lists[uri]?.let { keep(it.copy(snapshot = fresh)) } }
                say(if (uri == LIKED) tr("Убрано из любимых", "Removed from Liked Songs") else tr("Убрано из плейлиста", "Removed from the playlist"), if (track.local || uri != LIKED && places.isEmpty()) null else ({
                    hush(); back()
                    scope.launch {
                        try { io { if (uri == LIKED) api.save(track.uri, true) else places.forEach { api.add(uri, listOf(track.uri), it) } } } catch (e: ApiError) { say(e.told()) }
                        again(uri)
                    }
                }))
                if (uri == LIKED) again(uri)
            } catch (e: ApiError) { back(); say(e.told()) }
        }
    }
    /** The playlists to which songs may be added. */
    val own get() = cards.filter { it.owner == me.uri || it.owner == EVERYBODY }
    private fun known(uri: String): Tracks? = lists[uri] ?: store.read(store.named("lists", uri), Tracks.serializer())
    /** Which of the own playlists have the song already, as far as they were opened here. */
    suspend fun have(track: Track): Set<String> { val all = own; return io { all.filter { c -> known(c.uri)?.tracks?.any { it.uri == track.uri } == true }.map { it.uri }.toSet() } }

    // --- what is in the own playlists already

    private var ownSongs: Deferred<Own>? = null
    /** Counts the changes of the own playlists. */
    var ownChanges by mutableIntStateOf(0); private set
    private fun changed(uri: String) { if (own.any { it.uri == uri }) { ownSongs = null; ownChanges++ } }
    /** Which of these songs the own playlists have, by address: an empty list means this very version, else it names the other ones. */
    suspend fun owned(tracks: List<Track>): Map<String, List<String>> {
        val lists = own.map { it.uri }
        if (lists.isEmpty()) return emptyMap()
        val songs = (ownSongs ?: scope.async { io { Own(lists.asSequence().flatMap { known(it)?.tracks.orEmpty() }) } }.also { ownSongs = it }).await()
        return withContext(Dispatchers.Default) { buildMap { for (t in tracks) songs.has(t)?.let { put(t.uri, it) } } }
    }
    private var learned = false
    /** The own playlists that were never opened here are read once, slowly, or nothing would be known of them. */
    private fun learn() {
        if (learned) return
        learned = true; ownSongs = null; ownChanges++
        val (all, mine) = own.map { it.uri } to me.uri
        scope.launch {
            delay(6000)
            for (uri in io { all.filter { !store.has(store.named("lists", it)) } }.take(20)) {
                try { io { store.keep(store.named("lists", uri), Tracks.serializer(), api.list(uri, null, mine)) } } catch (_: ApiError) { return@launch }
                changed(uri); delay(1200)
            }
        }
    }

    // --- several songs at once

    fun pick(uri: String, track: Track? = null) { val list = lists[uri] ?: return; moving = null; picks = Picks(uri, list.tracks, setOfNotNull(track?.let { t -> list.tracks.indexOfFirst { it.uri == t.uri }.takeIf { it >= 0 } })) }
    fun pick(row: Int) { picks = picks?.run { copy(rows = if (row in rows) rows - row else rows + row) } }
    fun pickAll(rows: Collection<Int>) { picks = picks?.run { copy(rows = if (this.rows.containsAll(rows)) emptySet() else rows.toSet()) } }
    fun pickNone() { picks = null }
    val picked get() = picks?.run { rows.sorted().map { tracks[it] } } ?: emptyList()
    /** Shows only the songs that are in the playlist more than once; the needless copies are chosen. */
    fun findDoubles(uri: String) {
        val list = lists[uri] ?: return
        val groups = doubles(list.tracks)
        if (groups.isEmpty()) return say(tr("Дублей в этом плейлисте нет", "No duplicates in this playlist"))
        moving = null; picks = Picks(uri, list.tracks, groups.flatMap { it.drop(1) }.toSet(), true)
    }
    fun addToQueue(tracks: List<Track>) {
        if (onDisk || tracks.all { it.local }) return queueFiles(tracks)
        val songs = tracks.filter { it.playable && it.uri.startsWith("spotify:track:") }.take(100)
        if (songs.size == 1) return addToQueue(songs[0])
        if (songs.isEmpty()) return
        queued = true; discs.remove(place + 1)
        ask { if (reach()) songs.forEach { remote.queue(it.uri) } else io { songs.forEach { api.steer("POST", "queue?uri=${encode(it.uri)}") } }; say(tr("В очереди: ", "Added to queue: ") + many(songs.size, "трек", "трека", "треков", "song", "songs")) }
    }
    fun like(tracks: List<Track>) {
        val songs = tracks.map { it.uri }.filter { it.startsWith("spotify:track:") }.distinct()
        if (songs.isEmpty()) return
        ask { io { api.save(songs, true) }; songs.forEach { saved[it] = true }; say(tr("В любимых: ", "Added to Liked Songs: ") + many(songs.size, "трек", "трека", "треков", "song", "songs")); again(LIKED) }
    }
    /** Takes these rows out of an own playlist or the liked songs; other copies of the same songs stay. */
    fun removePicked() {
        val (uri, tracks, chosen) = picks ?: return
        val list = lists[uri] ?: return
        picks = null
        if (uri == MINE) return forgetFiles(chosen.mapNotNull { tracks.getOrNull(it)?.uri }.toSet())
        if (list.tracks != tracks) return say(tr("Список успел измениться, выбери ещё раз", "The list has changed meanwhile, choose again"))
        // Spotify takes out every copy of a song at once, and nobody else can put a file back
        val rows = chosen.filter { n -> list.tracks.getOrNull(n)?.let { t -> !t.local || list.tracks.indices.none { it !in chosen && list.tracks[it].uri == t.uri } } == true }.toSet()
        val (less, gone) = list.withoutRows(rows)
        if (gone.isEmpty()) return
        val uris = gone.map { it.track.uri }.distinct()
        val stay = less.tracks.mapIndexed { n, t -> Gone(n, t) }.filter { it.track.uri in uris }
        keep(less)
        val (playing, plays) = now.track?.uri.orEmpty() to now.playing
        fun marked(on: Boolean) { if (uri == LIKED) uris.forEach { saved[it] = on } }
        marked(false)
        scope.launch {
            if (plays && playing in uris && stay.none { it.track.uri == playing } && listUri(now.context) == uri) { next(); withTimeoutOrNull(2500) { snapshotFlow { now.track?.uri }.first { it != playing } } }
            try { if (uri == LIKED) io { api.save(uris, false) } else io { api.remove(uri, uris) } } catch (e: ApiError) { marked(true); lists[uri]?.let { keep(it.withRows(gone)) }; return@launch say(e.told()) }
            if (stay.isEmpty() || uri == LIKED || putBack(uri, stay)) say(tr("Убрано: ", "Removed: ") + many(gone.size, "трек", "трека", "треков", "song", "songs"), {
                hush(); marked(true); lists[uri]?.let { keep(it.withRows(gone)) }
                scope.launch { try { io { if (uri == LIKED) api.save(uris, true) else runsOf(gone.filter { !it.track.local }).forEach { (at, songs) -> api.add(uri, songs, at) } } } catch (e: ApiError) { say(e.told()) }; again(uri) }
            })
            again(uri)
        }
    }
    /** The copies that stay were taken out with the others: they come back to their places. */
    private suspend fun putBack(uri: String, stay: List<Gone>): Boolean {
        var left = runsOf(stay)
        try { while (left.isNotEmpty()) { val (at, songs) = left.first(); io { api.add(uri, songs, at) }; left = left.drop(1) }; return true }
        catch (e: ApiError) { val rest = left.flatMap { (at, songs) -> songs.mapIndexed { n, s -> Gone(at + n, Track(s)) } }; say(tr("Не всё вернулось на место: ", "Not everything is back in its place: ") + e.told(), tr("Повторить", "Try again")) { hush(); scope.launch { putBack(uri, rest); again(uri) } }; return false }
    }

    fun addTo(list: Card, tracks: List<Track>, again: Boolean = false) { picks = null; scope.launch {
        val songs = tracks.filter { !it.local && it.uri.startsWith("spotify:track:") }
        val there = if (again) null else io { known(list.uri) }?.tracks?.map { it.uri }?.toSet()
        val new = if (there == null) songs else songs.filter { it.uri !in there }
        if (new.isEmpty()) return@launch say(if (songs.isEmpty()) tr("Эти треки добавить нельзя", "These songs can't be added") else tr("Уже есть в «${list.name}»", "Already in “${list.name}”"), tr("Добавить ещё раз", "Add again"), if (songs.isEmpty()) null else ({ hush(); addTo(list, songs, true) }))
        try {
            io { api.add(list.uri, new.map { it.uri }) }
            lists[list.uri]?.let { keep(it.copy(snapshot = "", tracks = it.tracks + new.map { t -> t.copy(addedAt = java.time.Instant.now().toString().take(19) + "Z", addedBy = me.uri) })) }
            // only what surely was not there before can be taken out again: Spotify takes out every copy
            say(tr("Добавлено в «${list.name}»", "Added to “${list.name}”"), if (there == null) null else ({ hush(); scope.launch { try { io { new.forEach { api.remove(list.uri, it.uri) } }; lists[list.uri]?.let { l -> keep(new.fold(l) { a, t -> a.without(t.uri) }) } } catch (e: ApiError) { say(e.told()) }; again(list.uri) } }))
            again(list.uri)
        } catch (e: ApiError) { say(e.told()) }
    } }
    fun create(name: String, tracks: List<Track>): Job? = ask("create") {
        val new = io { api.create(name.trim()) }
        cards = listOf(new.copy(owner = me.uri, below = me.name)) + cards
        if (tracks.isEmpty()) go(Page.ListOf(new.uri)) else addTo(new, tracks)
        asked.remove("cards")
    }
    fun edit(uri: String, name: String, about: String) = ask {
        io { api.edit(uri, name.trim(), about.trim()) }
        cards = cards.map { if (it.uri == uri) it.copy(name = name.trim()) else it }
        lists[uri]?.let { keep(it.copy(name = name.trim(), about = about.trim())) }
        say(tr("Готово", "Done"))
    }
    /** An own playlist is deleted by this, as in Spotify; everything else only leaves the library. An artist is followed. */
    fun keepCard(card: Card, on: Boolean): Job? = ask {
        val artist = ":artist:" in card.uri
        if (artist && !renewed) return@ask say(tr("Для подписок нужно один раз войти в Spotify заново", "To follow artists, log in to Spotify once more"), tr("Войти", "Log in")) { hush(); signInAgain() }
        io { api.save(card.uri, on) }
        saved[card.uri] = on
        fun changed(all: List<Card>) = if (on) listOf(card) + all.filter { it.uri != card.uri } else all.filter { it.uri != card.uri }
        when {
            ":playlist:" in card.uri -> cards = changed(cards)
            artist -> { followed = followed?.let(::changed); asked.remove("followed") }
            ":show:" in card.uri -> { shows = shows?.let(::changed); asked.remove("shows") }
            else -> { albums = null; asked.remove("albums"); asked.remove("shelves") }
        }
        val words = when {
            artist -> if (on) tr("Подписка оформлена", "You follow them now") else tr("Подписка отменена", "You don't follow them any more")
            on -> tr("Добавлено в медиатеку", "Added to your library")
            card.owner == me.uri -> tr("Плейлист удалён", "Playlist deleted")
            else -> tr("Убрано из медиатеки", "Removed from your library")
        }
        say(words, { hush(); keepCard(card, !on) })
        if (!on && pages.last() == Page.ListOf(card.uri) && card.owner == me.uri) back()
    }
    fun move(uri: String, from: Int, to: Int) {
        val list = lists[uri] ?: return
        if (from == to) return
        keep(list.moved(from, to))
        change(settings.copy(orders = settings.orders + (uri to Order.Own))) // or else it would not be seen
        ask { try { io { api.move(uri, from, to) } } catch (e: ApiError) { keep(list); throw e } }
    }
    fun share(uri: String, name: String) = context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, linkOf(uri)).putExtra(Intent.EXTRA_TITLE, name), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    fun about(uri: String) { sheet = Sheet.Of(uri); if (uri.startsWith("spotify:album:") || uri.startsWith("spotify:show:")) learnKept(uri) }

    // --- the music stops by itself

    /** When it stops: a moment of the clock, or 0 for the end of the song. */
    var sleep by mutableStateOf<Long?>(null); private set
    private var sleeping: Job? = null
    private var dozing: Job? = null
    /** For the end of the song: which one, when it would be over, and how long the Spotify app lets songs flow into each other. */
    private var sleepSong: String? = null; private var sleepEnd = Long.MAX_VALUE; private var flow = 0L
    fun sleep(minutes: Int?) {
        dozing?.cancel()
        sleep = when (minutes) { null -> null; 0 -> 0; else -> clock() + minutes * 60_000L }
        say(when (minutes) { null -> tr("Таймер выключен", "Timer is off"); 0 -> tr("Остановлю в конце трека", "Will stop at the end of the song"); else -> tr("Остановлю через $minutes мин.", "Will stop in $minutes min") })
        sleepSong = null; sleepEnd = Long.MAX_VALUE
        if (minutes == 0 && remote.connected) remote.flow { flow = it; if (sleep == 0L) watchSleep() }
        watchSleep()
    }
    private fun watchSleep() {
        sleeping?.cancel()
        val at = sleep ?: return
        var left = at - clock() - DOZE
        if (at == 0L) {
            val track = now.track ?: return
            val mix = if (away == null && !onDisk) flow else if (away != null) 12_000 else 0 // nobody tells how another device goes on
            if (sleepSong != null && track.uri != sleepSong && flowedOver(clock(), sleepEnd, mix)) return doze(0)
            sleepSong = track.uri
            if (!now.playing) { sleepEnd = Long.MAX_VALUE; return }
            sleepEnd = clock() + track.ms - now.position(clock())
            left = untilDoze(now.position(clock()), track.ms, if (away == null && !onDisk) flow else 0)
        }
        sleeping = scope.launch { delay(left); doze(if (at == 0L) DOZE_END else DOZE) }
    }
    /** The sound of the phone goes slowly, then it is a pause as any other, and the volume is as before. 0: at once. */
    private fun doze(ms: Long) {
        sleep = null
        mixWanted = null // a mix that is still on its way must not start after the timer
        if (!now.playing) return
        val music = android.media.AudioManager.STREAM_MUSIC
        val full = audio.getStreamVolume(music)
        dozing = scope.launch {
            var set = full
            try {
                if (ms > 0 && away == null) for (step in full - 1 downTo 0) {
                    delay(ms / full)
                    if (!now.playing) return@launch
                    if (audio.getStreamVolume(music) != set) break // the user has turned it, then it stays theirs
                    runCatching { audio.setStreamVolume(music, step, 0) }; set = step
                }
                if (!now.playing) return@launch
                playPause()
                if (ms == 0L) seek(0) // the next one has only just begun
                say(tr("Музыка выключена по таймеру. Спокойной ночи", "The timer turned the music off. Good night"))
                delay(700) // the Spotify app is silent by then
            } finally { if (set != full && audio.getStreamVolume(music) == set) runCatching { audio.setStreamVolume(music, full, 0) } }
        }
    }

    /** `from` is the list in which the song was touched. */
    fun menu(track: Track, from: String? = null) { sheet = Sheet.Song(track, from); if (from != null && from != LIKED && ":playlist:" in from && !isShownOtherwise(from) && from !in lists) loadList(from); learnSaved(track) }
    fun loadQueue() { sheet = Sheet.Queue; if (onDisk || there == null && ours() && !queued) { queue = row.filter(::can).let { all -> all.drop(all.indexOfFirst { it.uri == now.track?.uri } + 1) }; return }; there?.let { t -> queue = t.all.drop(t.all.indexOfFirst { it.uri == now.track?.uri } + 1); return }; ask("queue") { queue = io { api.queue() } } }
    fun loadDevices() { sheet = Sheet.Devices; devices = null; ask("devices") { devices = io { api.devices() } } }
    /** A song of the queue: what stands before it is left out. */
    fun playQueued(track: Track) {
        alone()
        if (there == null) return if ((onDisk || ours()) && row.any { it.uri == track.uri }) goTo(track) else play(track, null, queue ?: return)
        starting?.cancel(); if (expected == null) passed.clear(); now.track?.let { passed += it.uri }
        expected = track.uri; expectedAt = clock(); other = null
        now = now.copy(track = track, ms = 0, at = clock()); entered(); followed()
        order({ io { api.playTracks(listOf(track.uri), "") } }) { put("to", files.calledThere(track)) }
    }
    fun moveTo(device: Device) { gone = circle.there?.stamp ?: 0; sheet = null; offDisk(); ask { io { api.moveTo(device.id) }; away = device.takeIf { !isHere(it, false) }; delay(1000); if (remote.connected) remote.refresh(); glance() } }

    // --- parts of songs that are left out

    /** Lets it be heard how a song goes on without a part, before it is kept. */
    /** The picture of the song that plays, once somebody has looked for it. */
    var curve by mutableStateOf<Curve?>(null); private set
    var drawing by mutableStateOf(false); private set
    private var sought = ""
    /** From here, from the file, or from whoever has heard the song on a computer. */
    fun findCurve() {
        val track = now.track ?: return
        lookHeard(); partly = ear?.picture()
        if (curve != null || drawing && sought == track.uri) return
        sought = track.uri
        val name = "curves/" + track.uri.replace(Regex("[^A-Za-z0-9]"), "_").takeLast(100); val file = files.of(track)?.file
        fun found(new: Curve?) { if (sought == track.uri) drawing = false; if (new != null && now.track?.uri == track.uri && abs(new.ms - track.ms) < 1500) curve = new }
        drawing = true
        scope.launch {
            val kept = io { store.read(name, Curve.serializer()) ?: file?.takeIf { track.ms < 20 * 60_000 }?.let { loudness(context, Uri.parse(it)) }?.let { Curve(track.ms, loud = it) }?.also { store.keep(name, Curve.serializer(), it) } }
            if (kept != null || file != null || !track.uri.startsWith("spotify:track:") || !settings.friends) return@launch found(kept)
            askFriends({ putJsonObject("curves") { put("get", track.uri) } }, { found(null) }) { answer ->
                val new = runCatching { Json.decodeFromJsonElement(Curve.serializer(), answer["curve"]!!) }.getOrNull()?.let { c -> c.copy(loud = c.loud.filter { it in '0'..'o' }) }
                if (new != null) scope.launch { io { store.keep(name, Curve.serializer(), new) } }
                found(new)
            }
        }
    }
    /** As much of the picture as this phone has heard itself; it grows while the song plays in the open player. */
    var partly by mutableStateOf<Curve?>(null); private set
    private var ear: Heard? = null
    private var earOf = ""; private var earNew = false; private var earAt = 0L
    val pulse = Pulse { level -> scope.launch { hear(level) } }
    private fun hear(level: Float) {
        val track = now.track?.takeIf { !it.local && it.ms > 0 } ?: return
        if (dozing?.isActive == true || !now.playing || away != null || onDisk || expected != null) return
        val ear = ear ?: return lookHeard()
        // the sound is measured over the last half of a second and is louder in its moments; with Bluetooth the phone's own volume changes nothing here
        ear.hear(now.position(clock()) - 300, level - volume()); earNew = true; if (clock() - earAt > 10_000) { earAt = clock(); keepHeard() }
        if (sheet == Sheet.Cutter && curve == null) partly = ear.picture()
    }
    private fun lookHeard() {
        val track = now.track ?: return
        if (ear != null || track.local || track.ms <= 0) return
        val name = store.named("heard", track.uri)
        scope.launch {
            val kept = io { store.read(name, String.serializer()) } ?: ""
            if (ear == null && now.track?.uri == track.uri) { ear = Heard(track.ms, kept).also { partly = it.picture() }; earOf = name; earNew = false }
        }
    }
    fun keepHeard() { val kept = ear?.takeIf { earNew }?.kept() ?: return; earNew = false; val name = earOf; scope.launch { io { store.keep(name, String.serializer(), kept) } } }
    private var volumeOf = -1 to 0f
    /** How much quieter the phone makes the music, in decibels: 0 or less. */
    private fun volume(): Float {
        val music = android.media.AudioManager.STREAM_MUSIC; val step = audio.getStreamVolume(music)
        if (android.os.Build.VERSION.SDK_INT < 28) return 0f
        if (volumeOf.first != step) {
            val outs = audio.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
            val far = android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in outs
            volumeOf = step to if (far || step == 0) 0f else audio.getStreamVolumeDb(music, step, android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).takeIf { it.isFinite() } ?: 0f
        }
        return volumeOf.second
    }
    /** `old`: the part that is being changed. */
    fun tryCut(cut: Cut, old: Cut?) { trialCut = cut; trialOld = old; seek((cut.from - 3000).coerceAtLeast(0), (cut.from - 3000).takeIf { it >= 0 }); if (!now.playing) playPause() }
    /** The window for the parts is open. */
    fun choosing() { if (now.playing) { heardAt = now.position(clock()); followed() } }
    fun endTrial() { if (trialCut != null) { trialCut = null; followed() } }
    /** `fresh`: the one that was just chosen; the music goes on behind it if it is in there. */
    fun keepCuts(new: List<Cut>, fresh: Cut? = null) {
        val track = now.track ?: return
        cuts = new
        cutsOf = if (new.isEmpty()) cutsOf - track.uri else cutsOf + (track.uri to new)
        val all = cutsOf
        scope.launch { io { store.keep("cuts", CUTS, all) } }
        shareCuts(track.uri)
        trialCut = null
        val at = now.position(clock()); val inside = new.find { fresh != null && fresh.from >= it.from && fresh.to <= it.to && at in it.from until it.to }
        if (inside != null && inside.to < track.ms - 700) return jump(inside)
        if (inside != null && now.playing) return next()
        heardAt = at; followed()
    }

    // --- a mix follows when a list is over, as on the computer

    private var ending: Job? = null
    fun autoplay(on: Boolean) { change(settings.copy(autoplay = on)); followed() }
    /** The mix that follows, if the song that plays is the last one of its list and nothing else comes. */
    private fun mixAfter(): String? {
        val track = now.track ?: return null
        val uri = listUri(now.context)
        // the songs of a mix are started one by one, and Spotify does not say that they are a list
        val mixed = lists.any { (at, list) -> at.startsWith(MIX) && list.tracks.any { it.uri == track.uri } } && line.lastOrNull()?.uri == track.uri
        if (!settings.autoplay || uri !in lists && !mixed || now.repeat != Repeat.Off || away != null || there != null || mate != null || queued || sleep == 0L || dozing?.isActive == true || track.episode || now.shuffle && !ours()) return null
        val order = sequence()
        if (order.isEmpty() || order.indexOfFirst { it.uri == track.uri } != order.lastIndex) return null
        val artist = track.artists.firstOrNull()?.uri?.takeIf { it.startsWith("spotify:artist:") && it !in settings.blocked } ?: return null
        // after only the new songs of a mix that very mix would bring the old ones; after any other list it may follow
        return (MIX + artist.substringAfterLast(':')).takeIf { mix -> !(settings.onlyNew && mix == avoid.first && mix == lineOf && line.any { it.uri == track.uri }) }
    }
    /** Waits for the end of the song; the mix is made a little before. */
    private fun watchEnd() {
        ending?.cancel()
        val track = now.track ?: return
        if (!now.playing || expected != null || !settings.autoplay) return
        ending = scope.launch {
            remote.flow { flow = it }
            fun left() = track.ms - now.position(clock()) - flow
            delay((left() - 20_000).coerceAtLeast(0))
            val mix = mixAfter() ?: return@launch
            loadList(mix)
            delay((left() - 1000).coerceAtLeast(0))
            if (mixAfter() == mix) listOver(mix)
        }
    }
    /** The mix that is being made to be played. */
    private var mixWanted: String? = null
    private fun listOver(mix: String) {
        if (loading[pressed] == true) return // the user has asked for something else that is still on its way
        val mine = wish; mixWanted = mix
        val list = lists[mix]
        if (list != null && list.tracks.isNotEmpty() && list.snapshot == day(wall())) return playList(mix)
        // a mix that is still being made must not take the music back: after a pause, or when something else was started
        loadList(mix) { if (mine == wish && mixWanted == mix && away == null && it.tracks.isNotEmpty()) playList(mix) }
    }

    // --- the finds

    var finds by mutableStateOf(store.read("finds", Finds.serializer()) ?: Finds()); private set
    private fun keep(new: Finds) {
        if (new == finds) return
        finds = new
        if (FINDS in lists) lists[FINDS] = new.list()
        scope.launch(book) { store.keep("finds", Finds.serializer(), new) }
    }
    fun unfind(uri: String) = keep(finds.without(uri))
    /** These of the songs that the user has already: liked or in an own playlist, this version or another. */
    private suspend fun had(tracks: List<Track>): Set<String> {
        // what Spotify has said of single songs and of all the liked ones
        val open = lists[LIKED]; val all = this.liked.orEmpty(); val said = tracks.filter { saved[it.uri] == true || it.uri in all }.map { it.uri }
        val own = owned(tracks).keys
        val liked = io { val songs = Own((open ?: store.read(store.named("lists", LIKED), Tracks.serializer()))?.tracks.orEmpty().asSequence()); tracks.filter { songs.has(it) != null }.map { it.uri } }
        return own + liked + said
    }
    fun siftFinds() { if (finds.tracks.isNotEmpty()) scope.launch { val had = had(finds.tracks); keep(finds.sifted(had)) } }
    /** The song of a mix that is being listened to: a find, if it turns out to please. */
    private var fresh: Track? = null
    private fun addFind(track: Track) { scope.launch {
        if (had(listOf(track)).isNotEmpty()) return@launch
        // the liked songs that are kept on the phone may be old ones, or none at all
        if (saved[track.uri] == null) try { saved[track.uri] = io { api.isSaved(track.uri) } } catch (_: ApiError) {}
        if (saved[track.uri] != true) keep(finds.with(track, day(wall())))
    } }

    // --- what was listened to on this phone

    /** How often every song was played here. */
    var plays by mutableStateOf(emptyMap<String, Int>()); private set
    var counted by mutableStateOf<Summary?>(null); private set
    private var countedSpan = 0
    private val heardLines = File(context.filesDir, "plays.txt")
    /** The song that is being heard is kept here while it is paused: the program may be ended meanwhile. */
    private val heardNow = File(context.filesDir, "plays.now")
    private var spell: Spell? = null
    /** One after another, so that the lines stay whole and in their order. */
    private val book = Dispatchers.IO.limitedParallelism(1)
    init { loadPlays() }

    private fun loadPlays() { scope.launch { plays = withContext(book) {
        if (heardNow.exists()) { heardLines.appendText(heardNow.readText()); heardNow.delete() }
        if (heardLines.exists()) heardLines.useLines(block = ::playsIn) else emptyMap()
    } } }
    /** The pieces that the user has cut out are not missed. */
    private fun uncut(e: Entry): Entry {
        val cut = cutsOf[e.track.uri].orEmpty().sumOf { it.to - it.from }
        return if (cut > 0 && e.track.ms > 0 && most(e.ms + cut, e.track.ms)) e.copy(counts = true) else e
    }
    /** With every change of what plays. What another device plays is not heard here. */
    private fun count() {
        val track = now.track
        val here = now.playing && away == null && expected == null
        val at = now.position(clock())
        val going = spell
        if (going != null && going.goes(track?.uri.orEmpty(), at, here, clock())) {
            if (!here) going.entry(wall())?.let(::uncut)?.let { e -> scope.launch(book) { runCatching { heardNow.writeText(e.line()) } } }
            return
        }
        spell = if (here && track != null && track.name.isNotEmpty()) Spell(track, at, clock()) else null
        val was = fresh
        fresh = if (spell != null && lineOf != FINDS && isShownOtherwise(lineOf)) line.find { it.uri == track?.uri } else null
        val entry = going?.entry(wall())?.let(::uncut)
        if (going == null) return
        scope.launch(book) { runCatching { heardNow.delete(); if (entry != null) heardLines.appendText(entry.line()) } }
        if (entry != null) { if (entry.counts) plays = plays + (entry.track.uri to (plays[entry.track.uri] ?: 0) + 1); if (counted != null) sumUp(countedSpan) }
        if (entry != null && was?.uri == entry.track.uri && likedIt(entry.track.ms, entry.ms, playsOf(entry.track.uri))) addFind(was)
    }
    fun sumUp(span: Int) {
        countedSpan = span
        scope.launch {
            val time = wall()
            val new = withContext(book) { val beside = TimeZone.getDefault().getOffset(time) / 1000L; if (heardLines.exists()) heardLines.useLines { sum(it, span, time / 1000, beside) } else sum(emptySequence(), span, time / 1000, beside) }
            if (countedSpan == span) counted = new
        }
    }

    // --- listening together with a friend

    /** The id of the friend with whom the user listens. */
    var mate by mutableStateOf<String?>(null); private set
    val mateName get() = circle.all.find { it.id == mate }?.name.orEmpty()
    private var mateAsked: Pair<String, Long>? = null
    private var held = false; private var led = false; private var movedAt = 0L
    private var keeping: Job? = null
    private var withMe = emptySet<String>()

    fun together(friend: Friend) {
        if (mate == friend.id) return alone()
        mate = friend.id; mateAsked = null; held = false; movedAt = 0
        say(if (friend.plays(wall())) tr("Теперь вы слушаете вместе: ", "Listening together with ") + friend.name else friend.name + tr(" сейчас ничего не слушает. Начнётся вместе с музыкой там", " isn't listening to anything now. It starts when their music does"))
        keeping?.cancel(); keeping = scope.launch { while (true) { keepPair(); delay(1000) } }
        watchFriends(); followed()
    }
    /** Whatever the user chooses by hand is played for them alone. Nothing happens when it is the friend's song that is started. */
    fun alone() {
        if (led || mate == null) return
        mate = null; keeping?.cancel()
        say(tr("Теперь слушаешь отдельно", "You listen on your own now"))
        followed()
    }
    /** Pause and play keep together: after a pause it goes on where the friend is by then. `true`: that was all. */
    private fun pairHeld(): Boolean {
        if (led || mate == null) return false
        held = now.playing
        if (held) return false
        mateAsked = null
        val friend = circle.all.find { it.id == mate }
        if (friend != null && !friend.plays(wall())) say(friend.name + tr(" сейчас на паузе. Начнётся вместе с музыкой там", " is paused. It starts when their music does"))
        keepPair()
        return true
    }
    /** Something was heard of the friends, or a second has passed. */
    private fun keepPair() {
        val id = mate ?: return
        if (held || led || circle.lost) return
        val friend = circle.all.find { it.id == id } ?: return alone()
        val wall = wall(); val track = friend.track
        val did = step(friend, now.track?.uri.orEmpty(), now.position(clock()), now.playing, wall, mateAsked)
        // a song that is heard already counts as asked for: a pause from outside stays one
        if (did == Step.Fine) { if (now.playing && track != null && track.uri == now.track?.uri && friend.plays(wall)) mateAsked = track.uri to friend.at - friend.ms; return }
        if (expected != null && did !is Step.Start) return
        if (did is Step.To && movedAt != 0L && clock() - movedAt < 10_000) return
        val asked = track?.let { it.uri to friend.at - friend.ms }
        led = true
        when (did) {
            is Step.Wait -> {
                if (friend.playing && track?.uri == "") say(friend.name + tr(": там играет свой файл, здесь его нет. Жду следующий трек", " plays a file of their own that isn't here. Waiting for the next song"))
                playPause(); mateAsked = null // the same song may go on in a moment
            }
            is Step.Go -> { mateAsked = asked; playPause(); if (expected == null) seek(did.ms) }
            is Step.To -> seek(did.ms)
            is Step.Start -> if (track != null) {
                mateAsked = asked; line = listOf(track); lineOf = ""; queued = false
                start(track, "", -1, ms = did.ms) { device -> api.playTracks(listOf(track.uri), device, did.ms) }
            }
            else -> {}
        }
        led = false; movedAt = clock()
    }
    /** Somebody has begun to listen together with this user. */
    private fun mates() {
        val all = circle.all.filter { it.withMe }
        all.firstOrNull { it.playing && it.id !in withMe }?.let { say(it.name + tr(" слушает вместе с тобой", " is listening together with you")) }
        withMe = all.map { it.id }.toSet()
    }

    // --- friends

    fun friends(on: Boolean) {
        if (on && secrets.friend.isEmpty()) newKey()
        change(settings.copy(friends = on)); told = null
        if (!on) { mate = null; keeping?.cancel() }
        if (on) { friendsNews(); tellFriends() } else { socket?.cancel(); socket = null; circle = Circle(); share(null); askFriends { put("leave", true) } }
    }
    private fun newKey() { secrets = secrets.copy(friend = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "")); val now = secrets; scope.launch { io { store.keep(now) } } }
    fun showSongs(on: Boolean) { change(settings.copy(shown = on)); told = null; if (on) tellFriends() else askFriends { put("song", JsonNull) } }
    fun addFriend(code: String, done: (Boolean) -> Unit) = askFriends({ put("add", code) }) { answer ->
        when (answer["wrong"].str) { "" -> { done(true); say(tr("Добавлено в друзья", "Friend added")) }; "self" -> { done(false); say(tr("Это твой собственный код", "This is your own code")) }; "full" -> { done(false); say(tr("Слишком много друзей", "Too many friends")) }; else -> { done(false); say(tr("Такого кода нет", "There is no such code")) } }
    }
    fun dropFriend(friend: Friend) = askFriends { put("drop", friend.id) }
    private fun friendsNews() { if (settings.friends) { askFriends { }; watchFriends() } }
    private fun tellFriends() {
        if (!settings.friends || !settings.shown || me.uri.isEmpty() || there != null) return // the computer tells it itself
        val new = Told.news(now, clock(), wall(), told, mate) ?: return
        val old = told
        told = new
        askFriends({ put("song", songFor(now, clock(), mate)) }, {
            // it was not heard: again a little later, more and more seldom
            if (told == new) { told = old; if (untold++ < 6 || now.playing) { again?.cancel(); again = scope.launch { delay((2000L shl untold.coerceAtMost(5)) / 2); tellFriends() } } }
        }) { untold = 0 }
    }
    private var untold = 0
    private var again: Job? = null
    /** Makes this phone one with the computer that shows this code: the friends and the cuts are the same then. */
    fun join(code: String, done: (Boolean) -> Unit) {
        val before = settings.friends
        if (!before) { if (secrets.friend.isEmpty()) newKey(); change(settings.copy(friends = true)) }
        share(null)
        askFriends({ put("join", code) }, { if (!before) change(settings.copy(friends = false)); done(false); say(tr("Сервер друзей не отвечает, попробуй чуть позже", "The friends server doesn't answer, try again a little later")) }) { answer ->
            val good = answer["wrong"].str.isEmpty() && circle.devices > 0
            if (good) { socket?.cancel(); socket = null; keep(files.copy(looks = emptyMap(), at = 0, sent = null)); watchFriends(); told = null; tellFriends(); say(tr("Готово, друзья, вырезанные куски, очередь и свои файлы теперь общие с компьютером", "Done, friends, cuts, the queue and your own files are shared with the computer now")) }
            else { if (!before) friends(false); say(tr("Код не подошёл. Нажми «Подключить» на компьютере ещё раз и впиши новый", "The code doesn't fit. Press “Connect” on the computer again and enter the new one")) }
            done(good)
        }
    }

    // --- the cuts on all devices of the user

    private var shared: Shared? = store.read("shared", Shared.serializer())
    private var sharing = false
    /** Songs whose cuts were changed while the server was being told. */
    private val meanwhile = mutableSetOf<String>()
    private fun share(new: Shared?) { shared = new; scope.launch { io { if (new == null) store.drop("shared") else store.keep("shared", Shared.serializer(), new) } } }
    /** The cuts of a song were changed here. */
    private fun shareCuts(uri: String) { if (!uri.startsWith("spotify:track:")) return; meanwhile += uri; val old = shared ?: return; share(old.copy(changed = old.changed + uri)); syncCuts() }
    /** Brings the changes to the server and takes those of the other devices. The first time all cuts go there, and what is known there already stays. */
    private fun syncCuts() {
        val old = shared
        if (sharing || circle.devices == 0 || old != null && old.changed.isEmpty() && circle.cut <= old.at) return
        sharing = true; meanwhile.clear()
        val all = old?.changed ?: cutsOf.keys.filter { it.startsWith("spotify:track:") }
        val told = all.take(1000)
        askFriends({ putJsonObject("cuts") { put("since", old?.at ?: 0); put("first", old == null); put("set", cutsFor(told) { cutsOf[it].orEmpty() }) } }, { sharing = false }) { answer ->
            sharing = false
            val left = all.drop(1000).toSet() + meanwhile
            val new = cutsIn(answer).filterKeys { it !in left }
            if (new.any { (song, cuts) -> cutsOf[song].orEmpty() != cuts }) {
                cutsOf = (cutsOf + new).filterValues { it.isNotEmpty() }; val all = cutsOf
                scope.launch { io { store.keep("cuts", CUTS, all) } }
                now.track?.let { t -> if (t.uri in new) { cuts = cutsOf[t.uri].orEmpty(); heardAt = now.position(clock()); followed() } }
            }
            share(Shared(circle.cut, left)); if (left.isNotEmpty() && circle.devices > 0) syncCuts()
        }
    }

    // --- a new version of this program

    /** The newer version that is on GitHub. */
    var update by mutableStateOf<String?>(null); private set
    /** How much of it is here, 0 to 1. */
    var fetched by mutableStateOf<Float?>(null); private set
    private var updateAt = ""
    private fun lookForUpdate() {
        if (!old("update", 3 * 3600_000)) return
        scope.launch {
            val news = io { runCatching { http.newCall(Request.Builder().url(places.updates).build()).execute().use { if (it.code == 200) Json.parseToJsonElement(it.body.string()) else null } }.getOrNull() }
            val file = news["assets"].list.map { it["browser_download_url"].str }.firstOrNull { it.endsWith(".apk") } ?: return@launch
            updateAt = file; update = news["tag_name"].str.removePrefix("v").takeIf { isNewer(it, BuildConfig.VERSION_NAME) }
        }
    }
    fun install() {
        if (fetched != null) return
        fetched = 0f
        scope.launch {
            try { io { Updater.fetch(context, http.newBuilder().callTimeout(5, TimeUnit.MINUTES).build(), Request.Builder().url(updateAt).build()) { part -> scope.launch { if (fetched != null) fetched = part } } } }
            catch (e: java.io.IOException) { Log.i("rustify", "update: $e"); say(tr("Обновление не скачалось, попробуй ещё раз", "The update wasn't downloaded, try again")) } finally { fetched = null }
        }
    }

    private fun askFriends(more: JsonObjectBuilder.() -> Unit) = askFriends(more) {}
    private fun askFriends(more: JsonObjectBuilder.() -> Unit, failed: () -> Unit = {}, then: (JsonElement) -> Unit) {
        if (secrets.friend.isEmpty()) return
        val body = buildJsonObject { put("key", secrets.friend); put("name", me.name); put("cover", me.cover); more() }.toString()
        scope.launch {
            val answer = runCatching { io { http.newCall(Request.Builder().url(places.friends).post(body.toRequestBody("application/json".toMediaType())).build()).execute().use { if (it.code == 200) Json.parseToJsonElement(it.body.string()) else null } } }.getOrNull()
            if (answer == null) { circle = circle.copy(lost = true); failed() } else if (settings.friends) { circle = known(answer); then(answer); told() } else failed()
        }
    }
    private fun known(answer: JsonElement) = circle(answer, wall(), clock(), idOf(secrets.friend)).let { it.copy(there = it.there?.let { t -> files.dress(t, listOfNotNull(now.track) + lists.values.filter { l -> l.uri != MINE }.flatMap { l -> l.tracks.filter { s -> s.local } }) }) }
    /** The server has told how things are. */
    private fun told() { mates(); keepPair(); if (circle.devices == 0) { if (shared != null) share(null); if (files.at > 0 || files.sent != null) keep(files.copy(looks = emptyMap(), at = 0, sent = null)) } else { syncCuts(); syncLooks(); carry() }; thereCame() }
    /** The friends' songs come by themselves while the program is seen. */
    private fun watchFriends() {
        if (socket != null || !settings.friends || !visible && mate == null || secrets.friend.isEmpty()) return
        val line = http.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).pingInterval(45, TimeUnit.SECONDS).build()
        socket = line.newWebSocket(Request.Builder().url(places.friends).header("rustify-key", secrets.friend).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { runCatching { Json.parseToJsonElement(text) }.getOrNull()?.let { scope.launch { if (socket == webSocket && settings.friends) { circle = known(it); told() } } } }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = again(webSocket)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = again(webSocket)
            private fun again(webSocket: WebSocket) { scope.launch { if (socket == webSocket) { delay(10_000); if (socket == webSocket) { socket = null; watchFriends() } } } }
        })
    }
}

private val CUTS = MapSerializer(String.serializer(), ListSerializer(Cut.serializer()))
