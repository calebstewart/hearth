package art.calebstew.launcher

import android.content.Context
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.safemode.SafeModeLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Polish batch (#128) through the view model and the real layout store: undo after *Remove*,
 * *Add to home screen* on the page last shown, *Move to page N*, and *Suggest app again*.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class HomePolishDeviceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var device: FakeDevice
    private var store: ViewModelStore? = null

    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun stored(pkg: String) = StoredItem.App("$pkg/$pkg.Main", device.serial(device.me))

    @Before
    fun setUp() {
        FakeDevice.resetSingletons()
        device = FakeDevice(app)
    }

    @After
    fun tearDown() {
        store?.clear()
    }

    private fun viewModel(): LauncherViewModel {
        val s = ViewModelStore().also { store = it }
        return ViewModelProvider(s, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[LauncherViewModel::class.java]
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("timed out waiting for $what")
    }

    private val prefs get() = LauncherPrefs.get(app)
    private fun layout() = prefs.workspace.value.items.associate { it.pos to it.key }

    @Test
    fun `undo puts a removed icon, folder or folder item back exactly`() {
        listOf("a", "b", "c", "d").forEach { device.install("com.example.$it") }
        device.storeLayout(
            listOf(
                placed(stored("com.example.a"), Container.Home, 0, 0),
                placed(stored("com.example.b"), Container.Home, 2, 3, page = 1),
                placed(stored("com.example.c"), Container.Home, 0, 0, page = 2),
                placed(StoredItem.Folder(5, "Pair", listOf(stored("com.example.c"), stored("com.example.d"))), Container.Dock, 1),
            ),
        )
        val vm = viewModel()
        waitUntil("the tiles") { vm.homeItems.value.size == 3 }
        val before = layout()

        // The only icon of page 1: the page goes, and comes back with the undo.
        assertTrue(vm.remove(home(2, 3, page = 1)))
        assertEquals(home(0, 0, page = 1), prefs.workspace.value.items.single { it.pos.container == Container.Home && it.pos.page == 1 }.pos)
        val offer = vm.undo.value
        assertNotNull(offer)
        assertEquals(1, vm.undoRemoval(offer!!))
        assertEquals(before, layout())
        assertNull("undone once", vm.undo.value)
        assertNull(vm.undoRemoval(offer))

        // An item out of the dock's folder: the folder turns back into d, then is whole again.
        val c = layout()[dock(1)].let { (it as WorkspaceItem.Folder).children[0] }
        assertTrue(vm.removeFromFolder(dock(1), 0, c))
        assertTrue(layout()[dock(1)] is WorkspaceItem.App)
        assertEquals(-1, vm.undoRemoval(vm.undo.value!!))
        assertEquals(before, layout())

        // A newer removal replaces the offer; one dismissed can't be undone.
        assertTrue(vm.remove(home(0, 0)))
        val first = vm.undo.value!!
        assertTrue(vm.remove(dock(1)))
        assertNull(vm.undoRemoval(first))
        val second = vm.undo.value!!
        vm.dismissUndo(second)
        assertNull(vm.undo.value)
        assertNull(vm.undoRemoval(second))
    }

    @Test
    fun `a removed widget isn't offered for undo, as its id is freed`() {
        device.install("com.example.clock")
        val provider = device.bindWidget(7, "com.example.clock", "Clock", reconfigurable = false)
        device.storeLayout(listOf(placed(StoredItem.Widget(7, provider.flattenToString(), device.serial(device.me)), Container.Home, 0, 0, span = Span(2, 2))))
        val vm = viewModel()
        waitUntil("the widget") { vm.homeItems.value.isNotEmpty() }
        assertTrue(vm.remove(home(0, 0)))
        assertNull(vm.undo.value)
    }

    @Test
    fun `undo is still offered while safe mode's backup holds a widget`() {
        device.install("com.example.a")
        device.install("com.example.clock")
        val provider = device.bindWidget(7, "com.example.clock", "Clock", reconfigurable = false)
        val widget = placed(StoredItem.Widget(7, provider.flattenToString(), device.serial(device.me)), Container.Home, 0, 0, span = Span(2, 2))
        device.storeLayout(listOf(widget, placed(stored("com.example.a"), Container.Home, 0, 3)))
        // A reset from safe mode keeps the layout from before it (with its widget) as a backup.
        val stored = app.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        stored.edit().putString(SafeModeLayout.KEY_BACKUP, stored.getString(SafeModeLayout.KEY_LAYOUT, null)).commit()
        val vm = viewModel()
        waitUntil("the tiles") { vm.homeItems.value.size == 2 }
        assertTrue(vm.remove(home(0, 3)))
        assertNotNull("an app holds no widget id", vm.undo.value)
        assertTrue(vm.remove(home(0, 0)))
        assertNull("a widget still isn't offered", vm.undo.value)
    }

    @Test
    fun `add to home goes on the page last shown, and move to page moves an icon there`() {
        listOf("a", "b").forEach { device.install("com.example.$it") }
        val c = device.install("com.example.c")
        device.storeLayout(
            listOf(
                placed(stored("com.example.a"), Container.Home, 0, 0),
                placed(stored("com.example.b"), Container.Home, 0, 0, page = 1),
            ),
        )
        val vm = viewModel()
        waitUntil("the tiles") { vm.homeItems.value.size == 2 }
        vm.lastHomePage = 1
        assertTrue(vm.addToHome(AppKey(c, device.me)))
        assertEquals(home(1, 0, page = 1), prefs.workspace.value.items.last().pos)

        val a = layout()[home(0, 0)]!!
        assertEquals(1, vm.moveToPage(a, home(0, 0), 1))
        // Page 0 is kept even when empty.
        assertEquals(home(2, 0, page = 1), prefs.workspace.value.items.single { it.key == a }.pos)
        assertEquals(2, vm.moveToPage(a, home(2, 0, page = 1), 2))
        // Not where it was any more: refused.
        assertNull(vm.moveToPage(a, home(2, 0, page = 1), 0))
    }

    @Test
    fun `an app taken out of suggestions can be suggested again`() {
        val a = device.install("com.example.a")
        val vm = viewModel()
        waitUntil("the apps") { vm.appsState.value.apps.isNotEmpty() }
        val entry = vm.appsState.value.apps.single { it.key.component == a }
        vm.dontSuggest(entry)
        val settings = LauncherSettings(app)
        assertTrue("com.example.a" in settings.blockedSuggestions.value)
        vm.suggestAgain(entry)
        assertTrue("com.example.a" !in LauncherSettings(app).blockedSuggestions.value)
    }
}
