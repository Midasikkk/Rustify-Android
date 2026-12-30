package rustify.phone

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

/** The large picture of the same cover. */
fun large(url: String) = url.replace("ab67616d00001e02", "ab67616d0000b273")

/** The small player above the buttons. */
@Composable fun Mini(core: Core, modifier: Modifier) {
    val now = core.now
    val track = now.track ?: return
    // the line under it moves a few points a second: more would only keep the phone busy
    val time = remember { mutableLongStateOf(clock()) }
    LaunchedEffect(now.playing, core.playerOpen) { time.longValue = clock(); while (now.playing && !core.playerOpen) { delay(200); time.longValue = clock() } }
    val lit = paint.button
    Column(modifier.fillMaxWidth().tap(0.98f) { core.playerOpen = true }.background(paint.card.copy(alpha = 0.985f), androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))) {
        Row(Modifier.padding(8.dp, 7.dp, 4.dp, 5.dp), verticalAlignment = Alignment.CenterVertically) {
            val view = rememberView(core)
            Box(Modifier.weight(1f).clipToBounds().onSizeChanged { view.step = it.width.toFloat() }.strokes(core, view)) { for (n in core.place - 1..core.place + 1) core.discs[n]?.let { t -> key(n) {
                Row(Modifier.fillMaxWidth().graphicsLayer { val d = n - view.at.value; translationX = d * size.width; alpha = (1 - abs(d) * 1.3f).coerceIn(0f, 1f); compositingStrategy = CompositingStrategy.ModulateAlpha }, verticalAlignment = Alignment.CenterVertically) {
                    Cover(t.cover.ifEmpty { t.coverLarge }, 44.dp, round = true)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) { Words(t.name, 15, weight = FontWeight.SemiBold); Words(t.by, 12, color = paint.sub) }
                }
            } } }
            Press(if (now.playing) Icons.pause else Icons.play, if (now.playing) tr("Пауза", "Pause") else tr("Играть", "Play")) { core.playPause() }
            Press(Icons.next, tr("Дальше", "Next"), 22.dp, room = 44.dp) { core.next() }
        }
        AnimatedVisibility(core.away != null) { Where(core, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 7.dp)) }
        Spacer(Modifier.fillMaxWidth().height(2.dp).graphicsLayer().drawBehind { drawRect(lit, size = Size(size.width * (now.position(max(time.longValue, now.at)).toFloat() / max(track.ms, 1)).coerceIn(0f, 1f), size.height)) })
    }
}

/** On which other device the music plays. */
@Composable private fun Where(core: Core, modifier: Modifier) {
    var last by remember { mutableStateOf(core.away) }
    core.away?.let { last = it }
    val device = last ?: return
    Row(modifier.tap(0.98f) { core.loadDevices() }, verticalAlignment = Alignment.CenterVertically) {
        Ico(iconOf(device), 15.dp, paint.button)
        Words((if (core.now.playing) tr("Играет на: ", "Playing on: ") else tr("Пауза на: ", "Paused on: ")) + device.name, 12, Modifier.padding(start = 7.dp), paint.button, FontWeight.Medium)
    }
}

