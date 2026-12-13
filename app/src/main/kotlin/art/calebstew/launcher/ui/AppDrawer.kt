package art.calebstew.launcher.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import art.calebstew.launcher.data.SearchShortcut
import art.calebstew.launcher.search.Calculator
import art.calebstew.launcher.search.ContactResult
import art.calebstew.launcher.search.ContactSearch
import art.calebstew.launcher.search.Contacts
import art.calebstew.launcher.search.SettingsSearch
import art.calebstew.launcher.search.ShortcutSearch
import art.calebstew.launcher.search.personalCopyOfSameApp
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import art.calebstew.launcher.LauncherViewModel
import art.calebstew.launcher.R
import art.calebstew.launcher.data.AppKey
import art.calebstew.launcher.data.AppEntry
import art.calebstew.launcher.data.DrawerPage
import art.calebstew.launcher.data.DrawerSection
import art.calebstew.launcher.data.DrawerTab
import art.calebstew.launcher.data.PillButtonKind
import art.calebstew.launcher.data.pillButtons
import art.calebstew.launcher.data.ProfileKind
import art.calebstew.launcher.data.WorkProfileState
import art.calebstew.launcher.data.drawerPages
import art.calebstew.launcher.BackgroundFailures
import art.calebstew.launcher.data.SectionLetters
import art.calebstew.launcher.data.drawerIndex
import art.calebstew.launcher.data.fallbackLetter
import androidx.compose.ui.semantics.heading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import art.calebstew.launcher.data.mayPlaceOnHome
import art.calebstew.launcher.data.searchFindsPrivateSpace
import art.calebstew.launcher.data.searchable
import art.calebstew.launcher.search.SubmitAction
import art.calebstew.launcher.search.WORD_SEPARATORS
import art.calebstew.launcher.search.WebSearch
import art.calebstew.launcher.search.WebSuggestClient
import art.calebstew.launcher.search.normalizeForSearch
import art.calebstew.launcher.search.submitAction
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * All-apps drawer, laid out like Pixel Launcher: search field, a row of suggested apps,
 * a divider, then every app alphabetically.
 *
 * Closed, it is parked below home with only its search field showing, as home's search pill
 * ([pill] gives the geometry); opening pulls that field up and uncovers the rest under it.
 *
 * With a work profile, Personal and Work tabs sit under the search field (tap or swipe to
 * switch). Suggestions are on the Personal tab only. Search results cover both profiles and
 * replace the tabs while a query is typed.
 *
 * Private space (Android 15+) sits at the bottom of the Personal tab: a "Private" bar while
 * locked, its own section with a Lock button while unlocked. Its apps are searchable only
 * while unlocked, are never suggested, and can't be placed on home or the dock.
 */
