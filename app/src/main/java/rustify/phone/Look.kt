package rustify.phone

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage

/** The colours of the chosen theme, which flow from one to the other. */
@Stable class Paint(top: State<Color>, bottom: State<Color>, text: State<Color>, sub: State<Color>, button: State<Color>, card: State<Color>, row: State<Color>) {
    val top by top; val bottom by bottom; val text by text; val sub by sub; val button by button; val card by card; val row by row
    val onButton get() = if (button.luminance() > 0.4f) Color(0xff152238) else Color.White
}
val LocalPaint = staticCompositionLocalOf<Paint> { error("no colours") }
val paint @Composable get() = LocalPaint.current

@Composable fun paintOf(theme: Theme): Paint {
    @Composable fun flow(c: Int) = animateColorAsState(Color(0xff000000 or c.toLong()), tween(500), label = "")
    val all = listOf(flow(theme.skyTop), flow(theme.skyBottom), flow(theme.text), flow(theme.subtext), flow(theme.button), flow(theme.card), flow(theme.row))
    return remember { Paint(all[0], all[1], all[2], all[3], all[4], all[5], all[6]) }
}

@Composable fun Words(text: String, size: Int = 15, modifier: Modifier = Modifier, color: Color = paint.text, weight: FontWeight = FontWeight.Normal, lines: Int = 1, align: TextAlign = TextAlign.Start) =
    BasicText(text, modifier, TextStyle(color = color, fontSize = size.sp, fontWeight = weight, textAlign = align, lineHeight = (size * 1.28f).sp), maxLines = lines, overflow = TextOverflow.Ellipsis)
@Composable fun Head(text: String, modifier: Modifier = Modifier) = Words(text, 21, modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 10.dp), weight = FontWeight.Bold)

/** Something to press: it gives way a little under the finger. */
@Composable fun Modifier.tap(give: Float = 0.96f, long: (() -> Unit)? = null, run: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val by = animateFloatAsState(if (pressed) 1f else 0f, if (pressed) tween(70) else spring(0.6f, 500f), label = "")
    val hand = LocalHapticFeedback.current
    return graphicsLayer { val s = 1 - (1 - give) * by.value; scaleX = s; scaleY = s; alpha = 1 - 0.25f * by.value.coerceIn(0f, 1f) }
        .combinedClickable(touch, null, role = Role.Button, onLongClick = long?.let { { hand.performHapticFeedback(HapticFeedbackType.LongPress); it() } }, onClick = run)
}

/** The icons are drawn once and then only stamped: a list has one in every row. */
private val stamps = HashMap<Pair<ImageVector, Int>, ImageBitmap>()
private fun stamp(icon: ImageVector, side: Int) = stamps.getOrPut(icon to side) {
    ImageBitmap(side, side).also { picture ->
        val canvas = Canvas(picture); val brush = Paint().apply { color = Color.White }
        fun draw(group: VectorGroup) { canvas.save(); canvas.translate(group.translationX, group.translationY); for (node in group) when (node) { is VectorGroup -> draw(node); is VectorPath -> canvas.drawPath(node.pathData.toPath().apply { fillType = node.pathFillType }, brush) }; canvas.restore() }
        canvas.scale(side / icon.viewportWidth, side / icon.viewportHeight); draw(icon.root)
    }
}
@Composable fun Ico(icon: ImageVector, size: Dp = 24.dp, color: Color = paint.text, modifier: Modifier = Modifier) {
    val side = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    val picture = remember(icon, side) { stamp(icon, side) }
    val tint = remember(color) { ColorFilter.tint(color) }
    Spacer(modifier.size(size).drawBehind { drawImage(picture, colorFilter = tint) })
}
/** An icon with room for a finger around it. */
@Composable fun Press(icon: ImageVector, words: String, size: Dp = 24.dp, color: Color = paint.text, room: Dp = 48.dp, dot: Boolean = false, run: () -> Unit) =
    Box(Modifier.size(room).tap(0.85f, run = run).semantics { contentDescription = words }, Alignment.Center) { Ico(icon, size, color); if (dot) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp).size(4.dp).background(color, CircleShape)) }
