package art.calebstew.launcher.ui

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.os.Process
import android.widget.RemoteViews
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import art.calebstew.launcher.R
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.WidgetChoice
import art.calebstew.launcher.WidgetGroup
import art.calebstew.launcher.data.WidgetSizing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val PreviewMaxHeight = 160.dp

/**
 * The widget picker: every widget that may be placed (personal and work profiles, never
 * private space), grouped by app, each with its preview, name and default size in cells.
 * Tapping one calls [onPick]; the caller binds, configures and places it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetPicker(vm: LauncherViewModel, onPick: (AppWidgetProviderInfo) -> Unit, onDismiss: () -> Unit) {
    val changed by vm.widgets.providersChanged.collectAsStateWithLifecycle()
    val groups by produceState<List<WidgetGroup>?>(null, changed) { value = vm.widgetProviders() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Text(
                stringResource(R.string.widgets),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            val list = groups
            when {
                list == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                list.isEmpty() -> Text(
                    stringResource(R.string.no_widgets),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
                else -> LazyColumn(
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    list.forEach { group ->
                        item(key = "header/${group.packageName}/${group.user}") { GroupHeader(group) }
                        items(group.providers, key = { "${it.info.provider.flattenToString()}/${group.user}" }) { choice ->
                            WidgetChoiceCard(choice, vm, onClick = { onPick(choice.info) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(group: WidgetGroup) {
    Text(
        if (group.work) stringResource(R.string.widget_group_work, group.appLabel) else group.appLabel,
        style = MaterialTheme.typography.titleMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun WidgetChoiceCard(choice: WidgetChoice, vm: LauncherViewModel, onClick: () -> Unit) {
    val info = choice.info
    val span = remember(info) { WidgetSizing.defaultSpan(vm.widgetSpec(info), vm.cellSize(), vm.grid.value) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().heightIn(max = PreviewMaxHeight), contentAlignment = Alignment.Center) {
                WidgetPreview(info)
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
 * The provider's preview: its preview image; failing that, its preview layout (Android 12+,
 * personal profile only, since the layout is inflated from the app's package as installed
 * for this user); failing that, its icon.
 */
@Composable
private fun WidgetPreview(info: AppWidgetProviderInfo) {
    val context = LocalContext.current
    val maxPx = with(LocalDensity.current) { PreviewMaxHeight.roundToPx() * 2 }
    if (info.previewImage == 0 && info.previewLayout != 0 && info.profile == Process.myUserHandle()) {
        AndroidView(
            factory = { ctx ->
                AppWidgetHostView(ctx).apply {
                    // As Launcher3's picker does: a host view for no particular widget id.
                    setAppWidget(-1, info)
                    updateAppWidget(RemoteViews(info.provider.packageName, info.previewLayout))
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(max = PreviewMaxHeight),
        )
        return
    }
    val bitmap by produceState<ImageBitmap?>(null, info) { value = loadWidgetPreview(context, info, maxPx) }
    bitmap?.let {
        Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.heightIn(max = PreviewMaxHeight))
    } ?: Box(Modifier.size(48.dp))
}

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
