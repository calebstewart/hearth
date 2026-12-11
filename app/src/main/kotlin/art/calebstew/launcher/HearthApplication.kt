package art.calebstew.launcher

import android.app.Application
import android.content.Context
import android.util.Log
import art.calebstew.launcher.data.IconCache
import art.calebstew.launcher.safemode.CrashGuard

class HearthApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // As early as the process allows (before content providers and onCreate), so start-up
        // crashes anywhere are recorded for safe mode.
        CrashGuard.install(base)
    }

    /** Give icon-cache memory back under pressure (#155): see [IconCache.trimTargetKb]. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Never let freeing a cache take the launcher down.
        runCatching { IconCache.trimAll(level) }.onFailure { Log.w(TAG, "Couldn't trim icon caches", it) }
    }

    private companion object {
        const val TAG = "HearthApplication"
    }
}
