# Working on Hearth

Hearth is a Pixel-style Android launcher (`art.calebstew.launcher`, Kotlin + Compose, minSdk 31,
targetSdk 37). Read [docs/DESIGN.md](docs/DESIGN.md) before changing a feature's behaviour and
[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for build, test and release details.

## Layout

- `app/src/main/kotlin/art/calebstew/launcher/`: `MainActivity`, `LauncherViewModel`, settings
  activities; `data/` (layout, settings, icons, profiles, restore; `data/glance/` for At a
  Glance), `ui/` (Compose screens), `predict/`, `search/`, `notifications/`, `safemode/`,
  `backup/`, `widgets/`, `system/`.
- `app/src/main/res/values/strings.xml`: every user-visible string.
- `app/src/test/`: unit and Robolectric tests (`HomeSmokeTest`, `FakeDevice`, `HardcodedTextTest`).
- `baselineprofile/`, `scripts/emulator.sh`, `scripts/setup-release-signing.sh`, `.github/workflows/`.

## Conventions

- **Strings**: all user-visible text goes in `res/values/strings.xml` (`stringResource`,
  `pluralStringResource`, `getString`). `HardcodedTextTest` and lint enforce it. Log messages
  stay in code.
- **Crash safety**: home crashing means the phone has no home screen.
  - Never register observers or receivers, or query a provider, without its permission or
    access (v0.0.5 shipped a crash loop doing this). Check first; without it, do nothing.
  - No unchecked `as` casts, and no nullable == nullable matching, in composition (v0.1.0's
    crash loop: `null == null` matched the wrong tile, then `as Tile.Widget` threw).
  - Wrap system calls (`LauncherApps`, `AppWidgetHost`, providers, intents) so a failure
    degrades instead of throwing.
  - LazyList/LazyGrid keys must be unique (include the profile, and the container where an item
    can appear twice).
- **Privacy**: private space never leaks: not into suggestions, the launch log, home, the
  pill's app, web suggestions, widgets, or placeholder icons/labels. Nothing leaves the device
  except the opt-in network features (Open-Meteo weather, Google web suggestions). Don't add
  network use, analytics or logging of user data.
- **Tests**: add pure unit tests for logic and Robolectric tests where practical. `HomeSmokeTest`
  must pass; a new system service or permission home uses at start-up belongs in `FakeDevice`,
  set both ways.
- **Layout format**: never drop what can't be decoded (see DESIGN.md, Home layout); new item
  kinds or optional fields go in without a version bump.

## Resources on the owner's machine

- One Gradle invocation at a time, always with `--max-workers=2`.
- Never start a local emulator; use the `smoke-test` / `baseline-profile` PR labels instead.
- Don't touch the owner's phone or install over the release package (`art.calebstew.launcher`).
- Docs-only changes need no Gradle build (CI skips Markdown and `docs/`).

## Git and PRs

- Branch from an up-to-date `origin/main`. PRs are squash-merged only; `main` requires linear
  history and signed commits.
- End commit messages with `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- End PR bodies with `🤖 Generated with [Claude Code](https://claude.com/claude-code)`.
- Never push tags or create releases without the owner's approval (a tag publishes a release).

## Docs

- `README.md` stays short: description, highlights, installation, privacy summary, build.
- User-facing features and settings: [docs/FEATURES.md](docs/FEATURES.md).
- Design decisions and internals: [docs/DESIGN.md](docs/DESIGN.md).
- Build, test, CI and release: [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).
- Update the relevant doc in the same PR as the change.
