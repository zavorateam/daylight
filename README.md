# Daylight Clock

![Daylight Clock concept banner](docs/media/hero_banner.jpg)

Daylight Clock is a local-first Android clock application built with Kotlin, Jetpack Compose, and Material 3. It combines a world clock with an interactive 3D Earth globe, alarms with optional Dawn presentation, multiple independent timers, a monotonic stopwatch, the Daylight Wake-up 0.3.1 optimization model, sleep history, seven Android home-screen widget families, and opt-in device integrations.

**Release candidate identity:** `ru.zavorateam.daylightclock.vkmpzq` · `0.912.2026` (`versionCode=2`). Publication is pending full CI/API 36 emulator validation and durable production signing; the existing `0.911.2026` release remains historical and UNVERIFIED.

This package ID is distinct from the earlier AI Studio prototype package. Android installs it as a separate application; prototype data is not upgraded or migrated.

## Visual Overview

### Real Device Screenshot

Actual screenshot captured on a device running Daylight Clock (Stopwatch view, Midnight Plum palette, Russian locale):

![Daylight Clock stopwatch screenshot](docs/media/stopwatch_screenshot.jpg)

### Presentation Concepts

The following concept render illustrates an earlier five-family widget draft in the Midnight Plum and Coral design language. The current catalog has seven families; this image is not a complete catalog or a live emulator capture.

![Daylight Clock widget families concept](docs/media/widgets_concept.jpg)

## Key Features

