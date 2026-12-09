package art.calebstew.launcher.notifications

/**
 * Pure notification-dot rules, kept free of Android types so they can be unit-tested.
 * [NotificationDotsService] maps each `StatusBarNotification` to a [PostedNotification].
 */

/** What the dot rules need to know about one posted notification. */
data class PostedNotification<K, P>(
    /** Who gets the dot: in the app, a package in a user profile. */
    val owner: K,
    /** `FLAG_ONGOING_EVENT`: music, navigation, downloads... never dotted. */
    val ongoing: Boolean,
    /** `FLAG_GROUP_SUMMARY`: its children are counted instead. */
    val groupSummary: Boolean,
    /** The ranking's `canShowBadge()`: the channel, app and global dot settings combined. */
    val canShowBadge: Boolean,
    /** Whether it has a title or text. Empty ones (e.g. placeholders) don't count. */
    val hasContent: Boolean,
    /** `Notification.number`; 0 when the app doesn't set it. */
    val number: Int,
    val postTime: Long,
    /** Listed in the owner's long-press menu (see [Dot.recent]). */
    val preview: P,
)

/** One app's dot: how many notifications, and the most recent ones for its long-press menu. */
data class Dot<P>(
    /** The dot's count: notifications, weighted by their `number`. */
    val count: Int,
    /** Up to [MAX_SHOWN] notifications, newest first. Never empty. */
    val recent: List<P>,
    /** Qualifying notifications left out of [recent]: the menu's "+N more". */
    val more: Int,
) {
    val latest: P get() = recent.first()
}

/** How many notifications an app's long-press menu lists. */
const val MAX_SHOWN = 5

/** Same rules as Launcher3's NotificationListener. */
fun PostedNotification<*, *>.showsDot(): Boolean = canShowBadge && !ongoing && !groupSummary && hasContent

/** Dots per owner. Owners without any qualifying notification are absent. */
fun <K, P> collectDots(posted: Iterable<PostedNotification<K, P>>): Map<K, Dot<P>> =
    posted.asSequence()
        .filter { it.showsDot() }
        .groupBy { it.owner }
        .mapValues { (_, list) ->
            Dot(
                count = list.sumOf { it.number.coerceIn(1, MAX_COUNT) }.coerceAtMost(MAX_COUNT),
                // Stable: notifications posted at the same time keep their order.
                recent = list.sortedByDescending { it.postTime }.take(MAX_SHOWN).map { it.preview },
                more = (list.size - MAX_SHOWN).coerceAtLeast(0),
            )
        }

/**
 * The first of [candidates] with visible text, trimmed; "" if none. Notification extras hold
 * whatever the app put there: a String, a SpannableString, or another type entirely, so
 * callers pass `Bundle.getCharSequence` results (null for a missing or mistyped extra) rather
 * than casting.
 */
fun firstText(vararg candidates: CharSequence?): String {
    for (c in candidates) {
        val text = c?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) return text
    }
    return ""
}

/** How much of a notification the long-press menu may show (see [menuRedaction]). */
enum class Redaction {
    /** Title, text and icons as posted. */
    NONE,

    /** The notification's `publicVersion` instead. */
    PUBLIC_VERSION,

    /** Only the app's name, the small icon and a "Contents hidden" line. */
    HIDDEN,
}

/**
 * The shade shows everything while the device is unlocked, but a work profile can have its own
 * lock, and while that's locked SystemUI redacts the profile's sensitive notifications. No
 * public API tells a launcher whether that lock is locked, so notifications from any profile
 * other than the launcher's own ([otherProfile]) are always treated as if it were, following
 * their `visibility` (`Notification.VISIBILITY_*`):
 *  - PUBLIC (1): shown in full.
 *  - PRIVATE (0, the default): its `publicVersion` if it has one, else contents hidden.
 *  - SECRET (-1): contents hidden, never the public version. The row stays (app name only),
 *    so the menu agrees with the dot's count and the notification can still be opened or
 *    dismissed; opening it asks for the profile's lock as the shade would.
 * The personal profile's notifications are shown in full whatever their visibility: home is
 * only on screen unlocked, where the shade shows them in full too.
 */
fun menuRedaction(otherProfile: Boolean, visibility: Int, hasPublicVersion: Boolean): Redaction = when {
    !otherProfile || visibility == VISIBILITY_PUBLIC -> Redaction.NONE
    visibility == VISIBILITY_SECRET -> Redaction.HIDDEN
    hasPublicVersion -> Redaction.PUBLIC_VERSION
    else -> Redaction.HIDDEN
}

// Notification.VISIBILITY_*, repeated so the rules stay free of Android types.
private const val VISIBILITY_PUBLIC = 1
private const val VISIBILITY_SECRET = -1

/**
 * The notification count on a folder holding the apps of [owners]: their dots summed, each
 * app counted once however often it appears. 0 means no dot.
 */
fun <K> folderDotCount(owners: Iterable<K>, dots: Map<K, Dot<*>>): Int =
    owners.toSet().sumOf { dots[it]?.count ?: 0 }.coerceAtMost(MAX_COUNT)

private const val MAX_COUNT = 999
