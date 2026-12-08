# Hearth

A minimal, Pixel-style Android home screen (`art.calebstew.launcher`), built for Android 17
(API 37) on a Fairphone Gen 6+, but it runs on Android 12+.

## Features

- Home screen: date, a 5×5 app grid, a five-slot dock, and a search pill.
- Drag and drop: long-press any icon (home, dock, drawer or suggestion) and move it to
  place it on the home grid or dock. Dropping on an occupied cell swaps; dragging an
  already-placed app to the top of the screen removes it.
- Multiple home pages: swipe sideways between them (page dots show while swiping or
  dragging). Hold a dragged icon at the left or right edge to turn the page; at the last
  page's edge that makes a new page. Empty pages disappear (except the first), and Home
  returns to the first page. The wallpaper scrolls with the pages if it's wider than the
  screen.
- Swipe up anywhere for the app drawer (search, suggested-apps row, A–Z grid). Swipe down
  on home pulls the notification shade.
- **App suggestions** in the drawer's top row *and* in empty dock slots (see below).
- Long-press an app for its shortcuts, *Add to home screen*, *Pin to dock*, *Remove*,
  *Don't suggest app*, *App info* and *Uninstall*.
- **Home settings** (long-press the home background, or the gear on Hearth's App info page):
  grid size (4×4 to 5×6), dock and drawer suggestion toggles, swipe-down for notifications,
  restoring hidden suggestions, Usage access, notification dots, wallpaper and default home app.
- Themed (monochrome) icons in your wallpaper colours, and an icon-shape choice (system,
  circle, squircle, rounded square). Older non-adaptive icons sit on a matching shape.
- Work profile: the drawer gets **Personal** and **Work** tabs (tap or swipe), with a
  *Pause work apps* button and a paused state that can unpause them. Search covers both
  profiles (work apps are badged); suggestions are personal only. Private space isn't shown yet.
- **Notification dots** on home, dock and drawer icons, tinted from each icon's main colour
  as on Pixel. The long-press menu shows the app's latest notification; tap it to open it.
  Needs notification access: Home settings → *Notification dots*. Apps or channels with
  dots turned off, ongoing notifications (music, navigation) and group summaries don't count.
  If Android says the setting is restricted (common for sideloaded apps), open Hearth's App
  info, then ⋮ → *Allow restricted settings*, and try again.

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
  *Suggestion access*.
- **Usage access not granted**: a private log of launches made from this launcher.

Nothing leaves the device.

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

[`release.yml`](.github/workflows/release.yml) then runs tests and lint, builds a signed
APK, and checks the signature. It refuses the debug key or any certificate other than
`RELEASE_CERT_SHA256`. It then publishes `hearth-v0.2.0.apk` as a GitHub Release.
`versionCode` comes from the tag (`1.2.3` → `1002003`), so each release upgrades the last.
Local builds are `0.0.0-dev` (versionCode 1) unless you pass `-Phearth.version=X.Y.Z`.

**Installing on the phone with [Obtainium](https://github.com/ImranR98/Obtainium):** add the
app with source URL `https://github.com/calebstewart/hearth`. Obtainium checks Releases and
offers each new APK as an update.

Without `keystore.properties`, local release builds are signed with the debug key. Uninstall
that copy once before installing a properly signed release.

[`ci.yml`](.github/workflows/ci.yml) runs unit tests, lint and a debug build on every push
to `main` and on pull requests.

## Platform limits

- **Recents and gesture animations** stay with the system launcher. Third-party
  launchers can't provide the Recents screen or the Quickstep swipe-home animation without
  root (QuickSwitch).
- **Swipe-down for notifications** uses a hidden API through reflection. It degrades to a
  no-op if a future release blocks it.

## Roadmap ideas

- Widgets (`AppWidgetHost`) and pinned shortcuts from other apps.
- Private space section (needs `ACCESS_HIDDEN_PROFILES`).
- At a Glance extras (next calendar event, weather).