- **World Clock and Interactive Globe**: Spherical OpenGL ES 3D Earth renderer with displaced elevation relief, physically oriented solar terminator, night-side city lights, drag rotation, pinch zoom, UTC time scrubber, city markers, and a labeled 2D Canvas fallback. Supports globe-only, list-only, and combined views.
- **System Timezone Sync and Catalog**: Built-in catalog of 131 world cities across 13 regions with automatic country localization and system timezone discovery.
- **Alarms**: Vertical cards with repeat weekdays, sound selection, fade-in, vibration, Snooze, auto-stop, optional Dawn presentation, generation-scoped delivery actions, and notification channels.
- **Timers**: Multiple independent countdown timers backed by absolute completion instants so remaining time survives lifecycle recreation.
- **Stopwatch**: Monotonic elapsed-time tracking with lap splits, deltas, best/average/worst metrics, and running-state visual border.
- **Daylight Wake-up 0.3.1 and Sleep History**: Faithful Kotlin port of the reference Python 0.3.1 model (exact exponential Process S, optional anchored five-harmonic Process C, log-normal NREM-REM cycles, Monte Carlo uncertainty quantiles, and room daylight transfer). Validated by a parity unit-test suite. Personalization remains disabled when required biological or PSG/EDI inputs are missing.
- **Home Screen Widgets**: Seven native Android `AppWidgetProvider` families (Earth, Day Timeline, World Clock, Alarm, Timer, Stopwatch, and Daylight Wake-up) with per-instance palette/secondary-field configuration, OS-friendly deadline `Chronometer` updates where applicable, and deep links back into the app.
- **Opt-In Integrations and Secure Storage**: Optional Calendar Provider access, coarse device location (with manual coordinate override), [Open-Meteo](https://open-meteo.com/) weather fetch, and Home Assistant over HTTPS or HTTP (including public endpoints), with tokens encrypted at rest via Android Keystore (`AES/GCM/NoPadding`). HTTP is an explicit user choice: bearer tokens and API traffic are not transport-encrypted; HTTPS is recommended whenever available. Every integration is disabled by default and requires explicit user opt-in. Open-Meteo data is attributed in Settings; its [CC BY 4.0 licence](https://creativecommons.org/licenses/by/4.0/) requires attribution and notice of modifications. The free API is non-commercial only (see [Open-Meteo terms](https://open-meteo.com/en/terms)); commercial distribution requires an owner-approved paid plan.
- **Localization**: Seven resource locales: English (default), Russian, Simplified Chinese, Hindi, Spanish, Arabic (RTL), and French, plus an in-app language picker. Locale key coverage is not yet fully at parity; missing translations fall back to default resources.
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
| Phase 04 | Seven Android AppWidget families, opt-in integrations, Android Keystore storage | Implemented; release validation ongoing |
| Phase 05 | Adaptive UI, accessibility, privacy, alarm lifecycle, and visual QA | In progress; device acceptance pending |

Detailed task tracking, including deferred design unification items, is maintained in [TASK.md](TASK.md).

The sideload update lifecycle, signer continuity rules, notification behavior and installer safeguards are documented in [docs/updates.md](docs/updates.md).

## Requirements and Build Instructions

- JDK 21 (Gradle 9.3.1, AGP 9.1.1, Kotlin 2.4.21; CI uses JDK 21 for Robolectric SDK 36)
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

Configure release signing through environment variables matching `app/build.gradle.kts`. A production upload key is required for distributable builds and updates; a temporary validation key only verifies packaging and must not be used as a production signing identity:

```bash
export KEYSTORE_PATH=/path/to/my-upload-key.jks
export STORE_PASSWORD=your_store_password
export KEY_PASSWORD=your_key_password
export EXPECTED_CERT_SHA256=owner_pinned_certificate_sha256_without_or_with_colons

./gradlew :app:assembleRelease :app:bundleRelease
```

Do not commit keystores, `.env`, or `local.properties` files to version control.

## GitHub Actions CI and security

The CI pipeline runs:

1. JUnit/Robolectric tests, AndroidTest Kotlin compilation, Kover coverage reports and strict 100% instruction/line/branch/method coverage gates.
2. Android instrumentation tests on a clean API 36 emulator in GitHub Actions.
3. CodeQL for `java-kotlin` and GitHub Actions, with `security-extended` and `security-and-quality` query suites.
4. Gitleaks over the checked-out source and full Git history, OSV Scanner, Trivy filesystem and SBOM scans, pull-request dependency review, zizmor, and actionlint.
5. CycloneDX aggregate SBOM generation, weekly Dependabot updates for Gradle and GitHub Actions, and weekly OpenSSF Scorecard analysis.

All third-party GitHub Actions are pinned to full commit SHAs. Job permissions are scoped to the minimum required. CodeQL and Scorecard upload SARIF to the repository Security tab; OSV, Trivy, Gitleaks and coverage reports are retained as workflow logs/artifacts.

The `v0.911.2026` personal release is explicitly unverified: its validation run (`51147938044`) failed Robolectric, instrumentation and security checks. It was published by a one-time owner-approved exception using a temporary CI-generated key, plus SBOM and SHA-256 checksums. That historical publication job is now disabled. The About screen can confirm that the matching GitHub Release and unique verification code exist; this is an availability marker only, not APK integrity or signer verification. The temporary signing key is not retained, so a later production-signed release may not install as an in-place update. Google Play publication is separate.

The next candidate is `v0.912.2026` (`versionCode=2`). It must not be tagged or published until the exact-SHA unit/Robolectric, coverage, API 36 instrumentation, CodeQL and security gates pass; the production-signing environment has required owner review; and APK/AAB signatures match an independently pinned durable upload-certificate fingerprint. The release workflow also emits and verifies GitHub SLSA provenance for the exact source ref/SHA and a separate SBOM attestation. The old `v0.911.2026` tag and release must not be overwritten or reused.

## Privacy and Model Notes

- Daylight Wake-up 0.3.1 outputs relative candidate rankings, not clinical probabilities or medical advice.
- Process C remains inactive unless a valid biological phase anchor is provided.
- Consumer sleep records and modelled room daylight estimates are explicitly labeled and are never presented as PSG or calibrated melanopic EDI sensor measurements.
- Home Assistant credentials are encrypted at rest on-device using Android Keystore and are never hardcoded or written to logs. HTTP endpoints may be local or public; when HTTP is used, bearer tokens and API traffic are sent without transport encryption and may be exposed to network observers or interception. The app warns about this risk; use HTTPS whenever the HA server supports it.
- Connectivity toggles manage only app-level data sources and never alter system Wi-Fi or cellular radio state.

## License

First-party project source code (application, build and tooling) is licensed under the Mozilla Public License 2.0 (MPL-2.0); see [`LICENSE`](LICENSE). Third-party dependencies, fonts, geographic data, imagery and documentation media are not relicensed by MPL-2.0 and retain their respective terms. See [`THIRD_PARTY_NOTICES/`](THIRD_PARTY_NOTICES/) for attribution and license details. Do not assume that an asset is MPL-2.0 merely because it is stored in this repository.

## CI and security validation

Release acceptance is gated by GitHub Actions on the exact candidate SHA: JUnit/Robolectric with 100% instruction, line, branch and method coverage; API 36 emulator instrumentation; CodeQL for Java/Kotlin and GitHub Actions; Gitleaks; OSV Scanner; Trivy filesystem, SBOM and license inventory; Dependency Review; zizmor; actionlint; and CycloneDX SBOM generation. OpenSSF Scorecard and Dependabot run on their configured schedules. The nonstandard scenario matrix is maintained in [`docs/testing/ADVERSARIAL_SCENARIOS.md`](docs/testing/ADVERSARIAL_SCENARIOS.md). A green local build or a previous CI run does not substitute for a green run on the exact release candidate SHA.

### Rebuilding the Android globe data

The five globe resources bundled by Android are generated from pinned NASA imagery, NOAA ETOPO 2022 CC0 data and Natural Earth public-domain vector data. Their upstream URLs, transformations, usage notes and source/output SHA-256 checksums are recorded in [`THIRD_PARTY_NOTICES/Earth-Data.txt`](THIRD_PARTY_NOTICES/Earth-Data.txt), [`tools/globe-assets.sha256`](tools/globe-assets.sha256) and [`tools/globe-generated-assets.sha256`](tools/globe-generated-assets.sha256). To regenerate them, install Python 3.14 dependencies from `tools/requirements-globe.txt`, then run `PYTHON_BIN=/usr/bin/python3.14 bash tools/generate_globe_assets.sh`. The script replaces only `earth_day.jpg`, `earth_night.jpg`, `earth_bump.png`, `earth_water.png` and `world_geo_v1.bin` under `app/src/main/res/raw`.
