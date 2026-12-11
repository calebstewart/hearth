package art.calebstew.launcher.data

import art.calebstew.launcher.data.AppIdentity.LauncherActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Placed apps whose launcher activity changed (#107): the rules. */
class AppIdentityTest {
    private fun home(x: Int, y: Int, page: Int = 0) = ItemPos(Container.Home, x, y, page)
    private fun dock(x: Int) = ItemPos(Container.Dock, x)
    private fun folder(id: Long, vararg children: StoredItem) = StoredItem.Folder(id, "", children.toList())
    private fun ws(vararg items: Pair<ItemPos, StoredItem>) = Workspace(items.map { (pos, key) -> PlacedItem(key, pos) })
    private fun Workspace<StoredItem>.layout() = items.associate { it.pos to it.key }

    private val rules = object : FolderRules<StoredItem> {
        override fun childrenOf(key: StoredItem) = (key as? StoredItem.Folder)?.children
        override fun withChildren(folder: StoredItem, children: List<StoredItem>) = (folder as StoredItem.Folder).copy(children = children)
        override fun newFolder(id: Long, children: List<StoredItem>) = StoredItem.Folder(id, "", children)
        override fun folderId(key: StoredItem) = (key as? StoredItem.Folder)?.id
        override fun mayGoInFolder(key: StoredItem) = key is StoredItem.App || key is StoredItem.Shortcut
        override fun isSame(a: StoredItem, b: StoredItem) = a.isSameItem(b)
    }

    private val pkg = "com.example.icons"
    private fun app(cls: String, user: Long = 0) = StoredItem.App("$pkg/$cls", user)
    private val old = app("$pkg.Old")
    private val main = app("$pkg.Main")
    private val other = StoredItem.App("com.example.other/.Main", 0)

    /** The icons app lists only Main (in profile 0); "other" lists its own Main. */
    private val listed = mapOf(
        (pkg to 0L) to listOf(LauncherActivity("$pkg.Main")),
        ("com.example.other" to 0L) to listOf(LauncherActivity("com.example.other.Main")),
    )

    private fun Workspace<StoredItem>.remap(listed: Map<Pair<String, Long>, List<LauncherActivity>> = this@AppIdentityTest.listed) =
        replaceStale(rules) { (it as? StoredItem.App)?.let { app -> AppIdentity.pick(app, listed) } }

    // Choosing the new activity

    @Test
    fun `with one launcher activity, that one`() {
        assertEquals(LauncherActivity("a.Main"), AppIdentity.replacementFor("a.Old", listOf(LauncherActivity("a.Main"))))
        assertNull(AppIdentity.replacementFor("a.Old", emptyList()))
    }

    @Test
    fun `with several, an alias of the vanished activity, else the first listed`() {
        val activities = listOf(LauncherActivity("a.Settings"), LauncherActivity("a.IconBlue", targetClass = "a.Main"))
        assertEquals(LauncherActivity("a.IconBlue", "a.Main"), AppIdentity.replacementFor("a.Main", activities))
        assertEquals(LauncherActivity("a.Settings"), AppIdentity.replacementFor("a.IconRed", activities))
    }

    @Test
    fun `an entry changes only if its package is listed in its profile and its activity is not`() {
        assertEquals(main, AppIdentity.replacement(old, listed))
        // Short form, as stored by older versions.
        assertEquals(main, AppIdentity.replacement(app(".Old"), listed))
        // Still listed, in either form.
        assertNull(AppIdentity.replacement(main, listed))
        assertNull(AppIdentity.replacement(app(".Main"), listed))
        // Not listed in that profile (another profile, paused, uninstalled, mid-update): left alone.
        assertNull(AppIdentity.replacement(app("$pkg.Old", user = 10), listed))
        assertNull(AppIdentity.replacement(StoredItem.App("com.example.gone/.Main", 0), listed))
        assertNull(AppIdentity.replacement(old, mapOf((pkg to 0L) to emptyList())))
        // Unreadable components are left alone.
        assertNull(AppIdentity.replacement(StoredItem.App("nonsense", 0), listed))
    }

    @Test
    fun `the profile is kept`() {
        val work = mapOf((pkg to 10L) to listOf(LauncherActivity("$pkg.Main")))
        assertEquals(app("$pkg.Main", user = 10), AppIdentity.replacement(app("$pkg.Old", user = 10), work))
    }

    // The layout

    @Test
    fun `stale entries on home, in the dock and in folders point at the new activity, in place`() {
        val layout = ws(home(1, 1) to old, dock(0) to old, home(2, 2) to folder(1, other, old))
        assertEquals(
            mapOf(home(1, 1) to main, dock(0) to main, home(2, 2) to folder(1, other, main)),
            layout.remap().layout(),
        )
    }

    @Test
    fun `nothing stale leaves the layout as it is`() {
        val layout = ws(home(0, 0) to main, dock(0) to folder(1, other, main))
        assertSame(layout, layout.remap())
    }

    @Test
    fun `never a second copy in the dock, folders included`() {
        val layout = ws(dock(0) to main, dock(1) to old, dock(2) to folder(1, other, old))
        // The dock's folder is left with one item, so becomes it.
        assertEquals(mapOf(dock(0) to main, dock(2) to other), layout.remap().layout())
    }

    @Test
    fun `never a second copy in a folder`() {
        val layout = ws(home(0, 0) to folder(1, main, old, other))
        assertEquals(mapOf(home(0, 0) to folder(1, main, other)), layout.remap().layout())
    }

    @Test
    fun `never a second copy on the home pages' own cells, but one in a home folder may stay`() {
        val layout = ws(home(0, 0) to main, home(1, 0, page = 1) to old, home(2, 0) to folder(1, other, old))
        assertEquals(mapOf(home(0, 0) to main, home(2, 0) to folder(1, other, main)), layout.remap().layout())
    }

    @Test
    fun `two stale entries that become the same item leave the first`() {
        val layout = ws(home(0, 0) to old, home(1, 0) to app("$pkg.Older"))
        assertEquals(mapOf(home(0, 0) to main), layout.remap().layout())
        val inDock = ws(dock(0) to app("$pkg.Older"), dock(1) to old)
        assertEquals(mapOf(dock(0) to main), inDock.remap().layout())
    }

    @Test
    fun `a guess among several entry points is never removed as a copy`() {
        // The app lists Contacts and Phone; Phone's activity vanished and no alias stands for it.
        val dialer = "com.example.dialer"
        val contacts = StoredItem.App("$dialer/$dialer.Contacts", 0)
        val phoneOld = StoredItem.App("$dialer/$dialer.Phone", 0)
        val several = mapOf((dialer to 0L) to listOf(LauncherActivity("$dialer.Contacts"), LauncherActivity("$dialer.PhoneNew")))
        assertEquals(AppIdentity.Pick(contacts, sure = false), AppIdentity.pick(phoneOld, several))
        // Contacts is already in the dock: the guess would remove Phone, so it stays as it is.
        val docked = ws(dock(0) to contacts, dock(1) to phoneOld)
        assertEquals(mapOf(dock(0) to contacts, dock(1) to phoneOld), docked.remap(several).layout())
        // Not there yet: the guess is taken.
        assertEquals(mapOf(dock(1) to contacts), ws(dock(1) to phoneOld).remap(several).layout())
        // With an alias of the vanished activity, the pick is sure, and a copy goes.
        val aliased = mapOf((dialer to 0L) to listOf(LauncherActivity("$dialer.Contacts"), LauncherActivity("$dialer.PhoneAlias", "$dialer.Phone")))
        val alias = StoredItem.App("$dialer/$dialer.PhoneAlias", 0)
        assertEquals(AppIdentity.Pick(alias, sure = true), AppIdentity.pick(phoneOld, aliased))
        assertEquals(mapOf(dock(0) to alias), ws(dock(0) to alias, dock(1) to phoneOld).remap(aliased).layout())
    }

    @Test
    fun `a home copy and a dock copy both stay`() {
        val layout = ws(home(0, 0) to main, dock(0) to old)
        assertEquals(mapOf(home(0, 0) to main, dock(0) to main), layout.remap().layout())
    }

    @Test
    fun `other items are untouched`() {
        val shortcut = StoredItem.Shortcut(pkg, "s1", 0)
        val widget = StoredItem.Widget(5, "$pkg/.Widget", 0)
        val layout = Workspace(listOf(PlacedItem(widget, home(0, 0), Span(2, 2)), PlacedItem(shortcut, home(2, 0)), PlacedItem(old, home(3, 0))))
        val out = layout.remap()
        assertEquals(listOf(widget, shortcut, main), out.items.map { it.key })
        assertEquals(Span(2, 2), out.items.first().span)
    }
}
