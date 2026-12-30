package rustify.phone

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.*
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

/** Which place of the row of songs is in the middle: between two whole numbers one song goes and the next one comes. */
@Stable class View(start: Int) { val at = Animatable(start.toFloat()); var step = 1f }
private val GLIDE = spring<Float>(0.88f, 240f, 0.001f)

@Composable fun rememberView(core: Core): View {
    val view = remember { View(core.place) }
    LaunchedEffect(core.place) { val to = core.place.toFloat(); if (abs(view.at.value - to) > 1.6f) view.at.snapTo(to - sign(to - view.at.value)); view.at.animateTo(to, GLIDE) }
    return view
}

/** The row goes along with the finger; a stroke to the side takes the next or the previous song. */
@Composable fun Modifier.strokes(core: Core, view: View): Modifier {
    val scope = rememberCoroutineScope()
    return draggable(rememberDraggableState { by ->
        val way = view.at.value - core.place - by / view.step
        // where nothing is known to come, the row gives way only a little
        val give = if (core.discs[core.place + sign(way).toInt()] == null) 0.35f else 1f
        scope.launch { view.at.snapTo((view.at.value - by / view.step * give).coerceIn(core.place - 1f, core.place + 1f)) }
    }, Orientation.Horizontal, onDragStopped = { speed ->
        val gone = view.at.value - core.place; val fast = -speed / view.step
        if (abs(gone) > 0.3f || abs(fast) > 1.2f && fast * gone > 0) { if (gone > 0) core.next() else core.before() }
        view.at.animateTo(core.place.toFloat(), GLIDE, fast.coerceIn(-12f, 12f))
    })
}

/** The round covers: the song that plays, with the light around it, and halves of those beside it. */
@Composable fun Discs(core: Core, view: View, playing: Boolean, live: Boolean) = BoxWithConstraints(Modifier.fillMaxSize().strokes(core, view), Alignment.Center) {
    val size = min(maxWidth.value * 0.66f, maxHeight.value * 0.8f).dp
    val step = with(LocalDensity.current) { (maxWidth / 2).toPx() }
    SideEffect { view.step = step }
    val shade = paint.top
    val track = core.discs[core.place]
    val color = animateColorAsState(rememberLight(if (live) track?.run { cover.ifEmpty { coverLarge } }.orEmpty() else ""), tween(600), label = "")
    Halo(core, playing, live, color, Modifier.size(size).graphicsLayer { val d = core.place - view.at.value; translationX = d * step; alpha = (1 - 1.8f * abs(d)).coerceIn(0f, 1f); compositingStrategy = CompositingStrategy.ModulateAlpha })
    // the pictures are only loaded when they are looked at for the first time
    var seen by remember { mutableStateOf(false) }
    if (live) SideEffect { seen = true }
    for (n in core.place - 2..core.place + 2) core.discs[n]?.let { t -> key(n) {
        val middle = n == core.place
        Box(Modifier.zIndex(if (middle) 1f else 0f).size(size).shown { abs(n - view.at.value) < 1.7f }.graphicsLayer {
            val d = n - view.at.value; val far = abs(d)
            translationX = d * step
            val s = 1 - 0.5f * far.coerceAtMost(1f); scaleX = s; scaleY = s
            alpha = (1 - 1.5f * (far - 1)).coerceIn(0f, 1f)
            compositingStrategy = CompositingStrategy.ModulateAlpha
            shape = CircleShape; clip = true
        }.drawWithContent { drawContent(); val far = abs(n - view.at.value).coerceAtMost(1f); if (far > 0.001f) drawRect(shade, alpha = 0.5f * far) }.background(paint.card).tap(if (middle) 0.97f else 0.9f) { if (middle) core.lyricsOpen = true else if (n > core.place) core.next() else core.before() }, Alignment.Center) {
            val url = large(t.coverLarge.ifEmpty { t.cover })
            if (url.isEmpty()) Ico(Icons.note, size * 0.3f, paint.sub) else if (seen) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    } }
}

private val lights = object : LinkedHashMap<String, Color>(64, 0.75f, true) { override fun removeEldestEntry(eldest: Map.Entry<String, Color>?) = size > 200 }
/** The colour of the light around a cover; until it is known the last one stays. */
@Composable private fun rememberLight(url: String): Color {
    val context = LocalContext.current.applicationContext
    var light by remember { mutableStateOf(Color.White) }
    LaunchedEffect(url) { if (url.isNotEmpty()) light = lights[url] ?: lightOf(context, url)?.also { lights[url] = it } ?: return@LaunchedEffect }
    return light
}
private suspend fun lightOf(context: Context, url: String): Color? {
    val picture = (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(64).allowHardware(false).build()) as? SuccessResult)?.image ?: return null
    return withContext(Dispatchers.Default) { val b = picture.toBitmap(); val side = min(b.width, b.height); val pixels = IntArray(side * side); b.getPixels(pixels, 0, side, 0, 0, side, side); lightOf(pixels)?.let { Color(it[0], it[1], it[2], it[3]) } }
}

