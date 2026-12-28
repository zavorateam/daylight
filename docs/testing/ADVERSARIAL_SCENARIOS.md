# Adversarial and nonstandard scenario matrix

This matrix defines the release test surface beyond nominal UI flows. A source test is not accepted until it runs successfully in GitHub CI on the exact candidate SHA. Emulator tests do not replace physical-device checks for hardware-dependent behavior.

Status meanings:

- **Implemented — CI pending:** a test source exists, but the current owner-directed candidate has not run in GitHub Actions.
- **CI required:** add or extend an automated test before release acceptance.
- **Emulator required:** execute in the API 36 GitHub Actions emulator.
- **Device required:** a physical Android device is needed; no local debugger is used.
- **CI PASS — candidate SHA:** the stated source tests and relevant GitHub Actions checks passed on the exact candidate commit; post-merge workflows may still be running.
- **Partial — CI PASS:** the implemented slice passed on the exact candidate, but one or more explicit acceptance scenarios remain unverified.

| Area | Adversarial scenario | Required invariant | Status |
|---|---|---|---|
| Alarm arbitration | Two different alarms claim simultaneously | Exactly one FIRST-WINS owner; loser cannot ring, post notification or start playback | Implemented — CI pending |
| Alarm arbitration | Duplicate delivery of the same alarm/generation | Idempotent claim; no duplicate player or notification | Implemented — CI pending |
| Alarm arbitration | Stale Stop/Snooze/AutoStop intent after a new generation claims | Old token cannot clear new owner, cancel new timeout or remove shared notification | Implemented — CI pending |
| Alarm arbitration | Snooze scheduling fails or preference commit fails | Current RINGING owner and timeout remain intact; speculative snooze is cancelled | CI required |
| Alarm arbitration | SharedPreferences reload with changed BOOT_COUNT while SNOOZED | Persisted Snooze deadline is preserved; stale generation is rejected; exact deadline can resume | Implemented — CI pending (not a real process kill/reboot test) |
| Alarm arbitration | Actual process death/reboot while RINGING or SNOOZED | Old RINGING does not resurrect; valid persisted Snooze is reconciled exactly once | Emulator required |
| Alarm arbitration | Normal alarm reschedule while RINGING | Existing generation's auto-stop PendingIntent remains present | Implemented — CI pending |
| Alarm arbitration | Room write or notification publication throws after a successful claim | A finite auto-stop remains armed; no permanent owner or unbounded audio | CI required |
| Alarm delivery | Room alarm read throws, SQLite reports busy/locked, or the database is corrupt | Delivery fails closed without trusting Intent extras; a durable occurrence-specific failure record and user-visible notice are produced; a successful retry clears only the matching occurrence's failure | CI PASS — run #87, candidate `40e9f67`: AlarmReceiverIntegrationRobolectricTest 8/8; API 36 instrumentation PASS |
| Alarm/FGS | Foreground-service start denied or throws | Bounded fallback only; no stale generation can start audio | CI required |
| Alarm/FGS | Service destroyed while a newer owner claims | Old `onDestroy` cannot stop new playback or cancel its notification | Implemented — CI pending |
| Alarm/FGS | MediaPlayer delayed error arrives after owner changes | Error callback cannot vibrate or mutate the new owner's state | Implemented — CI pending |
| Time | Wall clock jumps forward/backward during ring or Snooze | Monotonic auto-stop duration remains bounded; RTC alarm is rebased from exact persisted deadline | CI required |
| Time | DST gap/overlap, midnight, leap day, year boundary, timezone change | No duplicate/missing daily occurrence; local wall time is interpreted deterministically | CI required |
| Time/solar | Polar day/night, observer at ±90°, antimeridian and solar horizon threshold | Stable observer-centered geometry and correct apparent-horizon transitions | Existing source tests — CI pending |
| Sleep observation | Legacy persisted `useLastActivityObservation=true` without a new explicit confirmation | Observation is inactive until the user confirms the value in this process | Implemented — CI pending |
| Sleep observation | Cancel first-use confirmation or change the offset after confirming | Cancel does not activate; editing invalidates confirmation | Implemented — CI pending |
| Sleep log | Save with zero, one or two of three confirmations | Save remains disabled until all required observations are explicitly confirmed | Implemented — CI pending |
| Room/storage | Migration from every supported schema version | Schema/data preserved; no destructive fallback or forbidden version bump | CI required |
| Room/storage | Disk full, database locked, transaction rollback, commit false | UI/state does not report durable success; retry/rollback semantics are deterministic | CI required |
| Room/storage | Malformed, truncated or trailing-byte globe binary | Loader rejects malformed resource and never reads partial/trailing data as valid | Implemented — CI pending |
| Network | Offline, DNS failure, TLS failure, redirect loop, timeout, cancellation | No crash or stale UI; resources close; cancellation is propagated | CI required |
| Network | Oversized/chunked body, malformed JSON, missing fields, HTTP 429/5xx | Bounded memory/time; validated fallback; no unbounded retry | CI required |
| Keystore | Locked device, invalidated key, authentication failure, bad GCM tag | No plaintext fallback; encrypted data remains protected; error is recoverable | Partial — CI PASS: SecureCredentialStoreFailureRobolectricTest 5/5; class coverage remains incomplete (74.7% lines / 64.8% branches) |
| Widgets | Resize, delete, reconfigure, duplicate update, stale update after process recreation | Widget state is instance-scoped and last valid update wins deterministically | Emulator required |
| Widgets | Launcher/provider unavailable or update throws | App remains usable; retry is bounded; no stale persisted widget context | CI required |
| OpenGL | Context loss, surface recreation, pause/resume, shader compile failure, incomplete FBO | Renderer releases/recreates resources safely and falls back without crashing | Emulator required |
| OpenGL | Multiple surfaces or background GL callbacks after disposal | No use-after-release, stale callback or cross-context resource access | CI required |
| UI/accessibility | RTL, large font scale, TalkBack, keyboard/focus, gesture navigation, narrow/expanded window | No clipped critical actions; 48dp targets; deterministic focus/back behavior | Emulator required |
| Notifications/FSI | Permission denied, full-screen intent disabled, notification channel muted | User receives truthful status and safe fallback; no false claim that FSI is available | Emulator required |
| Release identity | APK/AAB package, version, SDK or signer differs from owner target | Release fails closed before publication | Implemented — CI pending |
| Release identity | Missing key, malformed JKS, wrong alias/password, APK/AAB signer mismatch | No artifact is published; no ephemeral key can be mistaken for production | Implemented — CI pending |
| Release workflow | Tag is not exactly current `main`, tag is altered, or workflow is manually dispatched on tag | Production signing/publication does not run | Implemented — CI pending |
| Security | Fork/Dependabot PR token is read-only | CodeQL analyzes without attempting privileged SARIF upload | Implemented — CI pending |
| Security | Secret in current tree or any reachable Git history | Gitleaks fails the security gate; no secret is allowlisted without review/rotation | CI PASS — run #87 Security Scans on candidate `40e9f67` |
| Security | Vulnerable dependency or suspicious license metadata | OSV/Trivy reports are retained; configured vulnerability gates fail | Partial — CI PASS for configured run #87 scans; 57 default-branch Dependabot alerts and full Gradle plugin/test graph reconciliation remain open under Issue #36 |

