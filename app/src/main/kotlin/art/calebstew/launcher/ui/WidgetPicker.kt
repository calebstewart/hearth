package art.calebstew.launcher.ui

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import androidx.core.graphics.createBitmap
import android.graphics.Paint
import android.graphics.RectF
import android.os.Process
import android.os.UserHandle
import android.util.Log
import android.widget.RemoteViews
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.WidgetChoice
import art.calebstew.launcher.WidgetGroup
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.ItemPos
import art.calebstew.launcher.data.Span
import art.calebstew.launcher.data.WidgetCatalog
import art.calebstew.launcher.data.WorkspaceItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val PreviewMaxHeight = 160.dp

/** How far the sheet must be pulled down (fraction of its height) to close it. */
private const val DISMISS_FRACTION = 0.25f

/**
 * The picker narrowed to one app's widgets: [packageName] in [user]'s profile, called
 * [appLabel]; [work] if that's the work profile (its header says so).
 */
data class WidgetPickerFilter(val packageName: String, val user: UserHandle, val appLabel: String, val work: Boolean = false)

/**
 * Opens the widget picker showing only an app's widgets, from the *Widgets* entry of its
 * long-press menu (#115). Null where there's no picker to open: no such entry then.
 */
val LocalShowAppWidgets = staticCompositionLocalOf<((AppEntry) -> Unit)?> { null }

/**
 * The widget picker: every widget that may be placed (personal and work profiles, never
 * private space), grouped by app, each with its preview, name and default size in cells; a
 * search field filters them by app name and widget name, and a *Suggested* section leads
 * ([WidgetCatalog.suggest]).
 *
 * Tapping one calls [onPick] with no target: the caller binds, configures and places it in
 * the first free area. Touching and holding one, then moving, drags it out onto home: the
 * picker hides (it stays composed, since the drag's gesture lives in it) and the drag works
 * like a placed widget's (footprint outline, page turning at the edges). Only a drop on a
 * home cell calls [onPick], with that cell; the widget is bound after that. Either way the
 * picker then closes ([onDismiss]).
 *
 * With [filter] (an app's *Widgets* menu entry), only that app's widgets in that profile
 * show, under a header naming it with a button to show all widgets instead; search then
 * looks within them, and there's no *Suggested* section.
 *
 * Drawn in the home window, not a dialog's, so the drag's coordinates are home's.
 */
