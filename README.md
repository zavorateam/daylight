# Daylight Clock

![Daylight Clock concept banner](docs/media/hero_banner.jpg)

Daylight Clock is a standalone, local-first Android clock application built with Kotlin, Jetpack Compose, and Material 3. It combines a world clock with an interactive 3D Earth globe, vertical alarm cards, multiple independent timers, a monotonic stopwatch, the Daylight Wake-up 0.3.1 optimization model, sleep history, five Android home-screen widget families, and opt-in device integrations.

## Visual Overview

### Real Device Screenshot

Actual screenshot captured on a device running Daylight Clock (Stopwatch view, Midnight Plum palette, Russian locale):

![Daylight Clock stopwatch screenshot](docs/media/stopwatch_screenshot.jpg)

### Presentation Concepts

The following concept render illustrates the five Android home-screen widget families in the Midnight Plum and Coral design language. It is not a live emulator capture.

![Daylight Clock widget families concept](docs/media/widgets_concept.jpg)

## Key Features

- **World Clock and Interactive Globe**: Spherical OpenGL ES 3D Earth renderer with displaced elevation relief, physically oriented solar terminator, night-side city lights, drag rotation, pinch zoom, UTC time scrubber, city markers, and a labeled 2D Canvas fallback. Supports globe-only, list-only, and combined views.
- **System Timezone Sync and Catalog**: Built-in catalog of 131 world cities across 13 regions with automatic country localization and system timezone discovery.
- **Alarms**: Vertical reference-matched cards with active coral and inactive plum states, repeat weekdays, sound selection, fade-in, vibration, Snooze, auto-dismiss, context menu, and alarm delivery via Android scheduling APIs and notification channels.
- **Timers**: Multiple independent countdown timers backed by absolute completion instants so remaining time survives lifecycle recreation.
- **Stopwatch**: Monotonic elapsed-time tracking with lap splits, deltas, best/average/worst metrics, and running-state visual border.
- **Daylight Wake-up 0.3.1 and Sleep History**: Faithful Kotlin port of the reference Python 0.3.1 model (exact exponential Process S, optional anchored five-harmonic Process C, log-normal NREM-REM cycles, Monte Carlo uncertainty quantiles, and room daylight transfer). Validated by a parity unit-test suite. Personalization remains disabled when required biological or PSG/EDI inputs are missing.
- **Home Screen Widgets**: Five native Android `AppWidgetProvider` families (World Clock, Alarm, Timer, Stopwatch, Daylight Wake-up) with small, medium, and large layouts, per-instance configuration, OS-friendly deadline `Chronometer` updates, and deep links back into the app.
- **Opt-In Integrations and Secure Storage**: Optional Calendar Provider access, coarse device location (with manual coordinate override), Open-Meteo weather fetch, and Home Assistant over HTTPS or restricted local-network HTTP, with tokens encrypted via Android Keystore (`AES/GCM/NoPadding`). Every integration is disabled by default and requires explicit user opt-in.
- **Localization**: Full resource coverage (548 keys) across English (default), Russian, Simplified Chinese, Hindi, Spanish, Arabic (with RTL layout support), and French, plus an independent in-app language picker.
- **Theming**: Four central-token palettes paired with Light, Dark, System, and Scheduled modes, Dynamic Color option, shared corner radius, card/time scaling, surface opacity, and Reduce Motion support.

## Architecture

The codebase follows a layered MVVM structure with immutable state holders (`ViewModel` + `StateFlow`) and pure Kotlin domain logic:

- `app/src/main/java/com/example/ui/` — Application shell, adaptive navigation (`BottomNavigation` / `NavigationRail`), `DownMenuHost`, and `DaylightClockViewModel`.
- `app/src/main/java/com/example/design/` — Design tokens, palettes, typography, clock renderers, and shared controls.
- `app/src/main/java/com/example/domain/` — Typed models, timezone/formatting helpers, alarm scheduling logic, and the Daylight Wake-up 0.3.1 Kotlin port.
- `app/src/main/java/com/example/data/` — Room database, DAOs, local repository, city catalog, and opt-in integration repositories (Calendar, Location, Weather, Home Assistant).
- `app/src/main/java/com/example/platform/` — Alarm/timer scheduling, broadcast receivers, notification channels, locale manager, Keystore credential store, and Android home-screen widget providers.
- `app/src/main/java/com/example/feature/` — Feature screens for World Clock, Alarms, Timers, Stopwatch, Daylight Wake-up, Sleep History, Settings, Widgets, and Notifications.

## Project Status

| Phase | Scope | Status |
| --- | --- | --- |
| Phase 01 | Native visual shell, design tokens, synthetic screens, 3D PBR globe | Completed |
| Phase 02 | Timezone-aware clocks, alarms, timers, stopwatch, Room persistence, notifications | Completed |
| Phase 03 | Kotlin Daylight Wake-up 0.3.1 port and Python parity validation | Completed |
| Phase 04 | Five Android AppWidget families, opt-in integrations, Android Keystore storage | Completed |
| Phase 05 | Adaptive, accessibility, privacy, lifecycle, and visual QA review | Pending |

Detailed task tracking, including deferred design unification items, is maintained in [TASK.md](TASK.md).

## Requirements and Build Instructions

- JDK 17 (Gradle Kotlin DSL, AGP 9.1.1, Kotlin 2.4.21)
- Android SDK (compileSdk 37, targetSdk 37, minSdk 24)
- No API keys are required for core app functionality, offline alarms/timers/stopwatch, or the Daylight Wake-up 0.3.1 local model.

### Run Unit and Robolectric Tests

```bash
./gradlew :app:testDebugUnitTest
```

### Build Debug APK

```bash
./gradlew :app:assembleDebug
```

### Build Release APK and AAB

Configure release signing through environment variables matching `app/build.gradle.kts`:

```bash
export KEYSTORE_PATH=/path/to/my-upload-key.jks
export STORE_PASSWORD=your_store_password
export KEY_PASSWORD=your_key_password

./gradlew :app:assembleRelease :app:bundleRelease
```

Do not commit keystores, `.env`, or `local.properties` files to version control.

## GitHub Actions CI

The workflow at `.github/workflows/android-ci.yml` runs on every push and pull request to `main`/`master`:

1. Executes `./gradlew :app:testDebugUnitTest` and uploads HTML and XML test reports.
2. Builds real release artifacts (`:app:assembleRelease` and `:app:bundleRelease`).
   - If repository secrets `KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` are configured, the workflow signs the release with your production upload key.
   - Otherwise, it generates a temporary CI keystore so release compilation, packaging, and artifact verification still run cleanly.

## Privacy and Model Notes

- Daylight Wake-up 0.3.1 outputs relative candidate rankings, not clinical probabilities or medical advice.
- Process C remains inactive unless a valid biological phase anchor is provided.
- Consumer sleep records and modelled room daylight estimates are explicitly labeled and are never presented as PSG or calibrated melanopic EDI sensor measurements.
- Home Assistant credentials are encrypted on-device using Android Keystore and are never hardcoded or written to logs.
- Connectivity toggles manage only app-level data sources and never alter system Wi-Fi or cellular radio state.

## License

Typography assets are distributed under the SIL Open Font License 1.1. Application source code licensing should be declared by the repository owner prior to public distribution.