/** The colour of the light around a round cover, from its square of pixels, chosen as on the computer: red, green, blue and how strong, 0 to 1.
 *  A strong hue that covers a good part of the disc gives its colour to the light; a little of it, or a pale one, leaves the light the mean colour of the cover.
 *  Around a dark cover without a clear hue it is only a haze: a bright light would look like a white border. */
fun lightOf(pixels: IntArray): FloatArray? {
    val count = 24
    val side = sqrt(pixels.size.toFloat()).toInt()
    if (side == 0) return null
    val step = max(side / 64, 1); val half = side / 2f
    val hues = Array(count) { FloatArray(5) }; val all = FloatArray(3); var seen = 0f; var bright = 0f // of a hue: red, green and blue, how much they weigh, and how much of the cover has it
    fun rise(v: Float, from: Float, to: Float): Float { val t = ((v - from) / (to - from)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }
    for (y in 0 until side step step) for (x in 0 until side step step) {
        if (hypot(x + 0.5f - half, y + 0.5f - half) > half) continue
        val p = pixels[y * side + x]
        val r = (p shr 16 and 255).toFloat(); val g = (p shr 8 and 255).toFloat(); val b = (p and 255).toFloat()
        val top = max(r, max(g, b)); val strong = top - min(r, min(g, b))
        val lit = rise(top, 16f, 48f); val dull = (r + g + b) / 3 // the tint of an almost black pixel is not seen
        all[0] += dull + (r - dull) * lit; all[1] += dull + (g - dull) * lit; all[2] += dull + (b - dull) * lit; seen++; bright += top
        if (strong < 1 || lit == 0f) continue
        val hue = if (top == r) ((g - b) / strong).mod(6f) else if (top == g) (b - r) / strong + 2 else (r - g) / strong + 4
        val sum = hues[(hue / 6 * count + 0.5f).toInt() % count] // pure red is in the middle of the first one
        val weight = strong * strong / top * lit
        sum[0] += r * weight; sum[1] += g * weight; sum[2] += b * weight; sum[3] += weight; sum[4] += top * lit * ((strong / top - 0.2f) / 0.3f).coerceIn(0f, 1f)
    }
    // the ones beside a hue help it to win, but do not change its colour
    fun beside(n: Int, what: Int) = hues[(n + count - 1) % count][what] + hues[(n + 1) % count][what]
    val n = (0 until count).maxBy { hues[it][3] + beside(it, 3) / 2 }
    val best = hues[n]; val grey = all.sum() / 3
    val mean = FloatArray(3) { (all[it] + grey) / 2 / seen } // a mean colour is only a tint
    val hue = if (best[3] > 0) FloatArray(3) { best[it] / best[3] } else mean
    fun top(c: FloatArray) = max(c.max(), 1f)
    // the colours of skin and wood are only for the light when they are really strong
    val part = rise((best[4] + beside(n, 4)) / max(bright, 1f), 0.1f, 0.22f) * if (n == 1 || n == 2) rise(1 - hue.min() / top(hue), 0.5f, 0.8f) else rise(1 - hue.min() / top(hue), 0.25f, 0.55f)
    // both are as bright before they are mixed, else a bright one would hide the other
    fun lift(c: FloatArray, to: Float) = if (top(c) < 2) FloatArray(3) { to } else { val by = max(to / top(c), 1f); FloatArray(3) { c[it] * by } }
    // a deep red stays deep, like wine
    val deep = if (n == 0 || n == count - 1) 1 - rise(top(hue), 90f, 180f) else 0f
    val haze = (1 - rise(bright / seen, 45f, 90f)) * (1 - part)
    val a = lift(mean, 180 - 88 * haze); val b = lift(hue, 200 - 70 * deep)
    b[2] = max(b[2], b[0] * 0.22f * deep)
    val color = FloatArray(3) { a[it] + (b[it] - a[it]) * part }
    val shine = 0.299f * color[0] + 0.587f * color[1] + 0.114f * color[2] // blue looks darker than it is
    val white = ((55 - shine) / max(255 - shine, 1f)).coerceAtLeast(0f)
    return FloatArray(4) { if (it == 3) 1 - 0.4f * haze else ((color[it] + (255 - color[it]) * white) / 255).coerceIn(0f, 1f) }
}