@Composable
fun WidgetPicker(
    vm: LauncherViewModel,
    onPick: (AppWidgetProviderInfo, ItemPos?) -> Unit,
    onDismiss: () -> Unit,
    filter: WidgetPickerFilter? = null,
) {
    val drag = LocalDragController.current
    val haptics = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val changed by vm.widgets.providersChanged.collectAsStateWithLifecycle()
    val groups by produceState<List<WidgetGroup>?>(null, changed) { value = vm.widgetProviders() }
    val ranked by vm.suggestions.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    // Cleared by the header's *All widgets*; opened afresh with each new filter.
    var appFilter by remember(filter) { mutableStateOf(filter) }
    val currentDismiss by rememberUpdatedState(onDismiss)
    val currentPick by rememberUpdatedState(onPick)

    LaunchedEffect(vm) { vm.onWidgetPickerOpening() }

    // A drag out of the picker: hidden until it ends (dropped or cancelled), then closed.
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        snapshotFlow { drag.session == null }.first { it }
        currentDismiss()
    }

    BackHandler(enabled = !dragging) { onDismiss() }

    val cardColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val cardRadiusPx = with(LocalDensity.current) { 20.dp.toPx() }
    val startDrag: (WidgetChoice, Span, ImageBitmap?, Offset) -> Unit = { choice, span, preview, root ->
        val info = choice.info
        val image = dragImage(drag, span, preview, cardColor, cardRadiusPx)
        focusManager.clearFocus()
        drag.start(
            item = WorkspaceItem.Widget(AppWidgetManager.INVALID_APPWIDGET_ID, info.provider, info.profile),
            source = DragSource.New,
            icon = image?.bitmap,
            pointer = root,
            span = span,
            grab = image?.grab ?: Offset.Zero,
            onDropped = { target ->
                val pos = (target as? DropTarget.Cell)?.pos?.takeIf { it.container == Container.Home }
                if (pos != null) {
                    haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                    currentPick(info, pos)
                }
            },
        )
        dragging = true
    }

    val scope = rememberCoroutineScope()
    val enter = remember { Animatable(1f) }
    LaunchedEffect(Unit) { enter.animateTo(0f, tween(250)) }
    var pulledPx by remember { mutableFloatStateOf(0f) }
    var sheetHeightPx by remember { mutableIntStateOf(0) }
    val pull = rememberDraggableState { delta -> pulledPx = (pulledPx + delta).coerceAtLeast(0f) }

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (dragging) 0f else 1f }) {
        // Scrim: a tap outside the sheet closes it.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 1f - enter.value }
                .background(Color.Black.copy(alpha = 0.32f))
                .pointerInput(Unit) { detectTapGestures { if (!dragging) currentDismiss() } },
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 24.dp)
                .fillMaxSize()
                .onSizeChanged { sheetHeightPx = it.height }
                .offset { IntOffset(0, (enter.value * sheetHeightPx + pulledPx).roundToInt()) },
        ) {
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                // Handle and title: pull down to close.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .draggable(
                            pull,
                            Orientation.Vertical,
                            onDragStopped = { velocity ->
                                if (pulledPx > sheetHeightPx * DISMISS_FRACTION || velocity > 2000f) {
                                    currentDismiss()
                                } else {
                                    scope.launch { animate(pulledPx, 0f) { v, _ -> pulledPx = v } }
                                }
                            },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .padding(top = 12.dp, bottom = 8.dp)
                            .size(width = 32.dp, height = 4.dp)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape),
                    )
                    Text(
                        stringResource(R.string.widgets),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                    Text(
                        stringResource(R.string.widget_picker_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
                appFilter?.let { f ->
                    val label = if (f.work) stringResource(R.string.widget_group_work, f.appLabel) else f.appLabel
                    AppFilterHeader(label, onClear = { appFilter = null })
                }
                SearchField(query, onChange = { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                PickerList(vm, groups, ranked.map { it.packageName }, query, appFilter, onTap = { currentPick(it.info, null) }, onDragStart = startDrag)
            }
        }
    }
}

/**
 * Above the search field while the picker shows one app's widgets: which app, and a button
 * to show every app's widgets.
 */
@Composable
private fun AppFilterHeader(appLabel: String, onClear: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.widgets_for_app, appLabel),
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        TextButton(onClick = onClear) { Text(stringResource(R.string.show_all_widgets)) }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    TextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.search_widgets)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            {
                IconButton(onClick = { onChange("") }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.clear_search))
                }
            }
        },
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun PickerList(
    vm: LauncherViewModel,
    groups: List<WidgetGroup>?,
    ranked: List<String>,
    query: String,
    filter: WidgetPickerFilter?,
    onTap: (WidgetChoice) -> Unit,
    onDragStart: (WidgetChoice, Span, ImageBitmap?, Offset) -> Unit,
) {
    if (groups == null) {
        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (groups.isEmpty()) {
        EmptyText(stringResource(R.string.no_widgets))
        return
    }
    val shown = remember(groups, query, filter) {
        WidgetCatalog.filter(
            WidgetCatalog.forApp(groups, filter?.packageName, filter?.user, packageName = { it.packageName }, user = { it.user }),
            query,
            appLabel = { it.appLabel },
            widgets = { it.providers },
            widgetLabel = { it.label },
            withWidgets = { group, widgets -> group.copy(providers = widgets) },
        )
    }
    val suggested = remember(groups, ranked) {
        WidgetCatalog.suggest(groups, ranked, packageName = { it.packageName }, eligible = { !it.work }, widgets = { it.providers })
    }
    if (shown.isEmpty()) {
        EmptyText(stringResource(R.string.no_matching_widgets))
        return
    }
    val listState = rememberLazyListState()
    // Back to the top as the results change, so the best matches show.
    LaunchedEffect(query, filter) { listState.scrollToItem(0) }
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (query.isBlank() && filter == null && suggested.isNotEmpty()) {
            item(key = "suggested") { SectionHeader(stringResource(R.string.suggested_widgets)) }
            items(suggested, key = { (group, choice) -> "suggested/${choice.info.provider.flattenToString()}/${group.user}" }) { (_, choice) ->
                WidgetChoiceCard(choice, vm, onTap, onDragStart)
            }
        }
        shown.forEach { group ->
            item(key = "header/${group.packageName}/${group.user}") {
                SectionHeader(if (group.work) stringResource(R.string.widget_group_work, group.appLabel) else group.appLabel)
            }
            items(group.providers, key = { "${it.info.provider.flattenToString()}/${group.user}" }) { choice ->
                WidgetChoiceCard(choice, vm, onTap, onDragStart)
            }
        }
    }
}

