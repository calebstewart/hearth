package art.calebstew.launcher

import android.app.Application
import android.content.Context
import art.calebstew.launcher.safemode.CrashGuard

class HearthApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // As early as the process allows (before content providers and onCreate), so start-up
        // crashes anywhere are recorded for safe mode.
        CrashGuard.install(base)
    }
}
