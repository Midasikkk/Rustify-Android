package rustify.phone

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Rows are made ready before they come onto the screen, while there is time. */
@OptIn(ExperimentalFoundationApi::class) private val AHEAD = androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow(0.6f, 0.3f)

/** How much of the page lies under the mini player and the buttons below. */
val LocalBelow = compositionLocalOf { 0.dp }

@Composable fun PageOf(core: Core, page: Page) = when (page) {
    Page.Home -> Home(core)
    Page.Search -> Search(core)
    Page.Library -> Library(core)
    Page.Profile -> Profile(core)
    Page.Setup -> Setup(core)
    is Page.ListOf -> ListPage(core, page.uri)
    is Page.Artist -> ArtistPage(core, page.uri)
}

@Composable private fun insets() = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBelow.current + 16.dp)

@Composable fun Song(core: Core, track: Track, mark: Boolean = true, below: String = track.by, from: String? = null, have: List<String>? = null, count: Int = 0, run: () -> Unit) {
    // only the two rows whose light changes are built again when another song begins
    val lit by remember(track.uri, mark) { derivedStateOf { mark && core.now.track?.uri == track.uri } }
    val density = LocalDensity.current
    val pull = remember { Animatable(0f) }
    val pulled by remember { derivedStateOf { pull.value > 0f } }
    val scope = rememberCoroutineScope()
    val lit0 = paint.button
    Box { if (pulled) Ico(Icons.addqueue, 24.dp, lit0, Modifier.align(Alignment.CenterStart).padding(start = 18.dp).graphicsLayer { alpha = (pull.value / 60.dp.toPx()).coerceIn(0f, 1f); scaleX = 0.7f + 0.3f * alpha; scaleY = scaleX })
    Row(Modifier.fillMaxWidth().graphicsLayer { translationX = pull.value }.draggable(rememberDraggableState { scope.launch { pull.snapTo((pull.value + it * 0.7f).coerceIn(0f, 260f)) } }, Orientation.Horizontal, enabled = track.uri.startsWith("spotify:track:") || track.local, onDragStopped = { if (pull.value > 60.dp.toPx(density)) core.addToQueue(track); pull.animateTo(0f, spring(0.8f, 500f)) })
        .tap(0.98f, { core.menu(track, from) }, run).padding(16.dp, 7.dp).then(if (core.can(track) && !core.blocked(track)) Modifier else Modifier.graphicsLayer { alpha = 0.45f }), verticalAlignment = Alignment.CenterVertically) {
        Cover(track.cover, 46.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Words(track.name, 16, color = if (lit) paint.button else paint.text, weight = if (lit) FontWeight.SemiBold else FontWeight.Normal)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.explicit) { Box(Modifier.size(14.dp).background(paint.sub.copy(alpha = 0.6f), RoundedCornerShape(3.dp)), Alignment.Center) { Words("E", 9, color = Color(0xff101820), weight = FontWeight.Bold) }; Spacer(Modifier.width(5.dp)) }
                if (have != null) Have(have)
                Words(below, 13, color = paint.sub)
            }
        }
        if (count > 0) Words("$count×", 13, Modifier.padding(end = 10.dp), paint.button, FontWeight.SemiBold)
        if (track.ms > 0) Words(time(track.ms), 13, color = paint.sub)
        Press(Icons.dots, tr("Ещё", "More"), 20.dp, paint.sub, 38.dp) { core.menu(track, from) }
    } }
}
/** The song is in an own playlist already, or another version of it is. */
@Composable private fun Have(kinds: List<String>) {
    if (kinds.isEmpty()) Ico(Icons.saved, 14.dp, paint.button)
    else Words(tr("есть ", "have ") + kinds.take(2).joinToString(", ") { it.ifEmpty { tr("оригинал", "the original") } }, 11, Modifier.widthIn(max = 150.dp).background(paint.button.copy(alpha = 0.16f), RoundedCornerShape(4.dp)).padding(5.dp, 1.dp), paint.button)
    Spacer(Modifier.width(5.dp))
}
@Composable private fun rememberOwned(core: Core, tracks: List<Track>): Map<String, List<String>> = produceState(emptyMap(), tracks, core.ownChanges, core.cards) { value = core.owned(tracks) }.value
private fun Dp.toPx(density: Density) = value * density.density
private fun LazyListScope.songs(core: Core, key: String, tracks: List<Track>, have: Map<String, List<String>>) = items(tracks, { "$key ${it.uri}" }, { "song" }) { t -> Song(core, t, have = have[t.uri]) { core.play(t, null, tracks) } }

@Composable private fun Tile(core: Core, card: Card, size: Dp = 138.dp) = Column(Modifier.width(size).tap { core.openCard(card) }) {
    CardCover(card, size)
    Words(card.title, 14, Modifier.fillMaxWidth().padding(top = 8.dp), weight = FontWeight.Medium, lines = if (card.below.isEmpty()) 2 else 1, align = if (card.round) TextAlign.Center else TextAlign.Start)
    if (card.below.isNotEmpty()) Words(card.below, 12, color = paint.sub)
}
private fun LazyListScope.shelf(core: Core, name: String, cards: List<Card>) { if (cards.isNotEmpty()) item(name, "shelf") { Column { Head(name); LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(cards, { it.uri }) { Tile(core, it) } } } } }

private fun findsCard(finds: Finds) = if (finds.tracks.isEmpty()) null else Card(FINDS, below = many(finds.tracks.size, "трек", "трека", "треков", "song", "songs"), cover = finds.cover)

