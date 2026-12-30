package rustify.phone

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import kotlin.math.*

/** A sheet from below, that goes away by a pull, a touch beside it or "back". */
@Composable fun SheetOf(core: Core) {
    val wanted = core.sheet
    var shown by remember { mutableStateOf<Sheet?>(null) }
    val up = remember { Animatable(0f) }
    var high by remember { mutableIntStateOf(1) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(wanted) { if (wanted != null) { shown = wanted; up.animateTo(1f, spring(0.9f, 420f)) } else { up.animateTo(0f, tween(200)); shown = null; core.endTrial(); core.trying = null } }
    val sheet = shown ?: return
    Box(Modifier.fillMaxSize()) {
        Spacer(Modifier.fillMaxSize().graphicsLayer { alpha = (if (sheet == Sheet.Paint) 0.1f else 0.55f) * up.value.coerceIn(0f, 1f) }.background(Color.Black).pointerInput(Unit) { detectTapGestures { core.sheet = null } })
        val top = lerp(paint.card, paint.top, 0.35f)
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 620.dp).graphicsLayer { translationY = size.height * (1 - up.value); high = size.height.toInt().coerceAtLeast(1) }
            .background(top, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).pointerInput(Unit) { detectTapGestures { } }
            .draggable(rememberDraggableState { scope.launch { up.snapTo((up.value - it / high).coerceIn(0f, 1f)) } }, Orientation.Vertical, onDragStopped = { speed -> if (up.value < 0.7f || speed > 1500) core.sheet = null else up.animateTo(1f, spring(0.9f, 420f)) })
            .navigationBarsPadding().imePadding().padding(bottom = 10.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 10.dp).size(38.dp, 4.dp).background(paint.sub.copy(alpha = 0.5f), RoundedCornerShape(2.dp)))
            when (sheet) {
                is Sheet.Song -> SongSheet(core, sheet.track, sheet.from)
                Sheet.Queue -> QueueSheet(core)
                Sheet.Devices -> DeviceSheet(core)
                Sheet.Cutter -> CutSheet(core)
                is Sheet.Sorting -> { val now = core.settings.orders[sheet.uri] ?: core.ownOrder(sheet.uri); Order.entries.forEach { o -> Line(if (o == now) Icons.check else null, tr(o.ru, o.en), o == now) { core.sort(sheet.uri, o); core.sheet = null } } }
                Sheet.AddFriend -> AddSheet(core)
                Sheet.Join -> JoinSheet(core)
                Sheet.Paint -> PaintSheet(core)
                is Sheet.Of -> ListSheet(core, sheet.uri)
                is Sheet.Pick -> PickSheet(core, sheet.tracks)
                is Sheet.Naming -> NameSheet(core, sheet.uri, sheet.tracks)
                Sheet.Sleep -> SleepSheet(core)
                Sheet.Under -> UnderSheet(core)
                Sheet.Listen -> ListenSheet(core)
            }
        }
    }
}

@Composable private fun Line(icon: ImageVector?, words: String, lit: Boolean = false, run: () -> Unit) = Row(Modifier.fillMaxWidth().tap(0.98f, run = run).padding(22.dp, 13.dp), verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) Ico(icon, 22.dp, if (lit) paint.button else paint.sub) else Spacer(Modifier.size(22.dp))
    Words(words, 16, Modifier.padding(start = 18.dp), if (lit) paint.button else paint.text)
}

