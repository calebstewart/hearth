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
    private var vm: LauncherViewModel? = null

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
        // Nothing of this test's may still run in the next: it would pin, unpin or record
        // (FakeSystem is shared) in the middle of it.
        vm?.let { runCatching { settle(it) } }
        store?.clear()
    }

    private fun viewModel(): LauncherViewModel {
        val s = ViewModelStore().also { store = it }
        return ViewModelProvider(s, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[LauncherViewModel::class.java].also { vm = it }
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        fail("timed out waiting for $what")
    }

    /**
     * Run the main looper until it and [vm]'s background work are done: tidying the layout for
     * the app list, and pinned shortcuts' queries, pins and unpins (#171). Assert on pins after
     * this, not after polling for one: another pin may still be on its way.
     */
    private fun settle(vm: LauncherViewModel) {
        val looper = shadowOf(Looper.getMainLooper())
        var quiet = 0
        repeat(1000) {
            looper.idle()
            // Twice in a row: work finishing on another thread may post to the main thread.
            quiet = if (vm.backgroundIdle && looper.isIdle) quiet + 1 else 0
            if (quiet == 2) return
            Thread.sleep(5)
        }
        fail("background work didn't finish")
    }

    /** [vm] has the app list, and is done with what it does with it at start-up. */
    private fun started(vm: LauncherViewModel) {
        waitUntil("the app list") { vm.repo.apps.value.isNotEmpty() }
        settle(vm)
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
        assertEquals(1, vm.undoRemoval(offer!!)?.page)
        assertEquals(before, layout())
        assertNull("undone once", vm.undo.value)
        assertNull(vm.undoRemoval(offer))

        // An item out of the dock's folder: the folder turns back into d, then is whole again.
        val c = layout()[dock(1)].let { (it as WorkspaceItem.Folder).children[0] }
        assertTrue(vm.removeFromFolder(dock(1), 0, c))
        assertTrue(layout()[dock(1)] is WorkspaceItem.App)
        assertEquals(UndoneRemoval(-1), vm.undoRemoval(vm.undo.value!!))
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

    // Undo with shortcuts that can't be pinned again (#164)

    private fun shortcut(pkg: String, id: String) = StoredItem.Shortcut(pkg, id, device.serial(device.me))

    /** com.example.a, and a pinned shortcut in each of mail and chat; chat's can't be pinned again. */
    private fun shortcutApps() {
        listOf("a", "mail", "chat").forEach { device.install("com.example.$it") }
        device.pinShortcut("com.example.mail", "inbox", "Inbox")
        device.pinShortcut("com.example.chat", "alice", "Alice")
        FakeSystem.pinRefused += "com.example.chat"
    }

    private fun pinnedFor(pkg: String) = FakeSystem.pinCalls.lastOrNull { it.first == pkg }?.second

    @Test
    fun `undo of a shortcut that can't be pinned again is refused`() {
        shortcutApps()
        device.storeLayout(listOf(placed(stored("com.example.a"), Container.Home, 0, 0), placed(shortcut("com.example.chat", "alice"), Container.Home, 1, 0)))
        val vm = viewModel()
        waitUntil("the tiles") { vm.homeItems.value.size == 2 }
        started(vm)
        assertTrue(vm.remove(home(1, 0)))
        val after = layout()
        assertNull(vm.undoRemoval(vm.undo.value!!))
        assertEquals(after, layout())
    }

    @Test
    fun `a folder comes back without the shortcuts that can't be pinned again`() {
        shortcutApps()
        device.storeLayout(
            listOf(
                placed(StoredItem.Folder(5, "Mixed", listOf(stored("com.example.a"), shortcut("com.example.chat", "alice"), shortcut("com.example.mail", "inbox"))), Container.Home, 1, 0),
                placed(StoredItem.Folder(6, "Pair", listOf(stored("com.example.a"), shortcut("com.example.chat", "alice"))), Container.Home, 2, 0),
            ),
        )
        val vm = viewModel()
        waitUntil("the tiles") { vm.homeItems.value.size == 2 }
        started(vm)
        val mixed = layout()[home(1, 0)] as WorkspaceItem.Folder
        val pair = layout()[home(2, 0)] as WorkspaceItem.Folder
        val isChat = { item: WorkspaceItem -> item is WorkspaceItem.Shortcut && item.packageName == "com.example.chat" }

        assertTrue(vm.remove(home(1, 0)))
        settle(vm)
        assertEquals(UndoneRemoval(0, someShortcutsDropped = true), vm.undoRemoval(vm.undo.value!!))
        assertEquals(mixed.copy(children = mixed.children.filterNot(isChat)), layout()[home(1, 0)])
        assertTrue("mail's shortcut pinned again", "inbox" in pinnedFor("com.example.mail")!!)

        // One item left: the folder turns back into it, where the folder was.
        assertTrue(vm.remove(home(2, 0)))
        assertEquals(UndoneRemoval(0, someShortcutsDropped = true), vm.undoRemoval(vm.undo.value!!))
        assertEquals(pair.children.single { !isChat(it) }, layout()[home(2, 0)])
    }

    @Test
    fun `shortcuts pinned again for an undo that is then refused are unpinned`() {
        shortcutApps()
        device.storeLayout(
            listOf(
                placed(StoredItem.Folder(5, "Mixed", listOf(stored("com.example.a"), shortcut("com.example.mail", "inbox"), shortcut("com.example.chat", "alice"))), Container.Dock, 0),
            ),
        )
        val vm = viewModel()
        started(vm)
        assertEquals(1, layout().size)
        assertTrue(vm.remove(dock(0)))
        settle(vm)
        assertEquals("mail's shortcut unpinned", emptySet<String>(), pinnedFor("com.example.mail"))
        // a is put in the dock meanwhile: the folder can't come back there (a second copy of a).
        val a = (vm.undo.value!!.removal.placed.key as WorkspaceItem.Folder).children[0]
        assertTrue(prefs.updateWorkspace { it.add(a, Container.Dock, vm.grid.value) })
        val calls = FakeSystem.pinCalls.size

        assertNull(vm.undoRemoval(vm.undo.value!!))
        assertTrue("pinned for the undo", FakeSystem.pinCalls.drop(calls).any { it.first == "com.example.mail" && "inbox" in it.second })
        settle(vm)
        assertEquals("unpinned again", emptySet<String>(), pinnedFor("com.example.mail"))
        assertEquals(mapOf(dock(0) to a), layout().filterKeys { it.container == Container.Dock })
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
