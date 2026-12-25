package rustify.phone

import android.app.Application
import android.content.Context
import android.content.Intent
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.crossfade

class App : Application(), SingletonImageLoader.Factory {
    companion object {
        var core: Core? = null; private set
        fun core(context: Context, intent: Intent?): Core = core ?: run {
            val app = context.applicationContext
            val trial = Trial.places(intent)
            val places = trial ?: Places()
            Core(app, places, Trial.remote(app, places), trial != null).also { core = it }
        }
    }
    /** Reaching the Spotify app takes the longest, so it begins before there is a window. */
    override fun onCreate() { super.onCreate(); if (Trial.places(null) == null) core(this, null).connect(true) }
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .memoryCache { MemoryCache.Builder().maxSizeBytes(24L shl 20).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers")).maxSizeBytes(200L shl 20).build() }
        .crossfade(180).build()
}
