package art.calebstew.launcher.ui

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import android.os.UserManager
import android.speech.RecognizerIntent
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import art.calebstew.launcher.CalendarPermissionShadow
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.FakeSystem
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.MainActivity
import art.calebstew.launcher.R
import art.calebstew.launcher.SettingsActivity
import art.calebstew.launcher.UserManagerShadow
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.PillApp
import art.calebstew.launcher.data.PillButton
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
 * The search pill's configurable button (#126), on the real home screen: each choice shows
 * its buttons on the parked pill, an app choice opens the app, and a choice that doesn't
 * resolve (an uninstalled app, a private space one) shows no button.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h914dp-xxhdpi", shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class PillButtonUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private fun string(id: Int) = app.getString(id)
    private fun pkg(name: String) = "com.example.$name"
    private val openMaps get() = app.getString(R.string.pill_open_app, pkg("maps"))
    private lateinit var device: FakeDevice

    @Before
    fun setUp() = FakeDevice.resetSingletons()

    /** The Google app handles voice search and Lens. */
    private fun googleApp() {
        handle(RecognizerIntent.ACTION_WEB_SEARCH)
        handle(Intent.ACTION_VIEW, scheme = "google")
    }

    private fun handle(action: String, scheme: String? = null) {
        val component = ComponentName(GOOGLE_APP, "$GOOGLE_APP.${action.substringAfterLast('.')}")
        val pm = shadowOf(app.packageManager)
        pm.addActivityIfNotPresent(component)
        pm.addIntentFilterForActivity(
            component,
            IntentFilter(action).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                scheme?.let { addDataScheme(it) }
            },
        )
    }

    private fun launch(setUp: (LauncherSettings) -> Unit = {}, test: (LauncherViewModel) -> Unit) {
        device = FakeDevice(app)
        device.install(pkg("maps"))
        device.install(pkg("notes"))
        setUp(LauncherSettings(app))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: LauncherViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[LauncherViewModel::class.java] }
            waitFor { vm.appsState.value.apps.isNotEmpty() }
            compose.waitForIdle()
            test(vm)
        }
    }

    @Test
    fun `by default the pill keeps its mic and Lens buttons`() {
        googleApp()
        launch { vm ->
            waitFor { vm.searchEntryPoints.value.voice != null && vm.searchEntryPoints.value.lens != null }
            assertButtons(voice = true, lens = true, app = false)
        }
    }

    @Test
    fun `each choice shows its own buttons, and none shows nothing`() {
        googleApp()
        launch { vm ->
            waitFor { vm.searchEntryPoints.value.voice != null && vm.searchEntryPoints.value.lens != null }
            choose(vm, PillButton.Voice)
            assertButtons(voice = true, lens = false, app = false)
            choose(vm, PillButton.Lens)
            assertButtons(voice = false, lens = true, app = false)
            choose(vm, PillButton.None)
            assertButtons(voice = false, lens = false, app = false)
            choose(vm, PillButton.VoiceAndLens)
            assertButtons(voice = true, lens = true, app = false)
        }
    }

    @Test
    fun `a voice choice without voice search shows no button`() {
        launch(setUp = { it.setPillButton(PillButton.Voice) }) {
            assertButtons(voice = false, lens = false, app = false)
        }
    }

    @Test
    fun `an app choice shows the app, and tapping it opens it`() {
        googleApp()
        launch(setUp = { it.setPillApp(PillApp(ComponentName(pkg("maps"), "${pkg("maps")}.Main"), device.serial(device.me))) }) { vm ->
            waitFor { vm.pillApp.value != null }
            compose.waitForIdle()
            assertButtons(voice = false, lens = false, app = true)
            compose.onNodeWithContentDescription(openMaps).performClick()
            compose.waitForIdle()
            assertEquals(listOf(ComponentName(pkg("maps"), "${pkg("maps")}.Main")), FakeSystem.launched.toList())
        }
    }

    @Test
    fun `an app that's gone shows no button`() {
        googleApp()
        launch(setUp = { it.setPillApp(PillApp(ComponentName(pkg("slack"), "${pkg("slack")}.Main"), device.serial(device.me))) }) { vm ->
            waitFor { vm.searchEntryPoints.value.voice != null }
            assertEquals(null, vm.pillApp.value)
            // Not the mic and Lens either: the choice was an app.
            assertButtons(voice = false, lens = false, app = false)
        }
    }

    @Test
    fun `a private space app is never the pill's button`() {
        launch(
            setUp = {
                val private = device.addProfile(11, UserManager.USER_TYPE_PROFILE_PRIVATE, paused = false)
                device.install(pkg("bank"), private)
                it.setPillApp(PillApp(ComponentName(pkg("bank"), "${pkg("bank")}.Main"), device.serial(private)))
            },
        ) { vm ->
            waitFor { vm.appsState.value.apps.any { it.packageName == pkg("bank") } }
            compose.waitForIdle()
            assertEquals(null, vm.pillApp.value)
            assertGone(app.getString(R.string.pill_open_app, pkg("bank")))
        }
    }

    @Test
    fun `settings choose an app for the pill`() {
        device = FakeDevice(app)
        device.install(pkg("maps"))
        val private = device.addProfile(11, UserManager.USER_TYPE_PROFILE_PRIVATE, paused = false)
        device.install(pkg("bank"), private)
        val settings = LauncherSettings(app)
        ActivityScenario.launch(SettingsActivity::class.java).use {
            val list = compose.onNode(hasScrollAction())
            list.performScrollToNode(hasText(string(R.string.settings_pill_button)))
            compose.onNodeWithText(string(R.string.pill_button_app)).performClick()
            compose.waitForIdle()
            // The picker: personal apps, never private space's.
            waitFor { count(compose.onAllNodes(hasText(pkg("maps")))) > 0 }
            assertGone(pkg("bank"))
            compose.onNodeWithText(pkg("maps")).performClick()
            compose.waitForIdle()
            assertEquals(PillButton.App, settings.pillButton.value)
            assertEquals(PillApp(ComponentName(pkg("maps"), "${pkg("maps")}.Main"), device.serial(device.me)).key, settings.pillApp.value)
            // Shown with a Change button.
            list.performScrollToNode(hasText(pkg("maps")))
            assertTrue(count(compose.onAllNodesWithContentDescription(string(R.string.settings_pill_app_change_description))) == 1)

            // Another choice, then App again: back to the same app, without asking.
            compose.onNodeWithText(string(R.string.pill_button_none)).performClick()
            compose.waitForIdle()
            assertEquals(PillButton.None, settings.pillButton.value)
            compose.onNodeWithText(string(R.string.pill_button_app)).performClick()
            compose.waitForIdle()
            assertEquals(PillButton.App, settings.pillButton.value)
            assertGone(string(R.string.settings_pill_app_choose))
        }
    }

    private fun choose(vm: LauncherViewModel, choice: PillButton) {
        compose.runOnIdle { vm.settings.setPillButton(choice) }
        waitFor { vm.settings.pillButton.value == choice }
        compose.waitForIdle()
    }

    private fun assertButtons(voice: Boolean, lens: Boolean, app: Boolean) {
        assertEquals("mic", voice, count(compose.onAllNodesWithContentDescription(string(R.string.voice_search))) > 0)
        assertEquals("Lens", lens, count(compose.onAllNodesWithContentDescription(string(R.string.google_lens))) > 0)
        assertEquals("app", app, count(compose.onAllNodesWithContentDescription(openMaps)) > 0)
    }

    private fun waitFor(condition: () -> Boolean) = compose.waitUntil(LOAD_TIMEOUT_MS) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun count(nodes: SemanticsNodeInteractionCollection) = nodes.fetchSemanticsNodes(atLeastOneRootRequired = false).size
    private fun assertGone(text: String) = assertTrue("$text is shown", count(compose.onAllNodes(hasText(text))) == 0 &&
        count(compose.onAllNodesWithContentDescription(text)) == 0)

    private companion object {
        const val LOAD_TIMEOUT_MS = 5_000L
        const val GOOGLE_APP = "com.google.android.googlequicksearchbox"
    }
}