/** `live`: it is seen; else it only waits, ready. */
@Composable fun Player(core: Core, live: Boolean, covers: () -> Boolean) {
    val now = core.now
    val track = now.track ?: return
    val time = rememberClock(now.playing && live)
    val view = rememberView(core)
    val verses = core.lyricsOpen && !track.episode // an episode has no words, and no button to leave them
    val may = core.settings.ring == true && mayListen(LocalContext.current); val hears = may && now.playing && live && core.away == null; val light = core.settings.around != Around.None && !verses
    LifecycleStartEffect(hears, light) { if (hears) core.pulse.start(light); onStopOrDispose { core.pulse.stop(); core.keepHeard() } }
    AnimatedVisibility(verses, enter = fadeIn(tween(400)), exit = fadeOut(tween(350))) { Backdrop(track.coverLarge.ifEmpty { track.cover }, now.playing && live, covers) }
    Column(Modifier.fillMaxSize().systemBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Press(Icons.down, tr("Свернуть", "Close")) { core.playerOpen = false }
            val from = listUri(now.context)
            Words(core.lists[from]?.title ?: (core.cards.find { it.uri == from } ?: Card(from.takeIf { it == LIKED } ?: "")).title, 13, Modifier.weight(1f), paint.sub, FontWeight.Medium, align = TextAlign.Center)
            if (verses) Box(Modifier.size(44.dp).tap(0.9f) { core.sheet = Sheet.Under }, Alignment.Center) { Words("Аа", 16, color = if (core.settings.meaning || core.settings.reading) paint.button else paint.sub, weight = FontWeight.Bold) }
            Press(Icons.dots, tr("Ещё", "More")) { core.menu(track, listUri(now.context)) }
        }
        AnimatedContent(verses, Modifier.weight(1f).fillMaxWidth(), { fadeIn(tween(260)) togetherWith fadeOut(tween(160)) }, label = "") { open ->
            if (open) Verses(core, time) else Discs(core, view, now.playing && live, live)
        }
        Row(Modifier.fillMaxWidth().padding(24.dp, 10.dp, 14.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // the names go along with the covers
            Box(Modifier.weight(1f).clipToBounds()) { for (n in core.place - 1..core.place + 1) core.discs[n]?.let { t -> key(n) {
                Column(Modifier.fillMaxWidth().zIndex(if (n == core.place) 1f else 0f).shown { abs(n - view.at.value) < 0.99f }.graphicsLayer { val d = n - view.at.value; translationX = d * size.width * 0.45f; alpha = (1 - abs(d) * 1.7f).coerceIn(0f, 1f); compositingStrategy = CompositingStrategy.ModulateAlpha }) {
                    Words(t.name, 22, weight = FontWeight.Bold)
                    Words(t.by, 15, Modifier.tap { t.artists.firstOrNull()?.uri?.takeIf { it.startsWith("spotify:artist:") }?.let { core.go(Page.Artist(it)) } }, paint.sub)
                }
            } } }
            val liked = core.saved[track.uri] == true
            if (!track.local && !track.episode) Press(if (liked) Icons.saved else Icons.save, tr("Любимый", "Like"), 25.dp, if (liked) paint.button else paint.sub) { core.like(track) }
        }
        Progress(core, time, Modifier.padding(horizontal = 24.dp))
        Row(Modifier.fillMaxWidth().padding(16.dp, 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            if (track.episode) Jump("−15") { core.seek((core.now.position(clock()) - 15_000).coerceAtLeast(0)) }
            else Press(Icons.shuffle, tr("Перемешать", "Shuffle"), 23.dp, if (now.shuffle) paint.button else paint.sub, dot = now.shuffle) { core.shuffle() }
            Press(Icons.previous, tr("Назад", "Previous"), 30.dp, room = 56.dp) { core.previous() }
            Box(Modifier.size(70.dp).tap(0.9f) { core.playPause() }.background(paint.text, CircleShape), Alignment.Center) { Ico(if (now.playing) Icons.pause else Icons.play, 32.dp, if (paint.text.luminance() > 0.5f) Color(0xff101a28) else Color.White) }
            Press(Icons.next, tr("Дальше", "Next"), 30.dp, room = 56.dp) { core.next() }
            if (track.episode) Jump("+30") { core.seek((core.now.position(clock()) + 30_000).coerceAtMost((track.ms - 1000).coerceAtLeast(0))) }
            else Press(if (now.repeat == Repeat.One) Icons.repeat1 else Icons.repeat, tr("Повтор", "Repeat"), 23.dp, if (now.repeat != Repeat.Off) paint.button else paint.sub, dot = now.repeat != Repeat.Off) { core.repeat() }
        }
        AnimatedVisibility(core.away != null) { Where(core, Modifier.padding(top = 4.dp)) }
        AnimatedVisibility(core.mate != null) { Row(Modifier.padding(top = 4.dp).tap(0.98f) { core.alone() }, verticalAlignment = Alignment.CenterVertically) {
            Ico(Icons.person, 15.dp, paint.button)
            Words(tr("Слушаем вместе: ", "Listening together: ") + core.mateName, 12, Modifier.padding(start = 7.dp), paint.button, FontWeight.Medium)
            Ico(Icons.cross, 11.dp, paint.sub, Modifier.padding(start = 10.dp))
        } }
        Row(Modifier.fillMaxWidth().padding(16.dp, 6.dp, 16.dp, 8.dp), Arrangement.SpaceBetween) {
            if (!track.episode) Press(Icons.microphone, tr("Текст", "Lyrics"), 22.dp, if (core.lyricsOpen) paint.button else paint.sub) { core.lyricsOpen = !core.lyricsOpen }
            Press(Icons.cut, tr("Пропуск частей", "Skip parts"), 22.dp, if (core.cuts.isNotEmpty()) paint.button else paint.sub, dot = core.cuts.isNotEmpty()) { core.sheet = Sheet.Cutter }
            Press(core.away?.let(::iconOf) ?: Icons.devices, tr("Где играть", "Devices"), 22.dp, if (core.away != null) paint.button else paint.sub, dot = core.away != null) { core.loadDevices() }
            Press(Icons.queue, tr("Очередь", "Queue"), 22.dp, paint.sub) { core.loadQueue() }
        }
    }
}

/** A leap in an episode, by so many seconds. */
@Composable private fun Jump(words: String, run: () -> Unit) = Box(Modifier.size(47.dp).tap(0.9f, run = run), Alignment.Center) { Words(words, 15, color = paint.sub, weight = FontWeight.Bold) }

/** The rings of the light, from the cover outwards: how far, and how bright. */
private val FAR = floatArrayOf(0f, 0.33f, 0.67f, 1f)
private val BRIGHT = floatArrayOf(0.95f, 0.68f, 0.28f, 0f)
private const val ROUND = 128
private const val REACH = 0.38f // how far the light goes out from the edge of the cover, against its radius

/** The light as one net of triangles, from ring to ring: the graphics card blends it by itself, which costs a fraction of drawing soft layers. */
private class Net(private val bright: FloatArray) {
    val points = FloatArray(bright.size * (ROUND + 1) * 2)
    val colors = IntArray(bright.size * (ROUND + 1) * 2) // Android wants as many as there are numbers in the points
    val order = ShortArray((bright.size - 1) * ROUND * 6)
    val paint = android.graphics.Paint()
    private var last = Color.Unspecified
    fun color(new: Color) { if (new == last) return; last = new; for (ring in bright.indices) light(ring, bright[ring]) }
    fun light(ring: Int, light: Float) = colors.fill(last.copy(alpha = last.alpha * light).toArgb(), ring * (ROUND + 1), (ring + 1) * (ROUND + 1))
    fun set(ring: Int, n: Int, x: Float, y: Float) { val at = 2 * (ring * (ROUND + 1) + n); points[at] = x; points[at + 1] = y }
    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope) = scope.drawContext.canvas.nativeCanvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, points.size, points, 0, null, 0, colors, 0, order, 0, order.size, paint)
    init {
        var at = 0
        for (ring in 0 until bright.size - 1) for (n in 0 until ROUND) { val a = ring * (ROUND + 1) + n; val b = a + ROUND + 1; for (v in intArrayOf(a, a + 1, b, a + 1, b + 1, b)) order[at++] = v.toShort() }
    }
}
private val SINES = FloatArray(ROUND + 1) { sin(it / ROUND.toFloat() * 2 * PI.toFloat()) }
private val COSINES = FloatArray(ROUND + 1) { -cos(it / ROUND.toFloat() * 2 * PI.toFloat()) }

