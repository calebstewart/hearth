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
    /** Shown in the long-press menu when this is the owner's latest notification. */
    val preview: P,
)

/** One app's dot: how many notifications, and the most recent one. */
data class Dot<P>(val count: Int, val latest: P)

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
                latest = list.maxBy { it.postTime }.preview,
            )
        }

/**
 * The notification count on a folder holding the apps of [owners]: their dots summed, each
 * app counted once however often it appears. 0 means no dot.
 */
fun <K> folderDotCount(owners: Iterable<K>, dots: Map<K, Dot<*>>): Int =
    owners.toSet().sumOf { dots[it]?.count ?: 0 }.coerceAtMost(MAX_COUNT)

private const val MAX_COUNT = 999
