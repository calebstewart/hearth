# Hearth

A minimal, Pixel-style Android home screen (`art.calebstew.launcher`), built for Android 17
(API 37) on a Fairphone Gen 6+, but it runs on Android 12+.

## Features

- Home screen: At a Glance, a 5×5 app grid, a five-slot dock, and a search pill.
- **At a Glance** (see below): the date (tap for your calendar), your next calendar event in
  the next few hours (tap to open it), the current weather (tap for the forecast), rain or snow
  starting or stopping soon, tomorrow's forecast in the evening, a running timer, the next alarm,
  Do Not Disturb, and what's playing. Turn it off, or any of its items, in its settings
  (long-press it → *Customise At a Glance*).
- **Returning home** from an app (or turning the screen on): the home page, dock and At a
  Glance grow from 92% and fade in over 280 ms, as Launcher3 does without Quickstep. Touches
  work straight away; it's skipped with animations off (*Animator duration scale* at 0 or
  *Remove animations*) and cut short if the drawer or a drag takes over. The app's own
  closing animation is the system's.
- Drag and drop: long-press any icon (home, dock, drawer or suggestion) and move it to
  place it on the home grid or dock. **Reflow**, as on Pixel: hold it over occupied home
  cells (anywhere but an icon's middle, which is for folders) and, after a moment, the items
  in the way slide aside to the nearest free cells on that page, keeping their size; let go
  and it lands where it was dropped. Moving away puts them back. If they can't all fit
  elsewhere on the page, the old rules apply: two same-size items swap, otherwise the
  dropped item goes to the nearest free area. In the dock, dropping on an occupied slot
  swaps. A widget never ends up in the dock: a dock icon dropped on a 1×1 widget goes to the
  nearest free cell instead of swapping (or isn't moved, on a full page). An app dragged from the drawer into the dock when it is already there is not
  pinned a second time.
- Drop targets at the top while dragging, as on Pixel: *Remove* takes an already-placed
  item off home (*Cancel* instead for something new from the drawer, a suggestion or an
  app's menu). Apps also get *App info* and, unless they're system apps or the profile's
  admin forbids it, *Uninstall* (in the app's own profile, work included). After *App info*
  or *Uninstall* the icon goes back to its place, and an uninstalled app's icons disappear
  once it's gone. Shortcuts, widgets and folders only get *Remove*. The target under the
  finger is highlighted, with a tick.
- **Undo after *Remove***: removing something from home, the dock or a folder (from its
  menu, a screen reader action, or by dropping it on *Remove*) shows an *Item removed*
  snackbar with *Undo* for a few seconds. Undo puts it back where it was: the same cell or
  slot (its page comes back if removing it had emptied one), a folder whole with its name,
  an item back in its folder at the same place (the folder comes back if it had turned
  into its last item), and pinned shortcuts are pinned again. If its spot has been taken
  since, it goes to the nearest free cell. Widgets aren't offered for undo: removing one
  frees its id, so it can't come back as it was. Opening the drawer or leaving home ends
  the offer.
- **Haptics**, the same kind of tick for the same kind of moment: a drop landing (on a
  cell, a folder or a target), a drag reaching a target at the top, a folder ready to form,
  items starting to move aside, a swipe up passing the point where letting go opens the
  drawer, the pages settling on another page, and a notification swiped away in an app's
  menu. They follow the system's *Touch feedback* setting (`ui/Haptics.kt`).
- **Folders** on home and in the dock (one slot there), as on Pixel. Hold an app or
  shortcut over another for a moment (the target grows a folder shape behind it), then let
  go: the two become a folder. Dropping one on a folder adds it. The folder icon shows its
  first four items on a tinted shape that matches the icon-shape setting, and one dot
  summing its apps' notifications. A new folder is named after its apps' category (*Games*,
  *Social*, ...) when most of them share one. Tap it to open the folder over a dimmed home:
  the panel grows out of the icon, next to it, and shrinks back into it when closed (tap
  outside or Back). There you can edit its name (unnamed folders show "Folder"), tap an
  item to launch it, long-press for its menu, and drag to reorder. A folder of more than
  16 items has pages of 4×4: swipe sideways (page dots below), or hold a dragged item at
  the panel's side to turn the page. Dragging an item out of the panel closes it, so you
  can drop the item on home, the dock, another folder or *Remove*. A folder left with one
  item turns back into that item. Folders are one level deep, and the dock's no-duplicates
  rule counts what's in dock folders. With a screen reader, a folder announces its name,
  item count and notifications, and has an *Open folder* action; apps and shortcuts on home
  and in the dock have *Add to folder…* (a folder on the page or in the dock) and *Create
  folder with…* (an icon next to it), and items in an open folder have *Move earlier*,
  *Move later*, *Move to home screen* and *Remove*. Apps and shortcuts on a home page also
  have *Move to page N* (each other page with room, to its first free cell) and *Move to
  new page*, instead of dragging to the screen's edge; the page they went to shows. Icons'
  menu entries (*Remove*, *Pin to dock*, ...) are screen reader actions too. Older versions of Hearth keep a folder as an
  unreadable placeholder rather than losing it, and shortcuts inside entries Hearth can't
  read stay pinned.
- Multiple home pages: swipe sideways between them (page dots show while swiping or
  dragging, and for a second after the page changes, e.g. when Home goes back to the
  first). For screen readers the dots read "Page N of M", announced as the page changes.
  Hold a dragged icon at the left or right edge to turn the page; at the last
  page's edge that makes a new page. Empty pages disappear (except the first), and Home
  returns to the first page. The wallpaper scrolls with the pages if it's wider than the
  screen. Taps on empty home space and icon drops reach a live wallpaper, as on Pixel, so
  interactive ones can react.
- Swipe up anywhere for the app drawer (search, suggested-apps row, A–Z grid). The search
  pill is the drawer's search box: swiping pulls it up and uncovers the drawer under it, and
  tapping it opens the drawer ready to type, as on Pixel. Swiping it open does too, once the
  drawer has settled open (not while your finger is still on it, or if the swipe falls back
  closed); turn off Home settings → *App drawer* → *Show keyboard when opening the drawer*
  (on by default) to keep the keyboard down after a swipe, as Pixel does by default. Swipe
  down on home pulls the notification shade.
- **Fast scroller** in the drawer, as on Pixel: a thin track along the edge (the right, or
  the left in right-to-left languages) shows while the list scrolls. Drag along that edge to
  jump letter by letter, with a bubble showing the letter and a tick at each change. Letters
  follow your language's alphabet and sort order (accents with their letter, Swedish Å Ä Ö
  after Z, Chinese by pinyin, Japanese by kana row); names starting with a digit, symbol or
  emoji go under #, and private space is one section with a lock. It works on the Personal
  and Work tabs and is hidden while searching; taps on icons under the edge still open them,
  and swiping down from the edge scrolls rather than closing the drawer. With TalkBack, the
  first app of each letter is a heading, so heading navigation jumps letter by letter.
- **Unified search** (see below): "Search your phone and more" shows a calculator result,
  matching apps and app shortcuts, matching contacts (if turned on), matching Settings
  screens, then a *Search “…” on Google* row, a *Search “…” in Play Store* row and, if turned
  on, Google's search suggestions. The pill has mic (voice search) and Google Lens buttons,
  or the button you choose (*Search bar button*, below).
- **App suggestions** in the drawer's top row *and* in empty dock slots (see below).
- **Hide apps from the drawer**: long-press an app in the drawer and choose *Hide app* (also
  a screen reader action). It leaves the drawer's list (and its fast scroller letters), is
  no longer suggested, and isn't added to home if reinstalled; icons already on home, in the
  dock or in folders stay. Search still finds hidden apps (and offers *Unhide app*) unless
  Home settings → *App drawer* → *Show hidden apps in search* is off; that's on by default,
  because hiding is about tidying the list, and an app missing from search too looks
  uninstalled. *Hidden apps* in the same section lists them with Unhide buttons. Hiding is
  per profile (a work app and its personal copy are separate), kept by profile serial number
  (an entry of a work profile that isn't there right now is kept), and included in export
  and import. It isn't a privacy feature: private space has its own lock, and its apps
  can't be hidden this way.
- Long-press an app for its shortcuts, *Add to home screen*, *Pin to dock*, *Remove*,
  *Don't suggest app*, *App info* and *Uninstall*. *Add to home screen* puts the app in the
  first free cell of the home page you last looked at, or if that's full, the first free
  cell from the first page on. An app taken out of suggestions offers *Suggest app again* in
  its drawer menu (as well as Home settings → *Hidden suggestions*). Drag a shortcut out of the menu (press
  and move, or hold and move) to pin it on home, in the dock or in a folder: the menu fades
  as the drag starts, and the shortcut is only pinned if it's dropped somewhere it fits
  (letting go on *Cancel* or elsewhere places nothing). It's pinned alongside the app's
  other pinned shortcuts. Work apps' shortcuts can be dragged; private space's can't.
- **Pinned shortcuts** from other apps, such as Chrome's *Add to home screen* or a contact's
  *Add to home*: Hearth shows a confirmation sheet, then puts the shortcut in the first free
  home cell (on a later page if the first is full). Or touch and hold the shortcut in the
  sheet and move: home comes forward with the shortcut under your finger, to drop on any
  cell, page (turn pages at the edges), dock slot or folder, as on Pixel. The app's request
  is only accepted on such a drop; *Cancel* or letting go elsewhere adds nothing. Shortcuts
  can be moved like apps (home pages or dock); long-press for *Remove*, which also unpins
  it. If the app disables a shortcut it turns grey and a tap shows the app's reason; if the
  app deletes it, or is uninstalled, it disappears. Shortcuts don't get notification dots.
  Only the default home app is offered these requests.
- Pinned and app shortcuts (on home, in the dock and folders, in search, and while dragged)
  carry their **app's icon as a small badge** in the bottom-end corner, as on Pixel, in the
  same shape and theme as app icons; a work shortcut's work badge sits on that app badge.
- **Widgets**: long-press the home background → *Widgets* lists every app's widgets
  (personal and work, never private space) with previews and sizes. A search field filters
  them by app or widget name (ignoring case and accents), and a *Suggested* section leads
  with widgets from the apps you use most (the same predictions as the app suggestions),
  topped up with common ones such as clock, calendar and weather. An app with widgets
  also has *Widgets* in its long-press menu (home, dock, drawer or folder; also a screen
  reader action), as on Pixel: it closes the menu and the drawer and opens the picker on
  that app's widgets alone (that profile's copy), under a header naming it with *All
  widgets* to show the rest. Never for private space apps. Which apps have widgets is
  looked up off the main thread and again as apps or widget providers change. Tap one to add it to
  the first home area it fits (a new page if none has room), or touch & hold it and drag
  it to a chosen spot: the picker steps aside, an outline shows the widget's footprint,
  and holding at the edge turns the page. Only after a drop on a home cell is the widget
  bound, set up and placed there, with what's in the way moved aside as previewed (or in
  the nearest free area if they can't be any more); letting go elsewhere adds nothing. The first time, Android asks
  whether Hearth may add widgets; widgets that need setting up open their setup screen,
  and backing out adds nothing. Apps can also ask to pin a widget (e.g. from their own
  settings); Hearth confirms with the same sheet as shortcuts. Widgets respond to taps and
  scrolling as usual (a vertical swipe on a widget's list scrolls it rather than opening
  the drawer). Long-press one to pick it up, as on Pixel: move it to another spot or page,
  or to *Remove* at the top to remove it, as with icons. Let go without moving and it stays
  selected, with resize handles (drag them; sizes snap to cells within the widget's own
  limits) and, if it has them, a *Widget settings* menu; touching anywhere else, Home or
  back ends that. Screen readers get actions to move it a cell, make it bigger or smaller, open
  its settings and remove it.
  Widgets reflow like icons: a widget dropped on icons pushes them aside, and a widget in
  the way moves as a whole; with no room for that, an icon dropped on a widget goes to the
  nearest free cell and a widget dropped on icons to the nearest area with room. If the grid gets smaller, a widget that no longer
  fits shrinks (not below its minimum size) or moves to a page with room. Widgets are told
  their size in both portrait and landscape (as on Pixel), and are redrawn when dark theme
  or display size changes.
- **Unavailable items** stay in their cell as a greyed placeholder instead of leaving a gap
  that can't be used: apps and shortcuts of paused work apps (tap to unpause), apps that are
  disabled or mid-update, and items Hearth can't show (a profile that isn't available, a
  private space app placed by an older version, or something added by a newer version of
  Hearth). Long-press for *Remove*. The last known icon and label are shown only for
  personal and work items; anything else gets a generic icon that reveals nothing. Items
  whose profile is briefly missing at startup are kept, and only dropped once the profile
  is really gone. A smaller grid or dock never drops anything either: items that no longer
  fit move to the nearest free cell, and dock items with no slot left move to the first
  free home cell.
- **Home settings** (long-press the home background, or the gear on Hearth's App info page):
  grid size (4×4 to 5×6), adding new apps to home, dock and drawer suggestion toggles,
  swipe-down for notifications, home screen rotation, restoring hidden suggestions, hidden
  apps (and whether search shows them), Usage access, notification dots, At a Glance (its
  own page, see below), web search suggestions, contacts in search, wallpaper and default
  home app.
- **Add app icons to home screen** (on by default, as on Pixel; Home settings): a newly
  installed personal or work app gets an icon in the first free home cell (on a new page if
  they're all full), unless it is already on home, in the dock or in a folder. Never for
  private space. Only real installs count, including ones made while Hearth wasn't running:
  not updates, apps re-enabled or back from being unavailable, a work profile being
  unpaused, or anything installed before Hearth first ran (or before a work profile was
  first seen). Hearth tells them apart by comparing each app list with the previous one and
  checking the app was first installed after that list. As on Pixel, only installs the user
  asked for count: the system tells the default home app why each app was installed, and
  apps restored onto a new phone, set up by the maker or carrier, pushed into a work profile
  by its admin, or installed with `adb` are left in the drawer. (An app installed while
  Hearth wasn't the default home app has no reason; it is still added, after waiting up to a
  minute for one, unless more than five such apps turn up at once: that's a bulk install,
  such as a restore that ran before Hearth was made home, and none of them is added.) This
  record isn't carried over by a backup (a copy from another install is ignored), and for 72 hours after a layout is restored or imported only installs the
  system reported as the user's own are added, since its apps are still being restored.
  Misses, by design: an install just before an app list that only partly loaded (e.g. a
  running but locked work profile), or after the clock was set back.
- Home stays in portrait on phones, as Pixel does, unless *Allow home screen rotation* is on
  (Home settings). On large screens (smallest width 600 dp and up) it always follows
  auto-rotate, and the option is hidden. In landscape, At a Glance and the dock move to
  the left, the grid takes the full height (icons shrink, and lose their labels if there's
  no room), and home, the drawer and the search pill keep clear of a side navigation bar
  or camera cutout. Settings and the pin-confirmation sheet rotate freely either way.
- Themed (monochrome) icons in your wallpaper colours, and an icon-shape choice (system,
  circle, squircle, rounded square). Older non-adaptive icons sit on a matching shape.
- **Icon size** (Icons settings): Small (48 dp), Medium (56 dp, the default), Large (64 dp)
  or Extra large (72 dp), for icons on home, in the dock, drawer and folders, and while
  dragging; the preview above shows the choice. It's the most an icon grows to: cells with
  no room still shrink icons, and then drop their labels, as before. The grid's cells don't
  change, but the dock is as tall as its icons, so a bigger size takes a little from home's
  rows (and widgets are told their new size).
- **App names on home screen** (on by default; Icons settings): turn it off for unlabelled
  home icons, as on Pixel. Icons stay the same size (short rows no longer shrink them to
  fit a name); the drawer and folders keep their names, and screen readers still read them.
- Work profile: the drawer gets **Personal** and **Work** tabs (tap or swipe), with a
  *Pause work apps* button and a paused state that can unpause them. Search covers both
  profiles (work apps are badged); suggestions are personal only.
- **Private space** (Android 15+, while Hearth is the default home app): a *Private* bar at
  the bottom of the Personal apps. Tap it to unlock (the system asks you to authenticate);
  its apps then get their own section with a *Lock* button. If private space is set to hide
  while locked, search for "private" to find the bar. Private apps are only searchable while
  unlocked, are never suggested or logged for suggestions, and can't be placed on home or
  the dock (as on Pixel).
- **Notification dots** on home, dock and drawer icons, tinted from each icon's main colour
  as on Pixel. The long-press menu lists the app's five newest notifications (icon, title,
  text), with "+N more notifications" below when there are others (tap it for the shade). It
  updates live while open. Tap a notification to open it; swipe it left or right to dismiss
  it, as in the shade (only ones the shade could clear too); with TalkBack, use its
  *Dismiss* action. Personal notifications show as in the unlocked shade, whatever their
  lock-screen visibility: home is only shown unlocked, and Android 15+ already withholds
  sensitive content (e.g. one-time codes) from listeners. Notifications from another profile
  (work) are always redacted as if that profile's own lock were locked, since a launcher
  can't tell its lock state: private ones show their public version, or the app's name and
  "Contents hidden"; secret ones always show just that. A small icon is tinted with the
  app's colour, adjusted for contrast against the menu as the shade does.
  Needs notification access: Home settings → *Notification dots*. Apps or channels with
  dots turned off, ongoing notifications (music, navigation) and group summaries don't count
  (a summary's children are listed instead).
  If Android says the setting is restricted (common for sideloaded apps), open Hearth's App
  info, then ⋮ → *Allow restricted settings*, and try again.
- **Backup** (see below): the home layout and Home settings are backed up with Android
  Backup and come back on a new phone or after a reinstall. Widgets come back as
  *Re-add widget* placeholders. Home settings → *Export* / *Import layout and settings*
  saves them to a file and reads one back.

## App suggestions

Pixel Launcher gets its suggestions from the system `AppPredictionService` (Android System
Intelligence). That API is `@SystemApi` and only serves the system's own recents
provider, which is why third-party launchers show no suggestions. This launcher has its own
small, on-device model instead (`predict/Predictor.kt`, unit-tested). It scores apps by:

- how close past launches were to the current time of day;
- weekday versus weekend use;
- recency: launches fade with a 3-day half-life over a 14-day window, and apps used in the
  last few hours get an extra boost;
- which app usually follows the one you just left.

The history comes from:

- **Usage access granted** (recommended): the system's foreground events, so apps opened
  from notifications, links, recents and so on all count. Long-press home, then
  *Home settings* → *Usage access*.
- **Usage access not granted**: a private log of launches made from this launcher.

Suggestions show in two places, both taken from the same ranking:

- **Dock**: empty dock slots are filled, left to right, with the best-ranked apps not already
  pinned in the dock (Home settings → *Suggestions in the dock*).
- **Drawer**: the row at the top of the app list shows the *next* best apps, skipping the
  ones the dock is suggesting: you've already seen those on your way up. It also leaves out
  apps pinned in the dock (including those in a dock folder), which are always on home. If
  too few apps are left, the row is filled up with the dock's suggestions so it stays full.
  With dock suggestions off, or every dock slot pinned, the row shows the top-ranked apps
  not pinned in the dock. The ranking is refreshed as the drawer opens and then kept
  until it closes, so apps don't move between the dock and the row, or around the row,
  while you look (an app you hide or stop suggesting still goes at once).

Neither suggests hidden apps, private space or work apps, or apps you've chosen *Don't
suggest app* for.

None of this leaves the device. (Hearth's only network use is the optional web suggestions
and weather, below.)

## Search

Typing in the drawer's search box (or the home search pill, "Search your phone and more")
shows:

1. **Calculator**: if what you typed is a sum, such as `12*(3+4)`, `2^10` or `15% * 80`, its
   result. Tap it to copy the result. Only `+ - * / ^ %` (percent divides by 100), brackets
   and decimals (`.` or your language's decimal comma) count, and there must be an operator,
   so a year like `2024` or a phone number with spaces isn't treated as a sum.
2. **Apps** whose name matches, best matches first.
3. **App shortcuts** (from 2 letters): the static and dynamic shortcuts of personal and work
   apps (the ones in their long-press menus) whose name starts with, or has a word starting
   with, what you typed, such as Chrome's *New incognito tab*. Work shortcuts get the work
   badge. Tap one to start it. Hearth keeps a cached list, refreshed when apps or their
   shortcuts change, so typing never waits on the system. Shortcuts need Hearth to be the
   default home app. A paused work profile's shortcuts aren't shown, and private space's
   follow its apps: only while it is unlocked.
4. **Contacts** (off by default; Home settings → *Search* → *Contacts*, which asks for
   contacts access): up to 3 contacts matching what you typed (from 2 letters), with their
   photo or initial. Names starting with it come first, then names with a word starting with
   it, then other matches the contacts app finds (nicknames, numbers), starred contacts first.
   Tap one to open it in your contacts app; if it has a phone number, its message and call
   buttons open a new text or the dialer with the number filled in (Hearth never places a
   call itself). Work contacts are included while work apps are on, unless your work
   profile's admin blocks contact search from the personal side; they're labelled *Work*.
   (A work contact found by something other than its name or number, such as a nickname, is
   looked up again by its name to find its number.)
   **Contacts are read on the device from the system contacts provider and never leave it**:
   they aren't sent anywhere, stored or logged, and photos are only kept in memory while the
   drawer is open. They're looked up once you pause typing for 150 ms, off the main thread,
   and a newer query cancels the older one; Hearth doesn't watch contacts for changes.
   Without contacts access nothing reads contacts, and the setting turns itself off (when
   home or Home settings next shows), so it never comes back by itself if access is granted
   later; to stop, turn the setting off (or remove the permission in Hearth's App info). Contact
   results don't hold back web suggestions: what you type is still sent to Google if those
   are on.
5. **Settings** (from 2 letters): up to 3 Settings screens, with a gear. Pixel searches the
   Settings app's own index, which needs a system permission, so Hearth has its own list of
   the screens apps may open: Wi-Fi, Bluetooth, Mobile network, Network & internet, Data
   usage, Airplane mode, NFC, Cast, VPN, Display, Night Light, Wallpaper & style, Sound &
   vibration, Notifications, Do Not Disturb, Battery, Battery Saver, Storage, Apps, Default
   apps, Location, Security, Privacy, Passwords & accounts, Accessibility, Languages,
   On-screen keyboard, Date & time, Developer options (only while they're on), System update,
   About phone, and Hearth's own Home settings. Each matches by its title and by keywords
   ("dark theme" finds Display, "talkback" Accessibility): a title starting with what you
   typed first, then a word in a title, then a keyword, ignoring case and accents. Titles and
   keywords are string resources, so they can be translated. Only screens something on the
   phone opens are offered (checked off the main thread when apps change, and for developer
   options each time the drawer opens). Tap one to open it. They come after people and before
   the web, as on Pixel.
6. **Search “…” on Google**: opens the Google app's own search for what you typed, not a browser
   tab. Without the Google app it falls back to its other search entry points, then whatever
   app handles web searches, then a Google results page in the browser.
7. **Search “…” in Play Store**: opens the Play Store app's search for what you typed, or,
   without it, Google Play's search page in the browser. Hidden when neither is there. Hearth
   sends nothing itself; the Play Store or the page does the searching once you tap.
8. **Web suggestions** (off by default; Home settings → *Search* → *Web suggestions*):
   Google's autocomplete suggestions for what you typed. Tap one to search for it in the
   Google app, or its arrow to put it in the search box. There's no public API for the
   Google app's own suggestions, so these come from Google's autocomplete service
   (`suggestqueries.google.com`), the one browsers use. **What you type is sent to Google**
   (with your language) once you pause typing for 200 ms; a newer query cancels the request.
   Nothing is sent for queries under 2 characters, when the query finds private space or
   any of its apps or their shortcuts, or while the setting is off.
   Suggestions aren't stored anywhere.
   While private space is locked, Hearth can't see its apps, so it can't hold back their
   names: **typing the name of a locked private app sends it to Google** like any other
   query. Unlock private space first, or leave suggestions off, if that matters to you.

The keyboard's search key opens the app if it's a clear match, as on Pixel: the only app
named exactly what you typed, or else the only one whose name starts with it, or else the
only one with a word starting with it. The same app in the personal and work profiles counts
as one match, and opens the personal copy (two different apps with the same name don't).
Otherwise (several matches, or none) it searches Google. Typing to find a hidden private
space never searches the web. Only apps count: shortcuts, contacts, Settings screens and the
Play Store row are only opened by tapping them.

The pill's **mic** starts voice search: the Google app's when it's installed, otherwise any
app that offers voice web search. The **Lens** button opens Google Lens (in the Google app,
or the standalone Lens app). Each button only appears if something on the phone handles it.
While you type, they make way for a button that clears the search.

**Search bar button** (Home settings → *Search* → *Search bar button*), as on Android 17's
Pixel Launcher: *Voice and Lens* (the default: both buttons, as above), *Voice search*,
*Google Lens*, *App* or *None*. *App* asks which app (personal and work apps; never private
space): its icon then sits at the end of the pill, parked and open, and tapping it opens the
app. A choice that doesn't resolve (no voice search or Lens on the phone, or the app is
uninstalled or its work profile is off) shows no button; the pill keeps its size either way.
The choice and the app (by profile, mapped like hidden apps; dropped if its profile can't be
on this phone) are in exported files and Android Backup.

## At a Glance

**Settings**: long-press At a Glance → *Customise At a Glance* (or Home settings → *At a
Glance*). *Show At a Glance* turns the whole thing off: home drops it, and the grid takes
its space except for a strip at the top where the drag targets (*Remove*, *App info*,
*Uninstall*) appear, kept so that the grid doesn't move when a drag starts. Below that, a
switch for each item (all on by default): calendar event, weather (and under it, *Rain soon*
and *Tomorrow's forecast*), next alarm, timer, Do Not Disturb, now playing and battery, each
with its own settings underneath while it's on. The date
always shows while At a Glance does. An item switched off isn't just hidden: nothing runs
for it (no calendar observer or query, weather fetch, alarm, Do Not Disturb or battery
receiver, media session listener, or timer reading in the notification listener). The one overlap:
the timer also watches the next alarm, to tell a clock app's alarm notification from a timer.
These switches are in exported layout files.

Each line is optional and only appears once it is set up (and switched on):

- **Date**: always shown. Tap it to open your calendar app.
- **Next event**: needs calendar access (At a Glance settings → *Calendar access*). Shows the next timed
  event starting in the next 3 hours (or started in the last 10 minutes), skipping all-day,
  declined and cancelled ones, as "Standup in 15 min" or "Lunch at 12:30 PM". Tap it to open the
  event. Events are read on the device from the system calendar provider.
- **All-day events and tomorrow** (part of the calendar item, same access): when nothing
  else has the top line, it shows today's all-day events next to a calendar icon ("Founders
  Day", or "Founders Day and 2 more"), and from 6 PM tomorrow's first timed event instead
  ("Standup tomorrow at 9:00 AM") if there is one. Declined and cancelled events don't count.
  Tap it to open the event. Read in the same query as the next event; nothing without
  calendar access.
- **Weather**: off until you pick a city (At a Glance settings → *Weather location*). It comes from
  [Open-Meteo](https://open-meteo.com), which needs no account or API key. There is no
  location permission: the city search sends what you type to Open-Meteo's geocoding API, and
  weather requests send the chosen place's coordinates rounded to about 1 km. The reading is
  cached and refreshed every 30 minutes (15 while rain is about to start or stop, see *Rain
  soon*) while the home screen is visible; nothing is fetched in
  the background. Units follow your locale (or Android 14+ regional preferences) unless you
  pick °C or °F. Tap the weather for the **forecast**: a sheet with the current conditions,
  the next 24 hours and the next 7 days (temperatures, conditions, chance of precipitation of
  10% or more). It comes with each reading (the same request and cache), so opening it makes
  no request; a reading cached before the forecast was added shows it after its next refresh.
  *More on Google* in the sheet searches Google for the place's weather (in the Google app when
  it's installed, else a browser). There's no standard intent for "the weather app", so Hearth
  doesn't guess at one.
- **Rain soon** (part of the weather, with its own switch): "Rain starting in ~15 min" or
  "Rain stopping in ~40 min" (or snow, when most of it is snow) as the top line, next to a rain
  symbol; tap it for the forecast. It comes from Open-Meteo's 15-minute precipitation for the
  next 4 hours, asked for in the same request as the rest (the same rounded coordinates, a few
  more fields; no request of its own). A quarter hour with at least 0.2 mm is rain; rain is
  *starting* when one begins within 2 hours while it's dry now, and *stopping* when, while it
  rains, a dry half hour (each quarter hour under 0.1 mm, so a short lull doesn't count) begins
  within 2 hours. Times are rounded (to 5 minutes, or 15 past an hour) since the data is in
  quarter hours. So that the line doesn't come and go as forecasts wobble around those
  thresholds, a line already showing stays on looser terms (starting: rain of 0.1 mm within
  2½ hours; stopping: it's raining at least 0.1 mm now and the dry half hour is under
  0.2 mm). A reading over an hour old shows no line. While the line shows or could, the
  weather refreshes every 15 minutes instead of 30 (still only while home is visible): the
  countdown is only as good as the latest data, which Open-Meteo updates about that often.
  Where no high-resolution model covers the place, Open-Meteo interpolates the 15-minute data
  from hourly forecasts, so it's coarser.
- **Tomorrow's forecast** (part of the weather, with its own switch): from 6 PM to midnight at
  the place, a chip after the date with a weather symbol and "Tomorrow 14° / 6°" (tomorrow's
  high and low); tap it for the forecast. From the cached daily forecast: no request.
- **Running timer**: needs notification access (At a Glance settings → *Notification access*, or Home settings → *Notification dots*). Shows
  a timer icon and "4:32 left", counting down each second; tap it to open the clock app.
  Best effort, since there's no API for other apps' timers: it reads the clock app's ongoing
  notification, and counts it when it comes from a known clock app (Google Clock, AOSP
  DeskClock, Samsung Clock, Fossify / Simple Clock) or has the *alarm* notification category,
  *and* is ongoing with a countdown that is still running: either an Android 17
  `Notification.MetricStyle` timer metric (`Metric.TimeDifference.forTimer`, what Google Clock
  posts: read through the public API on Android 17, else from the notification extras), or a
  chronometer counting down (`setUsesChronometer` + `setChronometerCountDown`, whose `when` is
  the end time). Paused timers, timers that already went off, stopwatches and timers drawn
  only in a custom notification layout don't show, nor does a countdown ending within a minute
  of the next alarm (a clock app's "upcoming alarm" notification). With several, the one
  ending first is shown.
- **Next alarm**: a chip after the date (an alarm icon and "7:00 AM") when your next alarm
  goes off within 12 hours, from the system's next-alarm setting (no permission). Tap it to
  open that alarm in its clock app (or the clock app's alarm list when the alarm didn't say
  which screen shows it).
- **Do Not Disturb**: a chip after the date while it's on (any mode but "all"). Tap it for the
  Do Not Disturb settings. No permission needed.
- **Now playing**: needs notification access, as above. A music note and "Title · Artist" for
  the media session that's playing (paused ones don't show), the one your media keys would
  control. Tap it to open the player.
- **Battery**: a chip after the date while the phone is plugged in (a charging icon and
  "45%", or "Charged" when full), or when it's down to 15% or less unplugged (a battery
  alert icon and "12%"). Tap it for the system's battery screen. From the sticky
  `ACTION_BATTERY_CHANGED` broadcast (no permission), listened for only while home is visible
  and the item is on.

Only one item gets the big top line; the date line below keeps the weather, tomorrow, alarm,
Do Not Disturb and battery chips. When several apply, the first of these wins (the others come back
once it's gone):

1. an event happening now or within the hour;
2. a running timer (something you just started and are watching);
3. rain or snow starting or stopping soon (news you don't have yet, and gone once it happens);
4. a later event (up to 3 hours ahead);
5. now playing;
6. today's all-day events, or in the evening tomorrow's first event.

Everything refreshes only while home is visible, from the system's change broadcasts (alarm,
Do Not Disturb), media session callbacks and the notification listener. The listener itself
(already running for notification dots) re-reads timers in the background, but only when a
clock app's or alarm-category notification changes. Without the permission or access an item needs, Hearth doesn't register for it at
all.

Weather and web suggestions are the only network access Hearth makes; both are off until
you turn them on.

## Safe mode

If home crashes 3 times while starting, the next start opens **safe mode** instead: a plain
screen that loads none of home (no layout, widgets, At a Glance or notification dots). From
there you can:

- open **Apps**: a plain list of every launchable app (work and private ones are marked);
- **Try again**: start home normally once (another start-up crash comes straight back here);
- **Reset home pages** (keeps the dock) or **Reset home layout** (pages and dock), after a
  confirmation. The old layout is backed up first, and **Restore previous layout** puts it
  back (restoring swaps the two, so it can be undone too);
- **Choose another home app**;
- **Share crash details**: the last start-up crash's stack trace, as text (release traces
  need retracing, see below).

A start-up crash is an uncaught exception on any thread within 60 s of home starting in the
same process. Crashes in a process where home never started (the pin-shortcut sheet or the
notification-dots service running on their own) don't count, since they don't leave the
phone without a home screen. A normal start that gets through those 60 s without crashing
clears the count and leaves safe mode. Installing or updating Hearth (which may fix the
crash) also clears it. The crash recorder (`safemode/CrashGuard.kt`,
installed from `HearthApplication`) writes to its own small prefs file with `commit()` before
passing the crash on to the system; a failed write is logged (tag `CrashGuard`).

If safe mode itself crashes 3 times, home shows an even plainer fallback (platform views, no
Compose) with only **Choose another home app**, **Try again** and **Share crash details**,
until a normal start gets through its first 60 s.

To try it on a debug build, start home with a crash requested three times, then normally:

```sh
for i in 1 2 3; do
  adb shell am start -S -W -n art.calebstew.launcher.debug/art.calebstew.launcher.MainActivity \
    --ez art.calebstew.launcher.DEBUG_CRASH_ON_START true
  sleep 2
done
adb shell am start -S -n art.calebstew.launcher.debug/art.calebstew.launcher.MainActivity
```

The extra is ignored by release builds.

## Backup

Android Backup (cloud backup, and transfer to a new phone during setup) copies only three
prefs files (`res/xml/data_extraction_rules.xml`):

- `launcher`: the home layout (pages, dock, folders, widgets' places);
- `settings`: Home settings (grid, suggestions, icons, hidden suggestions, search options);
- `glance`: At a Glance settings, including the weather location and which items show.

Nothing else is backed up: the widget host's state (adds in progress, measured cell sizes),
safe mode's crash record, the apps already seen by auto-add (`seen_apps`: restored, every
app reinstalled on the new phone would look new and be added to home), the launch history
suggestions learn from (it stays on the phone), and caches. On restore, the cached weather
reading and the "permission already asked" flags (calendar, contacts) are cleared too: they
describe the old phone.

**A restored layout is taken in on first start** (`data/LayoutRestore.kt`). Each install of
Hearth has a random id that isn't backed up; the layout records the install that wrote it
and that install's main-profile serial number (the backup agent also marks a restored
layout, for backups made before this was recorded). When home loads a layout from another
install:

- **Profiles**: user serial numbers differ between phones. Items of the old main profile
  move to this phone's main profile. Work-profile items keep their serial: if a profile
  here has it they resolve, otherwise they are dropped once the profiles are known, as for
  a removed profile. (An old work item whose serial is this phone's main profile's is
  dropped rather than turned into a personal item.)
- **Widgets**: widget ids belong to the phone's widget host, so they can't be restored.
  Each widget becomes a placeholder in its place and size that keeps its provider: tap it
  to **Re-add widget** (the usual bind permission and setup screen; it goes back in the
  same place). If the app isn't installed yet (on a new phone apps are still being
  restored), it says so; long-press to remove it. No restored id is ever used, and the
  start-up orphan sweep only frees ids this phone's host holds.
- Safe mode's copy of an earlier layout is dropped (its widget ids are the old phone's).
- **Apps still on their way**: on a new phone, Play restores apps for a while after setup.
  For 72 hours after a layout is taken in (restored or imported), an app or shortcut whose
  app isn't installed yet stays, as a greyed *Unavailable* placeholder, and becomes a
  normal icon once the app is installed. Apps with an install in progress are kept too.
  An app that was installed since and is then uninstalled goes as usual, and after 72
  hours apps that never arrived go. `LauncherPrefs.layoutTakenInAt()` /
  `isSettlingAfterTakeIn()` tell other features (auto-adding new apps) that a restore is
  settling. The rule is `LayoutRestore.mayPrune`.
- **Shortcuts**: a launcher only sees the shortcuts it pinned itself, and a restored or
  imported layout's were pinned by another install. While the layout settles, a shortcut
  found not pinned is pinned again (`LauncherApps.pinShortcuts`, keeping the app's other
  pins; only as the default home app), once, again when its app is installed, and again
  the first time the app lists it (manifest shortcuts can be published after the install,
  dynamic ones once the app has run): that brings back each shortcut its app still has. Until then it stays as a placeholder rather
  than being removed; after the 72 hours, one still not pinned goes as usual. The rule is
  `goneShortcuts` (`data/ShortcutSync.kt`).

**Export / Import** (Home settings → *Backup*) saves the layout and settings to a JSON file
with the system file picker, and reads one back (after a confirmation). An imported layout
is taken in the same way: widgets come back as *Re-add widget* placeholders.

To try a backup and restore of the debug build (with the phone's backup transport):

```sh
adb shell bmgr backupnow art.calebstew.launcher.debug
adb shell bmgr list sets                      # this phone's restore set token
adb shell bmgr restore <token> art.calebstew.launcher.debug
```

A restore clears the app's data first, so everything not backed up (launch history, crash
record, ...) is gone afterwards, as on a new phone.

## Development (NixOS)

```sh
direnv allow                 # or: nix develop
./gradlew installDebug       # builds and installs art.calebstew.launcher.debug over adb
./gradlew testDebugUnitTest lintDebug
```

The flake provides JDK 21, the Android SDK (platform 37.2, build-tools 37.0.0, platform-tools)
from [android-nixpkgs](https://github.com/tadfisher/android-nixpkgs), and points AGP at
the SDK's patched `aapt2`. The aapt2 that Gradle downloads by default can't run on NixOS.
If you change build-tools, update both `flake.nix` and `app/build.gradle.kts`.

Phone setup: Developer options → Wireless debugging → `adb pair <ip:port>` then
`adb connect <ip:port>`. After the first install, choose the launcher in
Settings → Apps → Default apps → Home app.

Debug builds use the `.debug` suffix and show up as **Hearth Dev** with an orange icon, so
they install alongside the release build and are easy to tell apart.

User-visible text lives in `app/src/main/res/values/strings.xml` (English only for now),
read with `stringResource` / `pluralStringResource` in Compose and `getString` elsewhere.
Lint fails on hard-coded text in XML, and `HardcodedTextTest` fails on literals passed to
`Text(…)`, content descriptions, click labels, toasts, settings titles and menu actions in
Kotlin. Log messages and other developer-only strings stay in code.

`HomeSmokeTest` starts `MainActivity` under Robolectric on a fake phone (`FakeDevice`: apps in
each profile, pinned shortcuts, widgets, a stored layout, grants) and walks through home: pages,
dock (with folders), a selected widget, an open folder, the drawer and its shortcut search,
stop/start and recreation. Its cases vary calendar, notification and usage access, the work
profile, private space and At a Glance's extras. A new system service or
permission that home uses at startup belongs in `FakeDevice`, set both ways in the cases.
`DrawerKeyboardTest` swipes and taps the drawer open on the same fake phone and checks when
search takes focus; `DrawerStateTest` checks on the JVM that springing back open or a cancelled
back peek isn't a new opening.

### Release builds

**One-time setup** (inside the dev shell, with `gh` logged in):

```sh
scripts/setup-release-signing.sh        # keystore defaults to ~/.android/hearth-release.p12
```

The script does three things:

- generates the release key;
- writes the untracked `keystore.properties` for local release builds;
- uploads the `RELEASE_*` GitHub secrets and the `RELEASE_CERT_SHA256` variable.

Back up the keystore and `keystore.properties`. Updates only install if they're signed with
the same key.

**Publishing a release:**

```sh
git tag v0.2.0 && git push origin v0.2.0
```

[`release.yml`](.github/workflows/release.yml) then checks that CI passed for the tagged commit
(waiting for it if it is still running), builds a signed APK, and checks the signature. If
CI didn't run for that commit (docs-only changes skip it) or was cancelled, the release runs
the unit tests and lint itself. It refuses the debug key or any certificate other than
`RELEASE_CERT_SHA256`. Before publishing, it runs that APK on an emulator as home (the smoke
test below) and stops if it crashes. It then publishes `hearth-v0.2.0.apk` as a GitHub Release, together
with `hearth-v0.2.0-mapping.txt`, R8's mapping for that build (also kept as a workflow
artifact).
`versionCode` comes from the tag (`1.2.3` → `1002003`), so each release upgrades the last.
Local builds are `0.0.0-dev` (versionCode 1) unless you pass `-Phearth.version=X.Y.Z`.

**Installing on the phone with [Obtainium](https://github.com/ImranR98/Obtainium):** add the
app with source URL `https://github.com/calebstewart/hearth`. Obtainium checks Releases and
offers each new APK as an update.

**Retracing a release crash:** release builds are minified, so their stack traces are
obfuscated. Download that release's mapping file and run `retrace` from the SDK's
cmdline-tools (on `PATH` in the dev shell):

```sh
gh release download v0.2.0 --pattern '*-mapping.txt'
retrace hearth-v0.2.0-mapping.txt stacktrace.txt   # or pipe the trace in on stdin
```

Use the mapping from the exact release that crashed; rebuilding the same tag locally can
produce a different map.

Without `keystore.properties`, local release builds are signed with the debug key. Uninstall
that copy once before installing a properly signed release.

[`ci.yml`](.github/workflows/ci.yml) runs unit tests, lint and a debug build on every push
to `main` and on pull requests, except for docs-only changes (Markdown and `docs/`).

To force the full checks for a release, or to try the release build without publishing, run
the Release workflow by hand (Actions → Release → Run workflow, or
`gh workflow run release.yml --ref v0.2.0 -f dry-run=false -f full-checks=true`). Its
`dry-run` input, on by default, builds and verifies a debug-signed release APK (smoke test
included) on any branch or tag without touching the signing secrets or publishing anything.

### Emulator smoke test

Unit tests and debug builds can pass while the minified release build crashes on start, so
the release build also runs on an Android emulator. `release.yml` always runs it on the APK
it is about to publish. On a pull request it is opt-in: add the `smoke-test` label and
[`emulator.yml`](.github/workflows/emulator.yml) runs it then and on every later push (next
to CI, so CI's own result isn't slower; remove the label to stop), or run the Emulator
workflow by hand. It takes about 6 minutes of runner time. The smoke test
([`scripts/emulator.sh`](scripts/emulator.sh) `smoke`):

- installs the APK, grants its runtime permissions, notification and usage access, and
  writes a layout into its data (the emulator image allows `adb root`): a dock, a folder and
  three pages of apps;
- makes it the home app, starts it, opens the folder, swipes through the pages, opens,
  scrolls and searches the drawer, and adds a clock widget from the widget picker;
- after ~20 s fails on any crash (`logcat -b crash`) or ANR of the app, retraced with the
  build's R8 mapping, or if home isn't running and in front, or is in safe mode.

The logs and UI dumps are uploaded as an artifact when it fails. A UI step that can't find
its way (say, a renamed menu item) is logged but doesn't fail the run.

The emulator and its system image (Android 37 `google_atd`, x86_64) come from the flake's
`emulator` shell, which needs an x86_64 Linux host with KVM. To run it locally:

```sh
./gradlew assembleRelease
nix develop .#emulator --command scripts/emulator.sh start
nix develop .#emulator --command scripts/emulator.sh smoke app/build/outputs/apk/release/app-release.apk
nix develop .#emulator --command scripts/emulator.sh stop
```

The emulator uses its own adb server (port 5039), so these commands never touch a phone on
your usual adb server. Its state goes to `build/emulator`.

### Baseline profile

`app/src/main/generated/baselineProfiles/` holds the [baseline profile](https://developer.android.com/topic/performance/baselineprofiles/overview):
the classes and methods home uses on start-up and in everyday use, which Android compiles
ahead of time when the app is installed, instead of interpreting and JIT-compiling them on
the first runs. `androidx.profileinstaller` installs it for sideloaded installs (Obtainium) too.

It is generated by `BaselineProfileGenerator` in the `:baselineprofile` module, which starts
home and goes through its pages, the drawer (scrolling, an app's long-press menu, search) and
the home menu's widget picker. Regenerate it after big changes to those, and commit the result:

- **In CI:** add the `baseline-profile` label to a pull request (or run the Emulator workflow
  by hand with `baseline-profile`). The new files are in the run's `baseline-profile` artifact.
- **Locally**, with KVM: `nix develop .#emulator --command scripts/emulator.sh profile`. It
  boots a fresh emulator, and points Gradle at an adb that only talks to that emulator's
  server, so a connected phone is left alone. The generator installs and then uninstalls
  `art.calebstew.launcher.benchmark` (the `nonMinifiedRelease` build), never the release app.

`StartupBenchmark` in the same module measures cold start-up and the frame timings of the
same journeys with and without the profile:
`nix develop .#emulator --command scripts/emulator.sh benchmark` (results in
`baselineprofile/build/outputs/connected_android_test_additional_output/`). Emulator numbers
are only comparable with each other.

## Platform limits

- **Recents and gesture animations** stay with the system launcher. Third-party
  launchers can't provide the Recents screen or the Quickstep swipe-home animation without
  root (QuickSwitch).
- **Swipe-down for notifications** uses a hidden API through reflection. It degrades to a
  no-op if a future release blocks it.

## Roadmap ideas

- Widgets: reflow icons out of a widget's way
  instead of looking for the nearest free area (as Pixel does); live resizing.
- Pinned widgets: drag one from the confirmation sheet straight to a chosen area, as
  shortcuts can be.
- Folders: open the panel next to its icon with an expand animation, page through large
  folders instead of scrolling, suggest a name from the apps' categories, and give screen
  readers a way to make folders and move items without dragging.
- At a Glance: show a paused timer, and timers drawn only in a custom notification layout.