// the ring, against the radius of its outer line: the same as on the computer
private const val THIN = 0.05f
private const val THICK = 0.115f
private const val SWELL = 0.022f // with the bass
private const val COVER = 0.835f // so much of it the cover fills
private const val SHINE = 0.13f

/** The light around the round cover goes out as strongly as the music sounds, or a ring grows inwards with it. Where the phone does not let it be heard, soft waves go round instead, and they lie down in a pause. */
@Composable fun Halo(core: Core, playing: Boolean, live: Boolean, color: State<Color>, modifier: Modifier) {
    val around = core.settings.around
    if (around == Around.None) return
    val context = LocalContext.current
    val pulse = core.pulse
    // asked for once, when there is something to hear
    LaunchedEffect(playing) { if (playing && live && core.settings.ring == null) { delay(900); if (core.playerOpen && core.sheet == null) { core.listen(false); core.sheet = Sheet.Listen } } }
    val force = animateFloatAsState(if (playing) 1f else 0f, tween(if (playing) 900 else 500), label = "")
    val moves by remember { derivedStateOf { force.value > 0f } }
    val time = rememberClock(live && (playing || moves))
    val hears by remember { derivedStateOf { time.longValue; pulse.follower.let { it != null && it.silent < 3 } } }
    val heard = animateFloatAsState(if (hears) 1f else 0f, tween(600), label = "")
    val net = remember(around) { Net(if (around == Around.Glow) BRIGHT else floatArrayOf(0f, 0.95f, 0.95f, 0f, 0f)) }
    Spacer(modifier.drawBehind {
        net.color(color.value)
        val t = time.longValue % 3_600_000 / 1000f
        val sound = pulse.follower
        val hear = if (sound == null) 0f else heard.value
        val r0 = this.size.minDimension / 2
        val high = r0 * (0.05f + 0.17f * force.value)
        // before Android 10 the graphics card is not given nets
        if (android.os.Build.VERSION.SDK_INT < 29) {
            val r = r0 * (1.06f + 0.16f * force.value * if (hear > 0) sound!!.bass else 0.5f)
            if (around == Around.Ring) drawCircle(color.value, (r + r0) / 2, style = androidx.compose.ui.graphics.drawscope.Stroke(r - r0)) else drawCircle(Brush.radialGradient(r0 / r to color.value, 1f to Color.Transparent, radius = r), r)
            return@drawBehind
        }
        fun wave(a: Float) = 0.5f + 0.28f * sin(2 * a + t * 1.1f) + 0.22f * sin(3 * a - t * 1.7f + 1f) * (0.6f + 0.4f * sin(t * 0.7f)) + 0.12f * sin(5 * a + t * 2.3f)
        if (around == Around.Ring) {
            val bass = force.value * (0.35f + ((sound?.bass ?: 0f) - 0.35f) * hear)
            val whole = r0 / COVER; val line = whole * (1 + SWELL * bass)
            net.light(3, 0.4f * (0.25f + 0.75f * bass))
            for (n in 0..ROUND) {
                val a = n / ROUND.toFloat() * 2 * PI.toFloat()
                val soft = 0.5f * wave(a).coerceIn(0f, 1f)
                val strong = force.value * (soft + ((if (hear > 0) sound!!.strength(a) else 0f) - soft) * hear)
                val inner = whole * (1 - THIN - THICK * strong)
                for (ring in 0 until 5) { val r = when (ring) { 0 -> inner - 1.5f; 1 -> inner; 2 -> line; 3 -> line + 1.5f; else -> line + whole * SHINE * (0.5f + 0.5f * bass) }; net.set(ring, n, center.x + r * SINES[n], center.y + r * COSINES[n]) }
            }
        } else for (n in 0..ROUND) {
            val a = n / ROUND.toFloat() * 2 * PI.toFloat()
            var far = high * (0.35f + 0.65f * wave(a).coerceIn(0f, 1.1f) * force.value + 0.3f * (1 - force.value))
            if (hear > 0) far += (r0 * (0.03f + REACH * force.value * (0.12f * sound!!.bass + 0.8f * sound.strength(a))) - far) * hear
            for (ring in FAR.indices) { val r = r0 - 1 + far * FAR[ring]; net.set(ring, n, center.x + r * SINES[n], center.y + r * COSINES[n]) }
        }
        net.draw(this)
    })
}
fun mayListen(context: android.content.Context) = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