| Alarm state | Malformed/wrong-typed active-alarm preferences at boot or time change | Invalid snapshots cannot become ringing owners; unrelated alarm/timer restoration continues | CI PASS — run #87: ActiveAlarmStateStoreRecoveryRobolectricTest 12/12 and TimerSystemTimeReceiverRobolectricTest 7/7 |
| Timer delivery | Exact scheduling rejected, inexact fallback rejected, PendingIntent cancellation fails, or AlarmManager is missing | Typed failure reaches callers; speculative/stale intents are invalidated; timer state is recoverable and never falsely remains running | CI PASS — run #87: AlarmSchedulerRobolectricTest 19/19; TimerSystemTimeReceiverRobolectricTest 7/7 |
| Timer completion | Duplicate completion, concurrent completion claims, or same-millisecond IDs | One durable completion per timer deadline; history and in-app notification IDs do not collide | Partial — CI PASS for atomic claim, duplicate and collision tests in run #87; cross-receiver race and process-recreation acceptance remain required under Issue #32 |
| Timer recovery | Timer expires while the app process is absent or notifications are unavailable | Exactly-once history/in-app notification; one immediate OS-notification attempt only when permission/channel allow; no retroactive OS notification | CI PASS — run #87 TimerRecoveryRobolectricTest 6/6, including denied permission, missing channel and duplicate delivery |
| Backup | Legacy Auto Backup, cloud backup, or device-to-device transfer | Neither encrypted device-bound credentials nor the Room database containing retained legacy Health Connect rows are transferred | CI PASS — run #87 BackupPolicyTest 2/2; whole database exclusion also means alarms/timers/history/Room preferences are not restored |
| OTA update lifecycle | First launch, repeated scheduling, duplicate release notification, install pending, package replacement and malformed installation markers | Checks are bounded/idempotent; user opt-out affects notifications only; installed marker is consumed once; pending APK is preserved | CI PASS — run #87 Unit/Robolectric suite; actual PackageInstaller, Play and persistent production signer remain device/release requirements under Issue #22 |
| Notification and credential failure | Null/throwing notification provider, permission/channel query failure, invalidated/missing Keystore key, corrupt ciphertext or failed preference commit | Fail closed without plaintext fallback or false delivery success; uncovered branches are explicitly tracked | Partial — CI PASS: TimerNotificationFailureRobolectricTest 7/7 and SecureCredentialStoreFailureRobolectricTest 5/5; uncovered branches remain under Issue #34 |

## Release acceptance rule

Every row marked **Implemented — CI pending** must pass on the exact candidate SHA. Every **CI required** row must either receive an automated regression test or be explicitly documented as an accepted residual risk by the owner. **Emulator required** rows must pass the CI emulator job. **Device required** scenarios must remain disclosed as unverified until physical-device evidence exists; they must not be inferred from Robolectric or emulator results.
