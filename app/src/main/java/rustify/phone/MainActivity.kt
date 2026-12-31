package rustify.phone

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as Rgb
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.*
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var core: Core
    private val mayTell = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Spotify's window in which the user lets this program control it. */
    private val agree = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { core.agreed(it.resultCode == RESULT_OK, it.data?.getStringExtra("ERROR")) }
    fun askSpotify() { runCatching { agree.launch(core.consent) }.onFailure { core.agreed(false, it.message) } }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge(SystemBarStyle.dark(Rgb.TRANSPARENT), SystemBarStyle.dark(Rgb.TRANSPARENT))
        core = App.core(this, intent)
        core.refresh()
        // the starting window melts away; before Android 12 it is the background of this one, which nobody needs any more
        if (Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { start ->
            start.iconView?.animate()?.scaleX(1.15f)?.scaleY(1.15f)?.setDuration(260)
            start.animate().alpha(0f).setDuration(260).withEndAction { start.remove() }
        } else window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Rgb.BLACK))
        setContent { Whole(core, getSystemService(PowerManager::class.java)) }
    }
    override fun onStart() { super.onStart(); core.shown(true) }
    override fun onStop() { super.onStop(); core.shown(false) }
    /** The card in the shade needs the user's yes; it is asked for when there is something to show. */
    fun askForShade() { if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) mayTell.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable private fun MainActivity.Whole(core: Core, power: PowerManager) {
    CompositionLocalProvider(LocalPaint provides paintOf(core.theme)) {
        Box(Modifier.fillMaxSize()) {
            SkyView(remember { power.isPowerSaveMode }, core.theme.stars, skyHidden, core.settings.snow)
            AnimatedContent(core.signedIn, transitionSpec = { fadeIn(tween(500)) togetherWith fadeOut(tween(300)) }, label = "") { inside -> if (inside) Inside(core) else Welcome(core) }
            SheetOf(core)
            Note(core)
        }
    }
    if (Build.VERSION.SDK_INT >= 31) LaunchedEffect(core.settings.theme) { splashScreen.setSplashScreenTheme(startOf(core.theme)) }
    LaunchedEffect(core.unasked) { if (core.unasked) askSpotify() }
    LaunchedEffect(Unit) { snapshotFlow { core.now.playing }.collect { if (it) askForShade() } }
}

