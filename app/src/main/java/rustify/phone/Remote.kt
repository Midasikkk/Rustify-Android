package rustify.phone

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Base64
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.android.appremote.api.error.*
import com.spotify.protocol.types.ListItem
import com.spotify.protocol.types.PlayerState
import com.spotify.protocol.types.Repeat as Mode

/** The Spotify app on this phone, which plays the music. All of it on the main thread. */
interface Remote {
    val connected: Boolean
    /** `tell` gets everything that changes; `end` when there is no connection (any more), with words for the user if they can do something; `true` if the user has to agree first, see [consent]. */
    fun connect(client: String, tell: (Now) -> Unit, ready: () -> Unit, end: (String?, Boolean) -> Unit)
    fun close()
    fun refresh()
    /** Starts a song in its list by the number of its row there, or a song, a list, an artist alone. */
    fun play(uri: String, row: Int? = null); fun resume(); fun pause(); fun next(); fun previous(); fun seek(ms: Long)
    fun shuffle(on: Boolean); fun repeat(mode: Repeat); fun queue(uri: String)
    /** Makes this phone the device that plays. */
    fun here()
    /** The songs of a playlist in the order in which the Spotify app counts its rows: the user chooses it there. It tells the first 350. */
    fun order(uri: String, tell: (List<String>) -> Unit)
    /** How long the songs flow into each other there, in milliseconds. */
    fun flow(tell: (Long) -> Unit)
}

/** Spotify's own window in which the user lets this program control it. Android does not let Spotify open it by itself from the background. */
fun consent(client: String): Intent {
    val secret = ByteArray(48).also { java.security.SecureRandom().nextBytes(it) }.let { Base64.encodeToString(it, WEB) }
    return Intent("com.spotify.sso.action.START_AUTH_FLOW").setPackage("com.spotify.music").putExtra("VERSION", 1).putExtra("CLIENT_ID", client).putExtra("REDIRECT_URI", WebApi.REDIRECT)
        .putExtra("RESPONSE_TYPE", "code").putExtra("SCOPES", arrayOf("app-remote-control")).putExtra("CODE_CHALLENGE", Base64.encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()), WEB)).putExtra("CODE_CHALLENGE_METHOD", "S256")
}
private const val WEB = Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP

class SpotifyRemote(private val context: Context) : Remote {
    internal var remote: SpotifyAppRemote? = null; private set
    private var tell: (Now) -> Unit = {}
    private var context0 = ""
    override val connected get() = remote?.isConnected == true

    override fun connect(client: String, tell: (Now) -> Unit, ready: () -> Unit, end: (String?, Boolean) -> Unit) {
        this.tell = tell
        val params = ConnectionParams.Builder(client).setRedirectUri(WebApi.REDIRECT).showAuthView(false).build()
        SpotifyAppRemote.connect(context, params, object : Connector.ConnectionListener {
            override fun onConnected(new: SpotifyAppRemote) {
                remote = new
                new.playerApi.subscribeToPlayerContext().setEventCallback { context0 = it.uri ?: "" }
                new.playerApi.subscribeToPlayerState().setEventCallback(::told)
                ready()
            }
            override fun onFailure(error: Throwable) { android.util.Log.i("rustify", "link: ${error.javaClass.simpleName} ${error.message}"); remote = null; end(words(error), error is UserNotAuthorizedException) }
        })
    }
    private fun words(error: Throwable): String? = when (error) {
        is CouldNotFindSpotifyApp -> tr("Установи приложение Spotify: музыку играет оно", "Install the Spotify app: it plays the music")
        is NotLoggedInException -> tr("Войди в аккаунт в приложении Spotify", "Log in to your account in the Spotify app")
        is OfflineModeException -> tr("Выключи автономный режим в приложении Spotify", "Turn off offline mode in the Spotify app")
        is UnsupportedFeatureVersionException -> tr("Обнови приложение Spotify", "Update the Spotify app")
        is UserNotAuthorizedException -> tr("Разреши Rustify управлять приложением Spotify: без этого музыка включается с большой задержкой", "Let Rustify control the Spotify app: without it music starts with a long delay")
        is AuthenticationFailedException -> tr("Spotify не пускает: проверь пакет и отпечаток в настройках приложения на сайте Spotify", "Spotify refuses: check the package and the fingerprint in your app's settings on Spotify's site")
        else -> null
    }
    private fun told(s: PlayerState) {
        val t = s.track
        // "spotify:image:ID"
        val image = t?.imageUri?.raw?.substringAfterLast(':')?.takeIf { it.isNotEmpty() }?.let { "https://i.scdn.co/image/$it" } ?: ""
        val track = t?.uri?.let { uri ->
            val artists = (t.artists?.takeIf { it.isNotEmpty() } ?: listOfNotNull(t.artist)).map { Named(it.name ?: "", it.uri ?: "") }
            Track(uri, t.name ?: "", artists, Named(t.album?.name ?: "", t.album?.uri ?: ""), image, image, t.duration, local = ":local:" in uri)
        }
        val repeat = when (s.playbackOptions?.repeatMode) { Mode.ONE -> Repeat.One; Mode.ALL -> Repeat.All; else -> Repeat.Off }
        tell(Now(track, !s.isPaused && track != null, s.playbackPosition, SystemClock.elapsedRealtime(), s.playbackOptions?.isShuffling == true, repeat, context0))
    }
    override fun refresh() { remote?.playerApi?.playerState?.setResultCallback(::told) }
    override fun close() { remote?.let(SpotifyAppRemote::disconnect); remote = null }
    override fun play(uri: String, row: Int?) { remote?.playerApi?.run { if (row == null) play(uri) else skipToIndex(uri, row) }?.setErrorCallback { android.util.Log.i("rustify", "play: ${it.message}") } }
    override fun resume() { remote?.playerApi?.resume() }
    override fun pause() { remote?.playerApi?.pause() }
    override fun next() { remote?.playerApi?.skipNext() }
    override fun previous() { remote?.playerApi?.skipPrevious() }
    override fun seek(ms: Long) { remote?.playerApi?.seekTo(ms) }
    override fun shuffle(on: Boolean) { remote?.playerApi?.setShuffle(on) }
    override fun repeat(mode: Repeat) { remote?.playerApi?.setRepeat(when (mode) { Repeat.Off -> Mode.OFF; Repeat.One -> Mode.ONE; Repeat.All -> Mode.ALL }) }
    override fun queue(uri: String) { remote?.playerApi?.queue(uri) }
    override fun here() { remote?.connectApi?.connectSwitchToLocalDevice() }
    override fun flow(tell: (Long) -> Unit) { remote?.playerApi?.crossfadeState?.setResultCallback { tell(if (it.isEnabled) it.duration.toLong() else 0) } }
    override fun order(uri: String, tell: (List<String>) -> Unit) { remote?.contentApi?.getChildrenOfItem(ListItem(uri, uri, null, "", "", false, true), 500, 0)?.setResultCallback { all -> tell(all.items.map { it.uri }) } }
}
