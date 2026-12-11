package art.calebstew.launcher.data

import android.os.UserHandle

/** Which part of the launcher a user profile's apps belong to. */
enum class ProfileKind { Personal, Work, Private }

/**
 * A user profile whose apps the launcher can show. [paused] is quiet mode: a paused work
 * profile, or a locked private space. [hiddenWhenLocked] is private space's "Hide private
 * space when it's locked" setting (Android 16+). [kindKnown] is false when, on Android 15+,
 * the profile's type couldn't be read: it is then listed as work, but might be private space.
 */
data class ProfileInfo(
    val user: UserHandle,
    val kind: ProfileKind,
    val paused: Boolean,
    val hiddenWhenLocked: Boolean = false,
    val kindKnown: Boolean = true,
)

/** State of the work profile, as far as the drawer is concerned. */
enum class WorkProfileState { Absent, Active, Paused }

/** Work profile state from the paused flags of each work profile (normally zero or one). */
fun workProfileState(workPaused: List<Boolean>): WorkProfileState = when {
    workPaused.isEmpty() -> WorkProfileState.Absent
    workPaused.all { it } -> WorkProfileState.Paused
    else -> WorkProfileState.Active
}

/** State of private space (Android 15+), as far as the drawer is concerned. */
enum class PrivateSpaceState {
    /** No private space, or the launcher can't see it (before Android 15, or not the default home app). */
    Absent,

    /** Locked: the drawer shows a single "Private" tile that unlocks it. */
    Locked,

    /** Locked and set to hide while locked: not in the drawer, but searching for it finds the tile. */
    Hidden,

    /** Unlocked: its apps get their own section, with a lock button. */
    Unlocked,
}

/**
 * Private space state from the private profile: whether it is [locked] (null when there is
 * no private space) and whether the user chose to hide it while locked.
 */
fun privateSpaceState(locked: Boolean?, hiddenWhenLocked: Boolean = false): PrivateSpaceState = when (locked) {
    null -> PrivateSpaceState.Absent
    false -> PrivateSpaceState.Unlocked
    true -> if (hiddenWhenLocked) PrivateSpaceState.Hidden else PrivateSpaceState.Locked
}

val PrivateSpaceState.isLocked: Boolean
    get() = this == PrivateSpaceState.Locked || this == PrivateSpaceState.Hidden

/**
 * Whether an app may be suggested (drawer row and dock). Main profile only: usage history
 * can't see inside other profiles, so their apps would be ranked on launcher taps alone, and
 * private space must never surface outside its own section.
 */
fun maySuggest(kind: ProfileKind, isMainProfile: Boolean): Boolean = isMainProfile && kind == ProfileKind.Personal

/**
 * Whether a launch may be written to the launcher's own usage log. Never for private space:
 * the log lives in the personal profile and would remember private apps after locking.
 */
fun mayRecordLaunch(kind: ProfileKind): Boolean = kind != ProfileKind.Private

/** Whether an app may be placed on the home grid or dock. Not from private space, as on Pixel. */
fun mayPlaceOnHome(kind: ProfileKind): Boolean = kind != ProfileKind.Private

/**
 * Whether items of [profile] may be placed on, or shown on, the home grid or dock: a listed
 * profile ([isMainProfile]: the one Hearth runs in, always personal, even before the
 * profiles are listed) whose kind is known and isn't private space. A profile whose type
 * couldn't be read ([ProfileInfo.kindKnown] false) might be private space, so nothing of it
 * goes on home, as nothing of it is added as a new install ([tracksNewInstalls]).
 */
fun mayPlaceOnHome(profile: ProfileInfo?, isMainProfile: Boolean = false): Boolean =
    isMainProfile || (profile != null && profile.kindKnown && mayPlaceOnHome(profile.kind))

/**
 * The kind a placed item's profile counts as for [unavailableReason]: null (nothing can be
 * said) if the profile isn't listed, or its kind isn't known.
 */
fun ProfileInfo?.knownKind(): ProfileKind? = this?.takeIf { it.kindKnown }?.kind

/** Why an item placed on home or in the dock shows as a greyed placeholder. */
enum class UnavailableReason {
    /** Its work profile is paused. Tapping offers to unpause. */
    WorkPaused,

    /** Its app isn't available right now (disabled, being updated, ...), or its shortcut can't be read. */
    Missing,

    /**
     * Nothing more can be said without giving something away: a private space item (left
     * from before they were kept off home), or an item whose profile isn't known.
     */
    Hidden,

    /** Stored by a newer version of Hearth, or otherwise not readable by this one. */
    Unreadable,

    /**
     * A widget from a restored or imported layout, of a personal or work profile here
     * ([StoredItem.PendingWidget]): widget ids don't carry over, so it has to be added
     * again. Shown in the widget's area, offering *Re-add widget*.
     */
    RestoredWidget,
}