@Composable
fun AppDrawer(
    vm: LauncherViewModel,
    drawer: DrawerState,
    content: DrawerContentState,
    pill: PillGeometry,
    modifier: Modifier = Modifier,
) {
    val appsState by vm.appsState.collectAsStateWithLifecycle()
    val apps = appsState.apps
    val work = appsState.work
    val private = appsState.privateSpace
    val columns = vm.grid.collectAsStateWithLifecycle().value.homeColumns
    val queryState = content.query
    val query = queryState.text.toString()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val view = LocalView.current

    // Labels are normalised once per app list, not per app per keystroke.
    val searchLabels = remember(apps) { searchLabels(apps) }
    // Apps hidden from the drawer (#120): not in the list; in search if the setting says so.
    val hidden by vm.hiddenApps.collectAsStateWithLifecycle()
    val showHiddenInSearch by vm.settings.showHiddenInSearch.collectAsStateWithLifecycle()
    val isHidden: (AppEntry) -> Boolean = remember(hidden) { { vm.isHidden(it, hidden) } }
    val results = remember(apps, private, query, searchLabels, isHidden, showHiddenInSearch) {
        search(searchable(apps, AppEntry::profile, private, isHidden, showHiddenInSearch), query) { searchLabels[it.key] ?: normalizeForSearch(it.label) }
    }
    val privateSpaceName = stringResource(R.string.private_space_search_name)
    val privateTileInResults = searchFindsPrivateSpace(query, private, privateSpaceName)
    // App shortcuts come from a cache kept current in the background; matching is in memory.
    val allShortcuts by vm.searchShortcuts.collectAsStateWithLifecycle()
    val shortcutResults = remember(allShortcuts, query) { ShortcutSearch.match(allShortcuts, query, { it.shortcut.searchLabels }) }
    val locale = LocalConfiguration.current.locales[0]
    val calculation = remember(query, locale) { Calculator.result(query, locale) }
    val entryPoints by vm.searchEntryPoints.collectAsStateWithLifecycle()
    // The pill's button (#126): the chosen one, if what it starts is there.
    val pillChoice by vm.settings.pillButton.collectAsStateWithLifecycle()
    val pillApp by vm.pillApp.collectAsStateWithLifecycle()
    val pillButtons = pillButtons(pillChoice, voice = entryPoints.voice != null, lens = entryPoints.lens != null, app = pillApp != null)
    // Settings screens (#119): which ones open is checked in the background; titles and
    // keywords come from resources here, so they follow the language.
    val settingsScreens by vm.settingsScreens.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val searchableSettings = remember(settingsScreens, resources, locale) { searchableSettings(settingsScreens, resources) }
    val settingsResults = remember(searchableSettings, query) {
        SettingsSearch.match(searchableSettings, query, { it.searchTitle }, { it.searchKeywords })
    }
    val pages = remember(apps, work, private, isHidden) { drawerPages(apps, AppEntry::profile, work, private, isHidden) }
    val tabs = remember(pages) { pages.map { it.tab } }
    SideEffect { content.tabs = tabs }

    // Each app's fast scroller letter, from the user's locales: worked out off the main thread
    // (building ICU's index takes a while). Until then, names get their first letter.
    val locales = LocalConfiguration.current.locales
    val letters by produceState(emptyMap<AppKey, String>(), apps, locales) {
        value = withContext(Dispatchers.Default) { sectionLetters(apps, List(locales.size()) { locales[it] }) }
    }
    val onScrollerTouch: (Boolean) -> Unit = remember(content) { { content.fastScrollerTouched = it } }

    // Web suggestions (opt-in): fetched once typing pauses; a newer query cancels the request.
    // Nothing is sent while the query finds private space or its apps, so their names don't
    // go to Google.
    val webSuggestionsOn by vm.settings.webSuggestions.collectAsStateWithLifecycle()
    val touchesPrivateSpace = privateTileInResults ||
        results.any { it.profile == ProfileKind.Private } ||
        shortcutResults.any { it.app.profile == ProfileKind.Private }
    val maySuggest = webSuggestionsOn && drawer.isOpen && !touchesPrivateSpace
    val language = locale.toLanguageTag()
    val suggestClient = remember { WebSuggestClient() }
    val webSuggestions by produceState(emptyList<String>(), query, maySuggest, language) {
        if (!maySuggest || !WebSearch.maySuggest(query)) {
            value = emptyList()
            return@produceState
        }
        delay(SUGGEST_DEBOUNCE_MS)
        value = suggestClient.suggestions(query, language)
    }
    val context = LocalContext.current

    // Contacts (opt-in, needs READ_CONTACTS; Contacts checks it before every query): read
    // once typing pauses, off the main thread; a newer query cancels the older one. Work
    // contacts only while the work profile is running. Contacts aren't private-space data,
    // so they don't change whether web suggestions may be fetched.
    val contactsOn by vm.settings.contactsSearch.collectAsStateWithLifecycle()
    val contacts = remember(context) { Contacts(context) }
    val includeWorkContacts = work == WorkProfileState.Active
    val contactResults by produceState(emptyList<ContactResult>(), query, contactsOn, drawer.isOpen, includeWorkContacts) {
        if (!contactsOn || !drawer.isOpen || !ContactSearch.maySearch(query)) {
            value = emptyList()
            return@produceState
        }
        delay(CONTACTS_DEBOUNCE_MS)
        value = contacts.search(query, includeWorkContacts)
    }
    LaunchedEffect(drawer.isOpen) { if (!drawer.isOpen) contacts.clearPhotos() }

    fun webSearch(text: String) {
        if (!vm.actions.webSearch(text)) Toast.makeText(context, R.string.web_search_failed, Toast.LENGTH_SHORT).show()
    }
    fun startEntryPoint(intent: android.content.Intent, failure: Int) {
        if (!vm.actions.startSearchEntryPoint(intent)) Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
    }

    // Always start on the first tab, at the top. Done both when closing and when starting
    // to open, so clearing a search or suggestions reordering while hidden can't leave a
    // list part-way down.
    // A drag started in the drawer (an app, or a shortcut from an app's menu) closes it, but
    // its gesture lives in the icon it started from: the results and the scroll position stay
    // until it ends, or the icon (and the drag with it) would go.
    val drag = LocalDragController.current
    LaunchedEffect(drawer, drag) {
        snapshotFlow { drawer.progress > 0f }.distinctUntilChanged().collectLatest { showing ->
            if (showing) {
                vm.onDrawerOpening()
            } else {
                vm.onDrawerClosed()
                snapshotFlow { drag.session == null }.first { it }
                queryState.clearText()
            }
            content.reset()
        }
    }

    // Each new query starts its results from the top.
    LaunchedEffect(query) { content.searchGrid.requestScrollToItem(0) }

    // Tapping the search pill focuses search and shows the keyboard as the drawer opens.
    // Swiping it open does too with the setting on (#123), but only once the drawer has come
    // to rest open: not mid-drag, and not if the swipe goes back closed. Closing resets it.
    val keyboardOnSwipe by vm.settings.keyboardOnSwipe.collectAsStateWithLifecycle()
    LaunchedEffect(drawer.opening) {
        when (drawer.opening) {
            null -> {
                focusManager.clearFocus()
                keyboard?.hide()
                return@LaunchedEffect
            }
            DrawerOpening.Tap -> {}
            DrawerOpening.Swipe -> {
                snapshotFlow { drawer.isSettledOpen }.first { it }
                if (!keyboardOnSwipe) return@LaunchedEffect
            }
        }
        focusRequester.requestFocus()
        keyboard?.show()
    }

    // Scrolling a list or switching tabs means browsing, not typing: put the keyboard away.
    LaunchedEffect(content) {
        snapshotFlow { content.current.isScrollInProgress || content.pager.isScrollInProgress }
            .filter { it }
            .collect {
                keyboard?.hide()
                focusManager.clearFocus()
            }
    }

    val showing by remember(drawer) { derivedStateOf { drawer.progress > 0f } }
    val sheetColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.97f)
    val drawerTitle = stringResource(R.string.drawer_pane_title)

    Column(
        modifier
            // Parked, the layer is translated down so only the header shows, as home's
            // search pill. The clip also limits hit-testing, so then only the pill takes touches.
            .graphicsLayer {
                val p = drawer.progress
                translationY = (1f - p) * drawer.travelPx
                clip = true
                shape = DrawerRevealShape(p, pill)
            }
            .drawBehind {
                // The sheet being uncovered: its top edge travels just above the header.
                val p = drawer.progress
                val top = drawerClip(p, pill, size.height).first
                val radius = SearchPill.SheetCorner.toPx() * (1f - p)
                drawRoundRect(
                    sheetColor,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, size.height - top + radius),
                    cornerRadius = CornerRadius(radius),
                    alpha = drawerSheetAlpha(p),
                )
            }
            // A pane while showing, so TalkBack announces "Apps" as it appears.
            .then(if (showing) Modifier.semantics { paneTitle = drawerTitle } else Modifier)
            .statusBarsPadding()
            // The same side insets as home, so the header, parked, is centred over home's
            // pill space; the sheet behind it still reaches the screen edges.
            .windowInsetsPadding(SideInsets)
            .imePadding(),
    ) {
        SearchHeader(
            drawer = drawer,
            showing = showing,
            state = queryState,
            focusRequester = focusRequester,
            onVoice = entryPoints.voice?.takeIf { PillButtonKind.Voice in pillButtons }
                ?.let { intent -> { startEntryPoint(intent, R.string.voice_search_failed) } },
            onLens = entryPoints.lens?.takeIf { PillButtonKind.Lens in pillButtons }
                ?.let { intent -> { startEntryPoint(intent, R.string.google_lens_failed) } },
            appButton = pillApp?.takeIf { PillButtonKind.App in pillButtons }?.let { app ->
                @Composable { PillAppButton(app, vm) { bounds -> vm.launch(app, view, bounds) } }
            },
            // The search key opens the app if it's a clear match, otherwise searches Google
            // (see submitAction). The same app in personal and work (only that) counts as
            // clear: the personal copy opens. Typing to find a hidden private space never
            // searches the web.
            onSubmit = {
                val action = submitAction(results, query, AppEntry::label) { tied ->
                    personalCopyOfSameApp(tied, { it.key.component }, AppEntry::isMainProfile)
                }
                when (action) {
                    is SubmitAction.LaunchApp -> vm.launch(action.app, view, null)
                    SubmitAction.SearchWeb -> if (!(privateTileInResults && results.isEmpty())) webSearch(query)
                    SubmitAction.None -> Unit
                }
            },
        )

        // Out of the accessibility tree while parked, so only the pill is "there".
        Column(
            Modifier
                .fillMaxSize()
                .hiddenFromAccessibility(!showing)
                .graphicsLayer { alpha = drawerBodyAlpha(drawer.progress) },
        ) {
            when {
                content.searching -> DrawerGrid(content.searchGrid, columns) {
                    // As on Pixel, a calculation leads the results.
                    calculation?.let { value ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "calculator") {
                            CalculatorRow(query.trim(), value, onCopy = { copyResult(context, value) })
                        }
                    }
                    items(results, key = { "a:" + it.key }) { app ->
                        AppIcon(app, vm, menuActions = drawerMenu(vm, app, hidden = isHidden(app)), dragSource = drawerDragSource(app))
                    }
                    if (privateTileInResults) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "private-search") {
                            PrivateSpaceHeader(vm, locked = true)
                        }
                    }
                    val appsAbove = results.isNotEmpty() || privateTileInResults
                    shortcutRows(vm, shortcutResults, divider = appsAbove)
                    // As on Pixel: apps, then shortcuts, then people, then Settings, then the
                    // web (Google, Play Store, then Google's suggestions).
                    contactRows(contacts, contactResults, divider = appsAbove || shortcutResults.isNotEmpty())
                    val localAbove = appsAbove || shortcutResults.isNotEmpty() || contactResults.isNotEmpty() || calculation != null
                    settingsRows(settingsResults, divider = localAbove, onOpen = { vm.actions.openSettingsScreen(it) })
                    // No "No apps match" line: as on Pixel, the Google row is then the first result.
                    webResults(
                        query = query.trim(),
                        divider = localAbove || settingsResults.isNotEmpty(),
                        suggestions = webSuggestions,
                        onSearch = ::webSearch,
                        onPlayStore = if (entryPoints.playStore) { text -> vm.actions.searchPlayStore(text) } else null,
                        onFill = { queryState.setTextAndPlaceCursorAtEnd(it) },
                    )
                }

                pages.size == 1 -> DrawerPageContent(vm, pages.single(), content.grid(DrawerTab.Personal), columns, work, letters, onScrollerTouch)

                else -> {
                    DrawerTabs(tabs, content.pager, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp))
                    HorizontalPager(
                        state = content.pager,
                        key = { tabs[it] },
                        beyondViewportPageCount = 1, // both tabs ready, so swiping never waits
                        modifier = Modifier.fillMaxSize(),
                    ) { index ->
                        val page = pages[index]
                        DrawerPageContent(vm, page, content.grid(page.tab), columns, work, letters, onScrollerTouch)
                    }
                }
            }
        }
    }
}

