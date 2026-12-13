# Hearth design notes

How Hearth works under the hood, and why. For what features do and how to use them, see
[FEATURES.md](FEATURES.md); for building and releasing, [DEVELOPMENT.md](DEVELOPMENT.md).

- [Privacy and network use](#privacy-and-network-use)
- [App suggestions](#app-suggestions)
- [Search](#search)
- [At a Glance](#at-a-glance)
  - [Weather](#weather)
- [Notifications](#notifications)
- [Profiles: work and private space](#profiles-work-and-private-space)
- [Home layout](#home-layout)
- [Adding new apps](#adding-new-apps)
- [Backup and restore](#backup-and-restore)
- [Safe mode](#safe-mode)
- [Icons](#icons)
- [Platform limits](#platform-limits)

## Privacy and network use

Everything runs on the device. Hearth makes exactly two kinds of network request, both off
until you turn them on:

- **Weather** ([details](#weather)): to [Open-Meteo](https://open-meteo.com), only once a city
  is chosen. The city search sends what you type (and your language) to Open-Meteo's geocoding
  API; forecast requests send the chosen place's coordinates rounded to two decimals (about
  1 km). No account, API key or location permission.
- **Web suggestions** ([details](#web-suggestions)): what you type in search, with your
  language, to Google's autocomplete service, only while the setting is on.

Nothing else leaves the device: not the launch history, layout, contacts, calendar,
notifications or usage data. *Search on Google* and *Search in Play Store* hand the query to
the Google or Play Store app (or a browser) only when you tap them; Hearth sends nothing itself.

Data read on the device:

- **Contacts** (opt-in search) are read from the system contacts provider, never stored or
  logged; photos are only kept in memory while the drawer is open.
- **Calendar** events (At a Glance) are read from the system calendar provider.
- **Notifications** (dots, timer, now playing) come from the notification listener.
- **Usage access** (suggestions) reads the system's foreground app events.

Without a permission or access, Hearth doesn't register observers or receivers or query the
providers that need it at all.

## App suggestions

Pixel Launcher gets suggestions from the system `AppPredictionService` (Android System
Intelligence). That API is `@SystemApi` and only serves the system's own recents provider, so
third-party launchers get nothing from it. Hearth has its own small on-device model instead
(`predict/Predictor.kt`, unit-tested). It scores apps by:

- how close past launches were to the current time of day;
- weekday versus weekend use;
- recency: launches fade with a 3-day half-life over a 14-day window, and apps used in the
  last few hours get an extra boost;
- which app usually follows the one you just left.

The history comes from the system's foreground events when **Usage access** is granted (so
apps opened from notifications, links or recents count), and otherwise from a private log of
launches made from Hearth. It's never backed up.

Both rows come from one ranking (`predict/SuggestionRows.kt`):

- **Dock**: empty dock slots are filled left to right with the best-ranked apps not pinned in
  the dock.
- **Drawer**: the top row shows the *next* best apps, skipping the dock's suggestions (you've
  already seen those on your way up) and apps pinned in the dock, including in dock folders. If
  too few are left, it's topped up with the dock's suggestions so it stays full. With dock
  suggestions off, or every slot pinned, it shows the top-ranked apps not pinned in the dock.
- The ranking is refreshed as the drawer opens and kept until it closes, so apps don't move
  while you look (an app you hide or stop suggesting still goes at once).

Neither suggests hidden apps, private space or work apps, or apps marked *Don't suggest app*.
The widget picker's *Suggested* section uses the same predictions, topped up with common
widgets such as clock, calendar and weather.

## Search

Results come in a fixed order: calculator, apps, app shortcuts, contacts, Settings screens,
*Search on Google*, *Search in Play Store*, web suggestions. Settings come after people and
before the web, as on Pixel.

- **Calculator**: only `+ - * / ^ %` (percent divides by 100), brackets and decimals (`.` or
  the locale's decimal comma) count, and there must be an operator, so a year like `2024` or a
  phone number with spaces isn't a sum.
- **App shortcuts** (from 2 letters): static and dynamic shortcuts of personal and work apps
  whose name, or a word in it, starts with the query. Hearth keeps a cached index
  (`data/ShortcutIndex.kt`), refreshed when apps or their shortcuts change, so typing never
  waits on the system. Needs Hearth to be the default home app. A paused work profile's
  shortcuts aren't shown; private space's only while it's unlocked.
- **Contacts** (from 2 letters, up to 3): names starting with the query first, then names with
  a word starting with it, then other matches the provider finds (nicknames, numbers), starred
  first. Looked up after a 150 ms pause, off the main thread; a newer query cancels the older
  one. Hearth doesn't watch contacts for changes. Work contacts are included while work apps
  are on, unless the admin blocks cross-profile contact search; a work contact matched by
  something other than its name or number is looked up again by name to find its number. The
  message and call buttons only open the messaging app or dialer; Hearth never places a call.
  Without contacts access the setting turns itself off (when home or settings next shows), so
  granting access later never turns it back on by itself. Contact results don't hold back web
  suggestions: with those on, the query is still sent to Google.
- **Settings screens** (from 2 letters, up to 3): Pixel searches the Settings app's own index,
  which needs a system permission, so Hearth has its own list of screens apps may open
  (`system/SettingsScreens.kt`): Wi-Fi, Bluetooth, mobile network, network & internet, data
  usage, airplane mode, NFC, Cast, VPN, display, Night Light, wallpaper & style, sound,
  notifications, Do Not Disturb, battery, Battery Saver, storage, apps, default apps,
  location, security, privacy, passwords & accounts, accessibility, languages, on-screen
  keyboard, date & time, developer options (only while enabled), system update, about phone,
  and Hearth's Home settings. Each matches by title and translatable keywords ("dark theme"
  finds Display): a title starting with the query first, then a word in a title, then a
  keyword, ignoring case and accents. Only screens something on the phone opens are offered
  (checked off the main thread when apps change, and for developer options each time the
  drawer opens).
- **Search on Google** opens the Google app's own search, not a browser tab. Without the Google
  app it falls back to its other search entry points, then any app handling web searches, then
  a Google results page in the browser.
- **Search in Play Store** opens the Play Store app's search, or Google Play's search page in
  a browser; hidden when neither exists.
- **Hidden apps** appear in search (with *Unhide app*) by default because hiding is about
  tidying the list, and an app missing from search too looks uninstalled. Hidden apps are kept
  per profile by serial number (a missing work profile's entries are kept) and are included in
  exports.
- **Fast scroller** letters follow the locale's collation (accents with their letter, Swedish
  Å Ä Ö after Z, Chinese by pinyin, Japanese by kana row); digits, symbols and emoji go under
  #, and private space is one section with a lock. It's hidden while searching, and swiping
  down from the edge scrolls rather than closing the drawer. With TalkBack, the first app of
  each letter is a heading.

### Web suggestions

There's no public API for the Google app's own suggestions, so they come from Google's
autocomplete service (`suggestqueries.google.com`, the one browsers use). The query and UI
language are sent over HTTPS after a 200 ms pause in typing; a newer query cancels the request
(`search/WebSuggestClient.kt`: no cookies, no caching, 3 s timeouts, 64 KB response cap).
Nothing is sent for queries under 2 characters, when the query matches private space or any of
its apps or shortcuts, or while the setting is off. Suggestions aren't stored.

While private space is locked Hearth can't see its apps, so it can't hold back their names:
**typing a locked private app's name sends it to Google** like any other query. Unlock private
space first, or leave suggestions off.

### The search key

The keyboard's search key opens an app if it's a clear match, as on Pixel: the only app named
exactly what you typed, else the only one whose name starts with it, else the only one with a
word starting with it. The same app in the personal and work profiles counts as one match and
opens the personal copy (two different apps with the same name don't). Otherwise (several
matches or none) it searches Google. Typing to find a hidden private space never searches the
web. Only apps count: shortcuts, contacts, Settings screens and the Play Store row only open on
a tap.

### Search bar button

As on Android 17's Pixel Launcher: *Voice and Lens* (default), *Voice search*, *Google Lens*,
*App* or *None*. Voice search uses the Google app's when installed, otherwise any app offering
voice web search; Lens opens Google Lens in the Google app or the standalone Lens app. *App*
offers personal and work apps, never private space. A choice that doesn't resolve (no handler,
app uninstalled, work profile off) shows no button, and the pill keeps its size either way. The
choice and app (by profile, mapped like hidden apps; dropped if its profile can't exist on this
phone) are in exports and Android Backup.

## At a Glance

An item switched off isn't just hidden: nothing runs for it (no calendar observer or query,
weather fetch, alarm, Do Not Disturb or battery receiver, media session listener, or timer
reading). The one overlap: the timer also watches the next alarm, to tell a clock app's alarm
notification from a timer. The switches are in exported layout files. With At a Glance off,
the grid takes its space except a strip at the top for the drag targets, so the grid doesn't
move when a drag starts.

**Top-line priority**: only one item gets the big line; the date line keeps the weather,
tomorrow, alarm, Do Not Disturb and battery chips. The first that applies wins, and the others
come back once it's gone:

1. an event happening now or within the hour;
2. a timer, running or paused (something you just started and are watching);
3. rain or snow starting or stopping soon (news you don't have yet, gone once it happens);
4. a later event (up to 3 hours ahead);
5. now playing;
6. today's all-day events, or from 6 PM tomorrow's first timed event.

**Items**:

- **Calendar**: the next timed event starting within 3 hours or started in the last 10
  minutes, skipping all-day, declined and cancelled ones. All-day events and tomorrow's first
  event come from the same query.
- **Timer**: best effort, as there's no API for other apps' timers. It reads ongoing
  notifications from a known clock app (Google Clock, AOSP DeskClock, Samsung Clock, Fossify /
  Simple Clock) or with the *alarm* category, carrying a running countdown: an Android 17
  `Notification.MetricStyle` timer metric (`Metric.TimeDifference.forTimer`, what Google Clock
  posts; read through the public API on Android 17, else from the extras), or a chronometer
  counting down (`setUsesChronometer` + `setChronometerCountDown`, `when` being the end).
  A paused timer shows too, as "Timer paused · 1:02:03 left" without ticking, when it's a
  paused MetricStyle timer metric (`TimeDifference.forPausedTimer` / `getPausedDuration()`;
  in the extras a `pausedDuration` in place of `zeroElapsedRealtime`), as Google Clock posts
  it (#168). A running timer outranks a paused one: with several, the running one ending
  first wins, else the paused one with the least time left. Finished timers, stopwatches,
  paused chronometer timers (their time left is only in the text), and a countdown ending
  within a minute of the next alarm (an "upcoming alarm" notification) don't show. Nor do
  timers drawn only in a custom (`RemoteViews`) layout: reading their views would mean
  inflating another app's layout and parsing text with no fixed format, so they aren't
  supported.
- **Next alarm**: the system's next-alarm setting, within 12 hours (no permission). Tapping
  opens the alarm's own screen, or the clock app's alarm list.
- **Do Not Disturb**: any interruption filter but "all" (no permission).
- **Now playing**: the playing media session your media keys would control; paused ones don't
  show.
- **Battery**: the sticky `ACTION_BATTERY_CHANGED` broadcast (no permission), listened for only
  while home is visible and the item is on. Shown while plugged in, or at 15% or less.

**Refresh**: everything refreshes only while home is visible, from the system's change
broadcasts (alarm, Do Not Disturb), media session callbacks and the notification listener. The
listener (already running for notification dots) re-reads timers in the background, but only
when a clock app's or alarm-category notification changes. A running timer's line ticks every
second while home is visible; a paused one's doesn't tick at all.

### Weather

From [Open-Meteo](https://open-meteo.com) over HTTPS (`data/glance/Weather.kt`,
`WeatherClient.kt`, 10 s timeouts):

- **City search**: `geocoding-api.open-meteo.com/v1/search` with the typed name and language
  (up to 8 results).
- **Forecast**: `api.open-meteo.com/v1/forecast` with latitude and longitude to two decimals,
  asking for current temperature, weather code and day/night; hourly temperature, code,
  day/night and precipitation probability (the next 24 hours are kept); 7 days of daily
  code, high, low and precipitation probability; and 4 hours of 15-minute precipitation and snowfall (`minutely_15`), with
  `timezone=auto`. One request feeds the current reading, the forecast sheet, *Rain soon* and
  *Tomorrow's forecast*, so opening the sheet makes no request.
- **Cadence**: the reading is cached and refreshed after 30 minutes (15 while rain may start or
  stop within 2 hours: the countdown is only as good as the latest data, which Open-Meteo
  updates about that often), only while home is visible. Nothing is fetched in the background.
  After a failure it waits 10 minutes; a reading over 3 hours old is hidden.
- **Units** follow the locale (or Android 14+ regional preferences) unless °C or °F is chosen.
  The forecast sheet shows precipitation chances of 10% or more.
- There's no standard intent for "the weather app", so tapping the weather opens Hearth's
  forecast sheet, whose *More on Google* searches for the place's weather.

**Rain soon** (`data/glance/RainSoon.kt`): a quarter hour with at least 0.2 mm is rain. Rain is
*starting* when it begins within 2 hours while it's dry now, and *stopping* when, while it
rains, a dry half hour (each quarter under 0.1 mm, so a short lull doesn't count) begins within
2 hours. Snow is reported when most of it is snow. Times are rounded (to 5 minutes, or 15 past
an hour) since the data is in quarter hours. Against flicker, a line already showing stays on
looser terms (starting: 0.1 mm within 2½ hours; stopping: at least 0.1 mm now and the dry half
hour under 0.2 mm). A reading over an hour old shows no line. Where no high-resolution model
covers the place, Open-Meteo interpolates the 15-minute data from hourly forecasts.

**Tomorrow's forecast**: from 6 PM to midnight at the place, from the cached daily forecast.

## Notifications

Dots and the menu list come from a `NotificationListenerService`
(`notifications/NotificationDotsService.kt`). Apps or channels with dots off, ongoing
notifications and group summaries don't count (a summary's children are listed instead). Dots
are tinted from the icon's main colour; small icons in the menu are tinted with the app's
colour, adjusted for contrast as the shade does. A notification can only be swiped away in the
menu if the shade could clear it.

**Redaction**: personal notifications show as in the unlocked shade whatever their lock-screen
visibility, because home is only shown unlocked and Android 15+ already withholds sensitive
content (such as one-time codes) from listeners. Notifications from another profile (work) are
always redacted as if that profile were locked, since a launcher can't tell its lock state:
private ones show their public version, or the app's name and "Contents hidden"; secret ones
always show just that. Shortcuts don't get dots.

## Profiles: work and private space

- **Work profile**: apps, shortcuts, widgets and search cover it; work items are badged.
  Suggestions are personal only. *Uninstall* works in the app's own profile. A paused profile's
  items stay as greyed placeholders that unpause on tap. Hiding is per profile.
- **Private space** (Android 15+): visible only to the default home app
  (`ACCESS_HIDDEN_PROFILES`, which the system only honours for it). It never leaks:
  - private apps are only listed and searchable while unlocked, never suggested or logged for
    suggestions, and can't be placed on home, in the dock, as the pill's app, or hidden;
  - their shortcuts can't be dragged out of menus, and only show in search while unlocked;
  - widgets from private space are never offered;
  - queries matching private space are never sent as web suggestions (but see the
    [locked-space caveat](#web-suggestions));
  - typing to find a hidden private space never searches the web;
  - placeholders for items Hearth can't show (including a private app placed by an older
    version) get a generic icon and no label: only personal and work items show their last
    known icon and label.

## Home layout

**Storage** (`data/WorkspaceFormat.kt`): the layout is text, one item per line, in format
version 3: a JSON object per line with `container`, `page`, `x`, `y`, optional `spanX`/`spanY`,
and an `item` holding its kind (`app`, `shortcut`, `widget`, `folder`) and fields. Users are
stored by serial number. New kinds and optional fields are added without a version bump, since
older v3 builds keep what they can't read. Versions 1 and 2 (tab-separated, apps only) migrate
on load.

**Unresolved entries**: decoding never throws away what it can't read, so a downgrade or a bug
doesn't destroy a newer layout. A line with a valid position but an unreadable item becomes an
opaque entry that keeps its cells (shown as an *Unavailable* placeholder); a line with no valid
position is kept aside; both are written back on save. Items whose profile is briefly missing at
start-up are kept and only dropped once the profile is really gone. Shortcuts inside entries
Hearth can't read stay pinned.

**Folders** are one level deep and hold apps and shortcuts in order, with an id and a name. A
folder in a folder, a widget in a folder, or a folder with a span is read as unreadable. Older
builds keep a folder as an opaque entry. A new folder's name is the category more than half of
its items share. The dock's no-duplicates rule counts what's in dock folders.

**Reflow** (`data/Reflow.kt`): while a dragged item hovers over occupied cells (not an icon's
middle, which is for folders), the items in the way are moved to the nearest free cells on that
page, keeping their size, and moved back if the drag leaves. Widgets in the way move whole. If
they can't all fit: two same-size items swap, otherwise the dropped item goes to the nearest
free area. A dock icon dropped on a 1×1 widget goes to the nearest free cell (a widget never
ends up in the dock). When the grid shrinks, a widget that doesn't fit shrinks (not below its
minimum) or moves to a page with room, and dock items with no slot left go to the first free
home cell.

**Widgets**: a widget is bound only after it's dropped on a home cell, so letting go elsewhere
allocates nothing. Widgets are told their size in both portrait and landscape (as on Pixel) and
redrawn when dark theme or display size changes. The widget picker looks up which apps have
widgets off the main thread, again whenever apps or providers change. At start-up, widget ids
the host holds but the layout doesn't use are freed.

**Resizing** is live, as on Pixel: while a handle is dragged, the proposed size (snapped to
cells, within the widget's limits and the free space) is held in `WidgetUi.resize`, and the
widget's tile is laid out at it, drawn over its neighbours, which don't move. Its
`AppWidgetHostView` is laid out at that size, so it picks the matching size-mapped
`RemoteViews`, and the provider is sent the new size options, but only when the proposal
snaps to other cells, at most every 150 ms (`SpanReportThrottle`; the last one always goes),
on the same one-at-a-time dispatcher as other size reports. Pointer moves within a cell
change nothing, so nothing recomposes. The layout changes only on lift: if that's refused (the
space was taken meanwhile), the view and the size options go back to the widget's own size;
if applied, the widget stays at the new size until the layout has it, so it doesn't flash
back.

**Cancelled gestures** (`ACTION_CANCEL`: a system gesture takes over, the window loses touch
focus) aren't lifts: a resize handle puts the widget back to its own size without applying
anything, and a dragged icon, widget or shortcut from a menu isn't dropped. Compose has no
cancel event type; it sends each pointer input a made-up event in which every pressed pointer
goes up, already consumed and with no `MotionEvent`, which `ui/PointerCancel.kt` tells apart
from a real lift.

**Undo** keeps a removed item's position (bringing back an emptied page, a folder that turned
into its last item, and re-pinning shortcuts). Widgets aren't offered: removing one frees its
id.

**Returning home** scales from 92% and fades in over 280 ms, as Launcher3 does without
Quickstep. Touches work at once; it's skipped with *Animator duration scale* at 0 or *Remove
animations*, and cut short if the drawer or a drag takes over. The app's closing animation is
the system's.

**Rotation**: on large screens (smallest width 600 dp and up) home always follows auto-rotate.
In landscape the grid takes the full height (icons shrink, and lose labels if there's no room),
and home, the drawer and the pill keep clear of a side navigation bar or camera cutout.
Settings and the pin-confirmation sheet rotate freely either way.

## Adding new apps

*Add app icons to home screen* (`data/NewInstalls.kt`) adds a newly installed personal or work
app to the first free home cell (a new page if all are full), unless it's already on home, in
the dock or in a folder. Never for private space or hidden apps.

Only real installs count, including ones made while Hearth wasn't running: not updates, apps
re-enabled or back from being unavailable, a work profile being unpaused, or anything installed
before Hearth first ran (or before a work profile was first seen). Hearth compares each app list
with the previous one and checks the app was first installed after that list.

As on Pixel, only installs the user asked for count. The system tells the default home app why
each app was installed, so apps restored onto a new phone, set up by the maker or carrier,
pushed into a work profile by its admin, or installed with `adb` stay in the drawer. An app
installed while Hearth wasn't the default home app has no reason: it's still added, after
waiting up to a minute for one, unless more than five such apps turn up at once (a bulk install,
such as a restore that ran before Hearth was made home), in which case none is added.

This record (`seen_apps`) isn't backed up (a copy from another install is ignored), and for 72
hours after a layout is restored or imported only installs the system reported as the user's
own are added. Known misses: an install just before an app list that only partly loaded (e.g. a
running but locked work profile), or after the clock was set back.

## Backup and restore

Android Backup (cloud backup and device transfer) copies only three prefs files
(`res/xml/data_extraction_rules.xml`):

- `launcher`: the home layout (pages, dock, folders, widgets' places);
- `settings`: Home settings (grid, suggestions, icons, hidden apps and suggestions, search
  options);
- `glance`: At a Glance settings, including the weather location and which items show.

Not backed up: the widget host's state, safe mode's crash record, `seen_apps` (restored, every
app reinstalled on the new phone would look new), the launch history, and caches. On restore,
the cached weather reading and the "permission already asked" flags (calendar, contacts) are
cleared too, since they describe the old phone.

**Taking in a restored layout** (`data/LayoutRestore.kt`): each install has a random id that
isn't backed up; the layout records the install that wrote it and that install's main-profile
serial (the backup agent also marks restored layouts, for older backups). When home loads a
layout from another install:

- **Profiles**: serial numbers differ between phones. The old main profile's items move to this
  phone's main profile. Work items keep their serial and resolve if a profile here has it, or
  are dropped once profiles are known. (An old work item whose serial is this phone's main
  profile's is dropped rather than turned personal.)
- **Widgets**: ids belong to the phone's widget host, so each widget becomes a placeholder
  keeping its place, size and provider; tap to **Re-add widget** (bind permission and setup as
  usual). If the app isn't installed yet, it says so. No restored id is ever used, and the
  start-up orphan sweep only frees ids this phone's host holds.
- Safe mode's copy of an earlier layout is dropped (its widget ids are the old phone's).
- **Settling**: Play restores apps for a while after setup. For 72 hours after a layout is
  taken in (restored or imported), an app or shortcut whose app isn't installed yet stays as an
  *Unavailable* placeholder and becomes a normal icon once installed; apps with an install in
  progress are kept too. An app installed since and then uninstalled goes as usual; after 72
  hours apps that never arrived go. The rule is `LayoutRestore.mayPrune`;
  `LauncherPrefs.isSettlingAfterTakeIn()` tells other features (auto-add) that a restore is
  settling.
- **Shortcuts**: a launcher only sees shortcuts it pinned itself, and a restored layout's were
  pinned by another install. While settling, a shortcut found not pinned is pinned again
  (`LauncherApps.pinShortcuts`, keeping the app's other pins; only as the default home app):
  once, again when its app is installed, and again the first time the app lists it (manifest
  shortcuts can be published after install, dynamic ones once the app has run). Until then it
  stays as a placeholder; after 72 hours one still not pinned goes. The rule is `goneShortcuts`
  (`data/ShortcutSync.kt`).

**Export / Import** writes and reads the same layout and settings as JSON through the system
file picker; an imported layout is taken in the same way.

To try a backup and restore of the debug build:

```sh
adb shell bmgr backupnow art.calebstew.launcher.debug
adb shell bmgr list sets                      # this phone's restore set token
adb shell bmgr restore <token> art.calebstew.launcher.debug
```

A restore clears the app's data first, so everything not backed up is gone afterwards, as on a
new phone.

## Safe mode

A **start-up crash** is an uncaught exception on any thread within 60 s of home starting in the
same process. Crashes in a process where home never started (the pin-shortcut sheet or the
notification service running alone) don't count, since they don't leave the phone without a
home screen. Three since the last start that got through its 60 s send the next start to
safe mode, which loads none of home (no layout, widgets, At a Glance or notification dots).

- A normal start that survives 60 s clears the count and leaves safe mode; installing or
  updating Hearth clears it too.
- *Try again* starts home once; another start-up crash comes straight back.
- *Reset home pages* / *Reset home layout* back up the old layout first; *Restore previous
  layout* swaps the two, so it can be undone as well.
- *Share crash details* shares the last start-up crash's stack trace (release traces need
  [retracing](DEVELOPMENT.md#retracing-a-release-crash)).
- If safe mode itself crashes 3 times, a plainer fallback (platform views, no Compose) offers
  only *Choose another home app*, *Try again* and *Share crash details*, until a normal start
  gets through its first 60 s.

The recorder (`safemode/CrashGuard.kt`, installed from `HearthApplication`) writes to its own
small prefs file with `commit()` before passing the crash on; a failed write is logged (tag
`CrashGuard`).

To try it on a debug build, start home with a crash requested three times, then normally (the
extra is ignored by release builds):

```sh
for i in 1 2 3; do
  adb shell am start -S -W -n art.calebstew.launcher.debug/art.calebstew.launcher.MainActivity \
    --ez art.calebstew.launcher.DEBUG_CRASH_ON_START true
  sleep 2
done
adb shell am start -S -n art.calebstew.launcher.debug/art.calebstew.launcher.MainActivity
```

## Icons

- **Rendering** (`data/IconRenderer.kt`): adaptive icons are masked to the chosen shape
  (System uses the system's mask); older non-adaptive icons sit on a matching shape. Themed
  icons use the app's monochrome layer in wallpaper colours. Shortcuts get their app's icon as
  a badge in the bottom-end corner, in the same shape and theme; a work shortcut's work badge
  sits on that app badge.
- **Size**: the icon-size setting is the most an icon grows to; cells without room still
  shrink icons, then drop labels. Grid cells don't change, but the dock is as tall as its
  icons, so a bigger size takes a little from home's rows (and widgets are told their new
  size). With app names off, short rows no longer shrink icons to fit a name.
- **Cache** (`data/IconCache.kt`): rendered icons keyed by item, pixel size and style, in an
  LRU bounded by bytes (from the app's memory class), not entries. When the style changes
  (shape, themed icons, wallpaper colours, dark mode), renders in other styles are dropped at
  once. Unused sizes are left to the LRU, since several are in use at once and may be wanted
  again (the drawer's, landscape's). The cache is trimmed on memory pressure.

## Platform limits

What a third-party launcher can't do:

- **Recents and gesture animations** stay with the system launcher. Third-party launchers
  can't provide the Recents screen or the Quickstep swipe-home animation without root
  (QuickSwitch).
- **App predictions**: `AppPredictionService` is a system API, hence Hearth's
  [own model](#app-suggestions).
- **Settings search**: the Settings app's index needs a system permission, hence Hearth's
  [own list](#search).
- **Swipe-down for notifications** uses a hidden API through reflection, and degrades to a
  no-op if a future release blocks it.
- **Other apps' timers** have no API; the timer item reads clock notifications, best effort.
- **Pinned shortcuts and private space** are only available to the default home app.
- **Widgets** can't be restored on another phone, since their ids belong to the widget host.