/** On its own, so that only these figures are built anew every second. */
@Composable private fun Passed(seconds: () -> Long, modifier: Modifier) = Words(time(seconds() * 1000), 12, modifier, paint.sub)

@Composable private fun Progress(core: Core, time: LongState, modifier: Modifier) {
    val now by rememberUpdatedState(core.now)
    val length = max(now.track?.ms ?: 1, 1)
    var drag by remember { mutableStateOf<Float?>(null) }
    val thick = animateFloatAsState(if (drag != null) 1f else 0f, spring(0.8f, 600f), label = "")
    val shown by remember { derivedStateOf { (drag?.let { (it * max(now.track?.ms ?: 1, 1)).toLong() } ?: now.position(max(time.longValue, now.at))) / 1000 } }
    val marks = remember(core.lyrics) { core.lyrics?.timed?.let(::marksOf) ?: emptyList() }
    val cuts = core.cuts
    // the chorus stands out: from the words that are sung again and how loud the song is
    val track = now.track
    LaunchedEffect(track?.uri) { if (track?.episode == false) core.findCurve() }
    val curve = core.curve
    val chorus = remember(core.lyrics, curve) { chorus(core.lyrics?.timed.orEmpty(), curve?.seconds() ?: IntArray(0)) }
    val accent = paint.button.copy(alpha = 0.75f)
    val (light, dim) = paint.text to paint.text.copy(alpha = 0.25f)
    val length0 by rememberUpdatedState(length)
    // it is only drawn again when it has moved by a part of a point
    val played by remember { derivedStateOf { now.position(max(time.longValue, now.at)) / max(length0 / 4000, 1) * max(length0 / 4000, 1) } }
    Column(modifier) {
        Spacer(Modifier.fillMaxWidth().height(28.dp).graphicsLayer()
            .pointerInput(Unit) { detectTapGestures { core.seek((it.x / size.width * length0).toLong()) } }
            .pointerInput(Unit) { detectHorizontalDragGestures({ drag = (it.x / size.width).coerceIn(0f, 1f) }, { drag?.let { core.seek((it * length0).toLong()) }; drag = null }, { drag = null }) { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) } }
            .drawBehind {
                val part = drag ?: (played.toFloat() / length).coerceIn(0f, 1f)
                val h = (4 + 3 * thick.value).dp.toPx(); val y = (size.height - h) / 2; val gap = 1.5.dp.toPx()
                val ends = listOf(0L) + marks.filter { it in 1 until length } + length
                // thicker, and what has played covers only its middle
                if (drag == null) chorus?.takeIf { it.first < length }?.let { (from, to) ->
                    val tall = h + 5.dp.toPx(); drawRoundRect(accent, Offset(size.width * from / length, (size.height - tall) / 2), Size(max(size.width * (min(to, length) - from) / length, 3.dp.toPx()), tall), CornerRadius(tall / 2))
                }
                for (i in 0 until ends.size - 1) {
                    val x0 = size.width * ends[i] / length + if (i > 0) gap else 0f; val x1 = size.width * ends[i + 1] / length - if (i < ends.size - 2) gap else 0f
                    if (x1 <= x0) continue
                    drawRoundRect(dim, Offset(x0, y), Size(x1 - x0, h), CornerRadius(h / 2))
                    val to = min(x1, size.width * part)
                    if (to > x0) drawRoundRect(light, Offset(x0, y), Size(to - x0, h), CornerRadius(h / 2))
                }
                for (c in cuts) drawRoundRect(Color(0xffff5a76), Offset(size.width * c.from / length, y), Size(size.width * (c.to - c.from) / length, h), CornerRadius(h / 2))
                drawCircle(light, (4 + 4 * thick.value).dp.toPx(), Offset(size.width * part, size.height / 2))
            })
        Row { Passed({ shown }, Modifier.weight(1f)); Words(time(length), 12, color = paint.sub) }
    }
}