@Composable private fun Home(core: Core) {
    val s = core.shelves
    val finds = core.finds
    LaunchedEffect(core.ownChanges) { core.siftFinds() }
    val quick = remember(core.cards, s.heard, finds) { (listOf(Card(LIKED)) + listOfNotNull(findsCard(finds)) + s.heard.filter { !it.round } + core.cards).distinctBy { it.uri }.take(8) }
    val have = rememberOwned(core, remember(s.top, s.recent) { s.top.take(5) + s.recent })
    val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = insets()) {
        item("top", "top") { Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(when (hour) { in 5..11 -> tr("Доброе утро", "Good morning"); in 12..17 -> tr("Добрый день", "Good afternoon"); in 18..22 -> tr("Добрый вечер", "Good evening"); else -> tr("Доброй ночи", "Good night") }, 26, Modifier.weight(1f), weight = FontWeight.Bold)
            Press(Icons.gear, tr("Настройки", "Settings"), color = paint.sub) { core.go(Page.Setup) }
        } }
        if (core.update != null) item("update") { Box(Modifier.animateItem().padding(16.dp, 6.dp)) { UpdateButton(core) } }
        core.trouble?.let { words -> item("trouble") { Column(Modifier.padding(16.dp, 8.dp).fillMaxWidth().background(paint.card.copy(alpha = 0.9f), RoundedCornerShape(14.dp)).padding(14.dp), Arrangement.spacedBy(12.dp)) { Words(words, 14, lines = 4); if (core.unasked) AgreeButton() } } }
        item("quick", "quick") { Column(Modifier.padding(16.dp, 10.dp, 16.dp, 0.dp), Arrangement.spacedBy(8.dp)) { quick.chunked(2).forEach { two -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            two.forEach { c -> Row(Modifier.weight(1f).height(54.dp).tap { core.openCard(c) }.clip(RoundedCornerShape(8.dp)).background(paint.card.copy(alpha = 0.8f)), verticalAlignment = Alignment.CenterVertically) { CardCover(c, 54.dp, corner = 0.dp); Words(c.title, 13, Modifier.padding(horizontal = 10.dp), weight = FontWeight.SemiBold, lines = 2) } }
            if (two.size == 1) Spacer(Modifier.weight(1f))
        } } } }
        if (core.settings.friends && core.circle.all.any { it.track != null }) item("friends", "friends") { FriendsShelf(core) }
        shelf(core, tr("Недавно слушали", "Recently played"), s.heard)
        shelf(core, tr("Для тебя", "Made for you"), if (s.artists.isEmpty()) emptyList() else listOf(Card(NEW, tr("Открытия дня", "Discoveries of the day"))) + s.artists.take(6).map { Card(MIX + it.uri.substringAfterLast(':'), tr("Микс: ${it.name}", "${it.name} Mix"), cover = it.cover) })
        shelf(core, tr("Новые релизы", "New releases"), s.released)
        shelf(core, tr("Миксы Spotify", "Spotify mixes"), s.mixes)
        shelf(core, tr("Тебе может понравиться", "You may like"), s.fresh)
        shelf(core, tr("Твои исполнители", "Your artists"), s.artists)
        if (s.top.isNotEmpty()) { item("toph", "head") { Head(tr("Чаще всего за месяц", "On repeat this month")) }; songs(core, "top", s.top.take(5), have) }
        shelf(core, tr("Твои альбомы", "Your albums"), s.albums)
        if (s.recent.isNotEmpty()) { item("recenth", "head") { Head(tr("Последние треки", "Last songs")) }; songs(core, "recent", s.recent, have) }
        if (s.recent.isEmpty() && core.loading["shelves"] == true) item("wait") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Waits() } }
    }
}

@Composable private fun UpdateButton(core: Core) { val part = core.fetched; Pill(if (part == null) tr("Обновить до ${core.update}", "Update to ${core.update}") else tr("Скачиваю… ${(part * 100).toInt()} %", "Downloading… ${(part * 100).toInt()} %"), strong = true, icon = Icons.down) { core.install() } }
@Composable private fun AgreeButton() { val screen = androidx.activity.compose.LocalActivity.current as? MainActivity; Pill(tr("Разрешить", "Allow"), strong = true) { screen?.askSpotify() } }

/** A clock for "3 minutes ago". */
@Composable private fun rememberWall(): Long { var now by remember { mutableLongStateOf(wall()) }; LaunchedEffect(Unit) { while (true) { delay(5000); now = wall() } }; return now }

@Composable private fun FriendsShelf(core: Core) {
    val now = rememberWall()
    Column {
        Head(tr("Что слушают друзья", "Friends are listening to"))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(core.circle.mates(now).filter { it.track != null }, { it.id }) { f ->
            val track = f.track!!
            Row(Modifier.animateItem().width(262.dp).tap { core.play(track, null, listOf(track)) }.background(paint.card.copy(alpha = 0.8f), RoundedCornerShape(14.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box { Cover(track.coverLarge.ifEmpty { track.cover }, 58.dp); Cover(f.cover, 26.dp, Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp).border(2.dp, paint.card, CircleShape), true, icon = Icons.person) }
                Column(Modifier.padding(start = 16.dp)) { Words(f.name, 13, color = if (f.plays(now)) paint.button else paint.sub, weight = FontWeight.SemiBold); Words(track.name, 15); Words(if (f.plays(now)) track.by else ago(now - f.since), 12, color = paint.sub) }
            }
        } }
    }
}

