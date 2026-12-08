package art.calebstew.launcher.data

import android.os.UserHandle

/**
 * Which part of the launcher a user profile's apps belong to. Private space is not listed
 * yet (see [AppRepository]); it will get its own kind and drawer section.
 */
enum class ProfileKind { Personal, Work }

/** A user profile whose apps the launcher can show. */
data class ProfileInfo(val user: UserHandle, val kind: ProfileKind, val paused: Boolean)

/** State of the work profile, as far as the drawer is concerned. */
enum class WorkProfileState { Absent, Active, Paused }

/** Work profile state from the paused flags of each work profile (normally zero or one). */
fun workProfileState(workPaused: List<Boolean>): WorkProfileState = when {
    workPaused.isEmpty() -> WorkProfileState.Absent
    workPaused.all { it } -> WorkProfileState.Paused
    else -> WorkProfileState.Active
}

/** The drawer's tabs, in display order. */
enum class DrawerTab { Personal, Work }

/** One block of a drawer tab, rendered top to bottom. */
sealed interface DrawerSection<out T> {
    /** Apps, already sorted. */
    data class Apps<T>(val apps: List<T>) : DrawerSection<T>

    /** The work profile is paused: a message and a switch instead of apps. */
    data object WorkPaused : DrawerSection<Nothing>
}

/** What one drawer tab lists. */
data class DrawerPage<T>(val tab: DrawerTab, val sections: List<DrawerSection<T>>)

/**
 * Splits [apps] into the drawer's tabs.
 *
 * Without a work profile there is a single [DrawerTab.Personal] page holding every app, and
 * the drawer shows no tabs. With one there are Personal and Work pages; a paused work profile
 * contributes no apps (the system hides them), so its page shows [DrawerSection.WorkPaused].
 *
 * Sections are a list so more can be added per tab later (e.g. a Private space block at the
 * bottom of the Personal tab).
 */
fun <T> drawerPages(apps: List<T>, profileOf: (T) -> ProfileKind, work: WorkProfileState): List<DrawerPage<T>> {
    if (work == WorkProfileState.Absent) {
        return listOf(DrawerPage(DrawerTab.Personal, listOf(DrawerSection.Apps(apps))))
    }
    val (workApps, personalApps) = apps.partition { profileOf(it) == ProfileKind.Work }
    val workSection = if (work == WorkProfileState.Paused) DrawerSection.WorkPaused else DrawerSection.Apps(workApps)
    return listOf(
        DrawerPage(DrawerTab.Personal, listOf(DrawerSection.Apps(personalApps))),
        DrawerPage(DrawerTab.Work, listOf(workSection)),
    )
}
