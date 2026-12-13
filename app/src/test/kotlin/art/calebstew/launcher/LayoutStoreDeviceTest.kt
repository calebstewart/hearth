package art.calebstew.launcher

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.os.Looper
import android.os.UserManager
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import art.calebstew.launcher.FakeDevice.Companion.placed
import art.calebstew.launcher.backup.Backup
import art.calebstew.launcher.backup.LayoutFile
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.GridSize
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.HiddenApp
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.PillApp
import art.calebstew.launcher.data.PillButton
import art.calebstew.launcher.data.ProfileInfo
import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.StoredItem
import art.calebstew.launcher.data.UnavailableReason
import art.calebstew.launcher.data.Workspace
import art.calebstew.launcher.data.WorkspaceFormat
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.data.knownKind
import art.calebstew.launcher.data.mayPlaceOnHome
import art.calebstew.launcher.data.unavailableReason
import art.calebstew.launcher.safemode.SafeModeLayout
import art.calebstew.launcher.widgets.PendingWidget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * The layout store through the real system services (#112): safe-mode resets seen by a
 * layout loaded before, profiles of unknown kind, *Re-add widget*, importing your own
 * export, and layouts of newer versions left by a downgrade.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [LauncherAppsShadow::class, UserManagerShadow::class, CalendarPermissionShadow::class])
class LayoutStoreDeviceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var device: FakeDevice
    private var store: ViewModelStore? = null
    private val GRID = GridSize(homeColumns = 4, homeRows = 5, dockSlots = 4)

    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun stored(pkg: String, user: Long) = StoredItem.App("$pkg/$pkg.Main", user)
    private fun storedText(): String? =
        app.getSharedPreferences(LauncherPrefs.PREFS, Context.MODE_PRIVATE).getString(SafeModeLayout.KEY_LAYOUT, null)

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

    // Safe mode

    @Test
    fun `a safe-mode reset is seen by a layout loaded before it, and not undone by its next change`() {
        val me = device.serial(device.me)
        device.storeLayout(
            listOf(
                placed(stored("com.example.a", me), Container.Home, 0, 0),
                placed(StoredItem.Shortcut("com.example.chat", "alice", me), Container.Home, 1, 0),
            ),
        )
        val prefs = LauncherPrefs.get(app)
        assertEquals(2, prefs.workspace.value.items.size)

        assertTrue(SafeModeLayout.resetAll(app))
        assertTrue("the reset is shown at once", prefs.workspace.value.items.isEmpty())
        // The shortcut is only in safe mode's backup now: still placed, so it stays pinned.
        assertEquals(listOf(ShortcutKey("com.example.chat", "alice", device.me)), prefs.placedShortcuts(prefs.workspace.value))

        val b = WorkspaceItem.App(AppKey(ComponentName("com.example.b", "com.example.b.Main"), device.me))
        assertTrue(prefs.updateWorkspace { it.add(b, Container.Home, GRID) })
        val after = WorkspaceFormat.decode(storedText()!!, WorkspaceFormat.CURRENT).workspace.items.map { it.key }
        assertEquals(listOf(stored("com.example.b", me)), after)
    }

    @Test
    fun `a layout written under a loaded one is read again before its next change`() {
        val me = device.serial(device.me)
        device.storeLayout(listOf(placed(stored("com.example.a", me), Container.Home, 0, 0)))
        val prefs = LauncherPrefs.get(app)
        // Written directly, without telling it (as a reset racing with a change would be).
        val c = placed(stored("com.example.c", me), Container.Dock, 0)
        app.getSharedPreferences(LauncherPrefs.PREFS, Context.MODE_PRIVATE).edit()
            .putString(SafeModeLayout.KEY_LAYOUT, WorkspaceFormat.encode(Workspace(listOf(c)))).commit()

        val b = WorkspaceItem.App(AppKey(ComponentName("com.example.b", "com.example.b.Main"), device.me))
        assertTrue(prefs.updateWorkspace { it.add(b, Container.Home, GRID) })
        val after = WorkspaceFormat.decode(storedText()!!, WorkspaceFormat.CURRENT).workspace.items.map { it.key }.toSet()
        assertEquals(setOf(stored("com.example.c", me), stored("com.example.b", me)), after)
    }

    // Profiles of unknown kind

    @Test
    fun `nothing of a profile of unknown kind is placed or shown on home`() {
        // A profile whose type can't be read (LauncherApps.getLauncherUserInfo gives nothing):
        // listed as work, but it might be private space.
        val unknown = device.addProfile(12, UserManager.USER_TYPE_PROFILE_MANAGED, paused = false)
        FakeSystem.profileTypes.remove(unknown)
        val secret = device.install("com.example.secret", unknown)
        val mine = device.install("com.example.mine")
        device.storeLayout(listOf(placed(stored(secret.packageName, device.serial(unknown)), Container.Home, 0, 0)))

        val vm = viewModel()
        waitUntil("the profiles") { vm.appsState.value.profileOf(unknown) != null && vm.homeItems.value.isNotEmpty() }
        assertFalse(vm.appsState.value.profileOf(unknown)!!.kindKnown)

        assertFalse(vm.addToHome(AppKey(secret, unknown)))
        assertFalse(vm.pinToDock(AppKey(secret, unknown)))
        assertTrue(vm.addToHome(AppKey(mine, device.me)))

        // The entry already there shows as a placeholder that gives nothing away.
        waitUntil("the tiles") { vm.homeItems.value.size == 2 }
        val tile = vm.homeItems.value.single { it.pos == home(0, 0) }.tile as Tile.Unavailable
        assertEquals(UnavailableReason.Hidden, tile.reason)
        assertNull(tile.app)

        // The pin sheet (AddShortcutActivity) classifies it the same way: refused.
        val launcherApps = app.getSystemService(LauncherApps::class.java)
        assertNull(AppRepository.knownKindOf(launcherApps, unknown))
        assertFalse(isPlaceable(AppRepository.knownKindOf(launcherApps, unknown)))
        assertTrue(isPlaceable(AppRepository.knownKindOf(launcherApps, device.me)))
    }

    @Test
    fun `a paused work profile's apps still show as paused, with their last known icon`() {
        // Its type is known (getLauncherUserInfo answers for a paused profile too), so the
        // unknown-kind rule must not turn its items into generic Hidden placeholders (#31).
        val work = device.addProfile(11, UserManager.USER_TYPE_PROFILE_MANAGED, paused = false)
        val mail = device.install("com.example.mail", work)
        device.storeLayout(listOf(placed(stored(mail.packageName, device.serial(work)), Container.Home, 0, 0)))

        val vm = viewModel()
        waitUntil("the work app") { vm.homeItems.value.singleOrNull()?.tile is Tile.App }

        FakeSystem.quiet += work
        vm.onHomeVisible()
        waitUntil("the paused placeholder") { vm.homeItems.value.singleOrNull()?.tile is Tile.Unavailable }
        val tile = vm.homeItems.value.single().tile as Tile.Unavailable
        assertEquals(UnavailableReason.WorkPaused, tile.reason)
        assertEquals(AppKey(mail, work), tile.app?.key)
        assertTrue(vm.appsState.value.profileOf(work)!!.kindKnown)
    }

    @Test
    fun `profile rules for home`() {
        val user = device.me
        assertTrue(mayPlaceOnHome(ProfileInfo(user, ProfileKind.Work, paused = false)))
        assertFalse(mayPlaceOnHome(ProfileInfo(user, ProfileKind.Private, paused = false)))
        assertFalse(mayPlaceOnHome(ProfileInfo(user, ProfileKind.Work, paused = false, kindKnown = false)))
        assertFalse(mayPlaceOnHome(null as ProfileInfo?))
        assertTrue(mayPlaceOnHome(null as ProfileInfo?, isMainProfile = true))
        val unknown = ProfileInfo(user, ProfileKind.Work, paused = false, kindKnown = false)
        assertEquals(UnavailableReason.Hidden, unavailableReason(unknown.knownKind(), paused = false))
    }

    // Re-add widget

    @Test
    fun `a re-added widget replaces its placeholder even if that moved meanwhile`() {
        val me = device.serial(device.me)
        device.install("com.example.clock")
        val provider = ComponentName("com.example.clock", "com.example.clock.Widget")
        val placeholder = StoredItem.PendingWidget(provider.flattenToString(), me)
        device.storeLayout(
            listOf(
                placed(stored("com.example.clock", me), Container.Home, 0, 0),
                placed(placeholder, Container.Home, 0, 1, span = Span(2, 2)),
            ),
        )
        val vm = viewModel()
        waitUntil("the layout") { vm.homeItems.value.size == 2 }
        // Bound and configured meanwhile: the icon above it went, and it moved up a row.
        val pending = PendingWidget(42, provider, device.me, Span(2, 2), replaces = home(0, 1))
        vm.prefs.updateWorkspace { ws ->
            Workspace(ws.items.filter { it.pos != home(0, 0) }.map { if (it.pos == home(0, 1)) it.copy(pos = home(0, 0)) else it })
        }

        assertEquals(0, vm.finishAddWidget(pending))
        val items = vm.prefs.workspace.value.items
        assertEquals(listOf(WorkspaceItem.Widget(42, provider, device.me)), items.map { it.key })
        assertEquals(home(0, 0), items.single().pos)
        assertEquals(Span(2, 2), items.single().span)
    }

    // Import

    @Test
    fun `hidden apps are exported and imported, by profile`() {
        val me = device.serial(device.me)
        val settings = LauncherSettings(app)
        settings.hideApp(HiddenApp("com.example.maps", me))
        settings.hideApp(HiddenApp("com.example.slack", 10))
        settings.setShowHiddenInSearch(false)
        val export = Backup.export(app)
        settings.unhideAllApps()
        settings.setShowHiddenInSearch(true)

        // This install's own file: as it was.
        assertTrue(Backup.import(app, export))
        assertEquals(setOf("com.example.maps#$me", "com.example.slack#10"), settings.hiddenApps.value)
        assertFalse(settings.showHiddenInSearch.value)

        // Another device's, whose main profile had another serial: its main profile's entries
        // are this one's; others keep their serials.
        val other = LayoutFile.decode(export)!!.copy(mainUser = me + 5, install = "another install")
        val prefs = other.prefs.toMutableMap()
        prefs[LauncherSettings.PREFS] = prefs.getValue(LauncherSettings.PREFS) +
            (LauncherSettings.KEY_HIDDEN_APPS to setOf("com.example.notes#${me + 5}", "com.example.slack#10"))
        assertTrue(Backup.import(app, LayoutFile.encode(other.copy(prefs = prefs))))
        assertEquals(setOf("com.example.notes#$me", "com.example.slack#10"), settings.hiddenApps.value)
    }

    @Test
    fun `the search pill's app is exported and imported, by profile, or dropped`() {
        val me = device.serial(device.me)
        val settings = LauncherSettings(app)
        val maps = ComponentName("com.example.maps", "com.example.maps.Main")
        settings.setPillApp(PillApp(maps, me))
        val export = Backup.export(app)
        settings.setPillButton(PillButton.None)

        // This install's own file: as it was.
        assertTrue(Backup.import(app, export))
        assertEquals(PillButton.App, settings.pillButton.value)
        assertEquals(PillApp(maps, me).key, settings.pillApp.value)

        // Another device's, whose main profile had another serial: mapped to this one's.
        val other = LayoutFile.decode(export)!!.copy(mainUser = me + 5, install = "another install")
        fun importWithApp(key: String) {
            val prefs = other.prefs.toMutableMap()
            prefs[LauncherSettings.PREFS] = prefs.getValue(LauncherSettings.PREFS) + (LauncherSettings.KEY_PILL_APP to key)
            assertTrue(Backup.import(app, LayoutFile.encode(other.copy(prefs = prefs))))
        }
        importWithApp(PillApp(maps, me + 5).key)
        assertEquals(PillApp(maps, me).key, settings.pillApp.value)
        // A profile that can't be here (this device's main serial, on the other device): dropped.
        importWithApp(PillApp(maps, me).key)
        assertEquals(null, settings.pillApp.value)
    }

    @Test
    fun `importing this install's own export keeps the widgets still bound`() {
        val me = device.serial(device.me)
        device.install("com.example.clock")
        val provider = device.bindWidget(7, "com.example.clock", "Clock", reconfigurable = false)
        val live = StoredItem.Widget(7, provider.flattenToString(), me)
        // Removed since the export: its id isn't bound any more.
        val removed = StoredItem.Widget(8, provider.flattenToString(), me)
        device.storeLayout(
            listOf(placed(live, Container.Home, 0, 0, span = Span(2, 2)), placed(removed, Container.Home, 2, 0, span = Span(2, 2))),
        )
        val prefs = LauncherPrefs.get(app)
        val export = Backup.export(app)

        assertTrue(Backup.import(app, export))
        assertEquals(
            listOf(WorkspaceItem.Widget(7, provider, device.me), WorkspaceItem.Unresolved(StoredItem.PendingWidget(provider.flattenToString(), me))),
            prefs.workspace.value.items.map { it.key },
        )

        // Another install's file (or one that doesn't say): every widget is to be added again.
        val other = LayoutFile.decode(export)!!.copy(install = "another install")
        assertTrue(Backup.import(app, LayoutFile.encode(other)))
        assertTrue(prefs.workspace.value.items.all { (it.key as? WorkspaceItem.Unresolved)?.stored is StoredItem.PendingWidget })
    }

    // Downgrade

    @Test
    fun `widgets in layouts of a newer version stay referenced`() {
        val me = device.serial(device.me)
        device.storeLayout(listOf(placed(StoredItem.Widget(3, "a/.W", me), Container.Home, 0, 0)))
        val newer = """{"container":"Home","page":0,"x":0,"y":0,"item":{"kind":"stack","items":[{"kind":"widget","id":40}]}}"""
        app.getSharedPreferences(LauncherPrefs.PREFS, Context.MODE_PRIVATE).edit()
            .putString("workspace_v${WorkspaceFormat.CURRENT + 1}", newer)
            .putString("workspace_v${WorkspaceFormat.CURRENT + 2}_backup", """{"item":{"kind":"widget","id":41}}""")
            .commit()
        assertEquals(setOf(3, 40, 41), LauncherPrefs.get(app).referencedWidgetIds())
    }
}