/**
 * The drawer's search field, which doubles as home's search pill while the drawer is parked.
 * Its side inset and colour blend from the pill's (progress 0) to the open drawer's (1),
 * in the layout and draw phases so a drag doesn't recompose it.
 *
 * Parked, a tap target covers the field: tapping opens the drawer (which then focuses the
 * field), rather than focusing a field that's still sitting on home. It's also what
 * accessibility sees then, as a "Search your phone and more" button.
 *
 * At the end, as on Pixel: the buttons chosen in settings (#126): the mic ([onVoice]) and
 * Lens ([onLens]) buttons, or an app ([appButton]), each only if it's there (null hides
 * it), and they work parked too. While text is typed they give way to a clear button. The
 * pill's size never changes with them.
 */
@Composable
private fun SearchHeader(
    drawer: DrawerState,
    showing: Boolean,
    state: TextFieldState,
    focusRequester: FocusRequester,
    onVoice: (() -> Unit)?,
    onLens: (() -> Unit)?,
    appButton: (@Composable () -> Unit)?,
    onSubmit: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val closedColor = colors.surfaceContainerHigh.copy(alpha = 0.92f)
    val openColor = colors.surfaceContainerHighest
    val searchLabel = stringResource(R.string.search_hint)
    val typing = showing && state.text.isNotEmpty()
    val trailing = typing || onVoice != null || onLens != null || appButton != null
    Box(
        Modifier
            .padding(vertical = SearchPill.OpenPadding)
            .layout { measurable, constraints ->
                val inset = lerp(SearchPill.ClosedInset.toPx(), SearchPill.OpenInset.toPx(), drawer.progress).roundToInt()
                val width = (constraints.maxWidth - 2 * inset).coerceAtLeast(0)
                val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                layout(constraints.maxWidth, placeable.height) { placeable.place(inset, 0) }
            }
            .height(SearchPill.Height)
            .drawBehind {
                drawRoundRect(
                    lerp(closedColor, openColor, drawer.progress),
                    cornerRadius = CornerRadius(size.height / 2),
                )
            },
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                SearchField(
                    state = state,
                    focusRequester = focusRequester,
                    onSubmit = onSubmit,
                    endPadding = if (trailing) 4.dp else 18.dp,
                    modifier = Modifier.hiddenFromAccessibility(!showing),
                )
                if (!showing) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .clip(if (trailing) RoundedCornerShape(topStartPercent = 50, bottomStartPercent = 50) else CircleShape)
                            .clickable(role = Role.Button, onClick = drawer::open)
                            .semantics { contentDescription = searchLabel },
                    )
                }
            }
            if (trailing) {
                Row(Modifier.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (typing) {
                        HeaderButton(R.drawable.ic_close, R.string.clear_search) { state.clearText() }
                    } else {
                        onVoice?.let { HeaderButton(R.drawable.ic_mic, R.string.voice_search, it) }
                        onLens?.let { HeaderButton(R.drawable.ic_lens, R.string.google_lens, it) }
                        appButton?.invoke()
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderButton(icon: Int, label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(
            painterResource(icon),
            contentDescription = stringResource(label),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}

/**
 * The pill's app button (#126): [app]'s icon (with the work badge for a work app), in the
 * same 40 dp target as the mic. Tapping opens it, scaling up from the icon ([onOpen] gets its
 * bounds in the window). TalkBack reads "Open <app>".
 */
@Composable
private fun PillAppButton(app: AppEntry, vm: LauncherViewModel, onOpen: (android.graphics.Rect?) -> Unit) {
    val px = with(LocalDensity.current) { PillAppIcon.roundToPx() }
    val style = LocalIconStyle.current
    val bitmap by produceState(vm.icons.peek(app, px, style), app.key, px, style) {
        value = vm.icons.icon(app, px, style)
    }
    var bounds by remember { mutableStateOf<android.graphics.Rect?>(null) }
    val label = stringResource(R.string.pill_open_app, app.label)
    IconButton(
        onClick = { onOpen(bounds) },
        modifier = Modifier
            .size(40.dp)
            .semantics { contentDescription = label },
    ) {
        Box(
            Modifier
                .size(PillAppIcon)
                .onGloballyPositioned { c ->
                    val r = c.boundsInWindow()
                    bounds = android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                },
        ) {
            bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.size(PillAppIcon)) }
        }
    }
}

/** The pill app button's icon: a little larger than the mic glyph, as app icons have padding. */
private val PillAppIcon = 28.dp

/**
 * App shortcuts matching the query, under the app results: the shortcut's icon (with the
 * work badge for work apps), its label and its app's name. Tap starts it.
 */
private fun LazyGridScope.shortcutRows(vm: LauncherViewModel, shortcuts: List<SearchShortcut>, divider: Boolean) {
    if (shortcuts.isEmpty()) return
    if (divider) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "shortcut-divider") {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
    items(shortcuts, key = { "sc:" + it.shortcut.key }, span = { GridItemSpan(maxLineSpan) }) { shortcut ->
        ShortcutResultRow(vm, shortcut)
    }
}

@Composable
private fun ShortcutResultRow(vm: LauncherViewModel, item: SearchShortcut) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val style = LocalIconStyle.current
    val iconPx = with(LocalDensity.current) { ShortcutResultIcon.roundToPx() }
    val info = item.shortcut.info
    val bitmap by produceState(vm.icons.peekPinned(info, iconPx, style), info, iconPx, style) {
        value = vm.icons.pinned(info, iconPx, style)
    }
    var bounds by remember { mutableStateOf<android.graphics.Rect?>(null) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button) {
                if (!vm.launch(item, bounds)) Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show()
            }
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(ShortcutResultIcon)
                .onGloballyPositioned { c ->
                    val r = c.boundsInWindow()
                    bounds = android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                },
        ) {
            bitmap?.let { Image(it, contentDescription = null, modifier = Modifier.size(ShortcutResultIcon)) }
        }
        Spacer(Modifier.size(16.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
        ) {
            Text(item.shortcut.label, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.app.label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val ShortcutResultIcon = 36.dp

/** The calculator's answer for [expression]. Tap copies [result]. */
@Composable
private fun CalculatorRow(expression: String, result: String, onCopy: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClickLabel = stringResource(R.string.copy_result), role = Role.Button, onClick = onCopy)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_calculate), contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(16.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
        ) {
            Text(expression, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.calculator_result, result), style = MaterialTheme.typography.headlineSmall, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Copy a calculator result. Android 13+ confirms copies itself; before that, a toast does. */
private fun copyResult(context: Context, result: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.calculator_clip_label), result))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, R.string.result_copied, Toast.LENGTH_SHORT).show()
}

