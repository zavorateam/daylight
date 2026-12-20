# Daylight — durable engineering context

Updated: 2026-12-20
Repository: `zavorateam/daylight`
Current integration branch: `main`
Published baseline before current follow-up: `049f6dde05586b2897c8061c9e6d6109aa0684ca`

`TASK.md` is the sole task register. This file records stable architecture, data contracts, verified boundaries and release gates. Do not store private device identifiers, local filesystem paths, network endpoints, credentials, Home Assistant entity IDs or conversation/session identifiers here.

## Product and model boundaries

- Daylight is a native Android time and daylight-aware wake-up application built with Kotlin, Jetpack Compose, Material 3 and Room.
- The product includes world clocks, alarms, timers, stopwatch, wake-up configuration/history, notifications and five Android widget families.
- Curated world-clock cities carry verified geographic coordinates. Additional system IANA zones are timezone-only entries with `lat=0`, `lon=0` and `hasVerifiedCoordinates=false`; `GlobeRenderer` filters them from map pins. Never infer geography from a timezone ID or UTC offset.
- `WakeOptimizer` 0.3.1 is the sleep/alarm optimizer. Its current production call path does not consume CIE daylight samples, legacy Health Connect rows or Home Assistant `/api/states` as temporal sleep history.
- `DaylightCieModel` is a separate room-daylight model. It uses CIE skies, NOAA solar position, caller-supplied skyline and room/window/bed geometry. Its output is photopic eye-plane lux. It is not melanopic EDI and must not be passed to the optimizer without a supported spectral/DER and timestamped exposure contract.
- The CIE reference requires timestamped DHI illuminance in lux, or irradiance plus explicitly justified luminous efficacy. Open-Meteo hourly radiation is W/m² over preceding-hour intervals; it is not instantaneous DHI lux. No efficacy or photometric conversion may be invented.
- **Health Connect status:** runtime integration is deferred/disabled in current app builds. No Health Connect SDK, client, provider, permission launcher, manifest permission/query, Settings control or import/auto-refresh path is shipped. Legacy Room v8 tables and persistence-only models remain solely to preserve records imported by older builds; they are not refreshed, shown as a live provider or sent to the optimizer. Do not delete those rows/tables without an owner-approved data migration.

## Provider contracts

- **Location:** explicit opt-in and runtime permission; bounded foreground refresh; current fixes preferred; cached fixes older than six hours are rejected. No background-location permission or periodic background worker is intended.
- **Weather:** Open-Meteo HTTPS only; explicit source opt-in, confirmed observer coordinates, online mode and Data Saver gate. All redirects are blocked (both HTTPS downgrade and same-scheme redirects). Preserve requested coordinates, returned model-grid coordinates, source, timestamps and W/m² units. Free API use is non-commercial; data attribution is CC BY 4.0. Commercial distribution requires an owner-approved paid plan/terms decision.
- **Calendar:** explicit opt-in and runtime permission; bounded calendar/event scan; `CancellationSignal` is propagated into both `ContentResolver` queries; cancellation and permission revocation must not be converted into successful empty data.
- **Home Assistant:** explicit opt-in and stored credential. Both HTTP and HTTPS URLs are accepted. HTTPS is preferred; whenever the configured URL uses HTTP, Settings displays a clear warning that the bearer token and commands are not encrypted in transit and can be observed or modified on the network. DNS is resolved once per call and the exact returned answer set is passed unchanged to OkHttp. Redirects remain disabled for both HTTP and HTTPS so bearer credentials are never forwarded to an unvalidated redirect target. Response sizes are bounded, calls are cancellable and credentials are never logged. **Platform caveat:** Android's network-security cleartext permission is app-wide because HA hostnames are arbitrary user input; the in-tree call paths use HTTP only for HA, while Weather and other fixed-provider endpoints remain HTTPS, and Open-Meteo has an explicit cleartext-denied domain policy. `/api/states` is a current inventory/snapshot, not historical sleep time-series. Sleep-signal classification must reject illuminance/lux as sleep stage/segment and prevent wake-light actuator collisions.
- **Health Connect:** deferred, not an active provider in current builds. No client SDK, provider, permissions, user controls or import path is shipped. Old schema/data structures are retained only for safe compatibility with existing Room v8 databases; there is no automatic refresh and no optimizer input.

## Persistence and data safety

- Room schema is version 8. Migration 7→8 adds `legacyDemoPolicyVersion` with default `0`.
- Configuration initialization and preference writes are transactional. Concurrent initialization must serialize; preference writes must preserve the policy marker.
- Exact ID/value fingerprints do not prove legacy-demo ownership. Automatic deletion of existing rows by fingerprint is prohibited. Ambiguous legacy candidates are preserved for explicit user review/removal. Fresh installs must not seed user-owned alarms, timers, history, cities or notifications.
- Destructive downgrade fallback is prohibited. Upgrade migrations must preserve user rows and pass integrity/foreign-key checks.
- Credentials are AES-GCM encrypted with Android Keystore. Reads fail closed and do not mutate ciphertext. Explicit clear is the recovery path for unreadable stored envelopes. `daylight_secure_creds.xml` is excluded from legacy backup, cloud backup and device transfer because its Keystore key is device-bound.
- Legacy Health Connect-derived rows from older builds remain in the Room v8 database and follow the app's general backup policy. The runtime integration is disabled, but the owner still needs to decide whether retained legacy health-derived data should remain in backup or be isolated/excluded in a separately approved migration.

