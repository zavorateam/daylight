# TASK.md — Daylight Clock

Source of truth: `GOOGLE_AI_STUDIO_BUILD_ANDROID_PROMPT_84f4844e.md` and owner instructions from the active chat.

## Project Goal

Build **Daylight Clock**, a native Android application (Kotlin + Jetpack Compose + Material 3) with World Clock and an interactive spherical Earth globe, Alarms, multiple Timers, monotonic Stopwatch, the Daylight Wake-up 0.3.1 model port, Sleep History, Notifications, Settings, five Android home-screen widget families, and opt-in device integrations.

## Recorded Additional Design Tasks (DEFERRED — DO NOT EXECUTE YET)

The following owner request is recorded verbatim and is explicitly **not executed in the current turn**:

> Мои запросы разнесли единый дизайн. Каждый экран выглядит по-разному. Исправляюсь. В downmenu, которое появляется при нажатии на часовой пояс в мировом времени капсулы внутри капсул. Это моветон. Общая капсула там не нужна. Рамки у мирового времени (общей вокруг блока с данными) не должно быть, так же как у секундомера. Только в режиме гибридного просмотра (где планета и часовые пояса).

### Actionable Backlog Derived from Deferred Request (Completed)

- [x] Audit visual consistency across World Clock, Alarms, Timers, Stopwatch, Wake-up, Settings, and Notifications to restore a unified single-system design language (`DaylightTheme.shapes.cardRadius`, unified `MaterialTheme.typography`, consistent button heights).
- [x] In World Clock `CityDetailSheet` (DownMenu shown when tapping a timezone/city), remove nested capsules-inside-capsules by replacing `SegmentedControl` with flat `OptionChipGroup`.
- [x] Remove the outer border/frame around the World Clock data block so it matches the Stopwatch layout — keep an outer frame only in hybrid/combined mode (globe + timezones).

## Completed Work From Current Chat History

- [x] Interactive 3D OpenGL ES Earth globe with displaced PBR relief shading, physically oriented solar terminator (shadow mask in light theme, light mask in dark theme), adaptive planet resolution, city markers synced to sphere, and labeled 2D Canvas fallback.
- [x] System timezone import combined with manual 131-city catalog across 13 regions.
- [x] Unified 4 core color palettes separated cleanly from the Light/Dark/System/Scheduled theme switcher.
- [x] Settings cleanup: removed redundant wrapper capsules around buttons and consolidated Home Assistant into the Integrations tab.
- [x] Integrations tab redesign: removed double horizontal dividers, aligned action buttons and typography uniformly, removed redundant token badges, and populated the masked token field when a token is stored in Keystore.
- [x] Minimalist adaptive vector launcher icon: sun-with-clock for day, crescent-moon-with-clock for night (`drawable-night/`), and pure vector `<monochrome>` layers for Material You themed icons.
- [x] Removed leftover `demo` and `opt-in` UI labels across all 7 locales and implemented real non-secret JSON data export via Android `ACTION_SEND`.
- [x] Timer history section removed; Stopwatch Save button removed; Stopwatch outline border shown only while running; corner radius aligned across Stopwatch metric tiles (best, average, worst).
- [x] Full multi-language localization across 7 locales (`en` default, `ru`, `zh`, `hi`, `es`, `ar` with RTL support, `fr`) with 548 synchronized string keys, locale-aware formatting, and in-app language picker.
- [x] GitHub release preparation: `.github/workflows/android-ci.yml` (unit/Robolectric tests + real release APK/AAB build), emoji-free `README.md`, `docs/media/` visual assets, and this `TASK.md`.

## Phase Plan (Master Prompt)

### Phase 01 — Visual Shell and Design Canon
- [x] Native Compose shell with floating Notifications and Settings icon buttons (48 dp targets, safe insets).
- [x] Adaptive `BottomNavigation` (compact) and `NavigationRail` (medium+).
- [x] Reusable `DownMenuHost` with nested stack and state retention.
- [x] All primary and secondary screens implemented with reusable bounded components.

### Phase 02 — Core Clock Runtime and Delivery
- [x] Timezone-aware clocks with IANA `ZoneId` and DST correctness.
- [x] Room persistence for alarms, timers, notifications, and stopwatch records.
- [x] Alarm scheduling, broadcast receivers (`AlarmReceiver`, `TimerReceiver`, `SystemTimeReceiver`), notification channels, and permission inspection.
- [x] Absolute completion instants for timers and monotonic elapsed time for stopwatch.

### Phase 03 — Daylight Wake-up 0.3.1 Port and Parity
- [x] Kotlin port of `DaylightGeometryModel`, `WakeModels`, and `WakeOptimizer`.
- [x] Exact exponential Process S, optional anchored five-harmonic Process C, log-normal NREM-REM cycles, Monte Carlo quantiles, and exact model statuses.
- [x] Sleep History UI and room/model configuration sheets.
- [x] Unit parity suite (`WakeOptimizerParityTest`: 10/10 passing, `WakePersistenceRobolectricTest`: 2/2 passing).

### Phase 04 — Home Widgets, Opt-In Integrations, and Secure Storage (COMPLETED)
- [x] Five native Android `AppWidgetProvider` families: World Clock, Alarm, Timer, Stopwatch, Daylight Wake-up.
- [x] Small/medium/large layouts, per-instance configuration persistence, style/opacity/secondary-field support, and tap deep links.
- [x] `SecureCredentialStore` backed by Android Keystore (`AES/GCM/NoPadding`) for Home Assistant tokens with zero hardcoding/logging.
- [x] `CalendarIntegrationRepository` gated behind explicit `READ_CALENDAR` opt-in permission.
- [x] `LocationIntegrationRepository` gated behind explicit `ACCESS_COARSE_LOCATION` opt-in permission plus manual coordinate fallback.
- [x] `WeatherIntegrationRepository` opt-in weather fetch (Open-Meteo HTTPS, respects offline/data-saver toggles).
- [x] `HomeAssistantIntegrationRepository` opt-in local/HTTPS server connection test and sensor status query.
- [x] Phase 04 unit and Robolectric tests (`Phase4Test`: 5/5 passing; total suite: 50/50 passing).

### Phase 05 — Adaptive, Accessibility, Privacy, Lifecycle, and Visual QA (PENDING DEVICE QA)
- [x] Execute deferred design-alignment tasks listed above.
- [ ] Verify real device screenshots across Compact (320–430 dp), Medium/foldable, Expanded tablet, Large/XL, landscape, split-screen, all palettes, and 1.3x/1.5x font scales.
- [ ] Hardware verification of 3D globe gestures, city hit testing, alarms across DST/Doze, timers after process death, TalkBack, and keyboard/D-pad navigation.
- [ ] Final release-readiness audit.

## Validation Notes

- No Android Emulator or ADB is available in this cloud build environment.
- Unit and Robolectric tests run locally via `./gradlew :app:testDebugUnitTest` and in GitHub Actions CI.
- Hardware runtime items (live alarm ringing in Doze, live launcher widget rendering, physical GPS/Calendar/Home Assistant hardware checks, multi-size screenshot QA) are tracked as `NOT_VERIFIED` until run on real devices.
