package rustify.phone

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.*
import coil3.SingletonImageLoader
import coil3.request.*
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.*

const val SIDE = 96 // pixels of the picture
private const val SOLID = 0.6f // up to this part of its radius a disc covers what is below, then it fades

/** Where a disc stands (0 to 1), its radius in halves of the diagonal, degrees in a second, and how much it covers: as on the computer. */
private class Disc(val x: Float, val y: Float, val radius: Float, val speed: Float, val light: Float)
private val DISCS = listOf(Disc(0.5f, 0.5f, 1.05f / SOLID, -5f, 1f), Disc(0.5f, 0.5f, 0.9f, 9f, 0.75f), Disc(0.12f, 0.25f, 0.75f, 14f, 0.6f), Disc(0.9f, 0.8f, 0.8f, -11f, 0.6f))

/** The living background hides the sky: then nobody has to draw it. */
var skyHidden by mutableStateOf(false)
/** The discs are drawn so many times smaller and stretched: they are blurred anyway, and four layers over the whole screen are much for a phone. */
private const val LESS = 4

/** The living background behind the lyrics: four discs of the blurred cover that turn over each other. Without a cover the sky stays. */
@Composable fun Backdrop(url: String, turns: Boolean, open: () -> Boolean) {
    val context = LocalContext.current.applicationContext
    val pale = paint.text.luminance() < 0.5f // dark words want a light background
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, pale) { picture = if (url.isEmpty()) null else softOf(context, url, pale) }
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(turns) { var last = 0L; while (turns) withFrameNanos { if (last == 0L) last = it; if (it - last > 30_000_000) { time.floatValue += (it - last) / 1e9f; last = it } } }
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(picture != null) { full = false; if (picture != null) { delay(1000); full = true } }
    LaunchedEffect(full, open) { snapshotFlow { full && open() }.collect { skyHidden = it } }
    DisposableEffect(Unit) { onDispose { skyHidden = false } }
    // the new picture comes over the old one, which stays below until it is covered
    AnimatedContent(picture, Modifier.fillMaxSize(), { fadeIn(tween(900)) togetherWith fadeOut(tween(if (targetState == null) 500 else 100, if (targetState == null) 0 else 900)) }, label = "") { soft ->
        if (soft != null) Spacer(Modifier.fillMaxSize().layout { thing, room ->
            val small = thing.measure(Constraints.fixed(room.maxWidth / LESS + 1, room.maxHeight / LESS + 1))
            layout(room.maxWidth, room.maxHeight) { small.placeWithLayer(0, 0) { scaleX = LESS.toFloat(); scaleY = scaleX; transformOrigin = TransformOrigin(0f, 0f); compositingStrategy = CompositingStrategy.Offscreen } }
        }.clipToBounds().drawBehind {
            for (d in DISCS) {
                val radius = d.radius * hypot(size.width, size.height) / 2; val center = Offset(size.width * d.x, size.height * d.y)
                rotate(time.floatValue * d.speed % 360, center) { drawImage(soft, dstOffset = IntOffset((center.x - radius).toInt(), (center.y - radius).toInt()), dstSize = IntSize((radius * 2).toInt(), (radius * 2).toInt()), alpha = d.light) }
            }
        })
    }
}

private suspend fun softOf(context: Context, url: String, pale: Boolean): ImageBitmap? {
    val found = (SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(url).size(SIDE).allowHardware(false).build()) as? SuccessResult)?.image ?: return null
    return withContext(Dispatchers.Default) {
        val all = found.toBitmap(); val side = min(all.width, all.height)
        val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(all, (all.width - side) / 2, (all.height - side) / 2, side, side), SIDE, SIDE, true)
        val pixels = IntArray(SIDE * SIDE); small.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        Bitmap.createBitmap(soften(pixels, pale), SIDE, SIDE, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
}

/** The cover as a soft disc: blurred, with stronger colours, and dark enough for white words, or `pale` enough for dark ones. */
fun soften(pixels: IntArray, pale: Boolean): IntArray {
    var now = FloatArray(pixels.size * 3) { (pixels[it / 3] shr (16 - 8 * (it % 3)) and 255).toFloat() }
    // three passes of a running mean are almost a gaussian blur
    val reach = 7
    repeat(3) { for (across in listOf(true, false)) {
        val old = now; now = FloatArray(old.size)
        for (y in 0 until SIDE) for (x in 0 until SIDE) for (c in 0..2) {
            var sum = 0f
            for (step in -reach..reach) sum += old[3 * (if (across) y * SIDE + (x + step).coerceIn(0, SIDE - 1) else (y + step).coerceIn(0, SIDE - 1) * SIDE + x) + c]
            now[3 * (y * SIDE + x) + c] = sum / (2 * reach + 1)
        }
    } }
    fun grey(n: Int) = 0.299f * now[3 * n] + 0.587f * now[3 * n + 1] + 0.114f * now[3 * n + 2]
    val mean = pixels.indices.sumOf { grey(it).toDouble() }.toFloat() / pixels.size
    val dim = if (pale) (50 / max(255 - mean, 1f)).coerceAtMost(0.5f) else (62 / max(mean, 1f)).coerceAtMost(0.75f)
    return IntArray(pixels.size) { n ->
        val away = hypot(n % SIDE + 0.5f - SIDE / 2f, n / SIDE + 0.5f - SIDE / 2f) / (SIDE / 2f)
        val cover = ((1 - away) / (1 - SOLID)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val grey = grey(n)
        val (r, g, b) = List(3) { c -> val v = (grey + (now[3 * n + c] - grey) * 1.7f).coerceIn(0f, 255f); (if (pale) 255 - (255 - v) * dim else v * dim).roundToInt() }
        (cover * 255).roundToInt() shl 24 or (r shl 16) or (g shl 8) or b
    }
}
