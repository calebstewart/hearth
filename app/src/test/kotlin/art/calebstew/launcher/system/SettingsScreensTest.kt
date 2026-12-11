package art.calebstew.launcher.system

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.provider.Settings
import art.calebstew.launcher.SettingsActivity
import art.calebstew.launcher.search.SettingsSearch
import art.calebstew.launcher.ui.searchableSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.Locale

/**
 * Drawer search's Settings rows and Play Store row (#119): which Settings screens are offered
 * (only those something opens; developer options only while on), their titles and keywords,
 * and where the Play Store row goes.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsScreensTest {
    private val app get() = RuntimeEnvironment.getApplication()

    /** Make [action] (with [scheme] data, if any) open an activity of [pkg], as a real handler would. */
    private fun handle(action: String, pkg: String = "com.android.settings", scheme: String? = null, browsable: Boolean = false) {
        val pm = shadowOf(app.packageManager)
        val component = ComponentName(pkg, "$pkg.${action.substringAfterLast('.')}")
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(action).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                if (browsable) addCategory(Intent.CATEGORY_BROWSABLE)
                scheme?.let { addDataScheme(it) }
            },
        )
    }

    @Test
    fun `only screens something opens are offered, with the first intent that resolves`() {
        // Nothing but Hearth's own settings, on a bare device.
        assertEquals(listOf(SettingsScreen.Home), resolveSettingsScreens(app).map { it.screen })

        handle(Settings.ACTION_WIFI_SETTINGS)
        handle("android.settings.NOTIFICATION_SETTINGS") // the pre-13 action only
        val resolved = resolveSettingsScreens(app)
        assertEquals(listOf(SettingsScreen.Wifi, SettingsScreen.Notifications, SettingsScreen.Home), resolved.map { it.screen })
        assertEquals("android.settings.NOTIFICATION_SETTINGS", resolved[1].intent.action)
        assertEquals(ComponentName(app, SettingsActivity::class.java), resolved.last().intent.component)
        assertTrue(resolved.all { it.intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0 })
        // Hearth's own page starts the settings task afresh, as from the home menu (#145).
        assertTrue(resolved.last().intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0)

        // The newer action wins once it's there too.
        handle("android.settings.ALL_APPS_NOTIFICATION_SETTINGS")
        assertEquals(
            "android.settings.ALL_APPS_NOTIFICATION_SETTINGS",
            resolveSettingsScreens(app).single { it.screen == SettingsScreen.Notifications }.intent.action,
        )
    }

    @Test
    fun `developer options are offered only while they're on`() {
        handle(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        val resolved = resolveSettingsScreens(app)
        assertTrue(resolved.any { it.screen == SettingsScreen.DeveloperOptions })

        assertFalse(developerOptionsEnabled(app))
        assertFalse(shownSettings(resolved, developerOptionsEnabled(app)).any { it.screen == SettingsScreen.DeveloperOptions })

        Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
        assertTrue(developerOptionsEnabled(app))
        assertTrue(shownSettings(resolved, developerOptionsEnabled(app)).any { it.screen == SettingsScreen.DeveloperOptions })
        assertEquals(resolved, shownSettings(resolved, true))
    }

    @Test
    fun `every screen has a title and keywords, and is found by them`() {
        val all = SettingsScreen.entries.map { SettingsShortcut(it, Intent()) }
        val searchable = searchableSettings(all, app.resources)
        searchable.forEach {
            assertTrue("${it.shortcut.screen} has no title", it.title.isNotBlank())
            assertTrue("${it.shortcut.screen} has no keywords", it.searchKeywords.isNotEmpty())
        }
        fun find(query: String) = SettingsSearch.match(searchable, query, { it.searchTitle }, { it.searchKeywords }).map { it.shortcut.screen }
        assertEquals(SettingsScreen.Wifi, find("wifi").first())
        assertEquals(SettingsScreen.Wifi, find("Wi-Fi").first())
        assertEquals(SettingsScreen.Bluetooth, find("blue").first())
        assertEquals(listOf(SettingsScreen.Display), find("dark"))
        assertEquals(SettingsScreen.Battery, find("battery").first())
        assertEquals(SettingsScreen.BatterySaver, find("battery saver").first())
        assertEquals(SettingsScreen.Apps, find("apps").first())
        assertEquals(SettingsScreen.DeveloperOptions, find("developer").first())
        assertEquals(SettingsScreen.Home, find("hearth").first())
        assertEquals(SettingsScreen.AboutPhone, find("about").first())
    }

    @Test
    fun `keywords match the same in any default locale`() {
        val default = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag("tr-TR")) }
            @Suppress("DEPRECATION")
            app.resources.updateConfiguration(config, app.resources.displayMetrics)
            val searchable = searchableSettings(SettingsScreen.entries.map { SettingsShortcut(it, Intent()) }, app.resources)
            val found = SettingsSearch.match(searchable, "WIFI", { it.searchTitle }, { it.searchKeywords })
            assertEquals(SettingsScreen.Wifi, found.first().shortcut.screen)
            val talkback = SettingsSearch.match(searchable, "TALKBACK", { it.searchTitle }, { it.searchKeywords })
            assertEquals(listOf(SettingsScreen.Accessibility), talkback.map { it.shortcut.screen })
        } finally {
            Locale.setDefault(default)
        }
    }

    @Test
    fun `the manifest lets Hearth see every screen's handler`() {
        val manifest = File("src/main/AndroidManifest.xml")
        assertTrue("run from the app module: ${manifest.absolutePath} missing", manifest.isFile)
        val queries = manifest.readText().substringAfter("<queries>").substringBefore("</queries>")
        val missing = SettingsScreen.entries.flatMap { it.actions }.filter { "\"$it\"" !in queries }
        assertEquals("add these to <queries> in AndroidManifest.xml", emptyList<String>(), missing)
    }

    @Test
    fun `the play store row needs the play store or a browser`() {
        assertFalse(SystemActions(app).searchEntryPoints().playStore)
        handle(Intent.ACTION_VIEW, pkg = "com.example.browser", scheme = "https", browsable = true)
        assertTrue(SystemActions(app).searchEntryPoints().playStore)
    }

    @Test
    fun `play store search opens the play store app, else google play in the browser`() {
        val shadowApp = shadowOf(app)
        shadowApp.checkActivities(true)

        handle(Intent.ACTION_VIEW, pkg = "com.example.browser", scheme = "https", browsable = true)
        assertTrue(SystemActions(app).searchPlayStore(" notes app "))
        val web = shadowApp.nextStartedActivity
        assertEquals("https://play.google.com/store/search?q=notes+app&c=apps", web.dataString)
        assertNull(web.`package`)

        handle(Intent.ACTION_VIEW, pkg = "com.android.vending", scheme = "market")
        assertTrue(SystemActions(app).searchEntryPoints().playStore)
        assertTrue(SystemActions(app).searchPlayStore("notes"))
        val market = shadowApp.nextStartedActivity
        assertEquals("market://search?q=notes&c=apps", market.dataString)
        assertEquals("com.android.vending", market.`package`)

        // Nothing for an empty query.
        assertFalse(SystemActions(app).searchPlayStore("  "))
        assertNull(shadowApp.nextStartedActivity)
    }
}
