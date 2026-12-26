package rustify.phone

/** The timer that stops the music: after some minutes, or at the end of the song. */
const val DOZE = 8000L // so slowly the sound goes when the time is over
const val DOZE_END = 2000L // the same at the end of a song

/** How long it is until the sound has to begin to go, so that it is silent before the next song flows into this one, [flow] milliseconds before its end. */
fun untilDoze(position: Long, length: Long, flow: Long) = (length - flow - DOZE_END - 300 - position).coerceAtLeast(0)

/** Another song plays: whether the one before has flowed into it, and was not left by hand. [end]: when it would have been over. */
fun flowedOver(clock: Long, end: Long, flow: Long) = clock >= end - flow - 4000
