package art.calebstew.launcher.data

import android.content.ComponentName
import art.calebstew.launcher.FakeDevice
import art.calebstew.launcher.LauncherAppsShadow
import art.calebstew.launcher.UserManagerShadow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Placed apps whose launcher activity changed, and archived apps (#107), through the real
 * app list and layout store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [LauncherAppsShadow::class, UserManagerShadow::class])
class AppIdentityDeviceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var device: FakeDevice

    private fun home(x: Int, y: Int) = ItemPos(Container.Home, x, y)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)

    @Before
    fun setUp() {
        FakeDevice.resetSingletons()
        device = FakeDevice(app)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun listing(): AppRepository {
        val repo = AppRepository(app, scope)
        repo.reload()
        runBlocking { withTimeout(5_000) { repo.state.first { it.apps.isNotEmpty() } } }
        return repo
    }

    @Test
    fun `entries of a renamed activity point at the new one, without duplicates`() {
        val main = device.install("com.example.icons", activity = "IconBlue")
        device.install("com.example.notes")
        val serial = device.serial(device.me)
        fun stored(component: String) = StoredItem.App(component, serial)
        device.storeLayout(
            listOf(
                PlacedItem(stored("com.example.icons/.IconRed"), home(0, 0)),
                PlacedItem(StoredItem.Folder(1, "", listOf(stored("com.example.notes/.Main"), stored("com.example.icons/.IconRed"))), home(1, 0)),
                PlacedItem(stored(main.flattenToString()), dock(0)),
                PlacedItem(stored("com.example.icons/.IconRed"), dock(1)),
                // Not installed: left for pruning, not touched here.
                PlacedItem(stored("com.example.gone/.Main"), home(2, 0)),
            ),
        )
        val prefs = LauncherPrefs.get(app)
        prefs.replaceChangedActivities(listing().state.value.apps)

        val user = device.me
        val icons = WorkspaceItem.App(AppKey(main, user))
        val notes = WorkspaceItem.App(AppKey(ComponentName("com.example.notes", "com.example.notes.Main"), user))
        assertEquals(
            mapOf(
                home(0, 0) to icons,
                home(1, 0) to WorkspaceItem.Folder(1, "", listOf(notes, icons)),
                dock(0) to icons,
                home(2, 0) to WorkspaceItem.App(AppKey(ComponentName("com.example.gone", "com.example.gone.Main"), user)),
            ),
            prefs.workspace.value.items.associate { it.pos to it.key },
        )
    }

    @Test
    fun `an archived app is listed as archived and counts as installed`() {
        device.install("com.example.saved", archived = true)
        device.install("com.example.kept")
        val repo = listing()
        val byPackage = repo.state.value.apps.associateBy { it.packageName }
        assertTrue(byPackage.getValue("com.example.saved").isArchived)
        assertFalse(byPackage.getValue("com.example.kept").isArchived)
        assertTrue(repo.isInstalled("com.example.saved", device.me))
        assertFalse(repo.isInstalled("com.example.never", device.me))
    }
}
