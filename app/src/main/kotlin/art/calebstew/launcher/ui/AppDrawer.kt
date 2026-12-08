package art.calebstew.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.data.AppEntry
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * All-apps drawer, laid out like Pixel Launcher: search field, a row of suggested apps,
 * a divider, then every app alphabetically.
 */
@Composable
fun AppDrawer(
    vm: LauncherViewModel,
    drawer: DrawerState,
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val apps by vm.apps.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val hasUsageAccess by vm.hasUsageAccess.collectAsStateWithLifecycle()
    val showSuggestions by vm.settings.drawerSuggestions.collectAsStateWithLifecycle()
    val columns = vm.grid.collectAsStateWithLifecycle().value.homeColumns
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current

    val results = remember(apps, query) { search(apps, query) }

    // Always start at the top. requestScrollToItem (rather than scrollToItem) applies on the
    // next layout pass and overrides the grid's habit of keeping the first visible item in
    // view by key. Otherwise clearing a search, or suggestions changing order while hidden,
    // leaves the list part-way down. Done both when closing and when starting to open.
    LaunchedEffect(drawer) {
        snapshotFlow { drawer.progress > 0f }.distinctUntilChanged().collect { showing ->
            if (showing) vm.onDrawerOpening() else queryState.clearText()
            gridState.requestScrollToItem(0)
        }
    }

    // Once the drawer commits to opening (finger released or search pill tapped), focus
    // search and show the keyboard; reset when it closes.
    LaunchedEffect(drawer.isOpen) {
        if (drawer.isOpen) {
            focusRequester.requestFocus()
            keyboard?.show()
        } else {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    // Scrolling the list means browsing, not typing: put the keyboard away.
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.isScrollInProgress }.filter { it }.collect {
            keyboard?.hide()
            focusManager.clearFocus()
        }
    }


    Column(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.97f))
            .statusBarsPadding()
            .imePadding(),
    ) {
        SearchField(
            state = queryState,
            focusRequester = focusRequester,
            onSubmit = {
                results.firstOrNull()?.let { vm.launch(it, view, null) }
            },
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            contentPadding = WindowInsets.navigationBars.asPaddingValues(),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
        ) {
            if (query.isBlank() && showSuggestions) {
                if (suggestions.isNotEmpty()) {
                    items(suggestions.take(columns), key = { "s:" + it.key }) { app ->
                        AppIcon(app, vm, menuActions = suggestionMenu(vm, app), dragSource = DragSource.New)
                    }
                }
                if (!hasUsageAccess) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "usage-access") {
                        UsageAccessHint(onClick = vm.actions::openUsageAccessSettings)
                    }
                }
                if (suggestions.isNotEmpty() || !hasUsageAccess) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "divider") {
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    }
                }
            }
            items(results, key = { "a:" + it.key }) { app ->
                AppIcon(app, vm, menuActions = drawerMenu(vm, app), dragSource = DragSource.New)
            }
            if (results.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                    Text(
                        "No apps match “$query”",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        }
    }
}

private fun suggestionMenu(vm: LauncherViewModel, app: AppEntry) = listOf(
    IconMenuAction("Add to home screen") { vm.addToHome(app.key) },
    IconMenuAction("Pin to dock") { vm.pinToDock(app.key) },
    IconMenuAction("Don't suggest app") { vm.dontSuggest(app) },
)

private fun drawerMenu(vm: LauncherViewModel, app: AppEntry): List<IconMenuAction> = buildList {
    add(IconMenuAction("Add to home screen") { vm.addToHome(app.key) })
    if (!vm.isInDock(app.key)) add(IconMenuAction("Pin to dock") { vm.pinToDock(app.key) })
}

/** Case/accent-insensitive match; prefix and word-prefix matches rank first. */
internal fun search(apps: List<AppEntry>, query: String): List<AppEntry> {
    val q = normalize(query.trim())
    if (q.isEmpty()) return apps
    return apps
        .mapNotNull { app ->
            val label = normalize(app.label)
            val rank = when {
                label.startsWith(q) -> 0
                label.split(' ', '-', '.').any { it.startsWith(q) } -> 1
                label.contains(q) -> 2
                else -> return@mapNotNull null
            }
            rank to app
        }
        .sortedBy { it.first } // stable: keeps alphabetical order within a rank
        .map { it.second }
}

private fun normalize(s: String): String =
    java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase()

@Composable
private fun SearchField(
    state: TextFieldState,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_search), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(Modifier.size(12.dp))
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            onKeyboardAction = { onSubmit() },
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            decorator = { inner ->
                if (state.text.isEmpty()) {
                    Text("Search apps", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                }
                inner()
            },
        )
    }
}

@Composable
private fun UsageAccessHint(onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column {
            Text(
                "Improve suggestions",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                "Allow Usage access so suggestions learn from every app you open, not just ones opened here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}