@Composable fun Pill(words: String, modifier: Modifier = Modifier, strong: Boolean = false, icon: ImageVector? = null, run: () -> Unit) =
    Row(modifier.tap(run = run).background(if (strong) paint.button else paint.card.copy(alpha = 0.85f), CircleShape).padding(horizontal = 18.dp, vertical = 11.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        val color = if (strong) paint.onButton else paint.text
        if (icon != null) Ico(icon, 18.dp, color)
        Words(words, 14, color = color, weight = FontWeight.SemiBold)
    }

@Composable fun Cover(url: String, size: Dp, modifier: Modifier = Modifier, round: Boolean = false, corner: Dp = 6.dp, icon: ImageVector = Icons.note) {
    val shape = if (round) CircleShape else RoundedCornerShape(corner)
    Box(modifier.size(size).clip(shape).background(paint.card), Alignment.Center) {
        if (url.isEmpty()) Ico(icon, size * 0.42f, paint.sub) else AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}
/** The picture of a list; the liked songs have a heart. */
@Composable fun CardCover(card: Card, size: Dp, modifier: Modifier = Modifier, corner: Dp = 6.dp) {
    if (card.uri == MINE && card.cover.isEmpty()) Box(modifier.size(size).clip(RoundedCornerShape(corner)).background(Brush.linearGradient(listOf(Color(0xff0f4c4a), Color(0xff3f8fa8)))), Alignment.Center) { Ico(Icons.phone, size * 0.42f, Color.White) }
    else if (card.uri == LIKED || card.uri == NEW) Box(modifier.size(size).clip(RoundedCornerShape(corner)).background(if (card.uri == LIKED) Brush.linearGradient(listOf(Color(0xff4a2fc4), Color(0xffb9d8cf))) else Brush.linearGradient(listOf(Color(0xff0d3b5e), Color(0xff8a4fd0)))), Alignment.Center) { Ico(if (card.uri == LIKED) Icons.heart else Icons.plus, size * 0.42f, Color.White) }
    else Cover(card.cover, size, modifier, card.round, corner, if (card.round) Icons.artist else Icons.note)
}

@Composable fun Field(value: String, change: (String) -> Unit, hint: String, modifier: Modifier = Modifier, icon: ImageVector? = null, eager: Boolean = false, done: () -> Unit = {}) {
    val focus = remember { FocusRequester() }
    if (eager) LaunchedEffect(Unit) { focus.requestFocus() }
    Row(modifier.background(paint.card.copy(alpha = 0.9f), CircleShape).padding(start = 16.dp, end = 6.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Ico(icon, 20.dp, paint.sub); Spacer(Modifier.width(10.dp)) }
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Words(hint, 15, color = paint.sub)
            BasicTextField(value, change, Modifier.fillMaxWidth().focusRequester(focus), textStyle = TextStyle(color = paint.text, fontSize = 15.sp), singleLine = true, cursorBrush = SolidColor(paint.button), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() })
        }
        if (value.isNotEmpty()) Press(Icons.cross, tr("Стереть", "Clear"), 18.dp, paint.sub, 40.dp) { change("") } else Spacer(Modifier.width(10.dp))
    }
}

@Composable fun Toggle(on: Boolean, words: String, below: String = "", change: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().tap(0.98f) { change(!on) }.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) { Words(words, 15, lines = 2); if (below.isNotEmpty()) Words(below, 13, color = paint.sub, lines = 3) }
    val at = animateFloatAsState(if (on) 1f else 0f, spring(0.75f, 500f), label = "")
    val (off, lit, knob) = Triple(paint.sub.copy(alpha = 0.35f), paint.button, paint.onButton)
    Canvas(Modifier.size(46.dp, 26.dp)) {
        drawRoundRect(lerp(off, lit, at.value.coerceIn(0f, 1f)), cornerRadius = CornerRadius(size.height / 2))
        drawCircle(lerp(Color.White, knob, at.value.coerceIn(0f, 1f)), size.height / 2 - 4.dp.toPx(), Offset(size.height / 2 + (size.width - size.height) * at.value, size.height / 2))
    }
}

/** Three quiet dots while something is on its way. */
@Composable fun Waits(modifier: Modifier = Modifier) {
    val time by rememberInfiniteTransition(label = "").animateFloat(0f, 3f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "")
    val color = paint.sub
    Canvas(modifier.size(44.dp, 12.dp)) { for (n in 0..2) drawCircle(color, 4.dp.toPx(), Offset(size.width * (n + 0.5f) / 3, size.height / 2), alpha = 0.25f + 0.75f * (1 - kotlin.math.abs((time - n + 3) % 3 - 0.5f).coerceAtMost(1f))) }
}