@Composable private fun Search(core: Core) {
    var words by rememberSaveable { mutableStateOf(core.found.words) }
    val keys = LocalSoftwareKeyboardController.current
    val f = core.found
    val have = rememberOwned(core, f.tracks)
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Field(words, { words = it; core.search(it) }, tr("Что хочешь включить?", "What do you want to play?"), Modifier.padding(16.dp, 8.dp).fillMaxWidth(), Icons.search) { keys?.hide() }
        val state = rememberLazyListState()
        LaunchedEffect(state.isScrollInProgress) { if (state.isScrollInProgress) keys?.hide() }
        LaunchedEffect(f.words, core.only) { state.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(bottom = LocalBelow.current + 16.dp)) {
            if (words.isBlank()) {
                if (core.opened.isNotEmpty()) {
                    item("before") { Head(tr("Недавние поиски", "Recent searches")) }
                    items(core.opened, { "o " + it.card.uri }, { "opened" }) { o -> Box(Modifier.animateItem()) { OpenedRow(core, o) { keys?.hide(); core.reopen(o) } } }
                    item("forget") { Box(Modifier.padding(16.dp, 8.dp)) { Pill(tr("Очистить недавние", "Clear recent searches")) { core.forgetOpened() } } }
                }
                item("lists") { Head(tr("Твои плейлисты", "Your playlists")) }; items(core.cards.take(12), { it.uri }) { CardRow(core, it) } }
            else {
                val only = core.only
                val any = f.tracks.isNotEmpty() || f.artists.isNotEmpty() || f.albums.isNotEmpty() || f.lists.isNotEmpty() || f.shows.isNotEmpty()
                if (any) item("kinds") { Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp, 4.dp, 16.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
                    listOf(tr("Всё", "All"), tr("Треки", "Songs"), tr("Исполнители", "Artists"), tr("Альбомы", "Albums"), tr("Плейлисты", "Playlists"), tr("Подкасты", "Podcasts")).forEachIndexed { n, w -> Pill(w, strong = n == only) { keys?.hide(); core.showOnly(n) } }
                } }
                if (only == 0 && f.artists.isNotEmpty()) item("artists") { LazyRow(Modifier.padding(vertical = 10.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(f.artists.take(6), { it.uri }) { Tile(core, it, 92.dp) } } }
                if (only <= 1) items(f.tracks, { "song " + it.uri }, { "song" }) { t -> Song(core, t, have = have[t.uri]) { keys?.hide(); core.remember(t.opened()); core.play(t, null, f.tracks) } }
                if (only == 0) {
                    shelf(core, tr("Альбомы", "Albums"), f.albums)
                    shelf(core, tr("Плейлисты", "Playlists"), f.lists)
                    shelf(core, tr("Подкасты", "Podcasts"), f.shows)
                } else if (only >= 2) items(listOf(f.artists, f.albums, f.lists, f.shows)[only - 2], { "card " + it.uri }) { CardRow(core, it) }
                if (only > 0 && f.more[only - 1] > 0) item("more") { Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) { Pill(if (core.seeking) tr("Загружаю…", "Loading…") else tr("Показать ещё", "Show more")) { core.moreFound() } } }
                if (core.searching && f.tracks.isEmpty()) item("wait") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Waits() } }
                else if (!core.searching && f.words.isNotEmpty() && (!any || only > 0 && f.more[only - 1] == 0 && listOf(f.tracks, f.artists, f.albums, f.lists, f.shows)[only - 1].isEmpty())) item("none") { Words(tr("Ничего не нашлось", "Nothing found"), 16, Modifier.fillMaxWidth().padding(40.dp), paint.sub, align = TextAlign.Center) }
            }
        }
    }
}

@Composable private fun CardRow(core: Core, card: Card) = Row(Modifier.fillMaxWidth().tap(0.98f, if (card.round || card.uri == LIKED || card.uri == MINE) null else ({ core.about(card.uri) })) { core.openCard(card) }.padding(16.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
    CardCover(card, 56.dp)
    Column(Modifier.weight(1f).padding(start = 14.dp)) { Words(card.title, 16); if (card.below.isNotEmpty()) Words(card.below, 13, color = paint.sub) }
}
@Composable private fun OpenedRow(core: Core, o: Opened, open: () -> Unit) = Row(Modifier.fillMaxWidth().tap(0.98f) { open() }.padding(start = 16.dp, top = 6.dp, end = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val kind = when (o.card.uri.split(':').getOrNull(1)) { "track" -> tr("Трек", "Song"); "episode" -> tr("Выпуск", "Episode"); "album" -> tr("Альбом", "Album"); "artist" -> tr("Исполнитель", "Artist"); "show" -> tr("Подкаст", "Podcast"); else -> tr("Плейлист", "Playlist") }
    CardCover(o.card, 52.dp)
    Column(Modifier.weight(1f).padding(start = 14.dp)) { Words(o.card.title, 16); Words(if (o.card.below.isEmpty()) kind else "$kind • ${o.card.below}", 13, color = paint.sub) }
    Press(Icons.cross, tr("Убрать", "Remove"), 16.dp, paint.sub) { core.unremember(o.card.uri) }
}
@Composable private fun Library(core: Core) {
  var tab by rememberSaveable { mutableIntStateOf(0) }
  LaunchedEffect(tab) { when (tab) { 1 -> core.loadAlbums(); 2 -> core.loadFollowed(); 3 -> core.loadShows() } }
  val cards = when (tab) { 0 -> core.cards; 1 -> core.albums ?: core.shelves.albums; 2 -> core.followed.orEmpty(); else -> core.shows.orEmpty() }
  LazyColumn(Modifier.fillMaxSize(), contentPadding = insets()) {
    item("head") { Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) { Words(tr("Медиатека", "Library"), 26, Modifier.weight(1f), weight = FontWeight.Bold); Press(Icons.plus, tr("Новый плейлист", "New playlist"), 26.dp) { core.sheet = Sheet.Naming(null) } } }
    item("tabs") { Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp, 4.dp, 16.dp, 10.dp), Arrangement.spacedBy(8.dp)) { listOf(tr("Плейлисты", "Playlists"), tr("Альбомы", "Albums"), tr("Исполнители", "Artists"), tr("Подкасты", "Podcasts")).forEachIndexed { n, w -> Pill(w, strong = n == tab) { tab = n } } } }
    if (tab == 0) item(LIKED) { CardRow(core, Card(LIKED)) }
    if (tab == 0) item(MINE) { CardRow(core, Card(MINE, below = core.files.songs.size.let { if (it == 0) tr("Музыка из файлов на телефоне", "Music from files on the phone") else many(it, "трек", "трека", "треков", "song", "songs") })) }
    if (tab == 0) findsCard(core.finds)?.let { card -> item(FINDS) { CardRow(core, card) } }
    items(cards, { it.uri }, { "card" }) { CardRow(core, it) }
    if (cards.isEmpty() && core.loading[listOf("cards", "albums", "followed", "shows")[tab]] == true) item("wait") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Waits() } }
    else if (cards.isEmpty() && tab > 0) item("none") { Words(tr("Здесь пока пусто", "Nothing here yet"), 15, Modifier.fillMaxWidth().padding(40.dp), paint.sub, align = TextAlign.Center) }
  }
}

@Composable private fun Back(core: Core) = Press(Icons.back, tr("Назад", "Back")) { core.back() }

