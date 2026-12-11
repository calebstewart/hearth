package art.calebstew.launcher.ui

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import art.calebstew.launcher.R
import art.calebstew.launcher.search.normalizeForSearch
import art.calebstew.launcher.system.SettingsScreen
import art.calebstew.launcher.system.SettingsShortcut

/** A [SettingsShortcut] with its title and keywords, in the current language, ready to match. */
internal class SearchableSettings(val shortcut: SettingsShortcut, val title: String, val searchTitle: String, val searchKeywords: List<String>)

/**
 * Titles and keywords for [shortcuts] from [resources] (so in the user's language), with
 * their [normalizeForSearch] forms worked out once rather than per keystroke.
 */
internal fun searchableSettings(shortcuts: List<SettingsShortcut>, resources: Resources): List<SearchableSettings> =
    shortcuts.map { shortcut ->
        val title = resources.getString(shortcut.screen.title)
        val keywords = resources.getStringArray(shortcut.screen.keywords)
        SearchableSettings(
            shortcut,
            title,
            normalizeForSearch(title.trim()),
            keywords.map { normalizeForSearch(it.trim()) }.filter { it.isNotEmpty() },
        )
    }

/**
 * Settings screens matching the query (#119), after contacts and before the web rows: a gear,
 * the screen's title and "Settings" (or "Hearth" for Hearth's own). Tap opens the screen.
 */
internal fun LazyGridScope.settingsRows(results: List<SearchableSettings>, divider: Boolean, onOpen: (SettingsShortcut) -> Unit) {
    if (results.isEmpty()) return
    if (divider) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "settings-divider") {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
    items(results, key = { "st:" + it.shortcut.screen.name }, span = { GridItemSpan(maxLineSpan) }) { result ->
        SettingsResultRow(result, onClick = { onOpen(result.shortcut) })
    }
}

@Composable
private fun SettingsResultRow(result: SearchableSettings, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(colors.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_settings), contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.size(16.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
        ) {
            Text(result.title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val source = if (result.shortcut.screen == SettingsScreen.Home) R.string.app_name else R.string.settings_result_source
            Text(stringResource(source), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
