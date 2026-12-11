package art.calebstew.launcher.ui

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.R
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.system.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Drawer search's Settings rows and "Search in Play Store" row (#119), on the real home
 * screen: a Settings screen shows only if something opens it (developer options only while
 * on), tapping it opens it, and the Play Store row sits under "Search on Google" when the
 * Play Store (or a browser) is there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class SettingsSearchUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    private fun handle(action: String, pkg: String = "com.android.settings", scheme: String? = null) {
        val pm = shadowOf(app.packageManager)
        val component = ComponentName(pkg, "$pkg.${action.substringAfterLast('.')}")
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(action).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                scheme?.let { addDataScheme(it) }
            },
        )
    }

    private fun launch(test: (LauncherViewModel) -> Unit) {
        val device = FakeDevice(app)
        device.install("com.example.notes")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            waitFor { vm.settingsScreens.value.isNotEmpty() }
            compose.waitForIdle()
            test(vm)
        }
    }

    @Test
    fun `settings screens that open are found, and open when tapped`() {
        handle(Settings.ACTION_WIFI_SETTINGS)
        handle(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
        launch { vm ->
            openDrawer()
            search("wifi")
            assertShown(string(R.string.settings_wifi))
            assertShown(string(R.string.settings_result_source))
            // Bluetooth has no handler here.
            search("bluetooth")
            assertGone(string(R.string.settings_bluetooth))
            // Developer options are off.
            search("developer")
            assertGone(string(R.string.settings_developer_options))
            // Hearth's own settings are always there.
            search("hearth")
            assertShown(string(R.string.home_settings))

            search("wireless")
            compose.onNodeWithText(string(R.string.settings_wifi)).performClick()
            compose.waitForIdle()
            assertEquals(Settings.ACTION_WIFI_SETTINGS, shadowOf(app).nextStartedActivity?.action)

            // Turned on, they're offered from the next time the drawer opens.
            Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
            compose.runOnIdle { vm.onDrawerOpening() }
            waitFor { vm.settingsScreens.value.any { it.screen == SettingsScreen.DeveloperOptions } }
            search("developer")
            assertShown(string(R.string.settings_developer_options))
        }
    }

    @Test
    fun `the play store row shows under the google row only when it can open`() {
        launch {
            openDrawer()
            search("notes")
            assertShown(app.getString(R.string.search_web, "notes"))
            assertGone(app.getString(R.string.search_play_store, "notes"))
        }
    }

    @Test
    fun `the play store row searches the play store`() {
        handle(Intent.ACTION_VIEW, pkg = "com.android.vending", scheme = "market")
        launch { vm ->
            waitFor { vm.searchEntryPoints.value.playStore }
            openDrawer()
            search("notes")
            assertShown(app.getString(R.string.search_web, "notes"))
            compose.onNodeWithText(app.getString(R.string.search_play_store, "notes")).performClick()
            compose.waitForIdle()
            val started = shadowOf(app).nextStartedActivity
            assertEquals("market://search?q=notes&c=apps", started?.dataString)
            assertEquals("com.android.vending", started?.`package`)
        }
    }

    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(LOAD_TIMEOUT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun openDrawer() {
        compose.onNodeWithContentDescription(string(R.string.search_hint)).performClick()
        compose.waitForIdle()
    }

    private fun search(text: String) {
        val field = compose.onNode(hasSetTextAction())
        field.performTextClearance()
        field.performTextInput(text)
        compose.waitForIdle()
    }

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun assertShown(text: String) = assertTrue("$text isn't shown", count(compose.onAllNodesWithText(text)) > 0)
    private fun assertGone(text: String) = assertTrue("$text is shown", count(compose.onAllNodesWithText(text)) == 0)

    private companion object {
        const val LOAD_TIMEOUT_MS = 5_000L
    }
}
