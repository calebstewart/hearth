# Hearth user guide

What Hearth does and how to use it. For how things work under the hood, see
[DESIGN.md](DESIGN.md).

- [Home screen and dock](#home-screen-and-dock)
- [Folders](#folders)
- [Widgets](#widgets)
- [App drawer and search](#app-drawer-and-search)
- [At a Glance](#at-a-glance)
- [Notifications](#notifications)
- [Icons and appearance](#icons-and-appearance)
- [Settings](#settings)
- [Backup and restore](#backup-and-restore)
- [Safe mode](#safe-mode)

## Home screen and dock

Home has At a Glance at the top, an app grid (5×5 by default), a dock with one slot per
column, and a search pill.

- **Pages**: swipe sideways between home pages. Page dots show while swiping or dragging, and
  for a second after the page changes. Empty pages disappear (except the first), and pressing
  Home returns to the first page. A wallpaper wider than the screen scrolls with the pages;
  taps on empty space and icon drops reach a live wallpaper, so interactive ones can react.
- **Gestures**: swipe up anywhere for the app drawer; swipe down to pull the notification
  shade (*Swipe down for notifications*, on by default).
- **Returning home** from an app (or turning the screen on), home grows and fades in, as
  Launcher3 does without Quickstep. It's skipped with system animations off.
- **Moving things**: long-press any icon (on home, in the dock, the drawer or a suggestion) and
  drag it to a home cell or dock slot. Hold it at the left or right edge to turn the page; at
  the last page's edge that makes a new page.
- **Reflow**, as on Pixel: hold a dragged item over occupied cells (anywhere but an icon's
  middle, which makes a folder) and, after a moment, the items in the way slide aside to the
  nearest free cells; let go and it lands where you dropped it. Moving away puts them back. If
  they can't fit, two same-size items swap, otherwise the dropped item goes to the nearest free
  area. In the dock, dropping on an occupied slot swaps; an app already in the dock (or a dock
  folder) isn't pinned there twice. Widgets never go in the dock.
- **Drop targets** appear at the top while dragging: *Remove* (or *Cancel* for something new
  from the drawer, a suggestion or a menu), and for apps *App info* and *Uninstall* (unless
  it's a system app or a work admin forbids it). Shortcuts, widgets and folders only get
  *Remove*.
- **Undo**: after removing something from home, the dock or a folder, an *Item removed*
  snackbar offers *Undo* for a few seconds. It puts the item back where it was (a folder whole
  with its name, an item back in its folder, pinned shortcuts pinned again), or in the nearest
  free cell if the spot has been taken. If a shortcut can't be pinned again, a folder comes back
  without it and Hearth says so; if nothing can be put back, the undo is refused. Widgets can't
  be undone. Opening the drawer or leaving home ends the offer.
- **App menu**: long-press an app for its shortcuts, *Add to home screen*, *Pin to dock*,
  *Remove*, *Widgets* (if the app has any), *Don't suggest app*, *App info* and *Uninstall*.
  *Add to home screen* uses the first free cell of the page you last looked at (or the first
  free cell from the first page). Drag a shortcut out of the menu to pin it on home, in the dock
  or in a folder; it's only pinned if you drop it somewhere it fits.
- **Pinned shortcuts from other apps** (Chrome's *Add to home screen*, a contact's *Add to
  home*): Hearth shows a confirmation sheet and adds the shortcut to the first free cell, or
  touch and hold it in the sheet and drag it to any cell, page, dock slot or folder. Long-press
  a shortcut for *Remove*, which also unpins it. A shortcut its app disables turns grey (tap
  for the app's reason); one its app deletes disappears. Only the default home app gets these requests.
- **Shortcut badges**: shortcuts carry their app's icon as a small badge in the corner, as on
  Pixel.
- **New apps** get an icon on home (*Add app icons to home screen*, on by default): a newly
  installed personal or work app goes in the first free cell, unless it's already on home.
  Only installs you asked for count: not updates, restored apps, apps pushed by a work admin, or
  apps installed with `adb`.
- **Unavailable items** stay in their cell as greyed placeholders rather than leaving a gap:
  paused work apps (tap to unpause), apps that are disabled or updating, and items Hearth can't
  show. Long-press for *Remove*. A smaller grid or dock never drops anything: items move to the
  nearest free cell.
- **Rotation**: home stays in portrait on phones unless *Allow home screen rotation* is on (off
  by default). On large screens it always follows auto-rotate. In landscape, At a Glance and the
  dock move to the left.
- **Haptics** for drops, drag targets, folders forming, items moving aside, the drawer opening
  point, page changes and swiping away a notification in a menu. They follow the system's
  *Touch feedback* setting.
- **Screen readers**: icons' menu entries are accessibility actions. Apps and shortcuts on a
  page also have *Move to page N* and *Move to new page*; page dots read "Page N of M".

## Folders

Folders work on home and in the dock (one slot), as on Pixel.

- **Make one**: hold an app or shortcut over another for a moment (a folder shape grows behind
  the target), then let go. Drop more on a folder to add them. A new folder is named after its
  apps' category (*Games*, *Social*, ...) when most share one.
- **Open it**: tap it. The panel grows out of the icon; tap outside or press Back to close.
  Edit the name at the top, tap an item to launch it, long-press for its menu, drag to reorder.
- **Large folders**: more than 16 items are split into pages of 4×4. Swipe sideways, or hold a
  dragged item at the panel's side to turn the page.
- **Take items out**: drag an item out of the panel; it closes so you can drop the item on
  home, the dock, another folder or *Remove*. A folder left with one item turns back into that
  item.
- The folder icon shows its first four items and one notification dot for all its apps.
  Folders are one level deep.
- **Screen readers**: folders have *Open folder*; apps and shortcuts on home and in the dock
  have *Add to folder…* and *Create folder with…*; items in an open folder have *Move
  earlier*, *Move later*, *Move to home screen* and *Remove*.

## Widgets

- **Add a widget**: long-press the home background → *Widgets*. The picker lists every app's
  widgets (personal and work) with previews and sizes, a search field, and a *Suggested*
  section from the apps you use most. An app's long-press menu also has *Widgets*, which opens
  the picker on that app's widgets (*All widgets* shows the rest).
- **Place it**: tap a widget to add it to the first area it fits (a new page if none has room),
  or touch and hold it and drag it to a spot; an outline shows its footprint, and items in the
  way move aside. The first time, Android asks whether Hearth may add widgets; widgets with a
  setup screen open it, and backing out adds nothing.
- Apps can also ask to pin a widget; Hearth confirms with a sheet, as for shortcuts.
- **Move or remove**: long-press a widget to pick it up and move it, or drop it on *Remove*.
- **Resize**: long-press and let go without moving. The widget stays selected with resize
  handles (sizes snap to cells) and a *Widget settings* button if it has one. The widget
  resizes live as you drag a handle, over its neighbours; letting go keeps the new size, or
  puts it back if the space was taken meanwhile. Touch elsewhere, Home or Back to finish. Screen readers get actions to move, resize, open settings and remove.
- Scrolling lists inside widgets scroll rather than opening the drawer. If the grid gets
  smaller, a widget that no longer fits shrinks or moves to a page with room.

## App drawer and search

Swipe up anywhere, or tap the search pill, to open the drawer: a search box, a row of
suggested apps, and an A–Z grid.

- **Keyboard**: tapping the pill opens the drawer ready to type. Swiping it open shows the
  keyboard too, once the drawer has settled; turn off *Show keyboard when opening the drawer*
  (App drawer settings, on by default) to keep it down after a swipe.
- **Fast scroller**: drag along the drawer's edge to jump letter by letter. Letters follow your
  language's alphabet; names starting with a digit or symbol go under #.
- **Work profile**: the drawer gets *Personal* and *Work* tabs, with a *Pause work apps*
  button. Work apps are badged in search.
- **Private space** (Android 15+, while Hearth is the default home app): a *Private* bar at the
  bottom of the Personal apps. Tap to unlock; its apps then get their own section with a
  *Lock* button. If private space hides while locked, search for "private" to find the bar.
  Private apps are never suggested and can't be placed on home or the dock.
- **Hide an app**: long-press it in the drawer → *Hide app*. It leaves the drawer list and
  suggestions and isn't added to home if reinstalled; icons already on home stay. Search still
  finds hidden apps (with *Unhide app*) unless *Show hidden apps in search* is off (on by
  default). *Hidden apps* in App drawer settings lists them. Hiding is tidying, not privacy:
  private space has its own lock.
- **Suggestions**: empty dock slots and the row at the top of the drawer show apps you're
  likely to want next, learned on the device. The drawer row skips the ones already shown in
  the dock. *Don't suggest app* in an app's menu removes it; *Suggest app again* (or Home
  settings → *Hidden suggestions*) brings it back. Grant *Usage access* (Home settings →
  *Suggestions*) so suggestions learn from apps opened anywhere, not only from Hearth.

**Search** ("Search your phone and more") shows, in order:

1. **Calculator**: the result of a sum such as `12*(3+4)`, `2^10` or `15% * 80`. Tap to copy.
2. **Apps** whose name matches.
3. **App shortcuts** (from 2 letters), such as Chrome's *New incognito tab*.
4. **Contacts** (off by default; Search settings → *Contacts*, which asks for contacts
   access): up to 3, with message and call buttons that open your messaging app or dialer.
5. **Settings screens** (from 2 letters), such as Wi-Fi, Battery or Display ("dark theme"
   finds Display), plus Hearth's own Home settings.
6. **Search "…" on Google**, in the Google app if installed, else a browser.
7. **Search "…" in Play Store**.
8. **Web suggestions** (off by default; Search settings → *Web suggestions*): Google's
   autocomplete. Tap one to search, or its arrow to put it in the box. **What you type is sent
   to Google** while this is on.

The keyboard's search key opens an app if it's a clear match (the only app named exactly that,
or the only one starting with it); otherwise it searches Google.

**Search bar button** (Search settings): what sits at the end of the pill. *Voice and Lens*
(the default: voice search and Google Lens), *Voice search*, *Google Lens*, *App* (an app you
choose; tap it to open the app) or *None*. A button that nothing on the phone handles isn't
shown. While you type, it makes way for a clear button.

## At a Glance

At the top of home: the date (tap for your calendar) and, when there's something to show, one
item on a big top line plus small chips after the date.

**Settings**: long-press At a Glance → *Customise At a Glance* (or Home settings → *At a
Glance*). *Show At a Glance* turns it all off. Each item has its own switch (all on by
default), and nothing runs for an item that's off.

| Item | Shows | Needs |
|---|---|---|
| Calendar event | Your next timed event in the next 3 hours ("Standup in 15 min"); otherwise today's all-day events, or from 6 PM tomorrow's first event. Tap to open it. | Calendar access (At a Glance settings → *Calendar access*) |
| Weather | Current conditions; tap for a forecast sheet (next 24 hours and 7 days, with *More on Google*). Units follow your locale unless you pick °C or °F. | A city (At a Glance settings → *Weather location*) |
| Rain soon | "Rain starting in ~15 min" or "Rain stopping in ~40 min" (or snow) within the next 2 hours. | Weather |
| Tomorrow's forecast | From 6 PM, tomorrow's high and low. | Weather |
| Next alarm | An alarm in the next 12 hours; tap to open it in your clock app. | Nothing |
| Timer | A running timer from your clock app ("4:32 left"), counting down, or a paused one ("Timer paused · 1:02:03 left", Google Clock on Android 17). A running timer comes before a paused one. Timers some clock apps draw only in a custom layout can't be read and don't show. | Notification access |
| Do Not Disturb | An icon while it's on; tap for its settings. | Nothing |
| Now playing | "Title · Artist" for what's playing; tap to open the player. | Notification access |
| Battery | While charging ("45%" or "Charged") or at 15% or less. Tap for battery settings. | Nothing |

Only one item gets the top line: an event now or within the hour first, then a running or
paused timer, then rain soon, then a later event, then now playing, then all-day or tomorrow's event.

Weather is the only At a Glance item that uses the network (see
[DESIGN.md](DESIGN.md#weather)), and only once you pick a city. There's no location permission.

## Notifications

- **Notification dots** on home, dock and drawer icons, tinted from each icon's colour. Turn on
  with Home settings → *Notification dots*, which asks for notification access. If Android says
  the setting is restricted (common for sideloaded apps), open Hearth's App info, then ⋮ →
  *Allow restricted settings*, and try again.
- **In the long-press menu**: an app's five newest notifications, with "+N more" (tap it for
  the shade). Tap a notification to open it; swipe it sideways to dismiss it (or use the
  *Dismiss* action with TalkBack).
- Ongoing notifications (music, navigation), group summaries, and apps or channels with dots
  turned off don't count. Work notifications are shown as if the work profile were locked.

## Icons and appearance

Icons settings:

- **Themed icons** (off by default): monochrome icons in your wallpaper colours.
- **Icon shape**: System (the default), Circle, Squircle or Rounded square. Older non-adaptive
  icons sit on a matching shape.
- **Icon size**: Small (48 dp), Medium (56 dp, the default), Large (64 dp) or Extra large
  (72 dp), for home, dock, drawer and folders. It's the most an icon grows to; small cells still shrink icons.
- **App names on home screen** (on by default): turn off for unlabelled home icons. The drawer
  and folders keep their names, and screen readers still read them.

*Wallpaper & style* in Home settings opens the system wallpaper picker.

## Settings

Open Home settings by long-pressing the home background, or with the gear on Hearth's App
info page. Defaults in brackets.

- **Home screen**: *Grid* (4×4, 4×5, 5×5 or 5×6) [5×5]; *Add app icons to home screen*
  [on]; *Swipe down for notifications* [on]; *Allow home screen rotation* [off, phones only];
  *Wallpaper & style*.
- **Icons**: themed icons [off], shape [System], size [Medium], app names on home [on],
  *Notification dots* (opens notification access; dots show once it's granted).
- **At a Glance**: see [At a Glance](#at-a-glance).
- **Suggestions**: *Suggestions in the dock* [on], *Suggestions in the app drawer* [on], *Usage
  access*, *Hidden suggestions*.
- **App drawer**: *Show keyboard when opening the drawer* [on], *Show hidden apps in search*
  [on], *Hidden apps*.
- **Search**: *Search bar button* [Voice and Lens], *Web suggestions* [off], *Contacts* [off].
- **Backup**: *Export* and *Import layout and settings*.
- **System**: *Default home app*, version.

All permissions are optional; each feature asks for what it needs when you turn it on.

## Backup and restore

- **Android Backup**: your home layout, Home settings and At a Glance settings are backed up
  with your phone's backup and come back on a new phone or after a reinstall. Launch history
  for suggestions stays on the phone.
- **Widgets** can't be restored (Android ties them to the phone): each comes back as a
  placeholder in its place. Tap it to **Re-add widget**.
- **Apps still being restored** on a new phone show as greyed placeholders for up to 72 hours
  and become normal icons once installed. Pinned shortcuts come back as their apps return.
- **Export / Import** (Home settings → *Backup*) saves the layout and settings to a JSON file
  and reads one back, after a confirmation. Imported widgets also come back as placeholders.

## Safe mode

If home crashes 3 times while starting, the next start opens **safe mode**: a plain screen
that loads nothing of home. From there you can:

- open **Apps**, a plain list of every app;
- **Try again**: start home normally once;
- **Reset home pages** (keeps the dock) or **Reset home layout** (pages and dock). The old
  layout is saved first, and **Restore previous layout** puts it back;
- **Choose another home app**;
- **Share crash details** to report the problem.

Safe mode clears itself after a normal start, or when Hearth is updated. If safe mode itself
keeps crashing, an even plainer screen offers *Choose another home app*, *Try again* and
*Share crash details*.