/** One tab's grid. The Personal tab leads with suggestions; an active Work tab has a pause button. */
@Composable
private fun DrawerPageContent(
    vm: LauncherViewModel,
    page: DrawerPage<AppEntry>,
    state: LazyGridState,
    columns: Int,
    work: WorkProfileState,
    letters: Map<AppKey, String>,
    onScrollerTouch: (Boolean) -> Unit,
) {
    val suggestions by vm.drawerSuggestions.collectAsStateWithLifecycle()
    val hasUsageAccess by vm.hasUsageAccess.collectAsStateWithLifecycle()
    val showSuggestions by vm.settings.drawerSuggestions.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val showPause = page.tab == DrawerTab.Work && work == WorkProfileState.Active
    val withSuggestions = page.tab == DrawerTab.Personal && showSuggestions
    val shownSuggestions = if (withSuggestions) suggestions.take(columns) else emptyList()

    // The fast scroller's sections, as grid positions: after whatever the suggestions row adds.
    // The first app of each letter is a heading, so TalkBack users can jump letter by letter.
    val locale = LocalConfiguration.current.locales[0]
    val index = remember(page, letters, locale) { drawerIndex(page) { letters[it.key] ?: fallbackLetter(it.label, locale) } }
    val lead = if (withSuggestions) suggestionRowItems(shownSuggestions.size, hasUsageAccess) else 0
    val sections = remember(index, lead) { index.map { ScrollSection(it.label, lead + it.offset) } }
    val headings = remember(index) { index.mapNotNullTo(HashSet()) { it.first?.key } }
    val headingModifier = Modifier.semantics { heading() }
    fun appModifier(app: AppEntry) = if (app.key in headings) headingModifier else Modifier

    fun setWorkPaused(paused: Boolean) {
        if (!vm.setWorkPaused(paused)) {
            Toast.makeText(context, if (paused) R.string.pause_work_apps_failed else R.string.unpause_work_apps_failed, Toast.LENGTH_SHORT).show()
        }
    }

    val extraBottom = if (showPause) 88.dp else 0.dp
    FastScrollerBox(
        grid = state,
        sections = sections,
        bottomPadding = DrawerBottomInsets.asPaddingValues().calculateBottomPadding() + extraBottom,
        onTouch = onScrollerTouch,
        modifier = Modifier.fillMaxSize(),
    ) {
        DrawerGrid(state, columns, extraBottomPadding = extraBottom) {
            if (withSuggestions) suggestionRow(vm, shownSuggestions, hasUsageAccess)
            for (section in page.sections) {
                when (section) {
                    is DrawerSection.Apps -> items(section.apps, key = { "a:" + it.key }) { app ->
                        AppIcon(app, vm, modifier = appModifier(app), menuActions = drawerMenu(vm, app), dragSource = drawerDragSource(app))
                    }
                    DrawerSection.WorkPaused -> item(span = { GridItemSpan(maxLineSpan) }, key = "work-paused") {
                        WorkPausedMessage(onUnpause = { setWorkPaused(false) })
                    }
                    DrawerSection.PrivateLocked -> item(span = { GridItemSpan(maxLineSpan) }, key = "private") {
                        PrivateSpaceHeader(vm, locked = true)
                    }
                    is DrawerSection.PrivateApps -> {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "private") {
                            PrivateSpaceHeader(vm, locked = false)
                        }
                        items(section.apps, key = { "a:" + it.key }) { app ->
                            AppIcon(app, vm, menuActions = drawerMenu(vm, app), dragSource = drawerDragSource(app))
                        }
                    }
                }
            }
        }
        if (showPause) {
            ExtendedFloatingActionButton(
                onClick = { setWorkPaused(true) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(DrawerBottomInsets)
                    .padding(16.dp),
            ) {
                Text(stringResource(R.string.pause_work_apps))
            }
        }
    }
}

