package rustify.phone

import android.content.Context
import android.content.Intent

/** Only the trial copy has a made-up Spotify. */
object Trial {
    fun places(intent: Intent?): Places? = null
    fun remote(context: Context, places: Places): Remote = SpotifyRemote(context)
}
