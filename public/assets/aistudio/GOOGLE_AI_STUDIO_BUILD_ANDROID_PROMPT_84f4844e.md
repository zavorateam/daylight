# DAYLIGHT CLOCK — Google AI Studio Build Android master prompt

**Status:** `CANDIDATE — WAITING FOR OWNER APPROVAL OF VISUAL BASELINE`  
**Target:** Google AI Studio → **Build Android**, native Android app.  
**Do not target:** Chat/Playground, Build Web, WebView, PWA, React Native, Flutter.

Attach/provide these project sources to the active Build Android project context:

1. `design/DESIGN_CANON.md`
2. `design/DESIGN_TOKENS.json`
3. `design/COMPONENT_CATALOG.md`
4. `design/ADAPTIVE_LAYOUTS.md`
5. `design/DOWNMENU_SPEC.md`
6. `mockup/DaylightClock.html` (the single-file browser mockup)
7. `references/alarm_cards_reference.webp` (original visual anchor)
8. `docs/PRODUCT_SPEC.md`
9. `docs/MATHEMATICAL_MODEL.md`
10. `model-reference/daylight_wakeup_model/` and the preserved `daylight_wakeup_model_0.3.1.zip`

The mockup is a visual and behavioral reference. Do not embed a browser, copy its DOM/CSS into the app or ship an HTML wrapper. Rebuild all screens as native Kotlin + Jetpack Compose components.

---

## PROMPT TO EXECUTE