@Composable private fun SongSheet(core: Core, track: Track, from: String?) {
    fun then(run: () -> Unit): () -> Unit = { core.sheet = null; run() }
    // a long menu scrolls; a short one is still pulled down to close
    val scroll = rememberScrollState()
    Column(Modifier.verticalScroll(scroll, scroll.maxValue > 0)) {
    Row(Modifier.padding(20.dp, 4.dp, 20.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { Cover(track.cover.ifEmpty { track.coverLarge }, 52.dp); Column(Modifier.padding(start = 14.dp)) { Words(track.name, 17, weight = FontWeight.SemiBold); Words(track.by, 13, color = paint.sub); core.playsOf(track.uri).takeIf { it > 0 }?.let { Words(tr("Прослушиваний здесь: ", "Plays on this phone: ") + it, 12, color = paint.button) } } }
    if (track.uri.startsWith("spotify:track:")) {
        val liked = core.saved[track.uri] == true
        if (from != LIKED || !liked) Line(if (liked) Icons.saved else Icons.save, if (liked) tr("Убрать из любимых", "Remove from Liked Songs") else tr("Добавить в любимые", "Add to Liked Songs"), liked, then { core.like(track) })
        Line(Icons.addlist, tr("Добавить в плейлист", "Add to playlist")) { core.sheet = Sheet.Pick(listOf(track)) }
        Line(Icons.addqueue, tr("Добавить в очередь", "Add to queue"), run = then { core.addToQueue(track) })
    }
    if (track.episode) Line(Icons.addqueue, tr("Добавить в очередь", "Add to queue"), run = then { core.addToQueue(track) })
    if (track.episode && track.album.uri.startsWith("spotify:show:")) Line(Icons.album, track.album.name, run = then { core.go(Page.ListOf(track.album.uri)) })
    if (track.local && core.can(track)) Line(Icons.addqueue, tr("Добавить в очередь", "Add to queue"), run = then { core.addToQueue(track) })
    if (from != null && core.mayRemove(from) && (from != LIKED || core.saved[track.uri] != false)) Line(Icons.trash, if (from == LIKED) tr("Убрать из любимых", "Remove from Liked Songs") else if (from == MINE) tr("Убрать из списка", "Remove from the list") else tr("Убрать из этого плейлиста", "Remove from this playlist"), run = then { core.remove(track, from) })
    if (from != null && core.lists[from] != null) Line(Icons.check, tr("Выбрать несколько", "Select several"), run = then { core.pick(from, track) })
    if (track.uri == core.now.track?.uri) { Line(Icons.cut, tr("Пропускать часть трека", "Skip a part of the song")) { core.sheet = Sheet.Cutter }; Line(Icons.clock, tr("Таймер сна", "Sleep timer"), core.sleep != null) { core.sheet = Sheet.Sleep } }
    track.artists.filter { it.uri.startsWith("spotify:artist:") }.take(3).forEach { a -> Line(Icons.artist, a.name, run = then { core.go(Page.Artist(a.uri)) }) }
    if (from == FINDS) Line(Icons.trash, tr("Убрать из находок", "Remove from finds"), run = then { core.unfind(track.uri) })
    track.artists.firstOrNull()?.uri?.takeIf { it.startsWith("spotify:artist:") }?.let { lead ->
        if (track.uri.startsWith("spotify:track:")) Line(Icons.shuffle, tr("Радио по треку", "Song radio"), run = then { core.go(Page.ListOf(MIX + lead.substringAfterLast(':') + "+" + track.uri.substringAfterLast(':'))) })
        Line(Icons.cross, if (lead in core.settings.blocked) tr("Снова включать исполнителя", "Play this artist again") else tr("Не включать этого исполнителя", "Don't play this artist"), run = then { core.block(lead) })
    }
    if (track.album.uri.startsWith("spotify:album:")) Line(Icons.album, track.album.name, run = then { core.go(Page.ListOf(track.album.uri)) })
    if (track.uri.startsWith("spotify:track:") || track.episode) Line(Icons.link, tr("Поделиться", "Share"), run = then { core.share(track.uri, track.name) })
    }
}

@Composable private fun ListSheet(core: Core, uri: String) {
    fun then(run: () -> Unit): () -> Unit = { core.sheet = null; run() }
    val list = core.lists[uri]
    val show = ":show:" in uri
    val card = remember(uri) { (core.cards + core.shelves.albums + core.albums.orEmpty() + core.shows.orEmpty() + core.found.shows).find { it.uri == uri } ?: Card(uri, list?.name ?: "", list?.by ?: "", list?.cover ?: "") }
    val own = core.own.any { it.uri == uri }
    var sure by remember { mutableStateOf(false) }
    Row(Modifier.padding(20.dp, 4.dp, 20.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) { CardCover(card.copy(cover = card.cover.ifEmpty { list?.cover ?: "" }), 52.dp); Column(Modifier.padding(start = 14.dp)) { Words(list?.title ?: card.title, 17, weight = FontWeight.SemiBold); if (card.below.isNotEmpty()) Words(card.below, 13, color = paint.sub) } }
    if (!own && uri.startsWith("spotify:")) { val kept = core.saved[uri] ?: core.cards.any { it.uri == uri }; Line(if (kept) Icons.saved else Icons.save, if (kept) tr("Убрать из медиатеки", "Remove from your library") else tr("Добавить в медиатеку", "Add to your library"), kept, then { core.keepCard(card, !kept) }) }
    if (list != null && list.tracks.isNotEmpty() && uri != MINE && !show) Line(Icons.addlist, tr("Добавить всё в плейлист", "Add all to a playlist")) { core.sheet = Sheet.Pick(list.tracks) }
    if (list != null && list.tracks.isNotEmpty() && !show) Line(Icons.check, tr("Выбрать треки", "Select songs"), run = then { core.pick(uri) })
    if (own && list != null && core.mayRemove(uri)) Line(Icons.album, tr("Найти дубли", "Find duplicates"), run = then { core.findDoubles(uri) })
    if (own && list != null) {
        Line(Icons.lines, tr("Изменить порядок треков", "Change the order of songs"), run = then { core.moving = uri })
        if (card.owner != EVERYBODY) Line(Icons.pencil, tr("Название и описание", "Name and description")) { core.sheet = Sheet.Naming(uri) }
    }
    val first = core.settings.start == uri
    if (uri == LIKED || uri == MINE || uri.startsWith("spotify:")) Line(Icons.home, if (first) tr("Не открывать при запуске", "Don't open at start") else tr("Открывать при запуске", "Open at start"), first, then { core.startAt(if (first) "home" else uri) })
    if (uri.startsWith("spotify:")) Line(Icons.link, tr("Поделиться", "Share"), run = then { core.share(uri, card.name) })
    if (own && card.owner != EVERYBODY) Line(Icons.trash, if (sure) tr("Точно удалить? Нажми ещё раз", "Really delete it? Press again") else tr("Удалить плейлист", "Delete playlist"), sure) { if (sure) { core.sheet = null; core.keepCard(card, false) } else sure = true }
}

@Composable private fun PickSheet(core: Core, tracks: List<Track>) {
    var words by remember { mutableStateOf("") }
    val have by produceState(emptySet<String>(), tracks) { tracks.singleOrNull()?.let { value = core.have(it) } }
    Row(Modifier.fillMaxWidth().padding(20.dp, 0.dp, 12.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) { Words(tr("В какой плейлист?", "To which playlist?"), 19, weight = FontWeight.Bold); Words(tracks.singleOrNull()?.name ?: many(tracks.size, "трек", "трека", "треков", "song", "songs"), 13, color = paint.sub) }
        Pill(tr("Новый", "New"), icon = Icons.plus) { core.sheet = Sheet.Naming(null, tracks) }
    }
    val own = core.own
    if (own.size > 8) Field(words, { words = it }, tr("Найти плейлист", "Find a playlist"), Modifier.padding(20.dp, 0.dp, 20.dp, 8.dp).fillMaxWidth(), Icons.search)
    if (own.isEmpty()) Words(tr("Своих плейлистов пока нет", "You have no playlists of your own yet"), 15, Modifier.padding(20.dp), paint.sub)
    LazyColumn { items(own.filter { words.isBlank() || words.trim().lowercase() in it.name.lowercase() }, { it.uri }) { c ->
        Row(Modifier.fillMaxWidth().tap(0.98f) { core.sheet = null; core.addTo(c, tracks) }.padding(20.dp, 7.dp), verticalAlignment = Alignment.CenterVertically) { CardCover(c, 46.dp); Words(c.name, 16, Modifier.weight(1f).padding(horizontal = 14.dp)); if (c.uri in have) Ico(Icons.check, 20.dp, paint.button) }
    } }
}

/** A new playlist, or another name for an old one. */
@Composable private fun NameSheet(core: Core, uri: String?, tracks: List<Track>) {
    val list = core.lists[uri]
    var name by remember { mutableStateOf(list?.name ?: "") }
    var about by remember { mutableStateOf(list?.about ?: "") }
    val done = { if (name.isNotBlank()) { core.sheet = null; if (uri == null) core.create(name, tracks) else core.edit(uri, name, about) } }
    Words(if (uri == null) tr("Новый плейлист", "New playlist") else tr("Название и описание", "Name and description"), 19, Modifier.padding(20.dp, 2.dp), weight = FontWeight.Bold)
    Field(name, { name = it }, tr("Название", "Name"), Modifier.padding(20.dp, 6.dp).fillMaxWidth(), eager = true, done = done)
    if (uri != null) Field(about, { about = it }, tr("Описание", "Description"), Modifier.padding(20.dp, 6.dp).fillMaxWidth(), done = done)
    Pill(if (uri == null) tr("Создать", "Create") else tr("Сохранить", "Save"), Modifier.padding(20.dp, 8.dp).fillMaxWidth(), true) { done() }
}

@Composable private fun SleepSheet(core: Core) {
    fun set(minutes: Int?): () -> Unit = { core.sheet = null; core.sleep(minutes) }
    val at = core.sleep
    Words(tr("Остановить музыку", "Stop the music"), 19, Modifier.padding(20.dp, 2.dp, 20.dp, 6.dp), weight = FontWeight.Bold)
    if (at != null) Line(Icons.cross, if (at == 0L) tr("Выключить: стоит на конец трека", "Turn off: set to the end of the song") else tr("Выключить: осталось ${(at - clock()) / 60_000 + 1} мин.", "Turn off: ${(at - clock()) / 60_000 + 1} min left"), true, set(null))
    Line(Icons.note, tr("В конце трека", "At the end of the song"), at == 0L, set(0))
    for (m in listOf(5, 15, 30, 45, 60)) Line(Icons.clock, tr("Через $m мин.", "In $m min"), run = set(m))
}

@Composable private fun UnderSheet(core: Core) {
    Words(tr("Под строками текста", "Under the lines"), 19, Modifier.padding(20.dp, 2.dp, 20.dp, 6.dp), weight = FontWeight.Bold)
    Toggle(core.settings.meaning, tr("Перевод на русский", "Translation into English"), tr("Строки текста уходят в открытый сервис MyMemory", "The lines are sent to the open service MyMemory")) { core.meaning(it) }
    if (core.canRead) Toggle(core.settings.reading, tr("Чтение латиницей", "Reading in Latin letters")) { core.reading(it) }
}

@Composable private fun QueueSheet(core: Core) {
    Words(tr("Дальше в очереди", "Next in queue"), 19, Modifier.padding(20.dp, 2.dp, 20.dp, 10.dp), weight = FontWeight.Bold)
    val queue = core.queue
    if (queue == null) Box(Modifier.fillMaxWidth().padding(36.dp), Alignment.Center) { if (core.loading["queue"] == true) Waits() else Words(tr("Spotify не показал очередь", "Spotify didn't show the queue"), 14, color = paint.sub) }
    else if (queue.isEmpty()) Words(tr("Очередь пуста", "The queue is empty"), 15, Modifier.padding(20.dp), paint.sub)
    else LazyColumn { items(queue.size, { "$it ${queue[it].uri}" }) { n -> Song(core, queue[n], false) { core.playQueued(queue[n]) } } }
}
fun iconOf(d: Device) = when (d.kind) { "Computer" -> Icons.computer; "Smartphone", "Tablet" -> Icons.phone; else -> Icons.speaker }
@Composable private fun DeviceSheet(core: Core) {
    Words(tr("Где играть", "Where to play"), 19, Modifier.padding(20.dp, 2.dp, 20.dp, 10.dp), weight = FontWeight.Bold)
    val all = core.devices
    if (all == null) Box(Modifier.fillMaxWidth().padding(36.dp), Alignment.Center) { if (core.loading["devices"] == true) Waits() else Words(tr("Spotify не показал устройства", "Spotify didn't show the devices"), 14, color = paint.sub) }
    else if (all.isEmpty()) Words(tr("Нет устройств: открой Spotify хотя бы на одном", "No devices: open Spotify on at least one"), 15, Modifier.padding(20.dp), paint.sub, lines = 3)
    else all.forEach { d -> Line(iconOf(d), d.name, d.active) { core.moveTo(d) } }
}
@Composable private fun AddSheet(core: Core) {
    var words by remember { mutableStateOf("") }
    val add = { if (words.isNotBlank()) core.addFriend(words) { if (it) core.sheet = null } }
    Words(tr("Добавить друга", "Add a friend"), 19, Modifier.padding(20.dp, 2.dp), weight = FontWeight.Bold)
    Words(tr("Впиши код друга: он в его профиле Rustify", "Enter your friend's code: it is in their Rustify profile"), 14, Modifier.padding(20.dp, 6.dp), paint.sub, lines = 2)
    Field(words, { words = it.uppercase() }, "K7M29-QXP4T", Modifier.padding(20.dp, 6.dp).fillMaxWidth(), eager = true, done = add)
    Pill(tr("Добавить", "Add"), Modifier.padding(20.dp, 8.dp).fillMaxWidth(), true, run = add)
}

/** The code that the computer shows. */
@Composable private fun JoinSheet(core: Core) {
    var words by remember { mutableStateOf("") }
    var waits by remember { mutableStateOf(false) }
    val join = { if (words.isNotBlank() && !waits) { waits = true; core.join(words) { waits = false; if (it) core.sheet = null } } }
    Words(tr("Подключить к компьютеру", "Connect to the computer"), 19, Modifier.padding(20.dp, 2.dp), weight = FontWeight.Bold)
    Words(tr("Открой Rustify на компьютере: профиль → «Rustify на телефоне» → «Подключить» и впиши код, который там появится. Друзья, вырезанные куски, очередь и свои файлы станут общими: файлы до 50 МБ передаются через сервер и сразу после этого там удаляются.", "Open Rustify on the computer: profile → “Rustify on the phone” → “Connect”, and enter the code that appears there. Friends, cuts, the queue and your own files will be shared: files of up to 50 MB go through the server and are deleted there right after."), 14, Modifier.padding(20.dp, 6.dp), paint.sub, lines = 5)
    Field(words, { words = it.uppercase() }, "K7M2-9QXP", Modifier.padding(20.dp, 6.dp).fillMaxWidth(), eager = true, done = join)
    Pill(if (waits) tr("Подключаю…", "Connecting…") else tr("Подключить", "Connect"), Modifier.padding(20.dp, 8.dp).fillMaxWidth(), true, run = join)
}

/** An own theme: every change is seen at once behind the sheet. */
@Composable private fun PaintSheet(core: Core) {
    var last by remember { mutableStateOf(core.trying) }
    core.trying?.let { last = it }
    val theme = last ?: return
    var n by remember { mutableIntStateOf(0) }
    // black has no hue: what was chosen is remembered beside the colour
    var hsv by remember(n) { mutableStateOf(FloatArray(3).also { android.graphics.Color.colorToHSV(0xff000000.toInt() or theme.colours[n], it) }) }
    fun set(part: Int, to: Float) { hsv = hsv.copyOf().also { it[part] = to; if (part < 2 && it[2] < 0.05f) it[2] = 0.4f; if (part == 0 && it[1] < 0.05f) it[1] = 0.6f }; // on black and grey nothing would be seen of it
        core.trying = theme.with(n, android.graphics.Color.HSVToColor(hsv) and 0xffffff) }
    fun of(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Field(theme.ru, { core.trying = theme.copy(ru = it, en = it) }, tr("Название", "Name"), Modifier.padding(20.dp, 2.dp).fillMaxWidth())
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(16.dp, 12.dp), Arrangement.spacedBy(6.dp)) {
            listOf(tr("Небо сверху", "Sky above"), tr("Небо снизу", "Sky below"), tr("Текст", "Text"), tr("Второй текст", "Second text"), tr("Кнопки", "Buttons"), tr("Плашки", "Cards")).forEachIndexed { i, name ->
                Column(Modifier.width(78.dp).tap(0.94f) { n = i }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(40.dp).background(Color(0xff000000 or theme.colours[i].toLong()), androidx.compose.foundation.shape.CircleShape).border(if (i == n) 3.dp else 1.dp, if (i == n) paint.button else paint.text.copy(alpha = 0.3f), androidx.compose.foundation.shape.CircleShape))
                    Words(name, 12, Modifier.padding(top = 6.dp), if (i == n) paint.text else paint.sub)
                }
            }
        }
        Slide(hsv[0] / 360, remember { List(7) { of(it * 60f % 360, 1f, 1f) } }) { set(0, it * 359.9f) }
        Slide(hsv[1], listOf(of(hsv[0], 0f, max(hsv[2], 0.3f)), of(hsv[0], 1f, max(hsv[2], 0.3f)))) { set(1, it) }
        Slide(hsv[2], listOf(Color.Black, of(hsv[0], hsv[1], 1f))) { set(2, it) }
        Toggle(theme.stars, tr("Звёзды", "Stars")) { core.trying = theme.copy(stars = it) }
        Row(Modifier.fillMaxWidth().padding(20.dp, 6.dp), Arrangement.spacedBy(10.dp)) {
            if (theme.key.isNotEmpty()) Pill(tr("Удалить", "Delete"), Modifier.weight(1f), icon = Icons.trash) { core.sheet = null; core.dropTheme(theme) }
            Pill(tr("Сохранить", "Save"), Modifier.weight(1f), true, Icons.check) { core.keepTheme(); core.sheet = null }
        }
    }
}
@Composable private fun Slide(at: Float, colours: List<Color>, change: (Float) -> Unit) {
    val run by rememberUpdatedState(change)
    val edge = Color.White
    Spacer(Modifier.fillMaxWidth().padding(20.dp, 3.dp).height(36.dp).pointerInput(Unit) { detectTapGestures { run((it.x / size.width).coerceIn(0f, 1f)) } }.pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume(); run((change.position.x / size.width).coerceIn(0f, 1f)) } }.drawBehind {
        val h = 14.dp.toPx(); val r = 11.dp.toPx(); val y = size.height / 2; val x = r + (size.width - 2 * r) * at.coerceIn(0f, 1f)
        drawRoundRect(Brush.horizontalGradient(colours), Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2))
        drawCircle(edge, r, Offset(x, y)); drawCircle(Color.Black.copy(alpha = 0.6f), r - 2.dp.toPx(), Offset(x, y)); drawCircle(edge, r - 5.dp.toPx(), Offset(x, y))
    })
}

