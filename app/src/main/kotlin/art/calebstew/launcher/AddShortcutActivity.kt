package art.calebstew.launcher

import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Build
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.data.Container
import art.calebstew.launcher.data.IconCache
import art.calebstew.launcher.data.LauncherPrefs
import art.calebstew.launcher.data.LauncherSettings
import art.calebstew.launcher.data.ShortcutKey
import art.calebstew.launcher.data.WorkspaceItem
import art.calebstew.launcher.ui.LauncherTheme
import art.calebstew.launcher.ui.rememberIconStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Confirms a shortcut another app asks to pin (`CONFIRM_PIN_SHORTCUT`), such as Chrome's
 * *Add to home screen* or a contact's *Add to home*. Shows the shortcut in a sheet; *Add*
 * accepts the request and places it in the first free home cell (a new page if all are
 * full), like the app menu's *Add to home screen*.
 *
 * Only the default home app receives these requests. Widgets (`CONFIRM_PIN_APPWIDGET`) are
 * not handled yet.
 */
class AddShortcutActivity : ComponentActivity() {
    private val launcherApps by lazy { getSystemService(LauncherApps::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val request = runCatching { launcherApps.getPinItemRequest(intent) }.getOrNull()
        val shortcut = request
            ?.takeIf { it.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT && it.isValid }
            ?.shortcutInfo
        if (request == null || shortcut == null) {
            finish()
            return
        }
        // Private space apps never go on home or the dock (as on Pixel), so don't accept
        // (pin) a shortcut that would only sit invisibly in a cell.
        if (isPrivateSpace(shortcut.userHandle)) {
            Toast.makeText(this, "Private space shortcuts can't be added to the home screen", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val settings = LauncherSettings(this)
        val icons = IconCache(this)
        setContent {
            LauncherTheme {
                ConfirmSheet(
                    shortcut = shortcut,
                    icon = { px ->
                        val style = rememberIconStyle(settings)
                        produceState<ImageBitmap?>(null, style) { value = icons.pinned(shortcut, px, style) }.value
                    },
                    appLabel = { appLabel(shortcut) },
                    onAdd = { add(request, shortcut, settings) },
                    onCancel = ::finish,
                )
            }
        }
    }

    private fun add(request: LauncherApps.PinItemRequest, shortcut: ShortcutInfo, settings: LauncherSettings) {
        // accept() pins the shortcut for us; only then does it belong on the workspace.
        val accepted = runCatching { request.accept() }
            .onFailure { Log.w(TAG, "accepting ${shortcut.id} failed", it) }
            .getOrDefault(false)
        if (!accepted) {
            Toast.makeText(this, "Couldn't add the shortcut", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val item = WorkspaceItem.Shortcut(ShortcutKey(shortcut.`package`, shortcut.id, shortcut.userHandle))
        // Check and add under the layout's lock, so a concurrent change can't slip in between.
        var alreadyPlaced = false
        LauncherPrefs.get(this).updateWorkspace { ws ->
            alreadyPlaced = ws.items.any { it.key == item }
            if (alreadyPlaced) null else ws.add(item, Container.Home, settings.grid.value.size)
        }
        if (alreadyPlaced) Toast.makeText(this, "Already on the home screen", Toast.LENGTH_SHORT).show()
        finish()
    }

    /**
     * Whether [user] is private space. Classified like `AppRepository`: only known from
     * Android 15, and a failed lookup doesn't count as private.
     */
    private fun isPrivateSpace(user: UserHandle): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            runCatching { launcherApps.getLauncherUserInfo(user)?.userType == UserManager.USER_TYPE_PROFILE_PRIVATE }
                .getOrDefault(false)

    private suspend fun appLabel(shortcut: ShortcutInfo): String? = withContext(Dispatchers.IO) {
        runCatching {
            launcherApps.getApplicationInfo(shortcut.`package`, 0, shortcut.userHandle).loadLabel(packageManager).toString()
        }.getOrNull()
    }

    private companion object {
        const val TAG = "AddShortcutActivity"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfirmSheet(
    shortcut: ShortcutInfo,
    icon: @Composable (sizePx: Int) -> ImageBitmap?,
    appLabel: suspend () -> String?,
    onAdd: () -> Unit,
    onCancel: () -> Unit,
) {
    val label = remember(shortcut) { (shortcut.shortLabel ?: shortcut.longLabel)?.toString()?.trim().orEmpty().ifEmpty { shortcut.id } }
    val app by produceState<String?>(null, shortcut) { value = appLabel() }
    val iconSize = 72.dp
    val bitmap = icon(with(LocalDensity.current) { iconSize.roundToPx() })

    ModalBottomSheet(onDismissRequest = onCancel, sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Add to home screen", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(24.dp))
            Box(Modifier.size(iconSize)) {
                bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.size(iconSize)) }
            }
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
            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onCancel) { Text("Cancel") }
                Button(onClick = onAdd) { Text("Add") }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
