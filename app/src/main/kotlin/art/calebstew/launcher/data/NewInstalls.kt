package art.calebstew.launcher.data

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.edit
import art.calebstew.launcher.backup.InstallId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Telling apps the user just installed apart from everything else that makes an app appear
 * in the list, for *Add app icons to home screen*.
 *
 * **Which apps are new.** Each profile's listed packages are remembered, with when they were
 * listed. An app is newly installed when it is listed now but wasn't then, *and* it was
 * first installed after then. Both are needed:
 *  - the first rule alone would also catch an app that is listed again after being disabled,
 *    mid-update or on unmounted storage, or after a listing that failed;
 *  - the second alone would catch an app installed just before a listing that came out
 *    without it.
 * Comparing with the last listing (rather than relying on a callback) also finds installs
 * made while Hearth's process wasn't running. A profile seen for the first time (Hearth's
 * first run with this feature, or a new work profile) only records what is there.
 *
 * **Who installed them.** Only installs the user asked for get an icon, as on Pixel: not
 * apps restored onto a new phone, set up by the device's maker or carrier, or pushed into a
 * work profile by its admin, nor `adb install`. The system tells the default home app the
 * install reason of each new install ([InstallSessionReceiver]); a new app with an
 * install reason other than "user" is never added. One without any (the broadcast hasn't
 * come yet) waits for up to [SESSION_WAIT_MS] after its install; after that it is taken to
 * have been installed while Hearth wasn't the default home app, and is added, except while
 * a restored or imported layout is settling (LauncherPrefs.isSettlingAfterTakeIn) or more
 * than [MAX_FALLBACK_BATCH] of them turn up in one check (a bulk install).
 */
data class SeenApps(
    val packages: Set<String>,
    val listedAt: Long,
    /** New apps (among [packages]) still waiting for their install reason. */
    val pending: Set<String> = emptySet(),
)

/**
 * The outcome of [findNewInstalls]: packages to add, oldest install first, and what to
 * remember. [skippedBatch] are apps without an install reason left out because too many
 * turned up at once ([MAX_FALLBACK_BATCH]); they are remembered as seen like any other
 * decided app, so they aren't looked at again.
 */
data class NewInstalls(val installed: List<String>, val seen: SeenApps, val skippedBatch: List<String> = emptyList())

/** How long a new app without a known install reason waits for one, from its install. */
const val SESSION_WAIT_MS = 60_000L

/**
 * The most apps without an install reason added by the fallback in one check (per profile).
 * More at once is a bulk install, such as apps restored onto a new phone before Hearth was
 * made the default home app, and almost never the user's: none of them is added.
 */
const val MAX_FALLBACK_BATCH = 5

/**
 * Compare a profile's [listed] packages, listed at [listedAt] (taken before the listing),
 * with what was seen before ([previous], null for a profile not seen yet). [now] is the
 * current time. [firstInstallTime] is a package's first install time, or null if it can't
 * be read (it is then not added). [userInstalled] is whether the system reported the
 * package's install as one the user asked for, or null if it reported nothing. With
 * [addWithoutReason] false (a restored or imported layout is settling, and its apps are
 * still being restored) an app without a reason is never added once it has waited. Nor is
 * any when more than [MAX_FALLBACK_BATCH] of them are decided in this check.
 */
fun findNewInstalls(
    previous: SeenApps?,
    listed: Set<String>,
    listedAt: Long,
    now: Long,
    firstInstallTime: (String) -> Long?,
    userInstalled: (String) -> Boolean?,
    addWithoutReason: Boolean = true,
): NewInstalls {
    if (previous == null) return NewInstalls(emptyList(), SeenApps(listed, listedAt))
    val fresh = (listed - previous.packages)
        .mapNotNull { pkg -> firstInstallTime(pkg)?.takeIf { it >= previous.listedAt }?.let { pkg to it } }
    val waiting = (previous.pending intersect listed)
        .mapNotNull { pkg -> firstInstallTime(pkg)?.let { pkg to it } }
    val pending = HashSet<String>()
    // Apps without a reason that have waited long enough: added as a fallback, unless there
    // are too many of them at once.
    val withoutReason = HashSet<String>()
    val candidates = (fresh + waiting).filter { (pkg, time) ->
        when (userInstalled(pkg)) {
            true -> true
            false -> false
            null -> when {
                now - time < SESSION_WAIT_MS -> false.also { pending += pkg }
                else -> addWithoutReason.also { if (it) withoutReason += pkg }
            }
        }
    }
    val skipped = if (withoutReason.size > MAX_FALLBACK_BATCH) withoutReason else emptySet()
    val installed = candidates
        .filterNot { it.first in skipped }
        .sortedWith(compareBy({ it.second }, { it.first }))
        .map { it.first }
    return NewInstalls(installed, SeenApps(listed, listedAt, pending), skipped.sorted())
}