/** Android lets the sound be heard only by those who may use the microphone, so it is told first why. */
@Composable private fun ListenSheet(core: Core) {
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes -> core.listen(yes); core.sheet = null; if (!yes) core.say(tr("Без разрешения свет двигается сам по себе. Включить можно в настройках", "Without it the light moves on its own. You can turn it on in the settings")) }
    Words(tr("Анимация под музыку", "Animation that follows the music"), 19, Modifier.padding(20.dp, 2.dp), weight = FontWeight.Bold)
    Words(tr("Чтобы свет вокруг обложки двигался под трек, а в вырезании куска был рисунок музыки, Android требует разрешение на микрофон. Сам микрофон не включается: Rustify смотрит только на звук, который играет телефон, сам звук не записывает и никуда не отправляет, а запоминает только громкость для рисунка.", "To let the light around the cover move with the song and to draw the music where you skip a part, Android wants the microphone permission. The microphone itself stays off: Rustify only looks at the sound the phone plays. It doesn't record or send it, it only remembers how loud it was for the picture."), 14, Modifier.padding(20.dp, 8.dp), paint.sub, lines = 12)
    Row(Modifier.fillMaxWidth().padding(20.dp, 10.dp), Arrangement.spacedBy(10.dp)) { Pill(tr("Не надо", "No thanks"), Modifier.weight(1f)) { core.sheet = null }; Pill(tr("Включить", "Turn on"), Modifier.weight(1f), true) { ask.launch(android.Manifest.permission.RECORD_AUDIO) } }
}