@Composable
private fun EmptyText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun WidgetChoiceCard(
    choice: WidgetChoice,
    vm: LauncherViewModel,
    onTap: (WidgetChoice) -> Unit,
    onDragStart: (WidgetChoice, Span, ImageBitmap?, Offset) -> Unit,
) {
    val info = choice.info
    val context = LocalContext.current
    val drag = LocalDragController.current
    val haptics = LocalHapticFeedback.current
    val grid by vm.grid.collectAsStateWithLifecycle()
    val span = remember(info, grid) { vm.widgetSpan(info) }
    val maxPx = with(LocalDensity.current) { PreviewMaxHeight.roundToPx() * 2 }
    // The preview image, or the icon: shown, and drawn under the finger while dragging.
    val bitmap by produceState<ImageBitmap?>(null, info) { value = loadWidgetPreview(context, info, maxPx) }
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val current by rememberUpdatedState(choice)
    val currentSpan by rememberUpdatedState(span)
    val currentBitmap by rememberUpdatedState(bitmap)
    val addLabel = stringResource(R.string.add_to_home_screen)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .onGloballyPositioned { coords[0] = it }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick(addLabel) { onTap(current); true }
            }
            .iconGestures(
                key = info,
                draggable = true,
                onTap = { onTap(current) },
                onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    drag.iconHeld = true
                },
                onDragStart = { local ->
                    val root = coords[0]?.takeIf { it.isAttached }?.localToRoot(local) ?: return@iconGestures
                    onDragStart(current, currentSpan, currentBitmap, root)
                },
                onDrag = { local -> coords[0]?.takeIf { it.isAttached }?.let { drag.move(it.localToRoot(local)) } },
                onDragEnd = { drag.end() },
                onGestureEnd = { cancelled ->
                    drag.iconHeld = false
                    if (cancelled) drag.cancel()
                },
            ),
    ) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().heightIn(max = PreviewMaxHeight), contentAlignment = Alignment.Center) {
                WidgetPreview(info, bitmap)
            }
            Text(
                choice.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(stringResource(R.string.size_in_cells, span.x, span.y), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The provider's preview: its preview image ([bitmap]); failing that, its preview layout
 * (Android 12+, personal profile only, since the layout is inflated from the app's package
 * as installed for this user); failing that, its icon ([bitmap] again).
 */
@Composable
private fun WidgetPreview(info: AppWidgetProviderInfo, bitmap: ImageBitmap?) {
    if (info.previewImage == 0 && info.previewLayout != 0 && info.profile == Process.myUserHandle()) {
        AndroidView(
            factory = { ctx ->
                AppWidgetHostView(ctx).apply {
                    // As Launcher3's picker does: a host view for no particular widget id.
                    runCatching {
                        setAppWidget(-1, info)
                        updateAppWidget(RemoteViews(info.provider.packageName, info.previewLayout))
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(max = PreviewMaxHeight),
        )
        return
    }
    bitmap?.let {
        Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.heightIn(max = PreviewMaxHeight))
    } ?: Box(Modifier.size(48.dp))
}

/** What's drawn under the finger while a widget is dragged out of the picker, and where it's held. */
private class DragImage(val bitmap: ImageBitmap, val grab: Offset)

/**
 * The dragged widget at the size it will take on home ([span] cells of the home grid as
 * laid out now, less the gap around a widget): a translucent card with [preview] fitted in
 * the middle, held by its centre. Null if home's grid hasn't been laid out (the drag still
 * works, with only the drop outline showing).
 */
private fun dragImage(drag: DragController, span: Span, preview: ImageBitmap?, background: Color, radiusPx: Float): DragImage? = runCatching {
    val home = drag.homeArea?.takeIf { it.isAttached }?.size ?: return@runCatching null
    val grid = drag.grid
    if (grid.homeColumns < 1 || grid.homeRows < 1) return@runCatching null
    val w = (home.width.toFloat() / grid.homeColumns * span.x - 2 * drag.widgetInsetPx).roundToInt()
    val h = (home.height.toFloat() / grid.homeRows * span.y - 2 * drag.widgetInsetPx).roundToInt()
    if (w <= 0 || h <= 0) return@runCatching null
    val out = createBitmap(w, h)
    val canvas = android.graphics.Canvas(out)
    val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background.toArgb() }
    canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), radiusPx, radiusPx, card)
    preview?.asAndroidBitmap()?.takeIf { it.width > 0 && it.height > 0 }?.let { src ->
        val pad = minOf(w, h) * 0.08f
        val scale = minOf((w - 2 * pad) / src.width, (h - 2 * pad) / src.height).coerceAtLeast(0f)
        val dw = src.width * scale
        val dh = src.height * scale
        val left = (w - dw) / 2
        val top = (h - dh) / 2
        canvas.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
    DragImage(out.asImageBitmap(), Offset(w / 2f, h / 2f))
}.onFailure { Log.w("WidgetPicker", "drawing the dragged widget failed", it) }.getOrNull()

/** The provider's preview image (or its icon), scaled to at most [maxPx] on its longer side. */
suspend fun loadWidgetPreview(context: Context, info: AppWidgetProviderInfo, maxPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        val dpi = context.resources.displayMetrics.densityDpi
        val drawable = info.loadPreviewImage(context, dpi) ?: info.loadIcon(context, dpi) ?: return@runCatching null
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxPx
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxPx
        val scale = minOf(1f, maxPx.toFloat() / maxOf(w, h))
        drawable.toBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1)).asImageBitmap()
    }.getOrNull()
}
