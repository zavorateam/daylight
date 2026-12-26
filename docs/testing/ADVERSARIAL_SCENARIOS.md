# Adversarial and nonstandard scenario matrix

This matrix defines the release test surface beyond nominal UI flows. A source test is not accepted until it runs successfully in GitHub CI on the exact candidate SHA. Emulator tests do not replace physical-device checks for hardware-dependent behavior.

Status meanings:

- **Implemented — CI pending:** a test source exists, but the current owner-directed candidate has not run in GitHub Actions.
- **CI required:** add or extend an automated test before release acceptance.
- **Emulator required:** execute in the API 36 GitHub Actions emulator.
- **Device required:** a physical Android device is needed; no local debugger is used.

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
| Alarm delivery | Room alarm read throws, SQLite reports busy/locked, or the database is corrupt | Delivery fails closed without trusting Intent extras; a durable occurrence-specific failure record and user-visible notice are produced; a successful retry clears only the matching occurrence's failure | Implemented — CI pending |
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
| Keystore | Locked device, invalidated key, authentication failure, bad GCM tag | No plaintext fallback; encrypted data remains protected; error is recoverable | CI required |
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
| Security | Secret in current tree or any reachable Git history | Gitleaks fails the security gate; no secret is allowlisted without review/rotation | Implemented — CI pending |
| Security | Vulnerable dependency or suspicious license metadata | OSV/Trivy reports are retained; configured vulnerability gates fail | Implemented — CI pending |

## Release acceptance rule

Every row marked **Implemented — CI pending** must pass on the exact candidate SHA. Every **CI required** row must either receive an automated regression test or be explicitly documented as an accepted residual risk by the owner. **Emulator required** rows must pass the CI emulator job. **Device required** scenarios must remain disclosed as unverified until physical-device evidence exists; they must not be inferred from Robolectric or emulator results.
