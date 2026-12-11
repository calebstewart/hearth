package art.calebstew.launcher

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.data.AppRepository
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.IconCache
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.WidgetSizing
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.data.mayPlaceOnHome
import art.calebstew.launcher.ui.InvisibleDragShadow
import art.calebstew.launcher.ui.LauncherTheme
import art.calebstew.launcher.ui.PinDrag
import art.calebstew.launcher.ui.PinDrags
import art.calebstew.launcher.ui.pinDragTarget
import art.calebstew.launcher.ui.loadWidgetPreview
import art.calebstew.launcher.ui.rememberIconStyle
import art.calebstew.launcher.widgets.Widgets
import art.calebstew.launcher.widgets.sizeOptions
import art.calebstew.launcher.widgets.sizeSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Confirms a shortcut another app asks to pin (`CONFIRM_PIN_SHORTCUT`), such as Chrome's
 * *Add to home screen* or a contact's *Add to home*. Shows the shortcut in a sheet; *Add*
 * accepts the request and places it in the first free home cell (a new page if all are
 * full), like the app menu's *Add to home screen*. Touching and holding the shortcut, then
 * moving, drags it onto home instead, to the cell, page, dock slot or folder it's dropped on
 * ([startDragToHome]).
 *
 * Widgets another app asks to pin (`CONFIRM_PIN_APPWIDGET`, e.g. from its own settings) are
 * confirmed the same way: *Add* allocates and binds a widget id (asking for the bind
 * permission if Hearth doesn't have it yet), accepts the request with that id, and places
 * the widget in the first home area it fits. The requesting app configures it itself, so
 * no configure activity is started (as in Launcher3).
 *
 * Only the default home app receives these requests.
 */
class AddShortcutActivity : ComponentActivity() {
    private val launcherApps by lazy { getSystemService(LauncherApps::class.java) }
    private val widgets by lazy { Widgets.get(this) }

    /** Widget id waiting for the bind permission dialog, or 0. */
    private var pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    /**
     * Whether *Add* was tapped already. A second tap (before the sheet goes) must not accept
     * the request again or, for a widget, allocate a second id.
     */
    private var addTapped = false

    /** The shortcut is being dragged onto home ([startDragToHome]): the sheet goes once home covers it. */
    private var finishOnPause = false

    /** Runs [add] for the first *Add* tap only. */
    private fun addOnce(add: () -> Unit) {
        if (addTapped) return
        addTapped = true
        add()
    }

    private val bindWidget = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = pendingWidgetId
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return@registerForActivityResult finish()
        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        val request = pinRequest()
        // A request that went stale meanwhile still had an id allocated for it: free it. So
        // does an id that isn't bound after all (freed meanwhile, its provider gone).
        val bound = result.resultCode == RESULT_OK && widgets.info(id) != null
        if (bound && request != null) acceptWidget(request, id, LauncherSettings(this)) else cancelWidget(id)
    }

    private fun pinRequest(): LauncherApps.PinItemRequest? =
        runCatching { launcherApps.getPinItemRequest(intent) }.getOrNull()?.takeIf { it.isValid }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Its id stays recorded as in flight (Widgets.allocate) until the add ends, so no
        // orphan sweep frees it meanwhile, even in a new process.
        pendingWidgetId = savedInstanceState?.getInt(KEY_PENDING_WIDGET) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val request = pinRequest()
        if (request?.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET) {
            confirmWidget(request)
            return
        }
        val shortcut = request
            ?.takeIf { it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT }
            ?.shortcutInfo
        if (request == null || shortcut == null) {
            finish()
            return
        }
        // Private space apps never go on home or the dock (as on Pixel), so don't accept
        // (pin) a shortcut that would only sit invisibly in a cell.
        if (isPrivateSpace(shortcut.userHandle)) {
            Toast.makeText(this, R.string.private_shortcut_rejected, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val settings = LauncherSettings(this)
        val icons = IconCache(this)
        setContent {
            LauncherTheme {
                val label = remember(shortcut) {
                    (shortcut.shortLabel ?: shortcut.longLabel)?.toString()?.trim().orEmpty().ifEmpty { shortcut.id }
                }
                ConfirmSheet(
                    label = label,
                    image = {
                        val iconSize = 72.dp
                        val px = with(LocalDensity.current) { iconSize.roundToPx() }
                        val style = rememberIconStyle(settings)
                        val bitmap = produceState<ImageBitmap?>(null, style) { value = icons.pinned(shortcut, px, style) }.value
                        val view = LocalView.current
                        val haptics = LocalHapticFeedback.current
                        val currentBitmap by rememberUpdatedState(bitmap)
                        Box(
                            Modifier
                                .size(iconSize)
                                // Touch and hold, then move: drag it onto home (#124).
                                .pointerInput(Unit) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            val icon = currentBitmap
                                            if (icon != null && startDragToHome(view, request, shortcut, icon)) {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        },
                                        onDrag = { change, _ -> change.consume() },
                                    )
                                },
                        ) {
                            bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.size(iconSize)) }
                        }
                    },
                    appLabel = { appLabel(shortcut.`package`, shortcut.userHandle) },
                    onAdd = { addOnce { add(request, shortcut, settings) } },
                    onCancel = ::finish,
                    hint = R.string.pin_drag_hint,
                )
            }
        }
    }

    /**
     * Start dragging the shortcut onto home (#124), as on Pixel: a system drag (the sheet is
     * a window of its own, over the app that asked), with home brought to the front to take
     * it over ([pinDragTarget]); this sheet then goes. The request is accepted only when the
     * shortcut is dropped somewhere on home ([PinDrag.accept]). False if the drag couldn't
     * start: the sheet stays, and *Add* still works.
     */
    private fun startDragToHome(view: View, request: LauncherApps.PinItemRequest, shortcut: ShortcutInfo, icon: ImageBitmap): Boolean {
        if (addTapped) return false
        val item = WorkspaceItem.Shortcut(ShortcutKey(shortcut.`package`, shortcut.id, shortcut.userHandle))
        val drag = PinDrags.begin(item, icon) { request.isValid && request.accept() }
        // Home's window is another window than this sheet's: without a global flag the system
        // delivers a drag only to the window it started in (DragState.isValidDropTarget), so
        // home would never see it. From Android 15, only this app's windows see it; before
        // that other apps' windows may too, but they get nothing useful: no content, and an
        // id that's random and means something only in this process (PinDrags.find).
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            View.DRAG_FLAG_GLOBAL_SAME_APPLICATION
        } else {
            View.DRAG_FLAG_GLOBAL
        }
        val started = runCatching { view.startDragAndDrop(PinDrags.clipData(drag), InvisibleDragShadow(view), null, flags) }
            .onFailure { Log.w(TAG, "starting the drag of ${shortcut.id} failed", it) }
            .getOrDefault(false)
        if (!started) {
            PinDrags.end(drag)
            return false
        }
        // As if *Add* was tapped: the request is the drag's now.
        addTapped = true
        val home = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_PIN_DRAG, true)
        runCatching { startActivity(home) }.onFailure { Log.w(TAG, "bringing home forward failed", it) }
        // Home covers the sheet now; it goes once paused (as in Launcher3). Finishing it
        // right away could end the drag before home's window takes it.
        finishOnPause = true
        return true
    }

    override fun onPause() {
        super.onPause()
        if (finishOnPause) finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Finished while the bind dialog's result is still due: it will never arrive.
        if (isFinishing && pendingWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) widgets.delete(pendingWidgetId)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_PENDING_WIDGET, pendingWidgetId)
    }

    private fun confirmWidget(request: LauncherApps.PinItemRequest) {
        val info = runCatching { request.getAppWidgetProviderInfo(this) }.getOrNull()
        if (info == null) {
            finish()
            return
        }
        // As for shortcuts: private space widgets never go on home.
        if (isPrivateSpace(info.profile)) {
            Toast.makeText(this, R.string.private_widget_rejected, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val settings = LauncherSettings(this)
        val label = runCatching { info.loadLabel(packageManager) }.getOrNull() ?: info.provider.shortClassName
        setContent {
            LauncherTheme {
                ConfirmSheet(
                    label = label,
                    image = {
                        val maxPx = with(LocalDensity.current) { 160.dp.roundToPx() * 2 }
                        val preview = produceState<ImageBitmap?>(null, info) { value = loadWidgetPreview(this@AddShortcutActivity, info, maxPx) }.value
                        Box(Modifier.heightIn(min = 72.dp, max = 160.dp), contentAlignment = Alignment.Center) {
                            preview?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit) }
                        }
                    },
                    appLabel = { appLabel(info.provider.packageName, info.profile) },
                    onAdd = { addOnce { addWidget(request, info, settings) } },
                    onCancel = ::finish,
                )
            }
        }
    }

    private fun addWidget(request: LauncherApps.PinItemRequest, info: AppWidgetProviderInfo, settings: LauncherSettings) {
        if (pendingWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) return // already waiting for the dialog
        val grid = settings.grid.value.size
        val cell = widgets.cellSize(grid)
        val span = WidgetSizing.defaultSpan(info.sizeSpec(widgets.density), cell, grid)
        val id = runCatching { widgets.allocate() }.getOrNull()
        if (id == null) {
            Toast.makeText(this, R.string.add_widget_failed, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val options = sizeOptions(span, widgets.gridCells(grid))
        val bound = runCatching { widgets.manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, options) }
            .onFailure { Log.w(TAG, "binding ${info.provider} failed", it) }
            .getOrDefault(false)
        if (bound) {
            acceptWidget(request, id, settings)
            return
        }
        pendingWidgetId = id
        val ask = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options)
        runCatching { bindWidget.launch(ask) }.onFailure {
            pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
            cancelWidget(id)
        }
    }

    /** The widget [id] is bound: hand it to the requesting app, then place it. */
    private fun acceptWidget(request: LauncherApps.PinItemRequest, id: Int, settings: LauncherSettings) {
        val info = runCatching { request.getAppWidgetProviderInfo(this) }.getOrNull() ?: return cancelWidget(id)
        val accepted = runCatching { request.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) }) }
            .onFailure { Log.w(TAG, "accepting widget ${info.provider} failed", it) }
            .getOrDefault(false)
        if (!accepted) return cancelWidget(id)
        val grid = settings.grid.value.size
        val span = WidgetSizing.defaultSpan(info.sizeSpec(widgets.density), widgets.cellSize(grid), grid)
        val item = WorkspaceItem.Widget(id, info.provider, info.profile)
        val placed = LauncherPrefs.get(this).updateWorkspace { it.add(item, Container.Home, grid, span) }
        if (!placed) return cancelWidget(id)
        // The layout holds the id now.
        widgets.finishedInFlight(id)
        finish()
    }

    private fun cancelWidget(id: Int) {
        widgets.delete(id)
        Toast.makeText(this, R.string.add_widget_failed, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun add(request: LauncherApps.PinItemRequest, shortcut: ShortcutInfo, settings: LauncherSettings) {
        // accept() pins the shortcut for us; only then does it belong on the workspace.
        val accepted = runCatching { request.accept() }
            .onFailure { Log.w(TAG, "accepting ${shortcut.id} failed", it) }
            .getOrDefault(false)
        if (!accepted) {
            Toast.makeText(this, R.string.add_shortcut_failed, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val item = WorkspaceItem.Shortcut(ShortcutKey(shortcut.`package`, shortcut.id, shortcut.userHandle))
        // Check and add under the layout's lock, so a concurrent change can't slip in between.
        // A placeholder for the same shortcut (its profile unavailable for now) counts too, or
        // there would be two copies once it resolves.
        var alreadyPlaced = false
        val prefs = LauncherPrefs.get(this)
        prefs.updateWorkspace { ws ->
            alreadyPlaced = prefs.isPlaced(item, ws)
            if (alreadyPlaced) null else ws.add(item, Container.Home, settings.grid.value.size)
        }
        if (alreadyPlaced) Toast.makeText(this, R.string.already_on_home_screen, Toast.LENGTH_SHORT).show()
        finish()
    }

    /**
     * Whether [user]'s shortcuts and widgets may not go on home: private space, or a profile
     * whose type can't be read (it might be private space). Classified like `AppRepository`
     * ([AppRepository.knownKindOf]).
     */
    private fun isPrivateSpace(user: UserHandle): Boolean =
        !isPlaceable(AppRepository.knownKindOf(launcherApps, user))

    private suspend fun appLabel(packageName: String, user: UserHandle): String? = withContext(Dispatchers.IO) {
        runCatching {
            launcherApps.getApplicationInfo(packageName, 0, user).loadLabel(packageManager).toString()
        }.getOrNull()
    }

    private companion object {
        const val TAG = "AddShortcutActivity"
        const val KEY_PENDING_WIDGET = "pendingWidgetId"
    }
}

/**
 * Whether a pinned shortcut or widget of a profile of [kind] (null: it couldn't be told) may
 * be accepted and placed on home: not private space, and never when the kind is unknown.
 */
internal fun isPlaceable(kind: ProfileKind?): Boolean = kind != null && mayPlaceOnHome(kind)

/**
 * The confirmation sheet: [image] (the shortcut's icon or widget's preview), [label], the
 * app's name, and a [hint] if given.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfirmSheet(
    label: String,
    image: @Composable () -> Unit,
    appLabel: suspend () -> String?,
    onAdd: () -> Unit,
    onCancel: () -> Unit,
    @StringRes hint: Int? = null,
) {
    val app by produceState<String?>(null, label) { value = appLabel() }

    ModalBottomSheet(onDismissRequest = onCancel, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.add_to_home_screen), style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(24.dp))
            image()
            Spacer(Modifier.height(12.dp))
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            app?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            hint?.let {
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                Button(onClick = onAdd) { Text(stringResource(R.string.add)) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