@OptIn(ExperimentalFoundationApi::class) @Composable private fun ListPage(core: Core, uri: String) {
    val list = core.lists[uri]
    val show = ":show:" in uri
    val card = remember(uri) { (core.cards + core.shelves.heard + core.shelves.mixes + core.shelves.albums + core.shelves.released + core.found.albums + core.found.lists + core.found.shows + core.shows.orEmpty()).find { it.uri == uri } ?: Card(uri) }
    var words by rememberSaveable(uri) { mutableStateOf("") }
    val moving = core.moving == uri
    val carry = remember(moving) { mutableStateOf<IntOffset?>(null) }
    val order = if (moving) Order.Own else core.settings.orders[uri] ?: core.ownOrder(uri)
    LaunchedEffect(moving) { if (moving) words = "" }
    var looking by rememberSaveable(uri) { mutableStateOf(false) }
    val picks = core.picks?.takeIf { it.uri == uri }
    val rows = remember(list, order, words, picks?.tracks, picks?.doubles) { if (picks?.doubles == true) doubles(picks.tracks).flatten().map { picks.tracks[it] } else (if (picks != null) list?.copy(tracks = picks.tracks) else list)?.let { view(it, order, words, core::playsOf) } ?: emptyList() }
    val places = remember(rows, picks?.tracks) { picks?.let { placesOf(it.tracks, rows) } ?: emptyList() }
    val have = if (uri == LIKED || uri == MINE || core.own.any { it.uri == uri }) emptyMap() else rememberOwned(core, rows)
    DisposableEffect(uri) { onDispose { if (core.picks?.uri == uri) core.pickNone() } }
    if (uri == FINDS) LaunchedEffect(core.ownChanges) { core.siftFinds() }
    val state = rememberLazyListState()
    val high by remember { derivedStateOf { state.firstVisibleItemIndex > 0 } }
    // the same song may be in a list twice
    val keys = remember(rows) { val seen = HashMap<String, Int>(); rows.map { t -> val n = seen.merge(t.uri, 1, Int::plus); if (n == 1) t.uri else "${t.uri} $n" } }
    val playing by remember(uri) { derivedStateOf { core.now.playing && listUri(core.now.context) == uri } }
    val shuffled by remember { derivedStateOf { core.now.shuffle } }
    LaunchedEffect(picks?.doubles) { if (picks?.doubles == true) state.animateScrollToItem(1) }
    var bar by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 48.dp, bottom = LocalBelow.current + 16.dp + if (picks != null) with(LocalDensity.current) { bar.toDp() } else 0.dp), cacheWindow = AHEAD) {
            item("head", "head") { Column(Modifier.fillMaxWidth().padding(16.dp, 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                CardCover(card.copy(cover = list?.cover?.ifEmpty { null } ?: card.cover), 190.dp, corner = 12.dp)
                Words(list?.title ?: card.title, 25, Modifier.padding(top = 16.dp), weight = FontWeight.Bold, lines = 2, align = TextAlign.Center)
                val about = listOfNotNull(list?.by?.ifEmpty { null } ?: card.below.ifEmpty { null }, list?.about?.takeIf { list.kind != "Плейлист" && !show }?.ifEmpty { null }).joinToString(" • ")
                if (about.isNotEmpty()) Words(about, 14, Modifier.padding(top = 4.dp), paint.sub)
                if (show) { if (list != null) Words(many(maxOf(list.total, list.tracks.size), "выпуск", "выпуска", "выпусков", "episode", "episodes"), 13, Modifier.padding(top = 3.dp), paint.sub) }
                else if (list != null && (list.tracks.isNotEmpty() || uri != MINE)) Words(many(list.tracks.size, "трек", "трека", "треков", "song", "songs") + ", " + long(list.tracks.sumOf { it.ms }), 13, Modifier.padding(top = 3.dp), paint.sub)
                if (show && list != null) {
                    if (list.about.isNotEmpty()) Words(list.about, 13, Modifier.padding(top = 8.dp), paint.sub, lines = 3, align = TextAlign.Center)
                    val kept = core.saved[uri] == true
                    Pill(if (kept) tr("Отписаться", "Unfollow") else tr("Подписаться", "Follow"), Modifier.padding(top = 10.dp), !kept, if (kept) Icons.check else Icons.plus) { core.keepCard(card.copy(name = list.name, below = list.by, cover = list.cover), !kept) }
                    if (!core.renewed) SignAgain(core, tr("Чтобы выпуски продолжались с того места, где ты остановился в Spotify, войди ещё раз", "Log in once more so that episodes go on where you left them in Spotify"))
                }
                if (isShownOtherwise(uri) && uri != FINDS && list != null && list.tracks.isNotEmpty()) Pill(tr("Только новое", "Only new"), Modifier.padding(top = 10.dp), core.settings.onlyNew, Icons.play) { core.switchNew(uri) }
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Press(Icons.search, tr("Найти в списке", "Find in the list"), 22.dp, if (looking) paint.button else paint.sub) { looking = !looking; words = "" }
                    if (!show) Press(Icons.list, tr("Порядок", "Order"), 22.dp, paint.sub) { core.sheet = Sheet.Sorting(uri) }
                    if (!uri.startsWith(MIX) && uri != FINDS) Press(Icons.dots, tr("Ещё", "More"), 22.dp, paint.sub) { core.about(uri) }
                    Spacer(Modifier.weight(1f))
                    if (!show) Press(Icons.shuffle, tr("Перемешать", "Shuffle"), 24.dp, if (shuffled) paint.button else paint.sub, dot = shuffled) { core.shuffle() }
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(56.dp).tap(0.9f) { if (listUri(core.now.context) == uri && core.now.track != null) core.playPause() else core.playList(uri) }.background(paint.button, CircleShape), Alignment.Center) { Ico(if (playing) Icons.pause else Icons.play, 26.dp, paint.onButton) }
                }
                AnimatedVisibility(looking) { Field(words, { words = it }, tr("Найти в списке", "Find in the list"), Modifier.fillMaxWidth().padding(bottom = 8.dp), Icons.search, true) }
            } }
            if (uri == MINE && picks == null) item("take") {
                val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { core.take(it) }
                Row(Modifier.padding(16.dp, 4.dp, 16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(if (core.taking) tr("Добавляю…", "Adding…") else tr("Добавить файлы", "Add files"), strong = rows.isEmpty(), icon = Icons.plus) { runCatching { choose.launch(arrayOf("audio/*", "application/ogg")) } }
                    if (rows.isEmpty() && words.isEmpty()) Words(tr("Выбери музыку на телефоне, она останется на своём месте", "Choose music on the phone, it stays where it is"), 13, Modifier.weight(1f).padding(start = 14.dp), paint.sub, lines = 3)
                }
            }
            if (moving) item("moving") { Row(Modifier.padding(16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) { Words(tr("Тяни за полоски справа", "Drag by the lines on the right"), 14, Modifier.weight(1f), paint.sub); Pill(tr("Готово", "Done"), strong = true) { core.moving = null } } }
            if (moving) items(rows.size, { keys[it] }, { "moved" }) { n -> Moved(core, uri, rows[n], n, keys[n], state, carry) }
            else if (picks != null) items(rows.size, { keys[it] }, { "picked" }) { n -> Picked(rows[n], places[n] in picks.rows, Modifier.animateItem(fadeInSpec = null)) { core.pick(places[n]) } }
            else items(rows.size, { keys[it] }, { "song" }) { n -> val t = rows[n]; Box(Modifier.animateItem(fadeInSpec = null)) { Song(core, t, below = if (show) episodeLine(t) else t.by, from = uri, have = have[t.uri], count = if (order == Order.Plays) core.playsOf(t.uri) else 0) { core.play(t, uri, rows) } } }
            if (show && list != null && list.tracks.size < list.total && words.isBlank()) item("older") { Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) { if (core.loading["older"] == true) Waits() else Pill(tr("Ещё выпуски", "More episodes")) { core.older(uri) } } }
            if (list == null && core.loading[uri] == true) item("wait") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Waits() } }
        }
        val shade = animateFloatAsState(if (high) 1f else 0f, tween(180), label = "")
        Row(Modifier.fillMaxWidth().drawBehindTop(paint.top, shade).statusBarsPadding().height(48.dp), verticalAlignment = Alignment.CenterVertically) { Back(core); Words(list?.title ?: card.title, 17, Modifier.weight(1f).graphicsLayer { alpha = shade.value }.padding(end = 48.dp), weight = FontWeight.SemiBold, align = TextAlign.Center) }
        AnimatedVisibility(picks != null, Modifier.align(Alignment.BottomCenter).padding(bottom = LocalBelow.current).onSizeChanged { bar = it.height }, fadeIn() + slideInVertically { it / 2 }, fadeOut() + slideOutVertically { it / 2 }) { PickBar(core, uri, places) }
    }
}
/** A row while songs are chosen. */
@Composable private fun Picked(track: Track, on: Boolean, modifier: Modifier, run: () -> Unit) = Row(modifier.fillMaxWidth().tap(0.98f, run = run).background(if (on) paint.button.copy(alpha = 0.12f) else Color.Transparent).padding(16.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.padding(end = 14.dp).size(22.dp).background(if (on) paint.button else Color.Transparent, CircleShape).border(1.5.dp, if (on) paint.button else paint.sub, CircleShape), Alignment.Center) { if (on) Ico(Icons.check, 14.dp, paint.onButton) }
    Cover(track.cover, 46.dp)
    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Words(track.name, 16); Words(track.by, 13, color = paint.sub) }
    if (track.ms > 0) Words(time(track.ms), 13, color = paint.sub)
}
/** What can be done with the chosen songs. */
@Composable private fun PickBar(core: Core, uri: String, shown: List<Int>) {
    var last by remember { mutableStateOf(core.picks) }
    core.picks?.let { last = it }
    val picks = last ?: return
    val any = picks.rows.isNotEmpty()
    @Composable fun RowScope.Act(icon: androidx.compose.ui.graphics.vector.ImageVector, words: String, run: () -> Unit) = Column(Modifier.weight(1f).tap(0.92f) { if (any) run() }.graphicsLayer { alpha = if (any) 1f else 0.4f }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) { Ico(icon, 24.dp); Words(words, 11, Modifier.padding(top = 4.dp), paint.sub, align = TextAlign.Center) }
    Column(Modifier.padding(horizontal = 10.dp).fillMaxWidth().background(paint.card, RoundedCornerShape(18.dp)).border(1.dp, paint.text.copy(alpha = 0.12f), RoundedCornerShape(18.dp)).padding(8.dp, 6.dp)) {
        Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Words(if (picks.doubles) tr("Лишних копий: ${picks.rows.size}", "Duplicates: ${picks.rows.size}") else tr("Выбрано: ${picks.rows.size}", "Selected: ${picks.rows.size}"), 16, Modifier.weight(1f), weight = FontWeight.SemiBold)
            if (!picks.doubles) Pill(if (shown.isNotEmpty() && picks.rows.containsAll(shown)) tr("Снять все", "None") else tr("Все", "All")) { core.pickAll(shown) }
            Press(Icons.cross, tr("Закрыть", "Close"), 18.dp, paint.sub) { core.pickNone() }
        }
        Row {
            if (!picks.doubles) {
                if (uri != MINE) Act(Icons.addlist, tr("В плейлист", "To playlist")) { core.sheet = Sheet.Pick(core.picked) }
                Act(Icons.addqueue, tr("В очередь", "To queue")) { core.addToQueue(core.picked); core.pickNone() }
                if (uri != LIKED && uri != MINE) Act(Icons.save, tr("В любимые", "Like")) { core.like(core.picked); core.pickNone() }
            }
            if (core.mayRemove(uri)) Act(Icons.trash, if (picks.doubles) tr("Убрать лишние копии", "Remove the duplicates") else tr("Убрать", "Remove")) { core.removePicked() }
        }
    }
}
/** A song that can be carried to another place of its playlist; `carry` is from where and to where one is being carried. */
@Composable private fun LazyItemScope.Moved(core: Core, uri: String, track: Track, n: Int, key: String, state: LazyListState, carry: MutableState<IntOffset?>) {
    var y by remember { mutableFloatStateOf(0f) } // where the finger holds it on the screen, and where it stands in the list
    var stands by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val at by rememberUpdatedState(n)
    val pin = LocalPinnableContainer.current
    val hand = LocalHapticFeedback.current
    val rows = { state.layoutInfo.visibleItemsInfo.filter { it.contentType == "moved" } }
    if (held) LaunchedEffect(Unit) {
        val stays = pin?.pin() // it is still held when its own place has gone off the screen
        val first = rows().find { it.key == key }?.let { it.index - at } ?: 0
        try { while (true) {
            withFrameNanos { }
            val high = rows().firstOrNull()?.size ?: continue
            val end = state.layoutInfo.viewportSize.height - state.layoutInfo.afterContentPadding
            val go = if (y < high) -14f else if (y + 1.5f * high > end) 14f else 0f
            if (go != 0f) state.scrollBy(go)
            val middle = y + high / 2 + state.layoutInfo.viewportStartOffset
            val to = rows().minByOrNull { abs(it.offset + it.size / 2 - middle) }?.let { it.index - first } ?: continue
            if (carry.value?.y != to) { if (carry.value != null) hand.performHapticFeedback(HapticFeedbackType.TextHandleMove); carry.value = IntOffset(at, to) }
        } } finally { stays?.release() }
    }
    // the others make room
    val room by animateFloatAsState(carry.value?.let { (from, to) -> if (n in (from + 1)..to) -1f else if (n in to until from) 1f else 0f } ?: 0f, if (carry.value == null) snap() else spring(0.9f, 700f), label = "")
    fun end(move: Boolean) { val to = carry.value?.y; held = false; carry.value = null; if (move && to != null) { state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset); core.move(uri, at, to) } }
    Row(Modifier.zIndex(if (held) 1f else 0f).onPlaced { stands = it.positionInParent().y }.fillMaxWidth().graphicsLayer { translationY = if (held) y - stands else if (carry.value == null) 0f else room * size.height }.background(if (held) paint.card else Color.Transparent, RoundedCornerShape(12.dp)).padding(start = 16.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Cover(track.cover, 46.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Words(track.name, 16); Words(track.by, 13, color = paint.sub) }
        Box(Modifier.size(56.dp, 46.dp).pointerInput(Unit) { detectDragGestures({ y = stands; held = true }, { end(true) }, { end(false) }) { change, d -> change.consume(); y += d.y } }, Alignment.Center) { val color = paint.sub; Column(verticalArrangement = Arrangement.spacedBy(5.dp)) { repeat(3) { Box(Modifier.size(20.dp, 2.dp).background(color, CircleShape)) } } }
    }
}
/** When an episode came out, and how much of it is left. */
private fun episodeLine(t: Track) = listOfNotNull(t.released.ifEmpty { null }?.let { r -> r.split('-').reversed().joinToString(".") }, when {
    t.heard == OVER -> tr("прослушан", "played")
    t.resume > 0 -> tr("осталось ", "") + "${(t.ms - t.resume + 59_999) / 60_000} " + tr("мин.", "min left")
    else -> null
}).joinToString(" • ")
@Composable private fun SignAgain(core: Core, words: String) = Column(Modifier.padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Words(words, 13, color = paint.sub, lines = 3, align = TextAlign.Center)
    Pill(tr("Войти ещё раз", "Log in again"), Modifier.padding(top = 8.dp)) { core.signInAgain() }
}
private fun Modifier.drawBehindTop(color: Color, light: State<Float>) = drawBehind { drawRect(color, alpha = 0.92f * light.value) }

