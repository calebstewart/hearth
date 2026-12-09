package art.calebstew.launcher

import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import art.calebstew.launcher.backup.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings > Backup: the home layout and settings are backed up with Android Backup; these
 * save them to a file and read one back, through the system file picker ([Backup.export],
 * [Backup.import]).
 */
internal fun LazyListScope.backupSection() {
    section(R.string.settings_backup)
    item(key = "export-layout") { ExportItem() }
    item(key = "import-layout") { ImportItem() }
}

@Composable
private fun ExportItem() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(MIME_JSON)) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val text = Backup.export(context)
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
                }.onFailure { Log.w(TAG, "export failed", it) }.isSuccess
            }
            Toast.makeText(context, if (ok) R.string.settings_export_done else R.string.settings_export_failed, Toast.LENGTH_SHORT).show()
        }
    }
    val fileName = stringResource(R.string.settings_export_file_name)
    LinkItem(
        title = stringResource(R.string.settings_export),
        summary = stringResource(R.string.settings_export_summary),
        onClick = { runCatching { create.launch(fileName) }.onFailure { Log.w(TAG, "no file picker", it) } },
    )
}

@Composable
private fun ImportItem() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<Uri?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> picked = uri }
    LinkItem(
        title = stringResource(R.string.settings_import),
        summary = stringResource(R.string.settings_import_summary),
        onClick = { runCatching { open.launch(IMPORT_TYPES) }.onFailure { Log.w(TAG, "no file picker", it) } },
    )

    val uri = picked ?: return
    AlertDialog(
        onDismissRequest = { picked = null },
        title = { Text(stringResource(R.string.settings_import_confirm_title)) },
        text = { Text(stringResource(R.string.settings_import_confirm)) },
        confirmButton = {
            TextButton(
                onClick = {
                    picked = null
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                                // An exported file is small; anything much bigger isn't one.
                                bytes.size <= MAX_FILE_BYTES && Backup.import(context, bytes.decodeToString())
                            }.onFailure { Log.w(TAG, "import failed", it) }.getOrDefault(false)
                        }
                        Toast.makeText(context, if (ok) R.string.settings_import_done else R.string.settings_import_failed, Toast.LENGTH_SHORT).show()
                    }
                },
            ) { Text(stringResource(R.string.settings_import_replace)) }
        },
        dismissButton = { TextButton(onClick = { picked = null }) { Text(stringResource(R.string.cancel)) } },
    )
}

private const val TAG = "BackupSettings"
private const val MIME_JSON = "application/json"

/** Some file providers don't know `.json` and call it something else. */
private val IMPORT_TYPES = arrayOf(MIME_JSON, "text/plain", "application/octet-stream")

private const val MAX_FILE_BYTES = 4 * 1024 * 1024
