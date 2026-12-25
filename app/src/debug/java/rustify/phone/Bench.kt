package rustify.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.types.Empty
import kotlinx.coroutines.*

/** Measures on the phone how long the ways to start a song take. Only the shell may ask: am broadcast -a rustify.bench --es do "..." */
class Bench(private val context: Context, private val remote: SpotifyRemote) : BroadcastReceiver() {
    private val scope = MainScope()
    private var from = 0L
    private var job: Job? = null
    private fun log(words: String) { Log.i("bench", "${clock() - from} $words") }
    init { androidx.core.content.ContextCompat.registerReceiver(context, this, IntentFilter("rustify.bench"), "android.permission.DUMP", null, androidx.core.content.ContextCompat.RECEIVER_EXPORTED) }

    private fun CallResult<Empty>?.told(what: String) { this?.setResultCallback { log("$what: done") }?.setErrorCallback { log("$what: ${it.javaClass.simpleName} ${it.message}") } ?: log("$what: not connected") }
    /** Asks for the state all the time and tells when another song really moves. */
    /** When the phone itself falls silent and sounds again. */
    private fun ears() { Thread {
        val began = from
        val ear = runCatching { android.media.audiofx.Visualizer(0) }.getOrNull() ?: return@Thread log("no ears")
        val b = ByteArray(android.media.audiofx.Visualizer.getCaptureSizeRange()[0]); ear.captureSize = b.size; ear.scalingMode = android.media.audiofx.Visualizer.SCALING_MODE_AS_PLAYED; ear.enabled = true
        var loud = true; val out = StringBuilder(); var last = clock()
        while (clock() - began < 2600 && from == began) { ear.getWaveForm(b); val top = b.maxOf { kotlin.math.abs((it.toInt() and 0xff) - 128) }; val now = top > 2
            if (now) { if (!loud) out.append(" sounds@${clock() - began}"); loud = true; last = clock() } else if (loud && clock() - last > 60) { out.append(" silent@${last - began}"); loud = false }
            Thread.sleep(8) }
        ear.release(); Log.i("bench", "ears:$out")
    }.start() }
    private fun watch(old: String?) { ears(); job?.cancel(); job = scope.launch {
        var uri = false
        while (clock() - from < 12_000) {
            remote.remote?.playerApi?.playerState?.setResultCallback { s ->
                if (job?.isActive != true || s.track == null) return@setResultCallback
                if (!uri && s.track.uri != old) { uri = true; log("song ${s.track.uri.takeLast(4)} paused=${s.isPaused} at ${s.playbackPosition}") }
                if (uri && !s.isPaused && s.playbackPosition > 0) { log("PLAYS ${s.track.uri.takeLast(4)} at ${s.playbackPosition}, began ${clock() - from - s.playbackPosition}"); job?.cancel() }
            }
            delay(40)
        }
        log("nothing in 12 s")
    } }
    override fun onReceive(c: Context, intent: Intent) {
        val core = App.core ?: return
        val words = intent.getStringExtra("do").orEmpty().split(' ')
        val kit = remote.remote?.playerApi
        from = clock()
        fun uri(n: Int) = words.getOrElse(n) { "" }
        when (words[0]) {
            "state" -> log("linked=${core.linked} connected=${remote.connected} playing=${core.now.playing} shuffle=${core.now.shuffle} context=${core.now.context.substringBeforeLast(':')} lists=${core.lists.map { (k, v) -> "$k ${v.tracks.size}" }} cards=${core.cards.size}")
            "cards" -> core.cards.forEachIndexed { n, card -> log("$n ${card.uri} mine=${card.below == core.me.name}") }
            "open" -> { val u = core.cards[uri(1).toInt()].uri; core.go(Page.ListOf(u)); log(u) }
            "tracks" -> core.lists[uri(1)]?.tracks?.drop(uri(2).toInt())?.take(5)?.forEachIndexed { n, t -> log("$n ${t.uri} ${t.playable}") }
            "tap" -> { val list = core.lists[uri(1)]!!; val t = list.tracks[uri(2).toInt()]; watch(core.now.track?.uri); core.play(t, uri(1), list.tracks) }
            "alone" -> { val list = core.lists[uri(1)]!!; val t = list.tracks[uri(2).toInt()]; watch(core.now.track?.uri); core.play(t, null, list.tracks) }
            "kit" -> { watch(core.now.track?.uri); kit?.play(uri(1)).told("play") }
            "index" -> { watch(core.now.track?.uri); kit?.skipToIndex(uri(1), uri(2).toInt()).told("index") }
            "next" -> { watch(core.now.track?.uri); core.next() }
            "toggle" -> { core.playPause(); log("playing=${core.now.playing}") }
            "q" -> scope.launch { core.loadQueue(); delay(1800); log("queue ${core.queue?.take(4)?.map { it.name }} context=${core.now.context}"); core.sheet = null }
            "album" -> { val a = core.shelves.albums.firstOrNull()?.uri ?: core.lists[uri(1)]!!.tracks[uri(2).toInt()].album.uri; core.go(Page.ListOf(a)); log(a) }
            "shuffle" -> { core.shuffle(); log("shuffle=${core.now.shuffle}") }
            "find" -> { val all = core.lists[uri(1)]!!.tracks; for (s in words.drop(2)) { val (want, tail) = s.split('='); val at = all.indexOfFirst { it.uri.endsWith(tail) }; log("$want -> $at ${all.getOrNull(at)?.addedAt} local before ${all.take(maxOf(at, 0)).count { it.local }} off ${all.take(maxOf(at, 0)).count { !it.playable }}; wanted ${all[want.toInt()].run { "$addedAt $playable $local" }}") }; log("doubles ${all.size - all.distinctBy { it.uri }.size}, local ${all.count { it.local }}, off ${all.count { !it.playable }}, by date ${all.map { it.addedAt }.let { a -> a == a.sorted() }}") }
            // everything that can be done with an own playlist, on one that is made for it and deleted again
            "own" -> scope.launch {
                val songs = core.lists[uri(1)]!!.tracks.filter { it.playable && !it.local }.take(3)
                core.create("Rustify test", songs)?.join(); delay(5000)
                val made = core.cards.first(); if (made.name != "Rustify test") return@launch log("not made: ${core.note}")
                fun names() = core.lists[made.uri]?.tracks?.map { t -> songs.indexOfFirst { it.uri == t.uri } }
                core.go(Page.ListOf(made.uri)); delay(2500); log("made ${made.owner == core.me.uri} songs ${names()} have ${made.uri in core.have(songs[0])}")
                core.move(made.uri, 0, 2); delay(1500); core.edit(made.uri, "Rustify test 2", "about"); delay(1500)
                core.remove(songs[1], made.uri, false); delay(4500)
                val fresh = withContext(Dispatchers.IO) { core.api.list(made.uri, null, core.me.uri) }; log("on the site: ${fresh.name} | ${fresh.about} | ${fresh.tracks.map { t -> songs.indexOfFirst { it.uri == t.uri } }}, here ${names()}")
                core.keepCard(made, false)?.join(); delay(1500); log("gone ${core.cards.none { it.uri == made.uri }} note ${core.note}") }
            "library" -> scope.launch { withContext(Dispatchers.IO) {
                log("albums " + runCatching { core.api.albums().size }); log("followed " + runCatching { core.api.followed().size })
                val uri = core.lists[uri(1)]!!.tracks.first { it.playable && !it.local }.artists.first().uri; log("artist " + runCatching { core.api.artist(uri).run { "${songs.size} songs ${albums.size} albums" } }) } }
            "all" -> { val u = uri(1); val rows = core.lists[uri(1)]?.tracks.orEmpty().map { it.uri }; val c = if (u == LIKED) contextOf(LIKED, core.me.uri) else u; remote.remote?.contentApi?.getChildrenOfItem(com.spotify.protocol.types.ListItem(c, c, null, "", "", false, true), uri(2).toInt(), uri(3).toInt())?.setResultCallback { r ->
                val at = r.items.map { rows.indexOf(it.uri) }; log("all limit=${r.limit} total=${r.total} offset=${r.offset} got=${r.items.size} of ${rows.size} known=${at.count { it >= 0 }} first=${at.take(12)} last=${at.takeLast(6)}") }?.setErrorCallback { log("all: $it") } }
            "kids" -> { val u = uri(1); val at = uri(2).toInt(); remote.remote?.contentApi?.getChildrenOfItem(com.spotify.protocol.types.ListItem(u, u, null, "", "", false, true), 5, at)?.setResultCallback { r ->
                log("kids total=${r.total} offset=${r.offset} " + r.items.joinToString { "${it.id} | ${it.uri} ${it.playable}" })
                if (words.size > 3) { from = clock(); watch(core.now.track?.uri); remote.remote?.contentApi?.playContentItem(r.items[uri(3).toInt()]).told("item") } }?.setErrorCallback { log("kids: $it") } }
            "end" -> { job?.cancel() }
        }
    }
}
