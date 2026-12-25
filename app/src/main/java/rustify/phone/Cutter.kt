package rustify.phone

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*

private val RED = Color(0xffff5c7a)

/** Chooses the part of the song that is left out, like the window on the computer: the picture of the music with two ends that can be pulled, and below it the narrow one of the whole song. */
@Composable fun CutSheet(core: Core) {
    val track = core.now.track ?: return
    val length = max(track.ms, 1000)
    val guessed = remember(core.lyrics) { core.lyrics?.timed?.let(::marksOf) ?: emptyList() }
    val curve = core.curve
    val marks = curve?.marks?.ifEmpty { null } ?: guessed
    var old by remember(track.uri) { mutableStateOf<Cut?>(null) }
    var cut by remember(track.uri) { mutableStateOf(partAt(marks, length, core.now.position(clock()))) }
    var end by remember(track.uri) { mutableStateOf(true) }
    var goal by remember(track.uri) { mutableStateOf(Span(0f, length.toFloat())) }
    var view by remember(track.uri) { mutableStateOf(goal) }
    var touched by remember(track.uri) { mutableStateOf(false) }
    LaunchedEffect(track.uri) { core.findCurve(); core.choosing() }
    LaunchedEffect(curve) { if (curve != null && !touched) cut = partAt(marks, length, core.now.position(clock())) }
    // it glides to what was asked for; under the fingers it is there at once
    LaunchedEffect(goal) { var last = 0L; while (view != goal) withFrameNanos { at ->
        val by = 1 - exp(-(if (last == 0L) 0.008f else (at - last) / 1e9f) / 0.09f); last = at
        val next = Span(view.from + (goal.from - view.from) * by, view.to + (goal.to - view.to) * by)
        view = if (abs(next.from - goal.from) + abs(next.to - goal.to) < goal.wide / 1000) goal else next
    } }
    val time = rememberClock(core.now.playing)
    val now by rememberUpdatedState(core.now); val marksNow by rememberUpdatedState(marks); val drawn by rememberUpdatedState(curve ?: core.partly)
    fun jump(new: Span) { goal = new; view = new }
    fun choose(from: Long, to: Long) { touched = true; cut = Cut(from.coerceIn(0, length - SHORTEST), to.coerceIn(SHORTEST, length)) }
    fun move(isEnd: Boolean, ms: Long) { end = isEnd; if (isEnd) choose(cut.from, max(ms, cut.from + SHORTEST)) else choose(min(ms, cut.to - SHORTEST), cut.to) }
    fun nudge(by: Long) { move(end, (if (end) cut.to else cut.from) + by); val at = if (end) cut.to else cut.from; if (!goal.has(at)) goal = goal.look(at, length) }
    val text = paint.text
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Words(tr("Пропускать этот кусок", "Skip this part"), 20, weight = FontWeight.Bold)
        Words(tr("Тяни за края. Два пальца приближают, касание включает с этого места, двойное берёт целую часть песни", "Drag the edges. Two fingers zoom, a tap plays from there, a double tap takes a whole part of the song"), 13, Modifier.padding(top = 4.dp, bottom = 12.dp), paint.sub, lines = 3)
        Spacer(Modifier.fillMaxWidth().height(128.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.25f)).pointerInput(track.uri) {
            val slop = viewConfiguration.touchSlop
            var tapped = 0L; var where = 0f
            awaitEachGesture {
                val down = awaitFirstDown(); down.consume()
                fun part(x: Float) = x / size.width
                fun at(x: Float) = snap(marksNow, length, view.at(part(x)), (view.wide * 6.dp.toPx() / size.width).toLong())
                fun far(ms: Long) = abs(view.part(ms.toFloat()) * size.width - down.position.x)
                val near = min(far(cut.from), far(cut.to)) < 26.dp.toPx()
                val held = if (far(cut.to) == far(cut.from)) end else far(cut.to) < far(cut.from)
                val first = view.at(part(down.position.x))
                var moved = false; var two = false
                if (near) end = held
                while (true) {
                    val event = awaitPointerEvent(); val fingers = event.changes.filter { it.pressed }
                    event.changes.forEach { it.consume() }
                    if (fingers.isEmpty()) break
                    if (fingers.size > 1) {
                        two = true
                        val by = event.calculateZoom(); val before = event.calculateCentroid(false); val after = event.calculateCentroid(true)
                        if (before.isSpecified && after.isSpecified) jump(view.zoom(by, part(before.x), length, part(after.x)))
                    } else if (!two) {
                        val x = fingers[0].position.x
                        if (!moved && abs(x - down.position.x) > slop) moved = true
                        // the end stays as far from the finger as it was taken
                        if (moved) if (near) move(held, at(x)) else { val ms = at(x); end = ms >= first; choose(min(first, ms), max(first, ms).coerceAtLeast(min(first, ms) + SHORTEST)) }
                    }
                }
                if (moved || two) return@awaitEachGesture
                val again = down.uptimeMillis - tapped < 320 && abs(down.position.x - where) < 30.dp.toPx()
                tapped = if (again) 0 else down.uptimeMillis; where = down.position.x
                val other = core.cuts.find { first in it.from until it.to && it != old }
                if (again) { partAt(marksNow, length, first).let { choose(it.from, it.to) }; end = true }
                else if (other != null) { old = other; choose(other.from, other.to) }
                else { core.seek(first); if (!core.now.playing) core.playPause() }
            }
        }.drawBehind {
            fun x(ms: Float) = size.width * view.part(ms)
            val middle = size.height / 2
            for (c in core.cuts) if (c != old) drawRect(RED.copy(alpha = 0.2f), Offset(x(c.from.toFloat()), 0f), Size(x(c.to.toFloat()) - x(c.from.toFloat()), size.height))
            drawRect(RED.copy(alpha = 0.3f), Offset(x(cut.from.toFloat()), 0f), Size(x(cut.to.toFloat()) - x(cut.from.toFloat()), size.height))
            // the columns stand at their moments of the song: they move apart when it comes nearer, and new ones grow between them
            val least = 4.dp.toPx(); val step = 2f.pow(ceil(log2(least * view.wide / size.width))).coerceAtLeast(1f)
            val grown = ((step / view.wide * size.width / least - 1).coerceIn(0f, 1f)).let { it * it * (3 - 2 * it) }
            val at = now.position(max(time.longValue, now.at)).toFloat(); val thick = 2.dp.toPx(); val most = size.height - 18.dp.toPx()
            fun column(ms: Float, level: Float, grown: Float) {
                if (grown <= 0.02f || ms >= length) return
                val high = 3.dp.toPx() + most * level * level
                val color = if (ms >= cut.from && ms < cut.to) RED else text.copy(alpha = if (ms <= at) 0.95f else 0.45f)
                drawRoundRect(color.copy(alpha = color.alpha * grown), Offset(x(ms) + 1, middle - high / 2), Size(thick, high), CornerRadius(thick / 2))
            }
            var ms = floor(view.from / step) * step
            while (ms < min(view.to, length.toFloat())) {
                val first = drawn?.level(ms, ms + step / 2) ?: 0f; val second = drawn?.level(ms + step / 2, ms + step) ?: 0f; val both = max(first, second)
                column(ms, both + (first - both) * grown, 1f); column(ms + step / 2, second * grown, grown)
                ms += step
            }
            for (m in marksNow) if (view.has(m)) drawRect(text.copy(alpha = 0.4f), Offset(x(m.toFloat()), 0f), Size(1.dp.toPx(), size.height))
            if (view.has(at.toLong())) drawRect(text, Offset(x(at) - 1, 0f), Size(1.5.dp.toPx(), size.height))
            for ((e, lit) in listOf(cut.from to !end, cut.to to end)) if (view.has(e)) {
                val place = x(e.toFloat()).coerceIn(4.dp.toPx(), size.width - 4.dp.toPx())
                drawRect(RED, Offset(place - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
                drawRoundRect(if (lit) Color.White else RED, Offset(place - 4.dp.toPx(), middle - 16.dp.toPx()), Size(8.dp.toPx(), 32.dp.toPx()), CornerRadius(4.dp.toPx()))
            }
        })
        // the whole song: the frame is what the picture shows
        Spacer(Modifier.fillMaxWidth().height(30.dp).pointerInput(track.uri) {
            awaitEachGesture {
                val down = awaitFirstDown(); down.consume()
                fun look(x: Float) = jump(goal.look((x / size.width * length).toLong(), length))
                look(down.position.x); drag(down.id) { look(it.position.x); it.consume() }
            }
        }.drawBehind {
            val high = 10.dp.toPx(); val top = (size.height - high) / 2; val round = CornerRadius(high / 2)
            fun x(ms: Float) = size.width * ms / length
            drawRoundRect(Color.Black.copy(alpha = 0.25f), Offset(0f, top), Size(size.width, high), round)
            drawRect(RED, Offset(x(cut.from.toFloat()), top + 3.dp.toPx()), Size(max(x((cut.to - cut.from).toFloat()), 2f), high - 6.dp.toPx()))
            val frame = Size(max(x(view.wide), 8.dp.toPx()), high); val from = Offset(x(view.from).coerceAtMost(size.width - frame.width), top)
            drawRoundRect(text.copy(alpha = 0.16f), from, frame, round); drawRoundRect(text.copy(alpha = 0.5f), from, frame, round, androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        })
        if (curve == null) {
            val context = androidx.compose.ui.platform.LocalContext.current; val may = core.settings.ring == true && mayListen(context)
            Words(if (core.drawing) tr("Рисую музыку…", "Drawing the music…") else if (core.away != null) tr("Телефон рисует музыку, когда она играет на нём самом", "The phone draws the music when it plays on the phone itself")
                else if (may) tr("Рисунок растёт, пока трек играет, и запоминается", "The picture grows while the track plays, and stays") else tr("Телефон может рисовать музыку сам, пока она играет", "The phone can draw the music itself while it plays"), 12, Modifier.padding(bottom = 6.dp), paint.sub, lines = 2)
            if (!may && !core.drawing && core.away == null) Pill(tr("Включить", "Turn on"), Modifier.padding(bottom = 8.dp)) { if (mayListen(context)) core.listen(true) else core.sheet = Sheet.Listen }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            for ((isEnd, name) in listOf(false to tr("Начало", "Start"), true to tr("Конец", "End"))) {
                val ms = if (isEnd) cut.to else cut.from
                Column(Modifier.weight(1f).tap(0.97f) { end = isEnd; goal = goal.near(ms, length) }.background(text.copy(alpha = 0.08f), RoundedCornerShape(14.dp)).border(1.dp, if (end == isEnd) RED else Color.Transparent, RoundedCornerShape(14.dp)).padding(14.dp, 8.dp)) { Words(name, 12, color = paint.sub); Words(exact(ms), 17, weight = FontWeight.SemiBold) }
            }
        }
        val step = goal.step
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Pill("−$step " + tr("мс", "ms"), Modifier.weight(1f)) { nudge(-step) }
            Pill(tr("Здесь", "Here"), Modifier.weight(1f)) { move(end, core.now.position(clock())) }
            Pill("+$step " + tr("мс", "ms"), Modifier.weight(1f)) { nudge(step) }
        }
        Words(((cut.to - cut.from) / 1000.0).let { tr("Пропустится %.3f с".format(java.util.Locale.ROOT, it).replace('.', ','), "%.3f s skipped".format(java.util.Locale.ROOT, it)) }, 13, Modifier.padding(top = 10.dp), paint.sub)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            Pill(tr("Послушать стык", "Preview"), Modifier.weight(1.25f), icon = Icons.play) { core.tryCut(cut, old) }
            Pill(tr("Сохранить", "Save"), Modifier.weight(1f), true) { core.sheet = null; core.keepCuts(added(core.cuts.filter { it != old }, cut), cut); core.say(tr("Готово, эта часть играть не будет", "Done, this part won't play")) }
        }
        if (core.cuts.isNotEmpty()) Words(tr("Уже пропускаются", "Skipped already"), 14, Modifier.padding(top = 16.dp, bottom = 4.dp), paint.sub)
        core.cuts.forEach { c -> Row(Modifier.fillMaxWidth().tap(0.98f) { old = c; choose(c.from, c.to) }, verticalAlignment = Alignment.CenterVertically) { Words("${exact(c.from)} – ${exact(c.to)}", 16, Modifier.weight(1f), if (c == old) paint.button else paint.text); Press(Icons.trash, tr("Вернуть", "Bring back"), 20.dp, paint.sub) { if (old == c) old = null; core.keepCuts(core.cuts - c) } } }
    }
}