/** The lyrics: the sung line is in the light, and the light runs through its words and glows around them. */
@Composable private fun Verses(core: Core, time: LongState) {
    val lyrics = core.lyrics
    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(lyrics, english) { core.underneath() }
    val fading = Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent { drawContent(); drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.1f to Color.Black, 0.86f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn) }
    when {
        lyrics == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { Waits() }
        lyrics.missing -> Box(Modifier.fillMaxSize(), Alignment.Center) { Words(tr("Текста этого трека пока нет", "There are no lyrics for this song yet"), 17, Modifier.padding(32.dp), paint.sub, align = TextAlign.Center, lines = 3) }
        lyrics.timed.isEmpty() -> LazyColumn(fading, contentPadding = PaddingValues(24.dp, 40.dp, 24.dp, 80.dp)) { items(lyrics.plain.size) { Column { Words(lyrics.plain[it].ifBlank { " " }, 20, Modifier.padding(vertical = 5.dp), weight = FontWeight.SemiBold, lines = 6); core.under[lyrics.plain[it].trim()]?.let { u -> Words(u, 15, Modifier.padding(bottom = 6.dp), paint.sub, lines = 6) } } } }
        else -> BoxWithConstraints(fading) {
            val now by rememberUpdatedState(core.now)
            val lines = lyrics.timed
            val current by remember(lyrics) { derivedStateOf { currentLine(lines, now.position(max(time.longValue, now.at))) } }
            val state = rememberLazyListState((current - 1).coerceAtLeast(0))
            val touched by state.interactionSource.collectIsDraggedAsState()
            var free by remember { mutableStateOf(false) }
            LaunchedEffect(touched) { if (touched) free = true else if (free) { delay(3000); free = false } }
            LaunchedEffect(current, free, lyrics) {
                if (free || current < 0) return@LaunchedEffect
                val seen = state.layoutInfo.visibleItemsInfo.find { it.index == current }
                val rest = (state.layoutInfo.viewportSize.height * 0.3f)
                if (seen != null) state.animateScrollBy(seen.offset + state.layoutInfo.beforeContentPadding - rest, spring(1f, 90f)) else state.animateScrollToItem(current, (-rest).toInt() + state.layoutInfo.beforeContentPadding)
            }
            LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(24.dp, 60.dp, 24.dp, maxHeight * 0.65f)) {
                items(lines.size) { n -> Column {
                    Verse(lines[n], n == current, abs(n - current), free, { now.position(max(time.longValue, now.at)) }) { core.seek(lines[n].from); free = false }
                    if (lines[n].words.isNotEmpty()) core.under[lines[n].text.trim()]?.let { u -> Words(u, 16, Modifier.padding(bottom = 6.dp).graphicsLayer { alpha = if (n == current) 0.85f else 0.45f }, lines = 6) }
                } }
            }
        }
    }
}