@Composable private fun ArtistPage(core: Core, uri: String) {
    val (about, songs, albums) = core.artists[uri] ?: Band((core.shelves.artists + core.found.artists + core.followed.orEmpty()).find { it.uri == uri } ?: Card(uri, round = true))
    val have = rememberOwned(core, songs)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = insets()) {
        item("head") { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth()) { Back(core) }
            Cover(about.cover, 180.dp, round = true, icon = Icons.artist)
            Words(about.name, 27, Modifier.padding(16.dp, 14.dp), weight = FontWeight.Bold, align = TextAlign.Center, lines = 2)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Pill(tr("Слушать", "Play"), strong = true, icon = Icons.play) { core.playArtist(uri) }; Pill(tr("Микс", "Mix"), icon = Icons.shuffle) { core.go(Page.ListOf(MIX + uri.substringAfterLast(':'))) }; Pill(tr("Радио", "Radio")) { core.go(Page.ListOf(MIX + uri.substringAfterLast(':') + "+")) } }
            val kept = core.saved[uri] ?: core.followed.orEmpty().any { it.uri == uri }
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
                Pill(if (kept) tr("Отписаться", "Unfollow") else tr("Подписаться", "Follow"), icon = if (kept) Icons.check else Icons.plus) { core.keepCard(about.copy(uri = uri, round = true), !kept) }
                if (uri.startsWith("spotify:artist:")) Pill(if (uri in core.settings.blocked) tr("Снова включать", "Play again") else tr("Не включать", "Don't play"), icon = Icons.cross) { core.block(uri) }
            }
        } }
        if (songs.isNotEmpty()) { item("songs") { Head(tr("Популярное", "Popular")) }; songs(core, "s", songs, have) }
        item("albums") { Head(tr("Альбомы и синглы", "Albums and singles")) }
        items(albums, { it.uri }) { a -> CardRow(core, a.copy(below = a.year)) }
        if (albums.isEmpty() && core.loading[uri] == true) item("wait") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Waits() } }
    }
}