## UI and interaction contracts

- Every visible action must have a real effect, a truthful disabled/loading/error state and persistence where appropriate. Avoid implicit defaults that silently alter user input. Timer creation has a ViewModel-level in-flight guard held through Room persistence and rolls back optimistic state on scheduling/persistence failure; pending alarm enables are saved across one in-flight notification permission request; timer/sleep/history destructive actions require explicit confirmation. Stopwatch Save remains removed per owner request. Clear History explicitly means notification records and completed timer history; sleep sessions and alarms are retained. Timer actions and sleep deletion announce the affected item; palette selection and sliders expose semantics; navigation explains the two-visible-section minimum. Globe pins still have the accessible list-mode alternative; manual TalkBack/keyboard QA remains open.
- Interactive targets should meet 48dp minimums, expose TalkBack role/state/description, and remain usable with keyboard/focus navigation and large text.
- Widget snapshots must update when widget-relevant alarms, timers, stopwatch, wake recommendation, saved cities or widget configuration changes. Running timer/stopwatch widgets should use persisted monotonic deadlines/bases rather than stale countdown snapshots.
- Provisional model defaults are not measured location/geometry. They must be labeled and must not silently authorize weather acquisition.

## Validation baseline and current limitations

- Current follow-up validation (2026-12-20): `:app:testDebugUnitTest` passed **145 tests / 20 suites**, 0 failures/errors/skips. `:app:compileDebugAndroidTestKotlin` and `:app:assembleDebug` succeeded. Physical Android 15/API 35 instrumentation passed **27/27 tests**, 0 failures/errors/skips. The pre-run Room v8 database, widget preferences and profile marker were restored and verified: `user_version=8`, `integrity_check=ok`, no FK violations; app relaunched. `:app:assembleRelease`, `:app:bundleRelease`, `:app:lintVitalRelease` succeeded. Release runtime dependencies contain no `androidx.health.connect`; merged manifest contains no Health Connect permissions/provider query. Release APK signature verified with Android `apksig` (v2, no errors/warnings); AAB signature verified with `jarsigner` (exit 0, ephemeral self-signed certificate/no timestamp warnings). YAML structural check, XML and `git diff --check` passed.
- Current artifacts (2026-12-20): debug APK SHA-256 `818f194a7f4945973a5d8cae0b35b0ad8391bad9e324e40327e439a54e2f4aed`; release APK SHA-256 `164f1481a1c012c36f878003fe73589fd446f0583eaa5ce0643ebe17325a65c4`; release AAB SHA-256 `287d734c5254012937900a34e9e263caca3ed5a342a8697cf800d692db91ed07`.
- Physical Android 15/API 35 migration was verified from a preserved Room v7 snapshot: installed app upgraded to `user_version=8`, `integrity_check=ok`, no foreign-key violations, `legacyDemoPolicyVersion=1`; serialized row hashes for `alarms` and `saved_cities` were unchanged. Never publish the snapshot or its contents.
- The latest instrumentation runner uninstalled the target app. Prime reinstalled the current debug APK, restored the pre-run Room v8 database, widget preferences and profile marker snapshot, verified `user_version=8`, `integrity_check=ok` and no foreign-key violations, then launched the app. The five widget providers are registered, but `dumpsys appwidget` shows no active Daylight launcher widget instances. Current runtime grants are denied for POST_NOTIFICATIONS, READ_CALENDAR and ACCESS_COARSE_LOCATION; Health Connect permissions/provider are no longer declared or requested. Exact-alarm AppOps has no explicit operation recorded. These permissions were not silently re-granted. HA credentials and entity bindings remain absent and require owner re-entry/selection.
- HA credentials/entity selections were not recoverable from the Room snapshot; the owner must re-enter the token and select entities before live HA acceptance.
- Design canon and AI Studio master prompt remain `CANDIDATE — OWNER REVIEW REQUIRED`. Several canonical design/spec artifacts were not present in the repository and must not be silently substituted.

## Release gates requiring owner decisions

- Choose and add the source-code license; no `LICENSE` file is currently declared.
- Decide whether distribution is non-commercial or obtain the appropriate Open-Meteo commercial plan/terms.
- Decide the backup policy for retained legacy Health Connect-derived Room records; the runtime integration is disabled.
- Confirm the production package identity. Current Gradle values are AI Studio-generated (`applicationId=com.aistudio.daylightclock.vkmpzq`, `namespace=com.example`); do not change these without owner approval because package identity affects installation and migration.
- Supply/approve the production upload-signing key. An ephemeral CI key is not a production signing identity.
- Approve the design canon and provide any missing canonical UX/product specifications before claiming final design sign-off.

## Non-negotiable data semantics

- Photopic lux is not melanopic EDI.
- Health Connect stages/metrics are not PSG.
- Sleep confidence is not a sleep stage.
- Bed entry, sleep onset, last activity, wake time and presence are distinct events; do not fabricate missing event times.
- Reference room/window/bed/location defaults are provisional parameters, not measurements.
- Every imported observation retains source identity, time range, units/scale and data-origin provenance.