/**
 * What the drawer's list and Pause button keep clear of at the bottom: the navigation bar,
 * but not while the keyboard is up, as the drawer already sits above it (imePadding) and the
 * keyboard covers the navigation bar.
 */
private val DrawerBottomInsets: WindowInsets
    @Composable get() = WindowInsets.navigationBars.exclude(WindowInsets.ime)

@Composable
private fun DrawerGrid(
    state: LazyGridState,
    columns: Int,
    extraBottomPadding: Dp = 0.dp,
    content: LazyGridScope.() -> Unit,
) {
    // Only the bottom: the drawer already keeps clear of side insets (SideInsets).
    val navBar = DrawerBottomInsets.asPaddingValues()
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp),
    ) {
        // The icon size setting (#125), as far as the columns have room for it (Medium and
        // Small are never shrunk, as before).
        val iconSize = fitDrawerIcon(maxWidth / columns.coerceAtLeast(1), LocalIconSize.current)
        CompositionLocalProvider(LocalIconSize provides iconSize) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                state = state,
                contentPadding = PaddingValues(bottom = navBar.calculateBottomPadding() + extraBottomPadding),
                modifier = Modifier.fillMaxSize(),
                content = content,
            )
        }
    }
}

/** How many grid items [suggestionRow] adds for [suggestions] apps. */
private fun suggestionRowItems(suggestions: Int, hasUsageAccess: Boolean): Int =
    suggestions + (if (!hasUsageAccess) 1 else 0) + (if (suggestions > 0 || !hasUsageAccess) 1 else 0)