/** How much was listened to on this phone, and what most. */
@Composable private fun Counted(core: Core) = Column {
    var span by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(span) { core.sumUp(span) }
    Head(tr("Статистика на этом телефоне", "Statistics of this phone"))
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { listOf(tr("Неделя", "Week"), tr("Месяц", "Month"), tr("Год", "Year"), tr("Всё время", "All time")).forEachIndexed { n, w -> Pill(w, strong = n == span) { span = n } } }
    val all = core.counted ?: return@Column
    if (all.ms == 0L) return@Column Words(tr("Здесь появится, сколько и что ты слушаешь на этом телефоне, пока Rustify запущен", "What you play on this phone while Rustify runs is counted here"), 14, Modifier.padding(16.dp, 12.dp), paint.sub, lines = 3)
    val minutes = all.ms / 60_000
    Words(if (minutes >= 60) "${minutes / 60} " + tr("ч", "hr") + " ${minutes % 60} " + tr("мин", "min") else "$minutes " + tr("мин", "min"), 30, Modifier.padding(16.dp, 14.dp, 16.dp, 0.dp), weight = FontWeight.Bold)
    Words(many(all.plays, "прослушивание", "прослушивания", "прослушиваний", "play", "plays") + " • " + many(all.songs, "трек", "трека", "треков", "song", "songs"), 14, Modifier.padding(horizontal = 16.dp), paint.sub)
    val lit = paint.button; val dim = paint.text.copy(alpha = 0.12f)
    Canvas(Modifier.fillMaxWidth().height(84.dp).padding(16.dp, 12.dp, 16.dp, 4.dp)) {
        val most = all.bars.max().coerceAtLeast(1); val step = size.width / all.bars.size; val thick = minOf(step * 0.7f, 22.dp.toPx())
        all.bars.forEachIndexed { n, ms -> val high = 3.dp.toPx() + (size.height - 3.dp.toPx()) * ms / most
            drawRoundRect(if (ms == 0L) dim else lit, Offset(n * step + (step - thick) / 2, size.height - high), Size(thick, high), CornerRadius(minOf(thick, high) / 3)) }
    }
    all.tracks.forEach { (track, count) -> Song(core, track, count = count) { core.play(track, null, listOf(track)) } }
    if (all.artists.isNotEmpty()) Words(tr("Исполнители", "Artists"), 15, Modifier.padding(16.dp, 8.dp, 16.dp, 2.dp), paint.sub, FontWeight.Bold)
    all.artists.forEachIndexed { n, (name, count) -> Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) { Words("${n + 1}", 14, Modifier.width(24.dp), paint.sub); Words(name, 16, Modifier.weight(1f)); Words("$count×", 13, color = paint.button, weight = FontWeight.SemiBold) } }
}

