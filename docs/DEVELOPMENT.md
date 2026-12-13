# Developing Hearth

- [Dev shell](#dev-shell)
- [Build, test and lint](#build-test-and-lint)
- [Tests](#tests)
- [Phone setup](#phone-setup)
- [CI](#ci)
- [Releases](#releases)
- [Retracing a release crash](#retracing-a-release-crash)
- [Emulator smoke test](#emulator-smoke-test)
- [Baseline profile](#baseline-profile)

## Dev shell

The build environment comes from the Nix flake (developed on NixOS):

```sh
direnv allow                 # or: nix develop
```

It provides JDK 21 and the Android SDK (platform 37.2, build-tools 37.0.0, platform-tools,
cmdline-tools) from [android-nixpkgs](https://github.com/tadfisher/android-nixpkgs), and points
AGP at the SDK's patched `aapt2`: the one Gradle downloads by default can't run on NixOS. If you
change build-tools, update both `flake.nix` and `app/build.gradle.kts`. A separate `emulator`
shell (`nix develop .#emulator`) adds the emulator and its system image.

## Build, test and lint

```sh
./gradlew installDebug                   # build and install art.calebstew.launcher.debug over adb
./gradlew testDebugUnitTest lintDebug    # unit tests (including Robolectric) and lint
./gradlew assembleRelease                # minified release APK
```

**Debug and release builds**: debug builds use the `.debug` application id suffix and show up
as **Hearth Dev** with an orange icon, so they install alongside the release build. Release
builds are minified with R8. Local builds are version `0.0.0-dev` (versionCode 1) unless you
pass `-Phearth.version=X.Y.Z`. Without `keystore.properties`, local release builds are signed
with the debug key; uninstall that copy once before installing a properly signed release.

**User-visible text** lives in `app/src/main/res/values/strings.xml` (English only for now),
read with `stringResource` / `pluralStringResource` in Compose and `getString` elsewhere. Log
messages and other developer-only strings stay in code.

## Tests

Tests live in `app/src/test/` and all run on the JVM with `testDebugUnitTest`.

- **Unit tests** for the pure logic: the predictor, layout format and migrations, reflow,
  search ranking, the calculator, At a Glance rules (rain soon, timers, calendar), restore
  settling, new-install detection, and so on.
- **Robolectric tests** of the real activity on a fake phone. `HomeSmokeTest` starts
  `MainActivity` under Robolectric on `FakeDevice` (apps in each profile, pinned shortcuts,
  widgets, a stored layout, grants) and walks through home: pages, the dock (with folders), a
  selected widget, an open folder, the drawer and its shortcut search, stop/start and
  recreation. Its cases vary calendar, notification and usage access, the work profile, private
  space and At a Glance's extras. A new system service or permission home uses at start-up
  belongs in `FakeDevice`, set both ways in the cases. `DrawerKeyboardTest` swipes and taps the
  drawer open and checks when search takes focus; `DrawerStateTest` checks that springing back
  open or a cancelled back peek isn't a new opening. Others cover safe mode start-up, layout
  storage and orientation.
  Tests that check what the view model does in the background (pins and unpins of shortcuts,
  tidying the layout for the app list) wait for `LauncherViewModel.backgroundIdle` and the
  main looper (`HomePolishDeviceTest.settle`), not for a while or for the first matching call,
  and settle before the test ends, so no work runs on into the next test.
- **`HardcodedTextTest`** fails on string literals passed to `Text(…)`, content descriptions,
  click labels, toasts, settings titles and menu actions in Kotlin; lint fails on hard-coded
  text in XML.

## Phone setup

Developer options → Wireless debugging, then:

```sh
adb pair <ip:port>
adb connect <ip:port>
./gradlew installDebug
```

After the first install, choose the launcher in Settings → Apps → Default apps → Home app.

## CI

[`ci.yml`](../.github/workflows/ci.yml) runs `testDebugUnitTest lintDebug assembleDebug` in one
job on every push to `main` and on pull requests (or by hand). It's skipped for docs-only
changes (`**.md` and `docs/**`). Superseded PR runs are cancelled; every `main` run finishes.
Test and lint reports are uploaded when it fails.

Caching (`.github/actions/setup` and `save-gradle-cache`): the Nix store is cached keyed on
`flake.nix`/`flake.lock`, and the Gradle caches (dependencies, build cache, configuration cache,
Robolectric's jars) keyed on the build files and commit, falling back to the newest entry. Only
`main` saves caches; PRs and tags reuse them.

## Releases

**One-time setup** (in the dev shell, with `gh` logged in):

```sh
scripts/setup-release-signing.sh        # keystore defaults to ~/.android/hearth-release.p12
```

It generates the release key, writes the untracked `keystore.properties` for local release
builds, and uploads the `RELEASE_*` GitHub secrets and the `RELEASE_CERT_SHA256` variable. Back
up the keystore and `keystore.properties`: updates only install if signed with the same key.

**Publishing**:

```sh
git tag v0.2.0 && git push origin v0.2.0
```

[`release.yml`](../.github/workflows/release.yml) then:

1. checks that CI passed for the tagged commit, waiting if it's still running. If CI didn't run
   (docs-only changes skip it) or was cancelled, it runs the unit tests and lint itself;
2. builds a signed APK and verifies the signature, refusing the debug key or any certificate
   other than `RELEASE_CERT_SHA256`;
3. runs that APK on an emulator as home ([smoke test](#emulator-smoke-test)) and stops if it
   crashes;
4. publishes `hearth-v0.2.0.apk` as a GitHub Release, with `hearth-v0.2.0-mapping.txt` (R8's
   mapping for that build, also kept as a workflow artifact).

`versionCode` comes from the tag (`1.2.3` → `1002003`), so each release upgrades the last.
Users get updates through [Obtainium](https://github.com/ImranR98/Obtainium) (source URL
`https://github.com/calebstewart/hearth`), which checks Releases.

To force the full checks, or try the release build without publishing, run the Release workflow
by hand (Actions → Release → Run workflow, or
`gh workflow run release.yml --ref v0.2.0 -f dry-run=false -f full-checks=true`). Its `dry-run`
input, on by default, builds and verifies a debug-signed release APK (smoke test included) on
any branch or tag without touching the signing secrets or publishing anything.

## Retracing a release crash

Release builds are minified, so their stack traces (including safe mode's *Share crash
details*) are obfuscated. Download that release's mapping and run `retrace` from the SDK's
cmdline-tools (on `PATH` in the dev shell):

```sh
gh release download v0.2.0 --pattern '*-mapping.txt'
retrace hearth-v0.2.0-mapping.txt stacktrace.txt   # or pipe the trace in on stdin
```

Use the mapping from the exact release that crashed; rebuilding the same tag can produce a
different map.

## Emulator smoke test

Unit tests and debug builds can pass while the minified release build crashes on start, so the
release build also runs on an emulator. `release.yml` always runs it on the APK it's about to
publish. On a pull request it's opt-in: add the `smoke-test` label and
[`emulator.yml`](../.github/workflows/emulator.yml) runs it then and on every later push, next
to CI (remove the label to stop), or run the Emulator workflow by hand. It takes about 6
minutes. The smoke test ([`scripts/emulator.sh`](../scripts/emulator.sh) `smoke`):

- installs the APK, grants its runtime permissions, notification and usage access, and writes a
  layout into its data (the image allows `adb root`): a dock, a folder and three pages of apps;
- makes it home, starts it, opens the folder, swipes through the pages, opens, scrolls and
  searches the drawer, and adds a clock widget from the picker;
- after ~20 s fails on any crash (`logcat -b crash`) or ANR, retraced with the build's mapping,
  or if home isn't running in front, or is in safe mode.

Logs and UI dumps are uploaded as an artifact on failure. A UI step that can't find its way
(say, a renamed menu item) is logged but doesn't fail the run.

The emulator and system image (Android 37 `google_atd`, x86_64) come from the flake's
`emulator` shell, which needs an x86_64 Linux host with KVM. To run it locally:

```sh
./gradlew assembleRelease
nix develop .#emulator --command scripts/emulator.sh start
nix develop .#emulator --command scripts/emulator.sh smoke app/build/outputs/apk/release/app-release.apk
nix develop .#emulator --command scripts/emulator.sh stop
```

The emulator uses its own adb server (port 5039), so these commands never touch a phone on your
usual adb server. Its state goes to `build/emulator`.

## Baseline profile

`app/src/main/generated/baselineProfiles/` holds the
[baseline profile](https://developer.android.com/topic/performance/baselineprofiles/overview):
the classes and methods home uses on start-up and in everyday use, which Android compiles ahead
of time at install instead of interpreting and JIT-compiling them on the first runs.
`androidx.profileinstaller` installs it for sideloaded installs (Obtainium) too.

It's generated by `BaselineProfileGenerator` in the `:baselineprofile` module, which starts home
and goes through its pages, the drawer (scrolling, an app's long-press menu, search) and the
widget picker. Builds don't generate it; regenerate it after big changes to those journeys and
commit the result:

- **In CI**: add the `baseline-profile` label to a pull request (or run the Emulator workflow by
  hand with `baseline-profile`). The new files are in the run's `baseline-profile` artifact.
- **Locally**, with KVM: `nix develop .#emulator --command scripts/emulator.sh profile`. It
  boots a fresh emulator and points Gradle at an adb that only talks to it, so a connected phone
  is left alone. The generator installs and then uninstalls `art.calebstew.launcher.benchmark`
  (the `nonMinifiedRelease` build), never the release app.

`StartupBenchmark` in the same module measures cold start-up and frame timings of the same
journeys with and without the profile: `nix develop .#emulator --command scripts/emulator.sh
benchmark` (results in `baselineprofile/build/outputs/connected_android_test_additional_output/`).
Emulator numbers are only comparable with each other.
