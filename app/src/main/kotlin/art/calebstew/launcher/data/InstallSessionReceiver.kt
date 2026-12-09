package art.calebstew.launcher.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageInstaller
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.core.content.IntentCompat

/**
 * Records why each new app was installed, for *Add app icons to home screen*
 * ([NewInstallStore], [findNewInstalls]).
 *
 * The system sends [PackageInstaller.ACTION_SESSION_COMMITTED] to the default home app
 * (only), for every successful new install (not updates), with the install session
 * ([PackageInstaller.EXTRA_SESSION]) and its profile ([Intent.EXTRA_USER]); a work profile's
 * goes to the personal profile's home app. It is an explicit broadcast, so it starts Hearth
 * if it isn't running. It is a protected broadcast (only the system may send it), and the
 * system server may reach a receiver that isn't exported, so this one isn't.
 *
 * Private space, and any profile whose kind can't be told, is never recorded, so not even
 * the name of an app installed there is kept. Nothing here may throw.
 */
class InstallSessionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PackageInstaller.ACTION_SESSION_COMMITTED) return
        runCatching { record(context, intent) }.onFailure { Log.w(TAG, "Can't record an install", it) }
    }

    private fun record(context: Context, intent: Intent) {
        val session = IntentCompat.getParcelableExtra(intent, PackageInstaller.EXTRA_SESSION, PackageInstaller.SessionInfo::class.java)
        val user = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_USER, UserHandle::class.java)
        val packageName = session?.appPackageName
        if (session == null || user == null || packageName.isNullOrEmpty()) return
        val launcherApps = context.getSystemService(LauncherApps::class.java)
        val kind = AppRepository.knownKindOf(launcherApps, user) ?: return
        if (!tracksNewInstalls(kind, paused = false)) return
        val serial = context.getSystemService(UserManager::class.java).getSerialNumberForUser(user)
        if (serial < 0) return
        val byUser = NewInstallStore.isUserReason(session.installReason)
        NewInstallStore.get(context).recordSession(serial, InstallSession(packageName, byUser, System.currentTimeMillis()))
    }

    private companion object {
        const val TAG = "InstallSessionReceiver"
    }
}
