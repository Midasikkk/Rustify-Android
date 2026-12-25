package rustify.phone

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Fetches a new version of this program and gives it to Android, which asks the user and takes only one that was signed with the same key. */
object Updater {
    fun fetch(context: Context, http: OkHttpClient, from: Request, done: (Float) -> Unit) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } } // what was given up before
        http.newCall(from).execute().use { answer ->
            val size = answer.body.contentLength()
            if (answer.code != 200) throw IOException("${answer.code}")
            val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName) })
            try { installer.openSession(id).use { session ->
                session.openWrite("rustify", 0, size).use { out ->
                    val part = ByteArray(65536); var sum = 0L; val body = answer.body.byteStream()
                    while (true) { val n = body.read(part); if (n < 0) break; out.write(part, 0, n); sum += n; if (size > 0) done(sum.toFloat() / size) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, Installed::class.java), flags).intentSender)
            } } catch (e: Exception) { runCatching { installer.abandonSession(id) }; throw if (e is IOException) e else IOException(e) }
        }
    }
}

/** Android tells here how it goes. */
class Installed : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val state = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (ask != null) context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            else -> { Log.i("rustify", "not installed: $state ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"); App.core?.say(tr("Android не поставил обновление", "Android didn't install the update")) }
        }
    }
}
