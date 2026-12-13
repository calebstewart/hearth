package art.calebstew.launcher.ui

import android.app.Notification
import android.content.Context
import android.graphics.Rect
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.notifications.NotificationDot
import art.calebstew.launcher.notifications.NotificationDotsService
import art.calebstew.launcher.notifications.NotificationPreview
import art.calebstew.launcher.notifications.ensureContrast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "MenuNotifications"
private val NotificationIconSize = 32.dp

/**
 * The top of an app's long-press menu: its latest notifications, newest first (see
 * [NotificationDot.recent]), then "+N more" if there are others. It follows [dot] live, so
 * notifications posted or removed while the menu is open show up.
 *
 * Tap one to open it; swipe it either way to dismiss it, as in the shade (or, with TalkBack,
 * use its Dismiss action). A dismissed one is hidden at once, ahead of the listener's update.
 * Nothing is shown without a [dot].
 */
@Composable
internal fun MenuNotifications(
    dot: NotificationDot?,
    app: AppEntry,
    vm: LauncherViewModel,
    bounds: Rect?,
    onDismissMenu: () -> Unit,
    onLaunched: () -> Unit,
) {
    val view = LocalView.current
    // Keys dismissed, with the post time they had then. The listener's update removes them
    // anyway; this keeps them from reappearing in between. An app reposting the same key
    // (a newer post time) shows again.
    val dismissed = remember { mutableStateMapOf<String, Long>() }
    val shown = dot?.recent.orEmpty().filter { n -> dismissed[n.key].let { it == null || n.postTime > it } }
    // Kept while the listed ones are all dismissed: the others are still there.
    val more = dot?.more ?: 0
    if (shown.isEmpty() && more == 0) return
    shown.forEach { n ->
        key(n.key) {
            SwipeableNotification(
                n, app, vm,
                onDismissed = { dismissed[n.key] = n.postTime },
                onClick = {
                    onDismissMenu()
                    // Some notifications have no content intent; open the app instead.
                    if (n.contentIntent != null) vm.actions.openNotification(n, view, bounds) else vm.launch(app, view, bounds)
                    onLaunched()
                },
            )
        }
    }
    if (more > 0) {
        DropdownMenuItem(
            text = {
                Text(
                    pluralStringResource(R.plurals.notifications_more, more, more),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            // The rest are in the shade.
            onClick = {
                onDismissMenu()
                vm.actions.expandNotifications()
            },
        )
    }
    HorizontalDivider()
}

@Composable
private fun SwipeableNotification(
    n: NotificationPreview,
    app: AppEntry,
    vm: LauncherViewModel,
    onDismissed: () -> Unit,
    onClick: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state = rememberSwipeToDismissBoxState()
    val haptics = rememberLauncherHaptics()
    // Only what the user could clear in the shade, and only while the listener is there to
    // clear it.
    val clearable = n.clearable && NotificationDotsService.canCancel
    val dismissLabel = stringResource(R.string.notification_dismiss)
    SwipeToDismissBox(
        state = state,
        backgroundContent = {},
        gesturesEnabled = clearable,
        onDismiss = { value ->
            if (value != SwipeToDismissBoxValue.Settled && NotificationDotsService.cancel(n.key)) {
                haptics.perform(HapticEvent.SwipeDismiss)
                onDismissed()
            } else {
                scope.launch { state.reset() }
            }
        },
    ) {
        DropdownMenuItem(
            // TalkBack users can't swipe: the same dismissal as an action.
            modifier = if (!clearable) Modifier else Modifier.semantics {
                customActions = listOf(
                    CustomAccessibilityAction(dismissLabel) {
                        NotificationDotsService.cancel(n.key).also { if (it) onDismissed() }
                    },
                )
            },
            leadingIcon = { NotificationIcon(n, app, vm) },
            text = {
                Column(Modifier.padding(vertical = 4.dp)) {
                    Text(
                        n.title.ifBlank { app.label },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val text = if (n.contentHidden) stringResource(R.string.notification_contents_hidden) else n.text
                    if (text.isNotBlank()) {
                        Text(
                            text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            onClick = onClick,
        )
    }
}

/**
 * The notification's large icon (round), else its small icon tinted with its colour, else
 * (not loadable, e.g. a resource of an app only in the work profile) the app's icon.
 */
@Composable
private fun NotificationIcon(n: NotificationPreview, app: AppEntry, vm: LauncherViewModel) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { NotificationIconSize.roundToPx() }
    val style = LocalIconStyle.current
    // Icon has no equality, and every listener update builds new previews: keyed by what
    // identifies one version of a notification instead, so others' changes don't reload it.
    val loaded by produceState<ImageBitmap?>(null, n.key, n.postTime, px) {
        value = withContext(Dispatchers.IO) { loadIcon(context, n, px) }
    }
    val fallback by produceState(vm.icons.peek(app, px, style), app.key, px, style) {
        value = runCatching { vm.icons.icon(app, px, style) }.getOrNull()
    }
    val background = MenuDefaults.containerColor
    val tint = when {
        !n.iconIsSmall -> null
        // Adjusted for contrast against the menu, as SystemUI does in the shade.
        n.color != Notification.COLOR_DEFAULT -> remember(n.color, background) { Color(ensureContrast(n.color, background.toArgb())) }
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(Modifier.size(NotificationIconSize)) {
        val icon = loaded
        when {
            icon != null && tint != null -> Image(icon, null, Modifier.size(NotificationIconSize), colorFilter = ColorFilter.tint(tint))
            icon != null -> Image(icon, null, Modifier.size(NotificationIconSize).clip(CircleShape))
            else -> fallback?.let { Image(it, null, Modifier.size(NotificationIconSize)) }
        }
    }
}

/** Another app's icon: anything can go wrong (missing resources, huge bitmaps), so null then. */
private fun loadIcon(context: Context, n: NotificationPreview, px: Int): ImageBitmap? =
    runCatching { n.icon?.loadDrawable(context)?.toBitmap(px, px)?.asImageBitmap() }
        .onFailure { Log.w(TAG, "can't load the icon of ${n.key}", it) }
        .getOrNull()