/**
 * Whether new installs in a profile of [kind] are tracked, and may go on home: personal and
 * work, as on Pixel, never private space ([mayPlaceOnHome]), nor a profile whose kind
 * couldn't be determined ([kindKnown] false: it might be private space). A paused profile
 * lists nothing, so it is left as it was until it is unpaused.
 */
fun tracksNewInstalls(kind: ProfileKind, paused: Boolean, kindKnown: Boolean = true): Boolean =
    kindKnown && mayPlaceOnHome(kind) && !paused

/**
 * Which of [apps] (one profile's listed activities) to add to home for the newly [installed]
 * packages, in that order: a package's first activity, unless one of its activities is
 * already placed ([isPlaced]) or none is listed. Never a package hidden from the drawer in
 * this profile ([isHidden]): one reinstalled after it was hidden stays out of sight.
 */
fun <T> appsToAdd(
    installed: List<String>,
    apps: List<T>,
    packageOf: (T) -> String,
    isHidden: (packageName: String) -> Boolean = { false },
    isPlaced: (T) -> Boolean,
): List<T> {
    val byPackage = apps.groupBy(packageOf)
    return installed.mapNotNull { pkg ->
        if (isHidden(pkg)) return@mapNotNull null
        val activities = byPackage[pkg].orEmpty()
        activities.firstOrNull()?.takeUnless { activities.any(isPlaced) }
    }
}

/** The install reason the system reported for a new install of [packageName], at [at]. */
data class InstallSession(val packageName: String, val byUser: Boolean, val at: Long) {
    fun encode(): String = "$at|${if (byUser) 1 else 0}|$packageName"

    companion object {
        /** How long a reason is kept if its app never shows up in the list (no launcher icon). */
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000

        /** Null if [text] isn't one of [encode]'s. */
        fun decode(text: String): InstallSession? {
            val parts = text.split('|', limit = 3)
            if (parts.size != 3 || parts[2].isEmpty()) return null
            val at = parts[0].toLongOrNull() ?: return null
            val byUser = when (parts[1]) {
                "1" -> true
                "0" -> false
                else -> return null
            }
            return InstallSession(parts[2], byUser, at)
        }
    }
}

/**
 * Install reasons kept for [packages]' new installs: [recorded] updated with [session] (the
 * latest one for its package wins), less those older than [InstallSession.KEEP_MS] at [now].
 */
fun keepSessions(recorded: Collection<InstallSession>, session: InstallSession?, now: Long): List<InstallSession> =
    (recorded.filterNot { it.packageName == session?.packageName } + listOfNotNull(session))
        .filter { now - it.at < InstallSession.KEEP_MS }

/**
 * Which of the [stored] profile serials belong to profiles that have been removed, on
 * positive evidence only: the serial is not among the [live] ones (the system's profile list
 * plus the apps listing's) *and* the system has no user for it ([exists] false). [exists]
 * null (the query failed) keeps the record, as does a null [live] (the profile list
 * couldn't be read): nothing is forgotten because of a failure.
 */
fun removedProfileSerials(stored: Set<Long>, live: Set<Long>?, exists: (Long) -> Boolean?): Set<Long> {
    if (live == null) return emptySet()
    return stored.filterTo(HashSet()) { it !in live && exists(it) == false }
}

/** Whether a record was written by this install of Hearth ([marker] is null if that can't be told). */
fun isOwnRecord(stored: String?, marker: String?): Boolean = marker != null && stored == marker

/**
 * [SeenApps] and [InstallSession]s per profile (by user serial number), kept across restarts.
 * One per process ([get]): [InstallSessionReceiver] writes to it while the home screen reads.
 *
 * Everything is tied to this install of Hearth: a copy restored from a backup (onto another
 * phone, or this one after reinstalling Hearth) is thrown away, so it starts from a fresh
 * record instead of adding every app that phone has that the old one didn't. (The file isn't
 * backed up either; this holds whatever the backup rules.) The marker is [InstallId].
 */
