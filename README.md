# Hearth

Hearth is a minimal, Pixel-style home screen for Android 12 and up. It's built for a Fairphone 6
on Android 17 (API 37), and aims to feel like the Pixel Launcher while staying small, private and
on-device: no account, no tracking, and no network use unless you turn on the two features that
need it. It's written in Kotlin with Jetpack Compose; the package is `art.calebstew.launcher`.

## Highlights

- Home pages with a grid (4×4 to 5×6), a dock, a search pill and Pixel-style drag and drop with reflow
- Folders on home and in the dock, named after their apps' category
- Widgets with a searchable picker, drag-to-place, resizing and settings
- App drawer with on-device app suggestions, a fast scroller, and hidden apps
- Unified search: apps, app shortcuts, calculator, contacts, Settings screens, Google and Play Store
- At a Glance: calendar, weather and rain alerts, alarms, timers, now playing, battery
- Notification dots, with each app's notifications in its long-press menu
- Themed icons, icon shape and size, and optional home labels
- Work profile tabs and Android 15+ private space, kept out of suggestions and the web
- Backup with Android Backup, plus export and import to a file
- Safe mode that recovers from a home screen stuck crashing

See the [user guide](docs/FEATURES.md) for everything it does.

## Installation

1. Install with [Obtainium](https://github.com/ImranR98/Obtainium) using the source URL
   `https://github.com/calebstewart/hearth`, so you get updates, or download the APK from
   [GitHub Releases](https://github.com/calebstewart/hearth/releases).
2. Make it your home screen: Settings → Apps → Default apps → Home app → Hearth.

Every permission is optional. Hearth asks for each one (calendar, contacts, notification access,
usage access) from Home settings when you turn on the feature that needs it. Long-press the home
background to open Home settings.

## Privacy

Everything runs on your phone. The only network use is opt-in: weather from
[Open-Meteo](https://open-meteo.com) once you pick a city (coordinates rounded to about 1 km, no
location permission), and Google's search suggestions if you turn on *Web suggestions*, which
send what you type to Google. Contacts, calendar, notifications and usage history never leave
the device. See [DESIGN.md](docs/DESIGN.md#privacy-and-network-use) for details.

## Building from source

```sh
nix develop                                # or: direnv allow
./gradlew testDebugUnitTest lintDebug
./gradlew installDebug                     # installs "Hearth Dev" over adb
```

See [DEVELOPMENT.md](docs/DEVELOPMENT.md) for the dev shell, tests, CI and releases.

## Documentation

- [User guide](docs/FEATURES.md): what each feature does and how to use it
- [Design notes](docs/DESIGN.md): how things work, privacy details and platform limits
- [Development](docs/DEVELOPMENT.md): building, testing, CI, releases and the baseline profile
- [CLAUDE.md](CLAUDE.md): working rules for AI coding agents