@Composable private fun Profile(core: Core) {
    var span by rememberSaveable { mutableIntStateOf(0) }
    val now = rememberWall()
    val have = rememberOwned(core, core.tops[span]?.tracks.orEmpty())
    LazyColumn(Modifier.fillMaxSize(), contentPadding = insets()) {
        item("me") { Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp, 8.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Cover(core.me.below, 76.dp, round = true, icon = Icons.person)
            Column(Modifier.weight(1f).padding(start = 16.dp)) { Words(core.me.name, 24, weight = FontWeight.Bold); Words(many(core.cards.size, "плейлист", "плейлиста", "плейлистов", "playlist", "playlists"), 14, color = paint.sub) }
            Press(Icons.gear, tr("Настройки", "Settings"), color = paint.sub) { core.go(Page.Setup) }
        } }
        item("fh") { Head(tr("Друзья", "Friends")) }
        if (!core.settings.friends) item("off") { Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) { Words(tr("Видно, что слушают друзья с Rustify, а они видят тебя. Пока не включишь, никуда ничего не отправляется.", "See what friends with Rustify listen to, and they see you. Nothing is sent anywhere until you turn it on."), 14, color = paint.sub, lines = 5); Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Pill(tr("Включить", "Turn on"), strong = true) { core.friends(true) }; Pill(tr("Подключить к компьютеру", "Connect to the computer"), icon = Icons.computer) { core.sheet = Sheet.Join } } } }
        else {
            item("code") { Row(Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Words(tr("Твой код", "Your code"), 12, color = paint.sub); androidx.compose.foundation.text.selection.SelectionContainer { Words(code(core.circle.code).ifEmpty { "…" }, 19, weight = FontWeight.SemiBold) } }
                if (core.circle.owner) Pill(tr("Автор Rustify", "Rustify's author"), icon = Icons.plus) { core.addFriend("owner") {} }
                Pill(tr("Добавить", "Add"), icon = Icons.plus) { core.sheet = Sheet.AddFriend }
            } }
            if (core.circle.lost) item("lost") { Words(tr("Сервер друзей не отвечает", "The friends server doesn't answer"), 13, Modifier.padding(16.dp, 4.dp), paint.sub) }
            items(core.circle.mates(now), { "f" + it.id }) { f -> Row(Modifier.animateItem().fillMaxWidth().tap(0.98f) { f.track?.let { core.play(it, null, listOf(it)) } }.padding(16.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Box { Cover(f.cover, 46.dp, round = true, icon = Icons.person); if (f.plays(now)) Box(Modifier.align(Alignment.BottomEnd).size(13.dp).background(Color(0xff3ecf6a), CircleShape).border(2.dp, paint.bottom, CircleShape)) }
                Column(Modifier.weight(1f).padding(start = 14.dp)) { Words(f.name, 16); Words(f.track?.let { "${it.name} • ${it.by}" } ?: tr("пока ничего", "nothing yet"), 13, color = paint.sub) }
                if (f.track != null && !f.plays(now)) Words(ago(now - f.since), 12, color = paint.sub)
                if (f.plays(now) || core.mate == f.id) Pill(tr("Вместе", "Together"), Modifier.padding(start = 8.dp), core.mate == f.id, if (core.mate == f.id) Icons.check else null) { core.together(f) }
                Press(Icons.cross, tr("Убрать из друзей", "Remove friend"), 16.dp, paint.sub, 40.dp) { core.dropFriend(f) }
            } }
            item("pc") { Row(Modifier.padding(16.dp, 10.dp, 16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) { if (core.circle.devices > 0) { Ico(Icons.computer, 20.dp, paint.button); Words(tr("Друзья, вырезанные куски, очередь и свои файлы общие с компьютером", "Friends, cuts, the queue and your own files are shared with the computer"), 14, Modifier.padding(start = 12.dp), paint.sub, lines = 2) } else Pill(tr("Подключить к компьютеру", "Connect to the computer"), icon = Icons.computer) { core.sheet = Sheet.Join } } }
            item("shown") { Toggle(core.settings.shown, tr("Показывать друзьям, что я слушаю", "Show friends what I listen to")) { core.showSongs(it) } }
            item("offf") { Toggle(true, tr("Друзья", "Friends"), if (core.circle.devices > 0) tr("Если выключить, этот телефон отключится от компьютера, на нём друзья останутся", "Turning it off disconnects this phone from the computer, where the friends stay") else tr("Если выключить, всё о тебе удалится с сервера", "Turning it off deletes everything about you from the server")) { core.friends(false) } }
        }
        item("counted") { Counted(core) }
        item("tops") { Column { Head(tr("Чаще всего слушаешь", "You listen to most")); Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { listOf(tr("Месяц", "Month"), tr("Полгода", "6 months"), tr("Год", "Year")).forEachIndexed { n, w -> Pill(w, strong = n == span) { span = n; core.loadTops(n) } } } } }
        val tops = core.tops[span]
        if (tops == null) item("wait") { Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { Waits() } }
        else { shelf(core, tr("Исполнители", "Artists"), tops.artists); item("th") { Head(tr("Треки", "Songs")) }; songs(core, "t", tops.tracks, have) }
    }
}

