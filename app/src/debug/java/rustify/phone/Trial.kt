package rustify.phone

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.OkHttpClient
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.sin

/** The trial copy: a made-up Spotify (tools/fake.py) plays without any sound. */
object Trial {
    private var kit = false
    private val real = BuildConfig.APPLICATION_ID == "rustify.phone"
    fun places(intent: Intent?): Places? = if (real) null else Places.all(intent?.getStringExtra("api") ?: "http://127.0.0.1:8990", intent?.getStringExtra("friends")).also { kit = intent?.hasExtra("kit") == true; if (intent?.hasExtra("tune") == true) tune() }
    fun remote(context: Context, places: Places): Remote = if (real) SpotifyRemote(context).also { Bench(context, it) } else if (kit) SpotifyRemote(context) else FakeRemote(places)
}

/** An invented tune for the light around the cover: a drum, a voice, a cymbal. */
fun drum(t: Float): Float {
    val a = t % 0.47f; val b = (t + 0.235f) % 0.47f; val w = 2 * Math.PI.toFloat() * t
    return 0.7f * sin(62 * w) * exp(-a * 9) + 0.25f * sin(floatArrayOf(330f, 440f, 392f, 523f)[(t / 0.47f).toInt() % 4] * w) * exp(-a * 3) + 0.12f * sin(2900 * w) * exp(-b * 25)
}
private var playing: AudioTrack? = null
private fun tune() {
    val sound = ShortArray((44100 * 1.88f).toInt()) { (drum(it / 44100f) * 20000).toInt().toShort() }
    playing = AudioTrack.Builder().setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(sound.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        .apply { write(sound, 0, sound.size); setLoopPoints(0, sound.size, -1); play() }
}

private class FakeRemote(places: Places) : Remote {
    private val api = WebApi(OkHttpClient(), places, "demo", "demo") {}
    private val hand = Handler(Looper.getMainLooper())
    private val line = Executors.newSingleThreadExecutor()
    private var tell: (Now) -> Unit = {}
    private var last: Now? = null
    override var connected = false
    private val look = object : Runnable { override fun run() { if (connected) { ask(false); hand.postDelayed(this, 250) } } }
    private fun ask(always: Boolean) = line.execute {
        val new = runCatching { api.player(SystemClock.elapsedRealtime()) }.getOrNull()?.first ?: return@execute
        hand.post { val old = last; last = new; if (always || old == null || old.copy(ms = 0, at = 0) != new.copy(ms = 0, at = 0) || kotlin.math.abs(old.position(new.at) - new.ms) > 700) tell(new) }
    }
    private fun steer(method: String, path: String) = line.execute { runCatching { api.steer(method, path) } }.also { hand.postDelayed({ ask(false) }, 60) }
    override fun connect(client: String, tell: (Now) -> Unit, ready: () -> Unit, end: (String?, Boolean) -> Unit) { this.tell = tell; hand.postDelayed({ connected = true; ready(); look.run() }, 300) }
    override fun close() { connected = false; hand.removeCallbacks(look); playing?.pause() } // it also keeps the tune from being thrown away
    override fun refresh() { ask(true) }
    override fun play(uri: String, row: Int?) { line.execute { runCatching { if (row == null) api.playTracks(listOf(uri)) else api.play(uri, api.list(uri, null, "").tracks[row].uri) } }; hand.postDelayed({ ask(true) }, 60) }
    override fun resume() { steer("PUT", "play") }
    override fun pause() { steer("PUT", "pause") }
    override fun next() { steer("POST", "next") }
    override fun previous() { steer("POST", "previous") }
    override fun seek(ms: Long) { steer("PUT", "seek?position_ms=$ms") }
    override fun shuffle(on: Boolean) { steer("PUT", "shuffle?state=$on") }
    override fun repeat(mode: Repeat) { steer("PUT", "repeat?state=" + when (mode) { Repeat.Off -> "off"; Repeat.One -> "track"; Repeat.All -> "context" }) }
    override fun queue(uri: String) { steer("POST", "queue?uri=$uri") }
    override fun here() {}
    override fun flow(tell: (Long) -> Unit) { line.execute { runCatching { api.call("GET", "/flow")["flow"].num }.getOrNull()?.let { hand.post { tell(it) } } } }
    override fun order(uri: String, tell: (List<String>) -> Unit) { line.execute { runCatching { api.list(uri, null, "").tracks.map { it.uri } }.getOrNull()?.let { hand.post { tell(it) } } } }
}