@Composable private fun Inside(core: Core) {
    BackHandler(core.sheet != null || core.moving != null || core.picks != null || core.playerOpen || core.pages.size > 1) { core.back() }
    val open = remember { Animatable(if (core.playerOpen) 1f else 0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(core.playerOpen) { open.animateTo(if (core.playerOpen) 1f else 0f, spring(0.92f, 380f)) }
    var below by remember { mutableIntStateOf(0) }
    val under = with(LocalDensity.current) { below.toDp() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val high = constraints.maxHeight
        val covered by remember { derivedStateOf { open.value > 0.98f } }
        // what is covered stays ready but is not drawn: to build it anew would make the player close with a jolt
        Box(Modifier.fillMaxSize().shown { !covered }.graphicsLayer { alpha = (1 - open.value * 1.6f).coerceIn(0f, 1f) }) {
            val holder = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalBelow provides under) {
                AnimatedContent(core.pages.last(), transitionSpec = { fadeIn(tween(220, 60)) + slideInVertically(tween(260)) { it / 40 } togetherWith fadeOut(tween(110)) }, label = "") { page -> holder.SaveableStateProvider(page.toString()) { PageOf(core, page) } }
            }
            // what scrolls away does not run into the clock
            val over = paint.top
            Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).drawBehind { drawRect(Brush.verticalGradient(0f to over, 0.65f to over.copy(alpha = 0.9f), 1f to over.copy(alpha = 0f), endY = size.height * 1.25f), size = size.copy(height = size.height * 1.25f)) })
            val shade = paint.bottom
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { below = it.height }.drawBehind { drawRect(Brush.verticalGradient(0f to shade.copy(alpha = 0f), 0.3f to shade.copy(alpha = 0.8f), 0.55f to shade, 1f to shade)) }) {
                Spacer(Modifier.height(14.dp))
                Mini(core, Modifier.padding(horizontal = 10.dp).pointerInputUp { core.playerOpen = true })
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 4.dp), Arrangement.SpaceAround) {
                    val now = core.pages.last(); val root = core.pages.getOrNull(1) ?: Page.Home
                    for ((page, icon, words) in listOf(Triple(Page.Home, Icons.home to Icons.homefull, tr("Главная", "Home")), Triple(Page.Search, Icons.search to Icons.search, tr("Поиск", "Search")), Triple(Page.Library, Icons.list to Icons.list, tr("Медиатека", "Library")), Triple(Page.Profile, Icons.person to Icons.person, tr("Профиль", "Profile")))) {
                        val lit = now == page || now != Page.Home && root == page
                        Column(Modifier.weight(1f).tap(0.9f) { core.go(page) }.padding(vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) { Ico(if (lit) icon.second else icon.first, 24.dp, if (lit) paint.button else paint.sub); Words(words, 11, Modifier.padding(top = 3.dp), if (lit) paint.button else paint.sub, align = TextAlign.Center) }
                    }
                }
            }
        }
        val any by remember { derivedStateOf { open.value > 0.001f } }
        // the player is built while nothing moves, so that it opens smoothly the first time too
        var built by remember { mutableStateOf(false) }
        LaunchedEffect(core.playerOpen) { if (!core.playerOpen) delay(1500); built = true }
        LaunchedEffect(core.playerOpen) { if (core.playerOpen) core.askNext() }
        val live = any || core.playerOpen
        if (built || live) Box(Modifier.fillMaxSize().shown { live }.graphicsLayer { translationY = (1 - open.value) * high * 0.5f; alpha = ((open.value - 0.25f) / 0.75f).coerceIn(0f, 1f) }
            .draggable(rememberDraggableState { scope.launch { open.snapTo((open.value - it / high * 1.4f).coerceIn(0f, 1f)) } }, Orientation.Vertical, onDragStopped = { speed -> if (open.value < 0.8f || speed > 1800) core.playerOpen = false; else open.animateTo(1f, spring(0.92f, 380f)) })) { Player(core, live) { covered && core.playerOpen && core.lyricsOpen } }
    }
}
/** Without it a thing keeps its state, but is neither drawn nor touched. */
fun Modifier.shown(yes: () -> Boolean) = layout { thing, room -> val it = thing.measure(room); layout(it.width, it.height) { if (yes()) it.place(0, 0) } }
/** A stroke upwards. */
@Composable private fun Modifier.pointerInputUp(run: () -> Unit) = draggable(rememberDraggableState { }, Orientation.Vertical, onDragStopped = { if (it < -300) run() })

@Composable private fun BoxScope.Note(core: Core) {
    val words = core.note
    var last by remember { mutableStateOf<Triple<String, (() -> Unit)?, String>>(Triple("", null, "")) }
    if (words != null) last = Triple(words, core.undo, core.undoes)
    AnimatedVisibility(words != null, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(16.dp, 8.dp), fadeIn() + slideInVertically { -it }, fadeOut() + slideOutVertically { -it }) {
        Row(Modifier.background(paint.button, RoundedCornerShape(18.dp)), verticalAlignment = Alignment.CenterVertically) {
            Words(last.first, 14, Modifier.weight(1f, false).padding(18.dp, 11.dp), paint.onButton, FontWeight.Medium, 4, TextAlign.Center)
            last.second?.let { back -> Words(last.third, 14, Modifier.tap { back() }.padding(end = 18.dp).padding(vertical = 11.dp), paint.onButton, FontWeight.Bold) }
        }
    }
}