/** The clock of the song for drawing: it only runs while it is looked at and something plays. */
@Composable fun rememberClock(run: Boolean): LongState {
    val time = remember { mutableLongStateOf(clock()) }
    // sixty times a second is enough, also on a screen that shows twice as many pictures
    LaunchedEffect(run) { var last = 0L; time.longValue = clock(); while (run) withFrameNanos { if (it - last > 15_000_000) { last = it; time.longValue = clock() } } }
    return time
}

/** The starry sky behind everything. */
@Composable fun SkyView(still: Boolean, starry: Boolean, hidden: Boolean, snow: Boolean) {
    val paint = paint
    val time = remember { mutableLongStateOf(wall()) }
    LaunchedEffect(still, starry, hidden, snow) { var last = 0L; while (!still && (starry || snow) && !hidden) withFrameNanos { if (it - last > 15_000_000) { last = it; time.longValue = wall() } } }
    class Star(val x: Float, val y: Float, val size: Float, val light: Float, val group: Int)
    // a layer of its own: what moves in the sky does not make the page be drawn again
    Spacer(Modifier.fillMaxSize().shown { !hidden }.graphicsLayer().drawBehind { drawRect(Brush.verticalGradient(listOf(paint.top, paint.bottom))) }.then(if (!starry && !snow) Modifier else Modifier.drawWithCache {
        val dp = density
        val (w, h) = size.width / dp to size.height / dp
        val stars = List(if (starry) (w * h / 4000).toInt() else 0) { i -> val r = { j: Int -> chance(9, i.toLong(), j.toLong()).toFloat() }; Star(r(0) * size.width, r(1) * size.height, if (r(2) < 0.5f) 0.6f * dp else dp, 0.5f + r(3) / 2, if (r(4) < 0.2f) (r(5) * 4).toInt() else -1) }
        val glow = Brush.radialGradient(0f to Color.White.copy(alpha = 0.55f), 0.35f to Color.White.copy(alpha = 0.22f), 1f to Color.Transparent, center = Offset.Zero, radius = 13 * dp)
        val head = Brush.radialGradient(0f to Color.White.copy(alpha = 0.5f), 0.4f to Color.White.copy(alpha = 0.16f), 1f to Color.Transparent, center = Offset.Zero, radius = 14 * dp)
        val long = 150 * dp
        val tail = Brush.linearGradient(listOf(Color.White.copy(alpha = 0.75f), Color.Transparent), Offset.Zero, Offset(long, -long))
        val at = FloatArray(3)
        // the stars that stand still go to the graphics card in a few handfuls, not one by one
        val still0 = stars.groupBy { it.size to (it.light * 8).toInt() }.map { (kind, all) -> Triple(all.map { Offset(it.x, it.y) }, kind.first * 2, (kind.second + 0.5f) / 8) }
        val flakes = if (snow && !still) List((w * h / 10000).toInt().coerceAtMost(400)) { Flake(it.toLong()) } else emptyList()
        val shining = stars.filter { it.group >= 0 }
        onDrawBehind {
            val now = time.longValue
            for (s in shining) { val light = twinkle(s.group, now) * s.light; if (light > 0.02f) translate(s.x, s.y) { drawCircle(glow, 13 * dp, Offset.Zero, alpha = light) } }
            for ((where, wide, light) in still0) drawPoints(where, PointMode.Points, Color.White, wide, StrokeCap.Round, alpha = light)
            if (snow) for (flake in flakes) {
                val seconds = now / 1000.0
                val x = flake.x * size.width + flake.far * dp * kotlin.math.sin(2 * Math.PI * (seconds / flake.sway + flake.phase))
                val y = (seconds / flake.period + flake.phase) % 1 * (size.height + 24 * dp) - 12 * dp
                drawCircle(Color.White, flake.radius * dp, Offset(x.toFloat(), y.toFloat()), alpha = flake.light)
            } else if (!still) for (i in 0 until SHOOTING) {
                shooting(i, now, size.width, size.height, at)
                if (at[0] < -long || at[0] > size.width) continue
                translate(at[0], at[1]) { drawLine(tail, Offset.Zero, Offset(long, -long), 1.2f * dp, alpha = at[2]); drawCircle(head, 14 * dp, Offset.Zero, alpha = at[2]); drawCircle(Color.White, 1.8f * dp, Offset.Zero, alpha = at[2]) }
            }
        }
    }))
}