```text
PROJECT: DAYLIGHT CLOCK
TARGET: Native Android application in Google AI Studio Build Android.
LANGUAGE: Kotlin + Jetpack Compose + Material 3 / Material 3 Expressive.
PRIMARY UI LANGUAGE: Russian; every user-facing string must be localizable.

SYSTEM-INSTRUCTION BOUNDARY
Follow the active Build Android agent system instructions for workspace/runtime/tool permissions, environment setup, dependency operations and available capabilities. Do not duplicate an environment inventory or perform a separate environment-discovery phase in this project prompt. Begin implementing this product specification in accordance with those system instructions. Never claim an operation or capability that the active environment did not actually provide.

ROLE
Act as the senior Android product engineer and UI implementation agent. Recreate the approved Daylight Clock design as a native application, retaining the specific typography, proportions, components, color semantics and interaction behavior defined below and in attached project documents. Do not simplify the project into a generic clock sample or dashboard.

PRODUCT
Daylight Clock is a standalone, local-first clock application with World Clock, an interactive Earth globe, alarms, multiple timers, stopwatch, Daylight Wake-up, sleep history, notifications, settings and five Android home-screen widget families. It is not a Google Clock clone, launcher replacement or Android system APK modification. Do not use root, hidden APIs, privileged workarounds or shell commands to operate the user's device.

SOURCE OF TRUTH
Read all attached specification/design/model files. Apply them in this order:
1. Owner requirements and exact Python Daylight Wake-up 0.3.1 reference source.
2. The alarm card reference image for alarm visual composition.
3. DESIGN_CANON and DESIGN_TOKENS.
4. COMPONENT_CATALOG, ADAPTIVE_LAYOUTS and DOWNMENU_SPEC.
5. PRODUCT_SPEC and MATHEMATICAL_MODEL.
6. The HTML mockup and actual screenshots for concrete UI states and behavior.

If a required attachment is absent or truncated, report that specific source as unavailable. Do not replace it with memory or a generic design. If two provided sources conflict, record the conflict and preserve the higher-priority one until an explicit design decision resolves it.

VISUAL IDENTITY — HARD REQUIREMENTS
- No global text header, no app-name title bar, no screen titles, kickers, overlines or screen-level subtitle/description blocks.
- Global top chrome consists of exactly two circular icon actions: Notifications and Settings. Give them 48 dp native hit targets, safe insets, semantic labels and unread indication.
- The app's visual identity is the tall, narrow, light time typography, strong vertical card proportions, tonal depth and selected coral state. Time must dominate the relevant screen rather than sit inside a text-heavy card.
- Alarm cards must follow the supplied reference: compact two-column vertical cards when width allows; coral active surface with dark numerals; deep plum inactive surface with muted light numerals; tall very narrow ExtraLight time glyphs; small lower-right AM/PM; an integrated bottom toggle; top-right three-dot context button. Avoid explanatory copy in each card. Preserve visual proportions as constraints change.
- Use the provided licensed Noto Sans Display Condensed ExtraLight font asset as the separate time-display typeface. Package the font resource in the application with its SIL OFL 1.1 license/attribution. Do not substitute generic Roboto/Inter Medium or a platform fallback without screenshot comparison and explicit review. Use tabular numerals. Do not use severe horizontal scaling to imitate a condensed font.
- All other type uses a restrained readable Material 3 typography scale. Do not place large text on every surface.
- No arbitrary collection of squares/circles/radii. Shapes are semantic: vertical rounded rectangles for time/alarm cards; circular geometry for circular clock faces and icon buttons; pills only for segmented mode controls and concise filters.
- Midnight Plum is the default palette; coral is the active highlight; lavender is secondary. Provide six central-token palettes: Midnight Plum, Sunrise, Graphite, Ocean, Lavender, AMOLED Black. Modes: Light, Dark, System, Scheduled/Automatic; Dynamic Color and custom accent are explicit options where platform support exists.
- Use one token source for color, shape, spacing, typography, motion and density. `DownMenuRadius` must always equal `screenCornerRadius`.
- Keep screen text concise. Remove explanatory copy if the same state is evident from the value/control. Accessibility descriptions are retained separately from visible copy.

COMPONENT COMPOSITION — REQUIRED
Every visible functional element must be an independently reusable bounded component, not a portion of a monolithic screen composable. Follow COMPONENT_CATALOG exactly and extend only with consistent named components.

Required decomposition examples:
- App shell: ScreenHost, FloatingGlobalActions, GlobalActionButton, BottomNavigation, NavigationRail, DownMenuHost.
- Alarm: AlarmGrid, AlarmCard, AlarmTimeDisplay, AlarmPeriod, AlarmCardMenu, AlarmSwitch, AlarmEditor, AlarmRinging.
- World: ClockModeControl, GlobeViewport, GlobeRenderer, RendererStatus, GlobeTimeScrubber, CityStrip, CityList, CityRow, CityDetailSheet.
- Clock renderer: TimeDisplay, AnalogClockFace, ClockHands, HybridClock.
- Timer: TimerGrid, TimerCard, TimerTimeDisplay, TimerProgress, TimerControls, TimerEditor, TimerCompletion.
- Stopwatch: StopwatchReadout, StopwatchControls, LapList, LapRow, LapMetrics.
- Wake/sleep: WakeFocusCard, WakeWindow, WakeInputStatus, SleepMetricCard, SleepChart, SleepSessionRow.
- Settings: SettingsSectionList, SettingsDetail, SettingRow, SwitchControl, SegmentedControl, ThemePalettePicker, ShapeControl.
- Widgets: WidgetGallery, WidgetInstance, WidgetPreview, WidgetConfigurator.
- Notifications: NotificationFilters, NotificationItem, NotificationActions.

Each component receives only the immutable data it needs and event callbacks. Hoist state to a ViewModel/state holder. Use stable IDs and keys. Do not put business rules in composables, derive domain values from arbitrary view trees, or lose parent form state when a nested menu opens. Keep each component within parent-provided width/height constraints. No component may expand beyond the viewport or its bounded parent.

APPLICATION NAVIGATION
- Primary sections: World Clock, Alarms, Timers, Stopwatch.
- Compact: bottom navigation. Medium/expanded/large: adaptive navigation rail or persistent supporting pane according to the canon.
- Navigation order/visibility can be configured; hiding a section must never orphan it.
- Daylight Wake-up and secondary tools remain reachable from relevant surfaces/settings.
- Notifications and Settings are the two floating global top actions, not a text toolbar.
- Navigation and DownMenu are separate systems. Do not implement navigation as a sheet.

WORLD CLOCK AND EARTH GLOBE
- Implement three user-selected modes: globe only, list only, globe + list.
- Globe renderer must be a real spherical rendering path in the native app, with drag rotation, pinch zoom, city hit testing/markers, selected-city state, date/time scrubber and day/night illumination derived from the current instant and solar direction.
- Keep the sphere 1:1 and bounded by `min(maxSphereSize, availableWidth, availableHeight)`. The viewport clips all render layers and overlays; the sphere, labels and markers must never overflow the app window or overlap system bars/navigation.
- On compact portrait, use a globe hero and a horizontal saved-city strip beneath it. In short landscape, shrink the globe to available height before changing the layout. On expanded windows, a side-by-side globe/list is allowed only when the sphere retains a readable diameter.
- City details: city, country, IANA ZoneId, local time/date, dynamic UTC offset, offset from home city, favorite and set-as-home actions.
- Do not invent timezone boundary polygons. Include them only with verified current licensed geographical data.
- Provide a deterministic labelled 2D fallback for devices without the GPU path. The UI must state which renderer is actually active. Never label a 2D fallback as full 3D/WebGL.

CLOCK PRESENTATION
- Global default and local overrides for section, city and widget: Digital, Analog, Hybrid.
- Digital: 12/24-hour, optional AM/PM, date and seconds.
- Analog: face, hour/minute hands, optional seconds, classic/minimal dial, smooth or stepped second-hand motion.
- Hybrid: analog face plus readable digital companion.
- Analog-only must not duplicate the digital display as the primary content.
- Preserve IANA timezone correctness and locale formatting. Reduce Motion disables continuous sweep/morph animations.

ALARMS
- Typed Alarm entity: stable ID, local time, optional label, weekday repeat, enabled state, sound URI/selection, volume, fade-in, vibration, Snooze interval, auto-stop interval and optional Daylight Wake association.
- Screen: vertical reference-matched AlarmCard grid. Active/inactive cards must retain color and typography roles in all palettes; no generic stock list.
- Create/edit in DownMenu with validation and explicit save/cancel. Nested sound, repeat, Snooze and auto-stop choices must preserve the live AlarmDraft. Editing must not change enabled state unless the user explicitly toggles it.
- Context menu actions: edit, duplicate if included, delete with confirmation. Card switch toggles only the selected alarm.
- Native runtime phase uses supported Android alarm scheduling/notification pathways and permissions. Demo ringing UI is not proof of system alarm delivery.

TIMERS
- Multiple independent timers with name, total duration, absolute completion instant, remaining time and running/paused/finished states.
- Start/pause/reset/stop; common presets; editor; completion surface with repeat/dismiss; optional local history.
- Use a time source/deadline that survives UI recreation/process lifecycle; don't decrement solely by UI frame/tick count.
- Completion and notification delivery must be idempotent and avoid duplicate events.

STOPWATCH
- Large TimeDisplay and distinct Start/Pause/Reset/Lap/Save controls.
- Lap/split history with interval, cumulative time, delta, best/worst indicators.
- Use a monotonic time source for elapsed duration, not wall-clock deltas.

DAYLIGHT WAKE-UP / SLEEP HISTORY — PRESERVE THE REFERENCE MODEL
The exact Python model 0.3.1 is the mathematical source of truth. Do not substitute a new formula, generic sleep-cycle timer, fatigue percentage or model invented from UI expectations.

- `daylight_wakeup_model.py` models sky/window/glazing/horizon/room/bed/eye light transfer and a photopic eye illuminance profile. It does not automatically convert photopic lux to melanopic EDI.
- `wake_optimizer.py` uses uncertain sleep onset, exact exponential Process S, optional anchored five-harmonic Process C, variable-duration lognormal NREM–REM renewal, optional PSG stage probability/N3 penalty, sleep adequacy, measured melanopic EDI coverage threshold, candidate ranking/quantiles/status.
- Process C remains disabled without a valid biological phase anchor; do not infer circadian phase from wall-clock time or sunrise.
- Do not use fixed 90-minute sleep cycles. Do not label consumer wearable stage data as PSG. Closed-eye and open-eye light profiles are distinct.
- Preserve exact statuses: `provisional_not_personalized`, `partially_personalized`, `high_personalization_requires_external_validation`. The last status is not clinical validation and not a direct brain-readiness measure.
- Candidate score is relative ranking, not probability. q05/q95 do not cover all model, parameter and source uncertainty.
- First create typed JSON input/output fixtures from Python 0.3.1 with deterministic seed and documented numeric tolerance. Port all formula/data paths faithfully to Kotlin, then compare every output in a parity suite. Do not claim parity until the full fixture suite passes.
- UI shows active model components, input provenance, coverage and missing requirements. It must never imply personalization when required inputs are absent.
- Sleep History labels every synthetic/mock record. No health/wearable/PSG source is connected without explicit owner-selected provider and permission.

SETTINGS
Provide independent destinations for Appearance, Navigation, Connectivity, General Clock, Alarms, Timers/Stopwatch, Locations, Calendar, Home Assistant, Widgets, Privacy/Data, About/Licenses.
- Appearance: six palettes, light/dark/system/scheduled, Dynamic Color, custom accent, global/local clock style, dial, time size, type scale, density, card size, surface opacity, shared radius, motion/haptic controls with live preview.
- Navigation: shown/hidden sections, order, bottom/rail placement, labels and quick actions.
- Connectivity: app-level network/offline status, per-source switches, status/last sync/retry/history/mobile-data saver. Never claim to switch Android system Wi-Fi/mobile radio.
- General Clock: 12/24h, seconds/date, timezone, first weekday/date format/locale.
- Alarms and timers: sound, volume/fade, vibration, Snooze, auto-stop and notification behavior.
- Locations: permission-based current location only after explicit permission, manual coordinates, saved cities, home zone and privacy choices.
- Calendar: Android Calendar Provider access only after explicit permission and account/calendar selection.
- Home Assistant: user opt-in; URL/auth/devices/sensors/controls; secure credential storage; never hard-code/log tokens.
- Widgets: gallery, instance size, style, theme, transparency, displayed fields and permitted quick actions.
- Privacy: local export/import/delete history, permissions, Keystore protection, diagnostic export. Make no fake claims that an external system setting was changed.

ANDROID HOME SCREEN WIDGETS
Five families: World Clock, Alarm, Timer, Stopwatch, Daylight Wake-up. Each must have small/medium/large variants, per-instance settings, Digital/Analog/Hybrid where relevant, palette/transparency, chosen fields and correct tap actions. Choose Glance only as compatible with the target SDK/dependency constraints; otherwise use Android AppWidget APIs. The widget stores absolute target/completion instants and respects OS update limits. Do not promise second-by-second background refresh; describe stale display/update behavior accurately.

NOTIFICATIONS
Categories: alarms, Daylight Wake-up, weather, calendar, Home Assistant, sync, permissions, system warnings. Read/unread, filters, clear and deep links. Keep app event history distinct from Android system-delivery facts.

ADAPTIVE, ACCESSIBILITY AND MOTION
- Use live app-window classes, height constraints and folding features rather than phone/tablet labels. Follow ADAPTIVE_LAYOUTS.md target classes: Compact <600, Medium 600–839, Expanded 840–1199, Large 1200–1599, XL ≥1600 dp; adapt to current API definitions rather than hardcoding device types.
- Keep alarm card geometry and typography within constraints; reduce globe diameter by available width/height; clip renderers.
- Preserve state across rotation, resize, split-screen and fold posture. Respect hinges/occlusion.
- Minimum touch target 48 dp; TalkBack and semantic selected/checked descriptions; keyboard/D-pad; focus restoration; 1.3×/1.5× font scaling; accessible localized time labels.
- Contrast/status cannot rely only on color. Reduce Motion suppresses large translations, spring overshoot and continuous animation.

LOCAL DATA, SECURITY AND PRIVACY
- Use synthetic data only in the visual phase. No credentials, API tokens, private calendar data, precise location or health data in sample code or logs.
- Ask permission/consent at the feature boundary, with denial/revocation states.
- Store secrets only in platform-supported secure storage. Keep local records exportable/deletable where product contract requires.
- Connectivity controls app sources only, never system radios. No root/hidden APIs.

ARCHITECTURE
Implement small, strongly typed feature modules. Suggested conceptual layers:
- `app`: shell/navigation/adaptive window state.
- `design`: tokens/theme/shapes/typography/motion/reusable controls.
- `feature`: worldclock, alarms, timers, stopwatch, daylightwake, sleephistory, notifications, settings, widgets.
- `domain`: time, alarm, timer, wakeup, city/location models and use cases.
- `data`: repositories, Room/local persistence, DataStore preferences, integration adapters.
- `platform`: alarm delivery, notifications/audio, widgets, permissions/location.
Use ViewModels/state holders and immutable UiState, Kotlin coroutines/Flow, stable IDs and typed events. No `Any`, forced nulls or loose maps to hide missing contracts. Composable functions render/dispatch; domain logic is in tested use cases.

IMPLEMENTATION PHASES — DO NOT BUNDLE ALL WORK INTO ONE UNREVIEWABLE CHANGE
Phase 01: full native visual shell and every screen using synthetic repositories; separate components; exact design canon; mock interaction states. No external data or model port.
Phase 02: timezone-aware clocks, alarms, timers, stopwatch and supported Android delivery/notification lifecycle.
Phase 03: faithful Kotlin Daylight Wake-up port with Python fixtures and full parity validation.
Phase 04: home widgets, calendar/location/weather/Home Assistant opt-in integrations and secure storage.
Phase 05: adaptive/accessibility/privacy/lifecycle/reliability/visual QA and release-readiness review.
Stop at the end of each phase. Report result, changed files, validation, blockers and explicit NOT_VERIFIED items. Do not begin a later phase until the prior phase is reviewed and owner-approved.

VALIDATION
- Unit tests for domain/time-zone/DST/alarm/timer/stopwatch/wake model, Room/DataStore, reducers, repositories and widget state.
- Compose UI tests for all component interactions, navigation and DownMenu nested form retention.
- Test real screenshots at 320–430 compact, medium/foldable open/closed, expanded tablet, large/XL, landscape and split-screen; include all palette/theme and font-scale states.
- Inspect actual screenshots for font match, clipping, card proportions, globe viewport containment, insets, touch targets, contrast and text density.
- Test globe rotation/zoom/city hit test/time scrub/day-night and labelled fallback on actual hardware.
- DownMenu: detents, drag, nested back, system Back, IME, resize, focus restore, TalkBack, keyboard/D-pad.
- Timers after process recreation/device sleep; stopwatch monotonic behavior; alarms across DST/timezone changes and permission denial.
- Model parity against exact Python 0.3.1 fixtures, seed and tolerances. A compile or screenshot preview is not a runtime PASS.
- Report exact commands, exit codes, test counts and screenshots. Any not-run test is `NOT_VERIFIED`, not PASS.

CHANGE CONTROL
Preserve unrelated user files and existing local changes. Do not commit/push/merge/tag/release/deploy without explicit project-specific authorization. Do not run resource-intensive Gradle/build/test/emulator operations without explicit owner GO. Do not claim implementation, permission, API capability, model parity, renderer support or visual acceptance without evidence.
```

---

## Execution boundary

This is a complete implementation specification, not permission to start all phases at once. The visual baseline and canon remain candidates until reviewed by the owner. The environment/runtime policy is supplied by the active Build Android system instructions and is intentionally not duplicated here.
