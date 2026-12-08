# Hearth

A minimal, Pixel-style Android home screen (`art.calebstew.launcher`), built for Android 17
(API 37) on a Fairphone Gen 6+, but it runs on Android 12+.

## Features

- Home screen: date, a five-slot dock, and a search pill.
- Swipe up anywhere for the app drawer (search, suggested-apps row, A–Z grid). Swipe down
  on home pulls the notification shade.
- **App suggestions** in the drawer's top row *and* in empty dock slots (see below).
- Long-press an app for its shortcuts, *Pin to dock* / *Remove from dock*,
  *Don't suggest app*, *App info* and *Uninstall*.
- Long-press the home background for wallpaper, suggestion access and default-home settings.
- Personal and work-profile apps (work apps are badged). Private space isn't shown yet.

## App suggestions

Pixel Launcher gets its suggestions from the system `AppPredictionService` (Android System
Intelligence). That API is `@SystemApi` and only serves the system's own recents
provider, which is why third-party launchers show no suggestions. This launcher has its own
small, on-device model instead (`predict/Predictor.kt`, unit-tested). It scores apps by:

- how close past launches were to the current time of day;
- weekday versus weekend use;
- recency (7-day half-life);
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

Debug builds use the `.debug` suffix, so they install alongside a release build.

### Release builds

Create an untracked `keystore.properties` in the repo root (`storeFile`, `storePassword`,
`keyAlias`, `keyPassword`), then run `./gradlew assembleRelease`. Keep the keystore safe:
updates must be signed with the same key.

## Platform limits

- **Recents and gesture animations** stay with the system launcher. Third-party
  launchers can't provide the Recents screen or the Quickstep swipe-home animation without
  root (QuickSwitch).
- **Swipe-down for notifications** uses a hidden API through reflection. It degrades to a
  no-op if a future release blocks it.

## Roadmap ideas

- Home-screen workspace grid with drag-and-drop and widgets (`AppWidgetHost`).
- Themed (monochrome) icons and the icon-shape setting.
- Private space section (needs `ACCESS_HIDDEN_PROFILES`).
- A settings screen: grid size, suggestion toggles, clearing "don't suggest".
- At a Glance extras (next calendar event, weather).