@Composable private fun Setup(core: Core) {
  val file = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { if (it != null) core.readTheme(it) }
  LazyColumn(Modifier.fillMaxSize(), contentPadding = insets()) {
    item("head") { Row(verticalAlignment = Alignment.CenterVertically) { Back(core); Words(tr("Настройки", "Settings"), 24, weight = FontWeight.Bold) } }
    item("theme") { Column { Head(tr("Тема", "Theme")); LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(core.themes, { it.key }) { t ->
        val chosen = core.settings.theme == t.key; val own = t.key.startsWith(OWN_THEME)
        Column(Modifier.animateItem().width(84.dp).tap(long = if (own) ({ core.editTheme(t) }) else null) { if (chosen && own) core.editTheme(t) else core.theme(t.key) }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(84.dp, 112.dp).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(Color(0xff000000 or t.skyTop.toLong()), Color(0xff000000 or t.skyBottom.toLong())))).border(if (chosen) 2.dp else 1.dp, if (chosen) paint.button else Color.White.copy(alpha = 0.15f), RoundedCornerShape(14.dp)), Alignment.Center) { Box(Modifier.size(30.dp).background(Color(0xff000000 or t.button.toLong()), CircleShape), Alignment.Center) { Ico(if (chosen && own) Icons.pencil else Icons.play, 15.dp, Color(0xff152238)) } }
            Words(tr(t.ru, t.en), 12, Modifier.padding(top = 6.dp), if (chosen) paint.text else paint.sub, lines = 2, align = TextAlign.Center)
        }
    } }; Row(Modifier.padding(16.dp, 14.dp, 16.dp, 0.dp), Arrangement.spacedBy(8.dp)) { Pill(tr("Своя тема", "Your own theme"), icon = Icons.pencil) { core.newTheme() }; Pill(tr("Из файла", "From a file"), icon = Icons.link) { runCatching { file.launch(arrayOf("*/*")) }.onFailure { core.say(tr("На телефоне нечем выбрать файл", "The phone has no way to choose a file")) } } }
        Row(Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp), Arrangement.spacedBy(8.dp)) { Pill(tr("Скопировать код", "Copy the code")) { core.copyTheme() }; Pill(tr("Вставить код", "Paste a code")) { core.pasteTheme() } } } }
    item("snow") { Toggle(core.settings.snow, tr("Снегопад вместо звездопада", "Snow instead of shooting stars")) { core.snow(it) } }
    item("sound") { val context = androidx.compose.ui.platform.LocalContext.current; Column { Head(tr("Звук", "Sound"))
        Words(tr("Переход между треками, паузы, выравнивание громкости и эквалайзер настраиваются в самом приложении Spotify: музыку играет оно, и Rustify изменить это не может", "Crossfade, gaps, volume levelling and the equaliser are set in the Spotify app itself: it plays the music, and Rustify can't change them"), 14, Modifier.padding(horizontal = 16.dp), paint.sub, lines = 6)
        Toggle(core.settings.autoplay, tr("Автовоспроизведение", "Autoplay"), tr("Когда плейлист или альбом закончился, играет микс из похожей музыки", "When a playlist or an album is over, a mix of similar music plays")) { core.autoplay(it) }
        Box(Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp)) { Pill(tr("Открыть Spotify", "Open Spotify")) { context.packageManager.getLaunchIntentForPackage("com.spotify.music")?.let(context::startActivity) ?: core.say(tr("Spotify на телефоне не найден", "Spotify isn't found on this phone")) } } } }
    item("language") { Column { Head(tr("Язык", "Language")); Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { Pill("Русский", strong = !english) { core.language(false) }; Pill("English", strong = english) { core.language(true) } } } }
    item("start") { Column { Head(tr("При запуске открывать", "Open at start")); Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        val start = core.settings.start
        for ((what, name) in listOf("home" to tr("Главная", "Home"), "search" to tr("Поиск", "Search"), "library" to tr("Медиатека", "Library"), "profile" to tr("Профиль", "Profile"))) Pill(name, strong = start == what) { core.startAt(what) }
        if (pageOf(start) is Page.ListOf) Pill((core.cards.find { it.uri == start } ?: Card(start, tr("Плейлист", "Playlist"))).title, strong = true) { }
    }; Words(tr("Можно выбрать и плейлист: три точки на его странице", "It can be a playlist too: the three dots on its page"), 13, Modifier.padding(16.dp, 10.dp, 16.dp, 0.dp), paint.sub, lines = 2) } }
    item("ring") { val context = androidx.compose.ui.platform.LocalContext.current; val on = core.settings.ring == true && mayListen(context)
        Column { Head(tr("Вокруг обложки", "Around the cover")); Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { for ((what, name) in listOf(Around.Glow to tr("Сияние", "Glow"), Around.Ring to tr("Кольцо NCS", "NCS ring"), Around.None to tr("Без анимации", "Nothing"))) Pill(name, strong = core.settings.around == what) { core.around(what) } }
            if (core.settings.around != Around.None) Toggle(on, tr("Двигается под музыку", "Moves with the music"), tr("Анимация слушает трек, который играет", "The animation listens to the song that plays")) { if (!it || mayListen(context)) core.listen(it) else core.sheet = Sheet.Listen } } }
    item("link") { Column { Head(tr("Связь со Spotify", "Spotify link")); Words(core.trouble ?: if (core.linked) tr("Приложение Spotify на связи", "The Spotify app is connected") else tr("Приложение Spotify пока не отвечает", "The Spotify app doesn't answer yet"), 14, Modifier.padding(horizontal = 16.dp), paint.sub, lines = 4); if (!core.linked) { Box(Modifier.padding(16.dp, 12.dp)) { if (core.unasked) AgreeButton() else Pill(tr("Подключить", "Connect")) { core.connect() } }; Ids(core) } } }
    item("out") { Column { Head(tr("Аккаунт", "Account")); Box(Modifier.padding(horizontal = 16.dp)) { Pill(tr("Выйти", "Log out")) { core.signOut() } }; Words("Rustify ${BuildConfig.VERSION_NAME}", 13, Modifier.padding(16.dp, 24.dp, 16.dp, 12.dp), paint.sub); if (core.update != null) Box(Modifier.padding(horizontal = 16.dp)) { UpdateButton(core) } } }
  }
}