class NewInstallStore private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences("seen_apps", Context.MODE_PRIVATE)
    private var checked = false

    private val _sessionsChanged = MutableStateFlow(0)

    /** Bumped whenever an install reason is recorded. */
    val sessionsChanged: StateFlow<Int> = _sessionsChanged.asStateFlow()

    @Synchronized
    fun seen(userSerial: Long): SeenApps? {
        if (!trusted()) return null
        val packages = prefs.getStringSet(packagesKey(userSerial), null) ?: return null
        return SeenApps(
            packages.toSet(),
            prefs.getLong(listedAtKey(userSerial), 0L),
            prefs.getStringSet(pendingKey(userSerial), emptySet())!!.toSet(),
        )
    }

    /**
     * Remember [seen], and forget the install reasons of its packages that have been decided
     * (listed and not pending): they won't be asked for again.
     */
    @Synchronized
    fun putSeen(userSerial: Long, seen: SeenApps, now: Long) {
        if (!trusted()) return
        val sessions = keepSessions(sessions(userSerial), null, now)
            .filterNot { it.packageName in seen.packages && it.packageName !in seen.pending }
        prefs.edit {
            putStringSet(packagesKey(userSerial), seen.packages)
            putLong(listedAtKey(userSerial), seen.listedAt)
            putStringSet(pendingKey(userSerial), seen.pending)
            putStringSet(sessionsKey(userSerial), sessions.mapTo(HashSet()) { it.encode() })
        }
    }

    /** Install reasons reported for [userSerial]'s new installs, by package. */
    @Synchronized
    fun userInstalled(userSerial: Long): Map<String, Boolean> =
        if (trusted()) sessions(userSerial).associate { it.packageName to it.byUser } else emptyMap()

    @Synchronized
    fun recordSession(userSerial: Long, session: InstallSession) {
        if (!trusted()) return
        val sessions = keepSessions(sessions(userSerial), session, session.at)
        prefs.edit { putStringSet(sessionsKey(userSerial), sessions.mapTo(HashSet()) { it.encode() }) }
        _sessionsChanged.value++
    }

    /**
     * Forget everything recorded for profiles that have been removed ([removedProfileSerials]).
     * Serials aren't reused, so this is only tidying.
     */
    @Synchronized
    fun forgetRemovedProfiles(live: Set<Long>?, exists: (Long) -> Boolean?) {
        if (!trusted()) return
        val stored = prefs.all.keys.mapNotNullTo(HashSet()) { key ->
            KEY_PREFIXES.firstOrNull { key.startsWith(it) }?.let { key.removePrefix(it).toLongOrNull() }
        }
        val removed = removedProfileSerials(stored, live, exists)
        if (removed.isEmpty()) return
        Log.i(TAG, "Forgetting new-app records of removed profiles $removed")
        prefs.edit {
            removed.forEach { serial ->
                remove(packagesKey(serial))
                remove(listedAtKey(serial))
                remove(pendingKey(serial))
                remove(sessionsKey(serial))
            }
        }
    }

    private fun sessions(userSerial: Long): List<InstallSession> =
        prefs.getStringSet(sessionsKey(userSerial), emptySet())!!.mapNotNull(InstallSession::decode)

    /**
     * Whether the stored record is this install's. The first time, a record that isn't
     * (restored from a backup) is cleared and claimed. Without a marker nothing is trusted,
     * so nothing is ever added.
     */
    private fun trusted(): Boolean {
        val marker = marker()
        if (!checked && marker != null) {
            checked = true
            if (!isOwnRecord(prefs.getString(KEY_MARKER, null), marker)) {
                prefs.edit(commit = true) {
                    clear()
                    putString(KEY_MARKER, marker)
                }
            }
        }
        return marker != null
    }

    private var cachedMarker: String? = null

    private fun marker(): String? = cachedMarker ?: runCatching { InstallId.get(appContext) }
        .onFailure { Log.w(TAG, "Can't read the install id", it) }.getOrNull()?.also { cachedMarker = it }

    private fun packagesKey(serial: Long) = "packages_$serial"
    private fun listedAtKey(serial: Long) = "listed_at_$serial"
    private fun pendingKey(serial: Long) = "pending_$serial"
    private fun sessionsKey(serial: Long) = "sessions_$serial"

    companion object {
        private const val TAG = "NewInstallStore"
        private const val KEY_MARKER = "install_marker"

        /** Prefixes of the per-profile keys, each followed by the profile's serial. */
        private val KEY_PREFIXES = listOf("packages_", "listed_at_", "pending_", "sessions_")

        @Volatile private var instance: NewInstallStore? = null

        fun get(context: Context): NewInstallStore =
            instance ?: synchronized(this) {
                instance ?: NewInstallStore(context.applicationContext).also { instance = it }
            }

        /** Whether an install reason (PackageManager.INSTALL_REASON_*) is the user's own install. */
        fun isUserReason(reason: Int): Boolean = reason == PackageManager.INSTALL_REASON_USER
    }
}
