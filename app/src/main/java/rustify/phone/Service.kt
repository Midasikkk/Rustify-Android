package rustify.phone

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.snapshotFlow
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

private fun channel(context: Context, id: String, name: String) = context.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
private fun openIntent(context: Context) = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)

/** The card in the shade and on the lock screen. While it is there the phone lets the program live, so that parts of songs are left out with the screen off too. */
class Playing : Service() {
    companion object {
        private var on = false
        /** Android allows it only while the program is seen; else the card waits until then. */
        fun start(context: Context) { if (!on && App.core?.visible == true) runCatching { context.startForegroundService(Intent(context, Playing::class.java)); on = true } }
    }
    private val scope = MainScope()
    private lateinit var session: MediaSession
    private var cover: Bitmap? = null
    private var coverOf = ""

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        channel(this, "playing", tr("Что играет", "Now playing"))
        session = MediaSession(this, "Rustify").apply {
            setSessionActivity(openIntent(this@Playing))
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { App.core?.run { if (!now.playing) playPause() } }
                override fun onPause() { App.core?.run { if (now.playing) playPause() } }
                override fun onSkipToNext() { App.core?.next() }
                override fun onSkipToPrevious() { App.core?.previous() }
                override fun onSeekTo(pos: Long) { App.core?.seek(pos) }
                override fun onStop() { App.core?.run { if (now.playing) playPause() } }
                override fun onCustomAction(action: String, extras: android.os.Bundle?) { if (action == "like") App.core?.run { now.track?.let(::like) } }
            })
            isActive = true
        }
        val core = App.core
        show(core?.now ?: Now()) // Android waits for it; later ones are made aside, so that no picture is packed while the screen moves
        if (core == null) { end(); return }
        scope.launch { snapshotFlow { Triple(core.now, core.saved[core.now.track?.uri], english) }.distinctUntilChanged().collectLatest { (now, _, _) ->
            aside { show(now) }
            val address = now.track?.coverLarge.orEmpty()
            if (address != coverOf) { cover = load(address); coverOf = address; aside { show(now) } }
            // a long pause ends it
            if (!now.playing) { delay(10 * 60_000); end() }
        } }
    }
    @OptIn(ExperimentalCoroutinesApi::class) private val side = Dispatchers.Default.limitedParallelism(1)
    private suspend fun aside(run: () -> Unit) { withContext(side) { if (on) run() } }
    private suspend fun load(address: String): Bitmap? = if (address.isEmpty()) null else (SingletonImageLoader.get(this).execute(ImageRequest.Builder(this).data(address).size(512).allowHardware(false).build()) as? SuccessResult)?.image?.toBitmap()

    private fun show(now: Now) {
        val track = now.track
        val liked = App.core?.saved?.get(track?.uri) == true
        session.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, track?.name ?: "Rustify").putString(MediaMetadata.METADATA_KEY_ARTIST, track?.by ?: "").putString(MediaMetadata.METADATA_KEY_ALBUM, track?.album?.name ?: "")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, track?.ms ?: -1).apply { if (coverOf == track?.coverLarge) cover?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }.build())
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO)
            .apply { if (track?.local != true) addCustomAction(PlaybackState.CustomAction.Builder("like", tr("Любимый", "Like"), if (liked) R.drawable.ic_check else R.drawable.ic_heart).build()) }
            .setState(if (now.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, now.position(clock()), if (now.playing) 1f else 0f, clock()).build())
        fun action(icon: Int, words: String, what: String) = Notification.Action.Builder(Icon.createWithResource(this, icon), words, PendingIntent.getService(this, what.hashCode(), Intent(this, Playing::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)).build()
        val card = Notification.Builder(this, "playing").setSmallIcon(R.drawable.ic_star).setContentTitle(track?.name ?: "Rustify").setContentText(track?.by ?: "").setLargeIcon(cover).setContentIntent(openIntent(this))
            .setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(now.playing).setShowWhen(false)
            .addAction(action(R.drawable.ic_previous, tr("Назад", "Previous"), "previous")).addAction(if (now.playing) action(R.drawable.ic_pause, tr("Пауза", "Pause"), "toggle") else action(R.drawable.ic_play, tr("Играть", "Play"), "toggle")).addAction(action(R.drawable.ic_next, tr("Дальше", "Next"), "next"))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2)).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, card, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(1, card)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) { "toggle" -> App.core?.playPause(); "next" -> App.core?.next(); "previous" -> App.core?.previous() }
        if (App.core == null) end()
        return START_NOT_STICKY
    }
    private fun end() { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { on = false; scope.cancel(); session.release(); App.core?.leave(); super.onDestroy() }
}

/** Keeps the program awake for the time of the sign-in in the browser. */
class Waiting : Service() {
    companion object {
        fun start(context: Context) { runCatching { context.startForegroundService(Intent(context, Waiting::class.java)) } }
        fun stop(context: Context) { context.stopService(Intent(context, Waiting::class.java)) }
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channel(this, "waiting", tr("Вход", "Login"))
        val card = Notification.Builder(this, "waiting").setSmallIcon(R.drawable.ic_star).setContentTitle(tr("Жду входа в Spotify", "Waiting for the Spotify login")).setContentIntent(openIntent(this)).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, card, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) else startForeground(2, card)
        return START_NOT_STICKY
    }
    override fun onTimeout(startId: Int) { stopSelf() }
}