/**
 * Each app's fast scroller letter ([SectionLetters]) for [locales]. Never throws: a failure is
 * reported, and the drawer falls back to first letters.
 */
private fun sectionLetters(apps: List<AppEntry>, locales: List<java.util.Locale>): Map<AppKey, String> = try {
    val letters = SectionLetters(locales)
    apps.associate { it.key to letters.letterOf(it.label) }
} catch (e: Exception) {
    BackgroundFailures.report("AppDrawer", "Couldn't work out the drawer's section letters", e)
    emptyMap()
}

private fun LazyGridScope.suggestionRow(vm: LauncherViewModel, suggestions: List<AppEntry>, hasUsageAccess: Boolean) {
    items(suggestions, key = { "s:" + it.key }) { app ->
        AppIcon(app, vm, menuActions = suggestionMenu(vm, app), dragSource = DragSource.New)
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

/**
 * Below the app results: a row that searches Google for [query], one that searches the Play
 * Store for it ([onPlayStore]; null, when nothing would open, hides it), then Google's
 * [suggestions] (if web suggestions are on). Tapping a suggestion searches for it; its arrow
 * puts it in the search field to refine. [divider] separates them from results above, if any.
 */
private fun LazyGridScope.webResults(
    query: String,
    divider: Boolean,
    suggestions: List<String>,
    onSearch: (String) -> Unit,
    onPlayStore: ((String) -> Unit)?,
    onFill: (String) -> Unit,
) {
    if (query.isEmpty()) return
    if (divider) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "web-divider") {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
    item(span = { GridItemSpan(maxLineSpan) }, key = "web-search") {
        WebResultRow(stringResource(R.string.search_web, query), onClick = { onSearch(query) })
    }
    if (onPlayStore != null) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "play-search") {
            WebResultRow(stringResource(R.string.search_play_store, query), icon = R.drawable.ic_shop, onClick = { onPlayStore(query) })
        }
    }
    items(suggestions, key = { "w:$it" }, span = { GridItemSpan(maxLineSpan) }) { suggestion ->
        WebResultRow(suggestion, onClick = { onSearch(suggestion) }, onFill = { onFill(suggestion) })
    }
}