// --- the sign-in

private const val DASHBOARD = "https://developer.spotify.com/dashboard"

/** The fingerprint of the key this program was signed with: Spotify wants to know it. */
fun fingerprint(context: Context): String = runCatching {
    @Suppress("DEPRECATION") val signs = if (android.os.Build.VERSION.SDK_INT >= 28) context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners else context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures!!
    java.security.MessageDigest.getInstance("SHA-1").digest(signs[0].toByteArray()).joinToString(":") { "%02X".format(it) }
}.getOrDefault("")

/** The two lines for Spotify's site. */
@Composable fun Ids(core: Core) {
    val context = LocalContext.current
    val print = remember { fingerprint(context) }
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        for ((name, value) in listOf(tr("Имя пакета", "Package name") to context.packageName, tr("Отпечаток SHA1", "SHA1 fingerprint") to print)) Row(Modifier.fillMaxWidth().tap(0.98f) {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name, value)); core.say(tr("Скопировано", "Copied"))
        }.background(paint.card.copy(alpha = 0.85f), RoundedCornerShape(14.dp)).padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Words(name, 12, color = paint.sub); Words(value, 13, lines = 2) }; Ico(Icons.link, 18.dp, paint.sub) }
    }
}

@Composable fun Welcome(core: Core) {
    var key by remember { mutableStateOf(core.settings.client) }
    val context = LocalContext.current
    val hello = remember { Animatable(0f) }
    LaunchedEffect(Unit) { hello.animateTo(1f, tween(1400, easing = FastOutSlowInEasing)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).systemBarsPadding().imePadding().padding(vertical = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.End) { Pill(if (english) "Русский" else "English") { core.language(!english) } }
        Words(tr("привет", "hello"), 54, Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 6.dp).graphicsLayer { alpha = hello.value; translationY = (1 - hello.value) * 30.dp.toPx() }, weight = FontWeight.Light, align = androidx.compose.ui.text.style.TextAlign.Center)
        Head(tr("1. Ключ", "1. The key"))
        Words(tr("Тот же Client ID, что и в Rustify на компьютере. Его видно на сайте Spotify для разработчиков, в твоём приложении.", "The same Client ID as in Rustify on the computer. It is on Spotify's developer site, in your app."), 14, Modifier.padding(horizontal = 16.dp), paint.sub, lines = 4)
        Field(key, { key = it.trim().lowercase() }, "Client ID", Modifier.padding(16.dp, 12.dp).fillMaxWidth())
        Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Pill(tr("Вставить", "Paste")) { context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.let { Regex("[0-9a-f]{32}").find(it.toString())?.value }?.let { key = it } ?: core.say(tr("В буфере нет ключа", "There is no key in the clipboard")) }
            Pill(tr("Открыть сайт", "Open the site"), icon = Icons.link) { core.openSite(DASHBOARD) }
        }
        Head(tr("2. Разреши телефон", "2. Allow the phone"))
        Words(tr("Один раз: на том же сайте Settings → Edit → Android packages, впиши эти две строки, нажми Add и Save внизу.", "Once: on the same site Settings → Edit → Android packages, enter these two lines, press Add, then Save at the bottom."), 14, Modifier.padding(16.dp, 0.dp, 16.dp, 12.dp), paint.sub, lines = 5)
        Ids(core)
        Head(tr("3. Вход", "3. Log in"))
        Pill(if (core.signing) tr("Жду браузер… нажми ещё раз, если закрылся", "Waiting for the browser… press again if it closed") else tr("Войти в Spotify", "Log in to Spotify"), Modifier.padding(16.dp, 4.dp).fillMaxWidth(), true) { core.signIn(key) }
        Words(tr("Нужны Spotify Premium и приложение Spotify на этом телефоне: музыку играет оно.", "You need Spotify Premium and the Spotify app on this phone: it plays the music."), 13, Modifier.padding(16.dp, 12.dp), paint.sub, lines = 3)
    }
}