/**
 * Why a placed item of profile [kind] (null if the profile isn't among the known ones) can't
 * be shown. [paused] is the profile's quiet mode. Private space always gives [UnavailableReason.Hidden],
 * locked or not, so a placeholder never tells it apart from any other unknown item.
 */
fun unavailableReason(kind: ProfileKind?, paused: Boolean): UnavailableReason = when (kind) {
    null, ProfileKind.Private -> UnavailableReason.Hidden
    ProfileKind.Work -> if (paused) UnavailableReason.WorkPaused else UnavailableReason.Missing
    ProfileKind.Personal -> UnavailableReason.Missing
}

/**
 * Whether a placeholder may show its item's last known icon and label. Never for
 * [UnavailableReason.Hidden] (private space or an unknown profile).
 */
fun mayShowLastKnown(reason: UnavailableReason): Boolean = reason == UnavailableReason.WorkPaused || reason == UnavailableReason.Missing

/**
 * The apps search may match. Private space apps only while it is unlocked, as on Pixel: they
 * are on screen in the drawer then anyway. While it is locked the system doesn't list them at
 * all, so this is a second line of defence.
 *
 * Apps hidden from the drawer ([isHidden]) are left out unless [showHidden] (*Show hidden
 * apps in search*). Private space's never count as hidden: they follow its lock alone.
 */
fun <T> searchable(
    apps: List<T>,
    profileOf: (T) -> ProfileKind,
    private: PrivateSpaceState,
    isHidden: (T) -> Boolean = { false },
    showHidden: Boolean = true,
): List<T> = apps.filter { app ->
    if (profileOf(app) == ProfileKind.Private) private == PrivateSpaceState.Unlocked else showHidden || !isHidden(app)
}

/**
 * Whether search should offer the locked "Private" tile for [query]: the first three or more
 * letters of [name] ("private space" in English). This is how a private space hidden while
 * locked is reached, as on Pixel.
 */
fun searchFindsPrivateSpace(query: String, private: PrivateSpaceState, name: String): Boolean {
    val q = query.trim().lowercase()
    return private.isLocked && q.length >= 3 && name.lowercase().startsWith(q)
}

/** The drawer's tabs, in display order. */
enum class DrawerTab { Personal, Work }

/** One block of a drawer tab, rendered top to bottom. */
sealed interface DrawerSection<out T> {
    /** Apps, already sorted. */
    data class Apps<T>(val apps: List<T>) : DrawerSection<T>

    /** The work profile is paused: a message and a switch instead of apps. */
    data object WorkPaused : DrawerSection<Nothing>

    /** Private space is locked: a single "Private" tile that unlocks it. */
    data object PrivateLocked : DrawerSection<Nothing>

    /** Private space is unlocked: a header with a lock button, then its apps (already sorted). */
    data class PrivateApps<T>(val apps: List<T>) : DrawerSection<T>
}

/** What one drawer tab lists. */
data class DrawerPage<T>(val tab: DrawerTab, val sections: List<DrawerSection<T>>)

/**
 * Splits [apps] into the drawer's tabs.
 *
 * Without a work profile there is a single [DrawerTab.Personal] page, and the drawer shows no
 * tabs. With one there are Personal and Work pages; a paused work profile contributes no apps
 * (the system hides them), so its page shows [DrawerSection.WorkPaused].
 *
 * Private space goes at the bottom of the Personal page: [DrawerSection.PrivateLocked] while
 * locked, [DrawerSection.PrivateApps] while unlocked, and nothing when absent or hidden.
 * Private apps appear nowhere else, and only while private space is unlocked.
 *
 * Personal and work apps hidden from the drawer ([isHidden], #120) aren't listed. Private
 * space's apps are listed whatever [isHidden] says: hiding never changes private space.
 */
fun <T> drawerPages(
    apps: List<T>,
    profileOf: (T) -> ProfileKind,
    work: WorkProfileState,
    private: PrivateSpaceState = PrivateSpaceState.Absent,
    isHidden: (T) -> Boolean = { false },
): List<DrawerPage<T>> {
    val (privateApps, all) = apps.partition { profileOf(it) == ProfileKind.Private }
    val others = all.filterNot(isHidden)
    val privateSection = when (private) {
        PrivateSpaceState.Locked -> DrawerSection.PrivateLocked
        PrivateSpaceState.Unlocked -> DrawerSection.PrivateApps(privateApps)
        PrivateSpaceState.Absent, PrivateSpaceState.Hidden -> null
    }
    fun personalPage(personalApps: List<T>) =
        DrawerPage(DrawerTab.Personal, listOfNotNull(DrawerSection.Apps(personalApps), privateSection))

    if (work == WorkProfileState.Absent) return listOf(personalPage(others))
    val (workApps, personalApps) = others.partition { profileOf(it) == ProfileKind.Work }
    val workSection = if (work == WorkProfileState.Paused) DrawerSection.WorkPaused else DrawerSection.Apps(workApps)
    return listOf(personalPage(personalApps), DrawerPage(DrawerTab.Work, listOf(workSection)))
}