@Composable private fun Verse(line: Line, lit: Boolean, away: Int, free: Boolean, ms: () -> Long, press: () -> Unit) {
    val light = paint.text
    val dim = animateFloatAsState(if (lit) 0.45f else if (free) 0.55f else (0.45f - 0.05f * (away - 1)).coerceAtLeast(0.2f), tween(350), label = "")
    val shine = animateFloatAsState(if (lit) 1f else 0f, tween(if (lit) 180 else 450), label = "")
    val size = animateFloatAsState(if (lit) 1f else 0.96f, spring(0.8f, 200f), label = "")
    val shape = Modifier.fillMaxWidth().padding(vertical = 9.dp).tap(0.98f, run = press).graphicsLayer { transformOrigin = TransformOrigin(0f, 0.5f); scaleX = size.value; scaleY = size.value }
    if (line.words.isEmpty()) return Spacer(shape.height(26.dp).drawBehind {
        val part = ((ms() - line.from).toFloat() / max(line.to - line.from, 1)).coerceIn(0f, 1f)
        for (n in 0..2) drawCircle(light, 5.dp.toPx(), Offset((7 + 18 * n).dp.toPx(), this.size.height / 2), alpha = dim.value + (1 - dim.value) * shine.value * (part * 3 - n).coerceIn(0f, 1f))
    })
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    val layer = remember { androidx.compose.ui.graphics.Paint() }
    // where every word begins and ends among the letters
    val ends = remember(line) { var at = 0; line.words.map { at += it.text.length; at } }
    BasicText(line.text, shape.drawWithContent {
        val text = layout[0] ?: return@drawWithContent
        drawText(text, light, alpha = dim.value, shadow = Shadow.None) // the brush would keep the last glow
        if (shine.value <= 0.01f) return@drawWithContent
        if (line.words.size == 1) return@drawWithContent drawText(text, light, alpha = shine.value, shadow = Shadow(light.copy(alpha = 0.6f * shine.value), Offset.Zero, 10.dp.toPx()))
        val at = ms(); val soft = 14.dp.toPx()
        for (row in 0 until text.lineCount) {
            val first = text.getLineStart(row); val last = text.getLineEnd(row, true)
            // how far the light has come in this row
            var x = -soft
            for (n in line.words.indices) {
                val begin = max(if (n == 0) 0 else ends[n - 1], first); val end = min(ends[n], last)
                if (begin >= end) continue
                val whole = line.words[n].text.length; val from = if (n == 0) 0 else ends[n - 1]
                val part = ((sung(line, n, at) * whole - (begin - from)) / (end - begin)).coerceIn(0f, 1f)
                if (part <= 0f) break
                val x0 = text.getHorizontalPosition(begin, true); val x1 = if (end == last) text.getLineRight(row) else text.getHorizontalPosition(end, true)
                x = x0 + (x1 - x0) * part + if (end == last && part >= 1f) soft else 0f
                if (part < 1f) break
            }
            if (x <= -soft) continue
            // the glow goes with the light and stays behind it for a while
            val room = 12.dp.toPx(); val from = x - 170.dp.toPx(); val to = x + 15.dp.toPx(); val top = text.getLineTop(row) - room; val high = text.getLineBottom(row) + room - top
            drawContext.canvas.saveLayer(Rect(max(from, -room), top, to, top + high), layer)
            clipRect(from, top, to, top + high) { drawText(text, light, shadow = Shadow(light, Offset.Zero, 10.dp.toPx())) }
            drawRect(Brush.horizontalGradient(0f to Color.Transparent, 0.5f to light.copy(alpha = 0.24f), 0.72f to light.copy(alpha = 0.48f), 0.87f to light.copy(alpha = 0.48f), 1f to Color.Transparent, startX = from, endX = to), Offset(from - 2, top - 2), Size(to - from + 4, high + 4), alpha = shine.value, blendMode = BlendMode.DstIn)
            drawRect(Brush.verticalGradient(0f to Color.Transparent, room / high to light, 1 - room / high to light, 1f to Color.Transparent, startY = top, endY = top + high), Offset(from - 2, top - 2), Size(to - from + 4, high + 4), blendMode = BlendMode.DstIn) // the glow of the rows beside it ends softly too
            drawContext.canvas.restore()
            clipRect(-soft, text.getLineTop(row), x + soft, text.getLineBottom(row)) { drawText(text, Brush.horizontalGradient(listOf(light, light.copy(alpha = 0f)), x - soft, x + soft), alpha = shine.value, shadow = Shadow.None) }
        }
    }, TextStyle(color = light, fontSize = 27.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold), onTextLayout = { layout[0] = it })
}