@Composable
private fun WebResultRow(text: String, onClick: () -> Unit, icon: Int = R.drawable.ic_search, onFill: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(start = 16.dp, end = if (onFill == null) 16.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(16.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 12.dp),
        )
        if (onFill != null) {
            IconButton(onClick = onFill) {
                Icon(
                    painterResource(R.drawable.ic_north_west),
                    contentDescription = stringResource(R.string.fill_suggestion, text),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** Pill-shaped Personal / Work switch, as on Pixel. */
@Composable
private fun DrawerTabs(tabs: List<DrawerTab>, pager: PagerState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEachIndexed { index, tab ->
            val selected = pager.currentPage == index
            val colors = MaterialTheme.colorScheme
            val background by animateColorAsState(if (selected) colors.primary else colors.surfaceContainerHighest, label = "tab")
            val foreground by animateColorAsState(if (selected) colors.onPrimary else colors.onSurfaceVariant, label = "tabText")
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(background)
                    .selectable(selected = selected, role = Role.Tab) {
                        scope.launch { pager.animateScrollToPage(index) }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when (tab) {
                        DrawerTab.Personal -> stringResource(R.string.tab_personal)
                        DrawerTab.Work -> stringResource(R.string.tab_work)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = foreground,
                )
            }
        }
    }
}

/**
 * Private space's bar, as on Pixel. Locked: the whole bar unlocks it (the system asks for the
 * lock screen credential), standing in for its apps. Unlocked: it heads the private apps,
 * with a button to lock again.
 */
@Composable
private fun PrivateSpaceHeader(vm: LauncherViewModel, locked: Boolean) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    fun setLocked(lock: Boolean) {
        if (!vm.setPrivateLocked(lock)) {
            Toast.makeText(context, if (lock) R.string.lock_private_space_failed else R.string.unlock_private_space_failed, Toast.LENGTH_SHORT).show()
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 12.dp)
            .height(56.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainerHighest)
            .then(
                if (locked) {
                    Modifier.clickable(onClickLabel = stringResource(R.string.unlock_private_space), role = Role.Button) { setLocked(false) }
                } else {
                    Modifier
                },
            )
            .padding(start = 24.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.private_space), style = MaterialTheme.typography.titleMedium, color = colors.onSurface, modifier = Modifier.weight(1f))
        if (locked) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_lock), contentDescription = stringResource(R.string.private_space_locked), tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        } else {
            FilledTonalButton(onClick = { setLocked(true) }, contentPadding = PaddingValues(horizontal = 16.dp)) {
                Icon(painterResource(R.drawable.ic_lock), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.lock_private_space))
            }
        }
    }
}

@Composable
private fun WorkPausedMessage(onUnpause: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.work_apps_paused),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.work_apps_paused_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Button(onClick = onUnpause) { Text(stringResource(R.string.unpause)) }
    }
}

private fun suggestionMenu(vm: LauncherViewModel, app: AppEntry) = listOf(
    IconMenuAction(R.string.add_to_home_screen) { vm.addToHome(app.key) },
    IconMenuAction(R.string.pin_to_dock) { vm.pinToDock(app.key) },
    IconMenuAction(R.string.dont_suggest_app) { vm.dontSuggest(app) },
)

/** Private space apps can't be placed on home or the dock (as on Pixel), so they don't drag. */
private fun drawerDragSource(app: AppEntry): DragSource? = if (mayPlaceOnHome(app.profile)) DragSource.New else null

/**
 * A drawer app's own menu entries (also a screen reader's actions, see [AppIcon]). *Hide app*
 * takes it out of the drawer's list (#120); a [hidden] app (found by search) offers *Unhide
 * app* instead. Neither for private space, which has its own lock.
 */
@Composable
private fun drawerMenu(vm: LauncherViewModel, app: AppEntry, hidden: Boolean = false): List<IconMenuAction> {
    val context = LocalContext.current
    val hiddenMessage = stringResource(R.string.app_hidden, app.label)
    val blocked by vm.settings.blockedSuggestions.collectAsStateWithLifecycle()
    if (!mayPlaceOnHome(app.profile)) return emptyList()
    return buildList {
        add(IconMenuAction(R.string.add_to_home_screen) { vm.addToHome(app.key) })
        if (!vm.isInDock(app.key)) add(IconMenuAction(R.string.pin_to_dock) { vm.pinToDock(app.key) })
        // Taken out of suggestions with *Don't suggest app*: it can be let back from here
        // too, as well as from Settings' list (#128).
        if (app.isSuggestible && app.packageName in blocked) add(IconMenuAction(R.string.suggest_app_again) { vm.suggestAgain(app) })
        if (!vm.canHide(app)) return@buildList
        if (hidden) {
            add(IconMenuAction(R.string.unhide_app) { vm.unhideApp(app) })
        } else {
            add(
                IconMenuAction(R.string.hide_app) {
                    // Says where it went, and where to get it back (a toast is read out by TalkBack too).
                    if (vm.hideApp(app)) Toast.makeText(context, hiddenMessage, Toast.LENGTH_LONG).show()
                },
            )
        }
    }
}

/** Each app's label in [normalizeForSearch] form, for [search]. */
internal fun searchLabels(apps: List<AppEntry>): Map<AppKey, String> = apps.associate { it.key to normalizeForSearch(it.label) }

/** Case/accent-insensitive match; prefix and word-prefix matches rank first. [labelOf] gives an app's normalised label. */
internal fun search(
    apps: List<AppEntry>,
    query: String,
    labelOf: (AppEntry) -> String = { normalizeForSearch(it.label) },
): List<AppEntry> {
    val q = normalizeForSearch(query.trim())
    if (q.isEmpty()) return apps
    return apps
        .mapNotNull { app ->
            val label = labelOf(app)
            val rank = when {
                label.startsWith(q) -> 0
                label.split(*WORD_SEPARATORS).any { it.startsWith(q) } -> 1
                label.contains(q) -> 2
                else -> return@mapNotNull null
            }
            rank to app
        }
        .sortedBy { it.first } // stable: keeps alphabetical order within a rank
        .map { it.second }
}

@Composable
private fun SearchField(
    state: TextFieldState,
    focusRequester: FocusRequester,
    onSubmit: () -> Unit,
    endPadding: Dp,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxSize()
            .padding(start = 18.dp, end = endPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_search), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(Modifier.size(12.dp))
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            onKeyboardAction = { onSubmit() },
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            decorator = { inner ->
                if (state.text.isEmpty()) {
                    Text(
                        stringResource(R.string.search_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                stringResource(R.string.improve_suggestions),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
                stringResource(R.string.improve_suggestions_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** How long typing must pause before web suggestions are fetched. */
private const val SUGGEST_DEBOUNCE_MS = 200L

/** How long typing must pause before contacts are searched. */
private const val CONTACTS_DEBOUNCE_MS = 150L
