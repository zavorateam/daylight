#!/usr/bin/env python3
"""Circadian-aware wake-up optimizer.

This is a transparent research model, not a medical device or a sleep-stage
classifier. It combines:
  * sleep-onset uncertainty inferred from bed-entry and last-activity times;
  * the Borbely two-process homeostat (Process S) with exact exponential steps;
  * an optional five-harmonic circadian performance waveform (Process C);
  * a variable-duration, log-normal renewal model of NREM/REM cycle boundaries;
  * optional PSG-derived stage probabilities for estimating N3-at-wake risk;
  * optional measured melanopic EDI as an environmental covariate.

All timestamps must be timezone-aware ISO-8601 values. POSIX timestamps are
reported with fractional seconds. A POSIX timestamp cannot represent a leap
second as a distinct 23:59:60 instant.

No fixed 90-minute sleep cycle is used. Population cycle statistics are only a
weak fallback prior; personal PSG cycle observations are preferred.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import random
import statistics
import sys
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Iterable, Sequence
from zoneinfo import ZoneInfo

VERSION = "0.3.1"


class ModelInputError(ValueError):
    """Raised when an input is ambiguous or physically invalid."""


def parse_dt(value: str | None, *, field: str = "timestamp") -> datetime | None:
    if value is None or not str(value).strip():
        return None
    raw = str(value).strip()
    if raw.endswith("Z"):
        raw = raw[:-1] + "+00:00"
    try:
        dt = datetime.fromisoformat(raw)
    except ValueError as exc:
        raise ModelInputError(f"Invalid {field}: {value!r}; expected ISO-8601") from exc
    if dt.tzinfo is None or dt.utcoffset() is None:
        raise ModelInputError(
            f"{field} must include UTC offset or Z; naive local times are rejected"
        )
    return dt


def dt_to_posix(dt: datetime) -> float:
    return dt.timestamp()


def fmt_dt(dt: datetime, tz_name: str) -> str:
    return dt.astimezone(ZoneInfo(tz_name)).isoformat(timespec="seconds")


def _duration_hours(start: datetime, end: datetime) -> float:
    return (end.astimezone(timezone.utc) - start.astimezone(timezone.utc)).total_seconds() / 3600.0


def _quantile(values: Sequence[float], p: float) -> float:
    if not values:
        raise ModelInputError("Cannot compute quantile of an empty sample")
    xs = sorted(values)
    if len(xs) == 1:
        return xs[0]
    pos = (len(xs) - 1) * p
    lo = int(math.floor(pos))
    hi = int(math.ceil(pos))
    if lo == hi:
        return xs[lo]
    frac = pos - lo
    return xs[lo] * (1.0 - frac) + xs[hi] * frac


def _bounded_normal_samples(
    mean: datetime,
    sd_minutes: float,
    lower: datetime,
    upper: datetime,
    n: int,
    rng: random.Random,
) -> list[datetime]:
    if sd_minutes < 0 or n < 1:
        raise ModelInputError("Sleep-onset SD must be >= 0 and sample count > 0")
    if upper < lower:
        raise ModelInputError("Sleep-onset upper bound precedes lower bound")
    lo_ts = lower.timestamp()
    hi_ts = upper.timestamp()
    mean_ts = mean.timestamp()
    sd_seconds = sd_minutes * 60.0
    if sd_seconds == 0:
        fixed = datetime.fromtimestamp(min(max(mean_ts, lo_ts), hi_ts), tz=timezone.utc)
        return [fixed for _ in range(n)]
    samples: list[datetime] = []
    # Rejection sampling retains the configured normal distribution truncated
    # to the physically valid interval; the deterministic seed is in config.
    max_attempts = max(100, n * 100)
    attempts = 0
    while len(samples) < n and attempts < max_attempts:
        attempts += 1
        value = rng.gauss(mean_ts, sd_seconds)
        if lo_ts <= value <= hi_ts:
            samples.append(datetime.fromtimestamp(value, tz=timezone.utc))
    if len(samples) < n:
        # Extreme truncation: clipped samples are explicit rather than silently
        # changing to an unbounded or different distribution.
        while len(samples) < n:
            value = min(max(rng.gauss(mean_ts, sd_seconds), lo_ts), hi_ts)
            samples.append(datetime.fromtimestamp(value, tz=timezone.utc))
    return samples


@dataclass(frozen=True)
class SleepSession:
    bed_entry_at: datetime
    last_activity_at: datetime | None
    wake_at: datetime | None
    sleep_onset_at: datetime | None
    source: str = "activity_inferred"
    night_id: str = ""


@dataclass(frozen=True)
class SleepOnsetEstimate:
    mean: datetime
    sd_minutes: float
    lower: datetime
    upper: datetime
    source: str
    notes: tuple[str, ...]
    empirical_latency_minutes: tuple[float, ...] = ()


@dataclass(frozen=True)
class CycleDistribution:
    mean_minutes: float
    cv: float
    source: str
    observations: int
    by_cycle_index: dict[int, tuple[float, float, int]]
    empirical_values: tuple[float, ...] = ()
    empirical_by_cycle_index: dict[int, tuple[float, ...]] | None = None
    first_n2_offsets_minutes: tuple[float, ...] = ()

    @staticmethod
    def _log_parameters(mean_minutes: float, cv: float) -> tuple[float, float]:
        sigma2 = math.log1p(cv * cv)
        return math.log(mean_minutes) - 0.5 * sigma2, math.sqrt(sigma2)

    @property
    def log_mu(self) -> float:
        return self._log_parameters(self.mean_minutes, self.cv)[0]

    @property
    def log_sigma(self) -> float:
        return self._log_parameters(self.mean_minutes, self.cv)[1]

    def sample(self, rng: random.Random, cycle_index: int = 1) -> float:
        empirical_index = (self.empirical_by_cycle_index or {}).get(cycle_index, ())
        if empirical_index:
            return rng.choice(empirical_index)
        if self.empirical_values:
            return rng.choice(self.empirical_values)
        mean, cv, _n = self.by_cycle_index.get(cycle_index, (self.mean_minutes, self.cv, 0))
        mu, sigma = self._log_parameters(mean, cv)
        return rng.lognormvariate(mu, sigma)


@dataclass(frozen=True)
class StageProfile:
    probabilities_by_bin: dict[int, dict[str, float]]
    bin_minutes: int
    source: str
    epochs: int
    nights: int
    first_n2_offsets_minutes: tuple[float, ...] = ()


@dataclass(frozen=True)
class CandidateResult:
    local_time: str
    utc_time: str
    unix_posix_s: float
    sleep_duration_median_h: float
    sleep_target_adequacy: float
    probability_min_sleep_met: float
    process_s_mean: float
    process_s_q05: float
    process_s_q95: float
    process_c_alertness: float | None
    cycle_boundary_probability: float | None
    stage_n3_probability: float | None
    prewake_melanopic_edi_mean: float | None
    prewake_melanopic_exposure_lux_hours: float | None
    prewake_light_coverage_fraction: float | None
    light_readiness_score: float | None
    score_mean: float
    score_q05: float
    score_q95: float


def estimate_sleep_onset(
    session: SleepSession,
    config: dict[str, Any],
    empirical_latency_minutes: Sequence[float] = (),
) -> SleepOnsetEstimate:
    """Estimate sleep onset from bed entry + the end of detected activity.

    The inactivity time is not equated with physiological sleep onset. A
    configurable latency distribution follows the first quiet epoch.
    A manually/PSG supplied sleep_onset_at overrides the inference.
    """
    onset_cfg = config["sleep_onset"]
    manual_sd = float(onset_cfg.get("manual_sleep_onset_sd_minutes", 1.0))
    if session.sleep_onset_at is not None:
        onset = session.sleep_onset_at.astimezone(timezone.utc)
        if onset < session.bed_entry_at.astimezone(timezone.utc):
            raise ModelInputError("Observed sleep onset cannot precede bed entry")
        lower = onset - timedelta(minutes=3 * manual_sd)
        upper = onset + timedelta(minutes=3 * manual_sd)
        return SleepOnsetEstimate(
            mean=onset,
            sd_minutes=manual_sd,
            lower=max(lower, session.bed_entry_at.astimezone(timezone.utc)),
            upper=upper,
            source=session.source if session.source else "manual_or_psg",
            notes=("Использовано заданное время засыпания; неопределённость задаётся параметром manual_sleep_onset_sd_minutes.",),
        )

    bed = session.bed_entry_at.astimezone(timezone.utc)
    epoch_min = float(onset_cfg.get("activity_epoch_minutes", 1.0))
    semantics = str(onset_cfg.get("last_activity_semantics", "last_movement"))
    if semantics not in {"last_movement", "first_inactive_epoch"}:
        raise ModelInputError("last_activity_semantics must be last_movement or first_inactive_epoch")

    quiet_start = bed
    notes: list[str] = []
    if session.last_activity_at is not None:
        last_activity = session.last_activity_at.astimezone(timezone.utc)
        if semantics == "last_movement":
            quiet_start = max(bed, last_activity + timedelta(minutes=epoch_min))
        else:
            quiet_start = max(bed, last_activity)
        notes.append("Момент последней активности используется как начало предполагаемого периода покоя, а не как доказанное засыпание.")
    else:
        notes.append("Время последней активности отсутствует; расчёт опирается только на время укладывания и априорную латентность.")

    if empirical_latency_minutes:
        latencies = tuple(float(value) for value in empirical_latency_minutes)
        if any(value < 0 for value in latencies):
            raise ModelInputError("Empirical sleep-onset latency cannot be negative")
        mean_latency = statistics.fmean(latencies)
        sd_latency = statistics.stdev(latencies) if len(latencies) > 1 else 0.0
        lower_latency = min(latencies)
        upper_latency = max(latencies)
        notes.append(
            f"Используется персональный эмпирический bootstrap задержки засыпания по {len(latencies)} парным PSG-наблюдениям."
        )
        return SleepOnsetEstimate(
            mean=quiet_start + timedelta(minutes=mean_latency),
            sd_minutes=sd_latency,
            lower=quiet_start + timedelta(minutes=lower_latency),
            upper=quiet_start + timedelta(minutes=upper_latency),
            source="personal_PSG_empirical_latency_bootstrap",
            notes=tuple(notes),
            empirical_latency_minutes=latencies,
        )

    mean_latency = float(onset_cfg.get("latency_mean_minutes", 10.0))
    sd_latency = float(onset_cfg.get("latency_sd_minutes", 8.0))
    max_latency = float(onset_cfg.get("latency_max_minutes", 60.0))
    if mean_latency < 0 or sd_latency < 0 or max_latency <= 0:
        raise ModelInputError("Invalid sleep-onset latency distribution")
    mean = quiet_start + timedelta(minutes=mean_latency)
    lower = quiet_start
    upper = quiet_start + timedelta(minutes=max_latency)
    notes.append("Засыпание моделируется усечённым нормальным распределением латентности после начала неподвижности; параметры пока не персонализированы.")
    return SleepOnsetEstimate(
        mean=mean,
        sd_minutes=sd_latency,
        lower=lower,
        upper=upper,
        source="bedtime_plus_inactivity_prior",
        notes=tuple(notes),
    )


def fit_sleep_onset_latency(
    history: Sequence[SleepSession],
    config: dict[str, Any],
) -> dict[str, Any]:
    """Fit a personal empirical onset-latency distribution from paired PSG data.

    Each calibration row must contain last_activity_at and a PSG-derived
    sleep_onset_at. The last-activity semantics and epoch width are identical
    to the current-night inference path.
    """
    onset_cfg = config["sleep_onset"]
    accepted = {str(v).upper() for v in onset_cfg.get("accepted_calibration_sources", ["PSG"])}
    min_observations = int(onset_cfg.get("min_personal_observations", 5))
    min_nights = int(onset_cfg.get("min_personal_nights", 3))
    max_latency = float(onset_cfg.get("calibration_max_latency_minutes", 120.0))
    epoch_min = float(onset_cfg.get("activity_epoch_minutes", 1.0))
    semantics = str(onset_cfg.get("last_activity_semantics", "last_movement"))
    if semantics not in {"last_movement", "first_inactive_epoch"}:
        raise ModelInputError("last_activity_semantics must be last_movement or first_inactive_epoch")

    latencies: list[float] = []
    nights: set[str] = set()
    for session in history:
        source = str(session.source).upper()
        if source not in accepted or session.last_activity_at is None or session.sleep_onset_at is None:
            continue
        bed = session.bed_entry_at.astimezone(timezone.utc)
        activity = session.last_activity_at.astimezone(timezone.utc)
        onset = session.sleep_onset_at.astimezone(timezone.utc)
        quiet_start = max(
            bed,
            activity + timedelta(minutes=epoch_min)
            if semantics == "last_movement" else activity,
        )
        latency = (onset - quiet_start).total_seconds() / 60.0
        if 0.0 <= latency <= max_latency:
            latencies.append(latency)
            nights.add(session.night_id or session.bed_entry_at.isoformat())

    if len(latencies) < min_observations or len(nights) < min_nights:
        return {
            "fitted": False,
            "source": "configured_latency_prior",
            "observations": len(latencies),
            "nights": len(nights),
            "required_observations": min_observations,
            "required_nights": min_nights,
            "warning": "Insufficient paired PSG sleep-onset and activity data; configured latency prior remains active.",
        }

    return {
        "fitted": True,
        "source": "personal_PSG_empirical_bootstrap",
        "observations": len(latencies),
        "nights": len(nights),
        "mean_latency_minutes": statistics.fmean(latencies),
        "median_latency_minutes": _quantile(latencies, 0.5),
        "sd_latency_minutes": statistics.stdev(latencies) if len(latencies) > 1 else 0.0,
        "latency_samples_minutes": latencies,
        "warning": "Empirical calibration only; validate against held-out PSG nights before using as a predictive personal model.",
    }


def update_process_s(state: float, duration_hours: float, asleep: bool, tau_wake_h: float, tau_sleep_h: float) -> float:
    """Exact closed-form update of Process S over a constant state interval."""
    if not 0.0 <= state <= 1.0:
        raise ModelInputError("Process S must be in [0, 1]")
    if duration_hours < 0:
        raise ModelInputError("Duration cannot be negative")
    if tau_wake_h <= 0 or tau_sleep_h <= 0:
        raise ModelInputError("Process S time constants must be positive")
    if asleep:
        return state * math.exp(-duration_hours / tau_sleep_h)
    return 1.0 - (1.0 - state) * math.exp(-duration_hours / tau_wake_h)


def process_s_at_time(
    start: datetime,
    end: datetime,
    initial_state: float,
    sleep_intervals: Sequence[tuple[datetime, datetime]],
    tau_wake_h: float,
    tau_sleep_h: float,
) -> float:
    """Integrate Process S exactly over sorted asleep intervals; otherwise awake."""
    if end < start:
        raise ModelInputError("Process S end precedes start")
    intervals = sorted(
        (a.astimezone(timezone.utc), b.astimezone(timezone.utc))
        for a, b in sleep_intervals if b > a
    )
    cursor = start.astimezone(timezone.utc)
    end_utc = end.astimezone(timezone.utc)
    state = initial_state
    for sleep_start, sleep_end in intervals:
        if sleep_end <= cursor or sleep_start >= end_utc:
            continue
        if sleep_start > cursor:
            awake_end = min(sleep_start, end_utc)
            state = update_process_s(state, _duration_hours(cursor, awake_end), False, tau_wake_h, tau_sleep_h)
            cursor = awake_end
        if cursor >= end_utc:
            break
        actual_start = max(cursor, sleep_start)
        actual_end = min(end_utc, sleep_end)
        if actual_end > actual_start:
            state = update_process_s(state, _duration_hours(actual_start, actual_end), True, tau_wake_h, tau_sleep_h)
            cursor = actual_end
    if cursor < end_utc:
        state = update_process_s(state, _duration_hours(cursor, end_utc), False, tau_wake_h, tau_sleep_h)
    return state


def process_c_alertness(at: datetime, circadian_cfg: dict[str, Any]) -> float | None:
    """Five-harmonic circadian waveform normalized to [0, 1].

    `phase_origin_at` is the timestamp at which the oscillator phase is zero.
    It must be obtained from a biological phase marker or an explicitly
    documented personal calibration; it is not inferred from sunrise.
    """
    origin_text = circadian_cfg.get("phase_origin_at")
    if not origin_text:
        return None
    origin = parse_dt(origin_text, field="circadian.phase_origin_at")
    assert origin is not None
    period_h = float(circadian_cfg.get("period_hours", 24.0))
    if period_h <= 0:
        raise ModelInputError("Circadian period_hours must be positive")
    elapsed_h = _duration_hours(origin, at)
    phase = 2.0 * math.pi * elapsed_h / period_h
    coeffs = [float(v) for v in circadian_cfg.get("harmonics", [0.97, 0.22, 0.07, 0.03, 0.001])]
    if not coeffs or any(v < 0 for v in coeffs):
        raise ModelInputError("Circadian harmonics must be non-negative coefficients")
    raw = sum(a * math.sin((i + 1) * phase) for i, a in enumerate(coeffs))
    norm = sum(abs(v) for v in coeffs)
    return 0.5 + 0.5 * raw / norm if norm else 0.5


def fit_cycle_distribution(
    config: dict[str, Any],
    observations_path: Path | None = None,
) -> CycleDistribution:
    """Fit a log-normal cycle-duration distribution from PSG rows when available."""
    if observations_path and observations_path.exists():
        values: list[float] = []
        by_index_raw: dict[int, list[float]] = {}
        first_n2_by_night: dict[str, float] = {}
        methods: set[str] = set()
        with observations_path.open("r", encoding="utf-8-sig", newline="") as handle:
            reader = csv.DictReader(handle)
            for row in reader:
                raw = row.get("duration_minutes", "").strip()
                if not raw:
                    continue
                method = row.get("method", "unknown").strip().upper() or "UNKNOWN"
                methods.add(method)
                night_id = row.get("night_id", "").strip()
                raw_first_n2 = row.get("first_n2_offset_minutes", "").strip()
                if night_id and raw_first_n2:
                    offset = float(raw_first_n2)
                    if 0.0 <= offset <= 180.0:
                        first_n2_by_night[night_id] = offset
                value = float(raw)
                if 30.0 <= value <= 240.0:
                    values.append(value)
                    try:
                        cycle_index = int(row.get("cycle_index", "1") or 1)
                    except ValueError:
                        cycle_index = 1
                    if cycle_index >= 1:
                        by_index_raw.setdefault(cycle_index, []).append(value)
        accepted = set(str(x).upper() for x in config["cycle"].get("accepted_methods", ["PSG"]))
        min_obs = int(config["cycle"].get("min_personal_observations", 5))
        if values and methods and methods.issubset(accepted) and len(values) >= min_obs:
            mean = statistics.fmean(values)
            sd = statistics.stdev(values) if len(values) > 1 else 0.0
            cv = sd / mean if mean else 0.0
            if cv <= 0:
                cv = 0.05
            per_index: dict[int, tuple[float, float, int]] = {}
            min_index_obs = int(config["cycle"].get("min_observations_per_cycle_index", 3))
            for cycle_index, index_values in by_index_raw.items():
                if len(index_values) >= min_index_obs:
                    index_mean = statistics.fmean(index_values)
                    index_sd = statistics.stdev(index_values) if len(index_values) > 1 else 0.0
                    index_cv = index_sd / index_mean if index_mean else cv
                    per_index[cycle_index] = (index_mean, max(index_cv, 0.05), len(index_values))
            empirical_per_index = {
                index: tuple(index_values)
                for index, index_values in by_index_raw.items()
                if len(index_values) >= min_index_obs
            }
            return CycleDistribution(
                mean, cv, "personal_empirical_bootstrap_" + "+".join(sorted(methods)),
                len(values), per_index, tuple(values), empirical_per_index,
                tuple(first_n2_by_night.values())
            )

    cycle_cfg = config["cycle"]
    mean = float(cycle_cfg.get("mean_minutes", 99.5))
    cv = float(cycle_cfg.get("coefficient_of_variation", 0.293))
    if mean <= 0 or cv <= 0:
        raise ModelInputError("Cycle mean and coefficient_of_variation must be positive")
    source = str(cycle_cfg.get("source", "population_prior"))
    if observations_path and observations_path.exists():
        source = "configured_prior_fallback_insufficient_or_unaccepted_observations"
    return CycleDistribution(mean, cv, source, 0, {}, (), {}, ())


def load_sleep_history(path: Path | None, timezone_name: str) -> list[SleepSession]:
    if path is None or not path.exists():
        return []
    sessions: list[SleepSession] = []
    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        required = {"bed_entry_at", "wake_at"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ModelInputError("sleep_history.csv requires bed_entry_at and wake_at columns")
        for idx, row in enumerate(reader, start=2):
            bed = parse_dt(row.get("bed_entry_at"), field=f"sleep_history row {idx} bed_entry_at")
            wake = parse_dt(row.get("wake_at"), field=f"sleep_history row {idx} wake_at")
            if bed is None or wake is None:
                continue
            last_activity = parse_dt(row.get("last_activity_at"), field=f"sleep_history row {idx} last_activity_at")
            onset = parse_dt(row.get("sleep_onset_at"), field=f"sleep_history row {idx} sleep_onset_at")
            if wake <= bed:
                raise ModelInputError(f"sleep_history row {idx}: wake_at must be after bed_entry_at")
            sessions.append(SleepSession(bed, last_activity, wake, onset, row.get("source", "history") or "history", row.get("night_id", f"row-{idx}")))
    return sorted(sessions, key=lambda item: item.bed_entry_at)


def load_stage_profile(
    path: Path | None,
    config: dict[str, Any],
) -> StageProfile | None:
    if path is None or not path.exists():
        return None
    accepted = {str(x).upper() for x in config["stages"].get("accepted_methods", ["PSG"])}
    bin_minutes = int(config["stages"].get("bin_minutes", 5))
    if bin_minutes <= 0:
        raise ModelInputError("Stage-profile bin_minutes must be positive")
    grouped: dict[int, dict[str, int]] = {}
    nights: set[str] = set()
    first_n2_by_night: dict[str, int] = {}
    epochs = 0
    methods: set[str] = set()
    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        required = {"night_id", "minute_from_onset", "stage", "method"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ModelInputError("sleep_stages.csv requires night_id, minute_from_onset, stage, method")
        for row in reader:
            method = row["method"].strip().upper()
            if method not in accepted:
                continue
            stage = row["stage"].strip().upper()
            if stage not in {"W", "N1", "N2", "N3", "REM"}:
                continue
            minute = int(float(row["minute_from_onset"]))
            if minute < 0:
                continue
            night_id = row["night_id"].strip()
            if stage == "N2":
                first_n2_by_night[night_id] = min(
                    minute, first_n2_by_night.get(night_id, minute)
                )
            bucket = (minute // bin_minutes) * bin_minutes
            grouped.setdefault(bucket, {})[stage] = grouped.setdefault(bucket, {}).get(stage, 0) + 1
            nights.add(row["night_id"].strip())
            methods.add(method)
            epochs += 1
    minimum_nights = int(config["stages"].get("minimum_nights", 3))
    if not grouped or len(nights) < minimum_nights:
        return None
    alpha = float(config["stages"].get("dirichlet_alpha", 0.5))
    stage_names = ["W", "N1", "N2", "N3", "REM"]
    probabilities: dict[int, dict[str, float]] = {}
    for bucket, counts in grouped.items():
        total = sum(counts.values()) + alpha * len(stage_names)
        probabilities[bucket] = {
            stage: (counts.get(stage, 0) + alpha) / total for stage in stage_names
        }
    return StageProfile(
        probabilities,
        bin_minutes,
        "+".join(sorted(methods)),
        epochs,
        len(nights),
        tuple(float(value) for value in first_n2_by_night.values()),
    )


def stage_probabilities_at(
    stage_profile: StageProfile | None,
    onset: datetime,
    candidate: datetime,
) -> dict[str, float] | None:
    if stage_profile is None or candidate <= onset:
        return None
    elapsed_min = max(0, int(_duration_hours(onset, candidate) * 60.0))
    bin_min = (elapsed_min // stage_profile.bin_minutes) * stage_profile.bin_minutes
    data = stage_profile.probabilities_by_bin
    if bin_min in data:
        return data[bin_min]
    if not data:
        return None
    nearest = min(data, key=lambda key: abs(key - bin_min))
    return data[nearest]


def _merge_intervals(intervals: Iterable[tuple[datetime, datetime]]) -> list[tuple[datetime, datetime]]:
    ordered = sorted((a.astimezone(timezone.utc), b.astimezone(timezone.utc)) for a, b in intervals if b > a)
    merged: list[tuple[datetime, datetime]] = []
    for start, end in ordered:
        if not merged or start > merged[-1][1]:
            merged.append((start, end))
        else:
            merged[-1] = (merged[-1][0], max(merged[-1][1], end))
    return merged


def historical_process_s_at_bed(
    bed_entry: datetime,
    history: Sequence[SleepSession],
    config: dict[str, Any],
    empirical_latency_minutes: Sequence[float] = (),
) -> tuple[float, list[str]]:
    process_cfg = config["process_s"]
    initial = float(process_cfg.get("initial_state", 0.5))
    tau_w = float(process_cfg.get("tau_wake_hours", 18.2))
    tau_s = float(process_cfg.get("tau_sleep_hours", 4.2))
    notes: list[str] = []
    prior = [session for session in history if session.wake_at and session.bed_entry_at < bed_entry]
    if not prior:
        notes.append("Нет завершённой истории сна: Process S инициализирован значением initial_state из конфигурации.")
        return initial, notes
    intervals: list[tuple[datetime, datetime]] = []
    for session in prior:
        estimate = estimate_sleep_onset(session, config, empirical_latency_minutes)
        onset = estimate.mean
        wake = session.wake_at
        if wake and onset < wake and onset < bed_entry:
            intervals.append((onset, min(wake, bed_entry)))
    start = min(session.bed_entry_at for session in prior).astimezone(timezone.utc)
    target = bed_entry.astimezone(timezone.utc)
    if start >= target:
        notes.append("История сна не покрывает период до текущего укладывания.")
        return initial, notes
    state = process_s_at_time(start, target, initial, _merge_intervals(intervals), tau_w, tau_s)
    history_days = (target - start).total_seconds() / 86400.0
    if history_days < float(process_cfg.get("recommended_history_days", 7.0)):
        notes.append(f"История Process S покрывает только {history_days:.1f} суток; начальное состояние ещё влияет на результат.")
    return state, notes



def load_swa_observations(path: Path | None) -> list[dict[str, Any]]:
    """Load PSG slow-wave-activity observations used to calibrate Process S."""
    if path is None or not path.exists():
        return []
    rows: list[dict[str, Any]] = []
    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        required = {"night_id", "timestamp", "swa", "method"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ModelInputError("swa_observations.csv requires night_id, timestamp, swa, method")
        for row in reader:
            if row["method"].strip().upper() != "PSG":
                continue
            timestamp = parse_dt(row["timestamp"], field="swa_observations.timestamp")
            if timestamp is None:
                continue
            value = float(row["swa"])
            if not math.isfinite(value):
                continue
            rows.append({"night_id": row["night_id"].strip(), "timestamp": timestamp, "swa": value})
    return rows


def _linear_fit_sse(x_values: Sequence[float], y_values: Sequence[float]) -> tuple[float, float, float, float]:
    """Return intercept, slope, SSE and R² for y = intercept + slope*x."""
    if len(x_values) != len(y_values) or len(x_values) < 2:
        raise ModelInputError("At least two paired observations are required for linear fit")
    x_mean = statistics.fmean(x_values)
    y_mean = statistics.fmean(y_values)
    variance = sum((x - x_mean) ** 2 for x in x_values)
    slope = (sum((x - x_mean) * (y - y_mean) for x, y in zip(x_values, y_values)) / variance) if variance > 1e-12 else 0.0
    intercept = y_mean - slope * x_mean
    residuals = [y - (intercept + slope * x) for x, y in zip(x_values, y_values)]
    sse = sum(value * value for value in residuals)
    sst = sum((y - y_mean) ** 2 for y in y_values)
    r_squared = 1.0 - sse / sst if sst > 1e-12 else 0.0
    return intercept, slope, sse, r_squared


def fit_process_s_from_swa(
    history: Sequence[SleepSession],
    observations: Sequence[dict[str, Any]],
    config: dict[str, Any],
) -> dict[str, Any]:
    """Fit Process-S time constants to PSG SWA observations.

    The fit is enabled only when each included PSG observation maps to a
    session with an explicitly supplied PSG sleep-onset time. The linear
    mapping between Process S and SWA is nuisance-fitted at each grid point.
    This is calibration, not independent validation.
    """
    cal_cfg = config.get("calibration", {})
    min_points = int(cal_cfg.get("swa_min_points", 20))
    min_nights = int(cal_cfg.get("swa_min_nights", 5))
    sessions = {s.night_id: s for s in history if s.wake_at and s.sleep_onset_at and "PSG" in s.source.upper()}
    paired = [row for row in observations if row["night_id"] in sessions]
    night_count = len({row["night_id"] for row in paired})
    if len(paired) < min_points or night_count < min_nights:
        return {
            "fitted": False,
            "source": "configured_classic_parameters",
            "observations": len(paired),
            "nights": night_count,
            "reason": f"Need at least {min_points} PSG SWA points across {min_nights} PSG nights with explicit sleep onset and wake times.",
        }

    intervals = []
    for session in sessions.values():
        assert session.wake_at is not None and session.sleep_onset_at is not None
        intervals.append((session.sleep_onset_at, session.wake_at))
    intervals = _merge_intervals(intervals)
    start = min(s.sleep_onset_at for s in sessions.values() if s.sleep_onset_at)
    initial_state = float(config["process_s"].get("initial_state", 0.5))
    timestamps = [row["timestamp"] for row in paired]
    y_values = [float(row["swa"]) for row in paired]

    def grid_values(key: str, default: tuple[float, float, float]) -> list[float]:
        minimum = float(cal_cfg.get(f"{key}_min", default[0]))
        maximum = float(cal_cfg.get(f"{key}_max", default[1]))
        step = float(cal_cfg.get(f"{key}_step", default[2]))
        if step <= 0 or maximum < minimum:
            raise ModelInputError(f"Invalid calibration grid for {key}")
        count = int(math.floor((maximum - minimum) / step + 1e-9))
        return [minimum + i * step for i in range(count + 1)]

    tau_wake_values = grid_values("tau_wake_hours", (10.0, 30.0, 0.5))
    tau_sleep_values = grid_values("tau_sleep_hours", (1.0, 6.0, 0.1))
    best: tuple[float, float, float, float, float, float] | None = None
    for tau_wake in tau_wake_values:
        for tau_sleep in tau_sleep_values:
            x_values = [
                process_s_at_time(start, timestamp, initial_state, intervals, tau_wake, tau_sleep)
                for timestamp in timestamps
            ]
            intercept, slope, sse, r_squared = _linear_fit_sse(x_values, y_values)
            if best is None or sse < best[2]:
                best = (tau_wake, tau_sleep, sse, r_squared, intercept, slope)
    assert best is not None
    tau_wake, tau_sleep, sse, r_squared, intercept, slope = best
    config["process_s"]["tau_wake_hours"] = tau_wake
    config["process_s"]["tau_sleep_hours"] = tau_sleep
    return {
        "fitted": True,
        "source": "PSG_SWA_grid_fit",
        "tau_wake_hours": tau_wake,
        "tau_sleep_hours": tau_sleep,
        "swa_intercept": intercept,
        "swa_scale": slope,
        "rmse_swa_units": math.sqrt(sse / len(paired)),
        "r_squared_in_sample": r_squared,
        "observations": len(paired),
        "nights": night_count,
        "warning": "In-sample calibration only; validate on held-out PSG nights before treating parameters as predictive.",
    }

def _cycle_tracks(
    onset_samples: Sequence[datetime],
    cycle_dist: CycleDistribution,
    max_elapsed_min: float,
    seed: int,
    first_n2_offsets_minutes: Sequence[float] = (),
) -> list[list[float]]:
    rng = random.Random(seed)
    if not first_n2_offsets_minutes:
        return [[] for _ in onset_samples]
    tracks: list[list[float]] = []
    for _ in onset_samples:
        endpoints: list[float] = []
        # A PSG first-N2 timestamp anchors the first NREM-REM cycle. Do not
        # silently substitute immobility or estimated sleep onset for it.
        elapsed = rng.choice(first_n2_offsets_minutes)
        cycle_index = 1
        while elapsed < max_elapsed_min + 240.0:
            elapsed += cycle_dist.sample(rng, cycle_index)
            endpoints.append(elapsed)
            cycle_index += 1
        tracks.append(endpoints)
    return tracks


def _cycle_boundary_scores(
    elapsed_minutes: float,
    tracks: Sequence[Sequence[float]],
    tolerance_min: float,
) -> tuple[float, float]:
    if not tracks:
        return 0.0, 0.0
    aligned = 0
    kernel_sum = 0.0
    sigma = max(tolerance_min, 1e-6)
    for endpoints in tracks:
        distance = min(abs(elapsed_minutes - endpoint) for endpoint in endpoints)
        if distance <= tolerance_min:
            aligned += 1
        kernel_sum += math.exp(-0.5 * (distance / sigma) ** 2)
    return aligned / len(tracks), kernel_sum / len(tracks)


def _load_light_profile(path: Path | None) -> list[tuple[datetime, float | None, float | None]]:
    if path is None or not path.exists():
        return []
    rows: list[tuple[datetime, float | None, float | None]] = []
    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.DictReader(handle)
        required = {"timestamp", "melanopic_edi_eye_open_lux", "melanopic_edi_eye_closed_lux"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ModelInputError("light_profile.csv requires timestamp, melanopic_edi_eye_open_lux, melanopic_edi_eye_closed_lux")
        for row in reader:
            at = parse_dt(row["timestamp"], field="light_profile.timestamp")
            if at is None:
                continue
            def parse_optional_float(value: str) -> float | None:
                value = value.strip()
                return float(value) if value else None
            open_v = parse_optional_float(row["melanopic_edi_eye_open_lux"])
            closed_v = parse_optional_float(row["melanopic_edi_eye_closed_lux"])
            if any(v is not None and v < 0 for v in (open_v, closed_v)):
                raise ModelInputError("Melanopic EDI cannot be negative")
            rows.append((at.astimezone(timezone.utc), open_v, closed_v))
    return sorted(rows, key=lambda item: item[0])


def mean_prewake_medi(
    samples: Sequence[tuple[datetime, float | None, float | None]],
    candidate: datetime,
    lookback_minutes: int,
    eye_state: str = "closed",
) -> float | None:
    if not samples:
        return None
    index = 2 if eye_state == "closed" else 1
    start = candidate.astimezone(timezone.utc) - timedelta(minutes=lookback_minutes)
    end = candidate.astimezone(timezone.utc)
    values = [row[index] for row in samples if start <= row[0] <= end and row[index] is not None]
    return statistics.fmean(values) if values else None


def prewake_melanopic_exposure_metrics(
    samples: Sequence[tuple[datetime, float | None, float | None]],
    candidate: datetime,
    lookback_minutes: int,
    eye_state: str = "closed",
    max_gap_minutes: float = 10.0,
) -> tuple[float | None, float | None, float]:
    """Integrate measured/modelled melanopic EDI over the pre-alarm window.

    Trapezoidal integration is applied only across adjacent valid samples no
    farther apart than max_gap_minutes. Missing intervals are not filled.
    Returns (covered-window mean EDI, exposure in EDI-lux-hours, coverage).
    """
    if not samples or lookback_minutes <= 0 or max_gap_minutes <= 0:
        return None, None, 0.0
    index = 2 if eye_state == "closed" else 1
    start = candidate.astimezone(timezone.utc) - timedelta(minutes=lookback_minutes)
    end = candidate.astimezone(timezone.utc)
    valid = sorted(
        (at.astimezone(timezone.utc), value[index])
        for value in samples
        for at in (value[0],)
        if value[index] is not None
    )
    area_lux_seconds = 0.0
    covered_seconds = 0.0
    max_gap_seconds = max_gap_minutes * 60.0
    for (t0, e0), (t1, e1) in zip(valid, valid[1:]):
        full_seconds = (t1 - t0).total_seconds()
        if full_seconds <= 0 or full_seconds > max_gap_seconds:
            continue
        a = max(t0, start)
        b = min(t1, end)
        if b <= a:
            continue
        fa = (a - t0).total_seconds() / full_seconds
        fb = (b - t0).total_seconds() / full_seconds
        ea = float(e0) + (float(e1) - float(e0)) * fa
        eb = float(e0) + (float(e1) - float(e0)) * fb
        covered = (b - a).total_seconds()
        area_lux_seconds += (ea + eb) * 0.5 * covered
        covered_seconds += covered
    window_seconds = lookback_minutes * 60.0
    if covered_seconds <= 0:
        return None, None, 0.0
    mean_edi = area_lux_seconds / covered_seconds
    exposure = area_lux_seconds / 3600.0
    return mean_edi, exposure, min(1.0, covered_seconds / window_seconds)


def _candidate_score(
    readiness_s: float,
    circadian: float | None,
    cycle_kernel: float | None,
    n3_probability: float | None,
    sleep_adequacy: float,
    light_score: float | None,
    weights: dict[str, float],
) -> float:
    components: list[tuple[float, float]] = [(readiness_s, float(weights.get("homeostatic", 0.5)))]
    if circadian is not None:
        components.append((circadian, float(weights.get("circadian", 0.3))))
    if cycle_kernel is not None:
        components.append((cycle_kernel, float(weights.get("cycle", 0.1))))
    components.append((sleep_adequacy, float(weights.get("sleep_adequacy", 0.2))))
    if light_score is not None:
        components.append((light_score, float(weights.get("light", 0.05))))
    if n3_probability is not None:
        components.append((1.0 - n3_probability, float(weights.get("stage", 0.1))))
    total_weight = sum(weight for _, weight in components)
    if total_weight <= 0:
        raise ModelInputError("At least one wake-score weight must be positive")
    return sum(value * weight for value, weight in components) / total_weight


def recommend_alarm(
    *,
    current_session: SleepSession,
    history: Sequence[SleepSession],
    config: dict[str, Any],
    window_start: datetime,
    window_end: datetime,
    cycle_distribution: CycleDistribution,
    stage_profile: StageProfile | None = None,
    light_samples: Sequence[tuple[datetime, float | None, float | None]] = (),
    process_s_calibration: dict[str, Any] | None = None,
    sleep_onset_calibration: dict[str, Any] | None = None,
) -> tuple[list[CandidateResult], dict[str, Any]]:
    if window_end <= window_start:
        raise ModelInputError("Alarm window end must be after start")
    timezone_name = str(config.get("timezone", "Europe/Moscow"))
    tz = ZoneInfo(timezone_name)
    window_start = window_start.astimezone(timezone.utc)
    window_end = window_end.astimezone(timezone.utc)
    if current_session.bed_entry_at.astimezone(timezone.utc) >= window_end:
        raise ModelInputError("Bed-entry time must precede the alarm window")

    onset_empirical = tuple((sleep_onset_calibration or {}).get("latency_samples_minutes", ()))
    onset_est = estimate_sleep_onset(current_session, config, onset_empirical)
    n_sim = int(config["simulation"].get("samples", 3000))
    seed = int(config["simulation"].get("random_seed", 20261218))
    rng = random.Random(seed)
    if onset_est.empirical_latency_minutes:
        min_latency = min(onset_est.empirical_latency_minutes)
        onset_samples = [
            onset_est.lower + timedelta(
                minutes=rng.choice(onset_est.empirical_latency_minutes) - min_latency
            )
            for _ in range(n_sim)
        ]
    else:
        onset_samples = _bounded_normal_samples(
            onset_est.mean, onset_est.sd_minutes, onset_est.lower, onset_est.upper,
            n_sim, rng,
        )

    s_at_bed, history_notes = historical_process_s_at_bed(
        current_session.bed_entry_at, history, config, onset_empirical
    )
    process_cfg = config["process_s"]
    tau_w = float(process_cfg.get("tau_wake_hours", 18.2))
    tau_s = float(process_cfg.get("tau_sleep_hours", 4.2))
    first_n2_offsets = cycle_distribution.first_n2_offsets_minutes
    cycle_origin_source = "cycle_observations.csv:first_n2_offset_minutes" if first_n2_offsets else ""
    if not first_n2_offsets and stage_profile and stage_profile.first_n2_offsets_minutes:
        first_n2_offsets = stage_profile.first_n2_offsets_minutes
        cycle_origin_source = "sleep_stages.csv:PSG_first_N2_epoch"
    personal_cycle_data_available = cycle_distribution.observations > 0
    use_population_prior = bool(config["cycle"].get("allow_population_prior_alignment", False))
    cycle_phase_available = bool(first_n2_offsets) and (
        personal_cycle_data_available or use_population_prior
    )
    cycle_tracks = _cycle_tracks(
        onset_samples,
        cycle_distribution,
        _duration_hours(onset_est.lower, window_end) * 60.0,
        seed + 1,
        first_n2_offsets,
    )
    circadian_cfg = config["process_c"]
    alarm_cfg = config["alarm"]
    min_sleep_h = float(alarm_cfg.get("minimum_sleep_hours", 8.0))
    target_sleep_h = float(alarm_cfg.get("target_sleep_hours", 9.0))
    min_sleep_probability = float(alarm_cfg.get("minimum_sleep_probability", 0.90))
    step_min = int(alarm_cfg.get("candidate_step_minutes", 1))
    cycle_tolerance = float(config["cycle"].get("boundary_tolerance_minutes", 8.0))
    if step_min <= 0 or min_sleep_h < 0 or target_sleep_h < min_sleep_h:
        raise ModelInputError("Invalid alarm candidate step or minimum sleep")
    weights = config.get("score_weights", {})
    light_cfg = config.get("light", {})

    results: list[CandidateResult] = []
    candidate = window_start
    while candidate <= window_end:
        elapsed_from_onset: list[float] = []
        s_values: list[float] = []
        sleep_adequacy_values: list[float] = []
        min_sleep_count = 0
        stage_n3_values: list[float] = []
        cycle_binary: float | None = 0.0 if cycle_phase_available else None
        cycle_kernel: float | None = 0.0 if cycle_phase_available else None
        circadian = process_c_alertness(candidate, circadian_cfg)
        for idx, onset in enumerate(onset_samples):
            sleep_hours = _duration_hours(onset, candidate)
            elapsed_from_onset.append(sleep_hours * 60.0)
            sleep_adequacy_values.append(min(1.0, max(0.0, sleep_hours / target_sleep_h)))
            if sleep_hours >= min_sleep_h:
                min_sleep_count += 1
            bed_to_onset = _duration_hours(current_session.bed_entry_at, onset)
            if bed_to_onset < 0:
                raise ModelInputError("Inferred sleep onset precedes bed entry")
            if candidate < onset:
                # Candidate falls before inferred sleep onset: the subject is
                # still modelled as awake from bed-entry to the candidate.
                s_now = update_process_s(
                    s_at_bed, _duration_hours(current_session.bed_entry_at, candidate),
                    False, tau_w, tau_s
                )
            else:
                s_at_onset = update_process_s(s_at_bed, bed_to_onset, False, tau_w, tau_s)
                s_now = update_process_s(s_at_onset, sleep_hours, True, tau_w, tau_s)
            s_values.append(s_now)
            stage = stage_probabilities_at(stage_profile, onset, candidate)
            if stage is not None:
                stage_n3_values.append(stage.get("N3", 0.0))

        p_min_sleep = min_sleep_count / len(onset_samples)
        if p_min_sleep >= min_sleep_probability:
            valid_elapsed = [v for v in elapsed_from_onset if v >= 0]
            median_sleep_h = _quantile(valid_elapsed, 0.5) / 60.0 if valid_elapsed else 0.0
            if cycle_phase_available:
                for idx, elapsed in enumerate(elapsed_from_onset):
                    b, k = _cycle_boundary_scores(max(0.0, elapsed), [cycle_tracks[idx]], cycle_tolerance)
                    assert cycle_binary is not None and cycle_kernel is not None
                    cycle_binary += b
                    cycle_kernel += k
                cycle_binary /= len(onset_samples)
                cycle_kernel /= len(onset_samples)
            n3_mean = statistics.fmean(stage_n3_values) if stage_n3_values else None
            light_mean, light_exposure, light_coverage = prewake_melanopic_exposure_metrics(
                light_samples,
                candidate,
                int(light_cfg.get("prewake_lookback_minutes", 60)),
                str(light_cfg.get("eye_state", "closed")),
                float(light_cfg.get("max_gap_minutes", 10.0)),
            )
            light_score = None
            light_scale = float(light_cfg.get("dose_scale_lux_hours", 30.0))
            minimum_light_coverage = float(light_cfg.get("minimum_coverage_fraction", 0.80))
            if light_exposure is not None and light_coverage >= minimum_light_coverage and light_scale > 0:
                light_score = 1.0 - math.exp(-light_exposure / light_scale)
            scores = []
            for idx, s_now in enumerate(s_values):
                elapsed = max(0.0, elapsed_from_onset[idx])
                cycle_score: float | None = None
                if cycle_phase_available:
                    _, cycle_score = _cycle_boundary_scores(
                        elapsed, [cycle_tracks[idx]], cycle_tolerance
                    )
                stage_n3 = None
                stage = stage_probabilities_at(stage_profile, onset_samples[idx], candidate)
                if stage is not None:
                    stage_n3 = stage.get("N3", 0.0)
                scores.append(_candidate_score(
                    1.0 - s_now, circadian, cycle_score, stage_n3,
                    sleep_adequacy_values[idx], light_score, weights
                ))
            results.append(CandidateResult(
                local_time=fmt_dt(candidate, timezone_name),
                utc_time=candidate.isoformat(timespec="seconds").replace("+00:00", "Z"),
                unix_posix_s=dt_to_posix(candidate),
                sleep_duration_median_h=median_sleep_h,
                sleep_target_adequacy=statistics.fmean(sleep_adequacy_values),
                probability_min_sleep_met=p_min_sleep,
                process_s_mean=statistics.fmean(s_values),
                process_s_q05=_quantile(s_values, 0.05),
                process_s_q95=_quantile(s_values, 0.95),
                process_c_alertness=circadian,
                cycle_boundary_probability=cycle_binary,
                stage_n3_probability=n3_mean,
                prewake_melanopic_edi_mean=light_mean,
                prewake_melanopic_exposure_lux_hours=light_exposure,
                prewake_light_coverage_fraction=light_coverage if light_samples else None,
                light_readiness_score=light_score,
                score_mean=statistics.fmean(scores),
                score_q05=_quantile(scores, 0.05),
                score_q95=_quantile(scores, 0.95),
            ))
        candidate += timedelta(minutes=step_min)

    results.sort(key=lambda row: (row.score_mean, row.probability_min_sleep_met), reverse=True)
    if not results:
        raise ModelInputError(
            "No alarm candidate satisfies minimum_sleep_hours with the configured probability. "
            "Widen the alarm window or revise the minimum only when appropriate."
        )

    history_coverage = 0.0
    if history:
        history_coverage = max(0.0, _duration_hours(min(s.bed_entry_at for s in history), current_session.bed_entry_at) / 24.0)
    confidence_flags = []
    if onset_est.source == "bedtime_plus_inactivity_prior":
        confidence_flags.append("sleep_onset_is_inferred_from_immobility; immobility_is_not_proof_of_sleep")
    if not (sleep_onset_calibration or {}).get("fitted", False):
        confidence_flags.append("personal_sleep_onset_latency_not_calibrated_from_PSG")
    if cycle_distribution.observations == 0:
        confidence_flags.append("cycle_duration_uses_non_personal_prior_or_configured_distribution")
        confidence_flags.append("population_cycle_prior_from_adult_sample_is_not_age_matched")
    if not cycle_phase_available:
        if not first_n2_offsets:
            confidence_flags.append("no_PSG_first_N2_cycle_origin; cycle_alignment_excluded_from_alarm_score")
        elif not personal_cycle_data_available and not use_population_prior:
            confidence_flags.append("no_personal_PSG_cycle_durations; adult_population_prior_alignment_disabled")
    elif not personal_cycle_data_available and use_population_prior:
        confidence_flags.append("cycle_alignment_uses_non_personal_adult_population_prior")
    if process_c_alertness(window_start, circadian_cfg) is None:
        confidence_flags.append("circadian_phase_not_anchored; Process C excluded from score")
    if stage_profile is None:
        confidence_flags.append("no_PSG_stage_profile; N3_awakening_risk_not_estimated")
    elif stage_profile.source != "PSG":
        confidence_flags.append("stage_profile_source_is_not_PSG")
    if history_coverage < float(process_cfg.get("recommended_history_days", 7.0)):
        confidence_flags.append("sleep_history_shorter_than_recommended_model_warmup")
    if not light_samples:
        confidence_flags.append("no_measured_melanopic_EDI_series; light_effect_not_used_in_physiological_score")
    elif not any(row.light_readiness_score is not None for row in results):
        confidence_flags.append("melanopic_EDI_series_missing_or_insufficiently_covered_for_light_score")
    else:
        confidence_flags.append("light_score_is_configured_exposure_heuristic_not_individually_validated_phase_response")

    personal_signals = {
        "sleep_onset_latency_from_personal_PSG": bool((sleep_onset_calibration or {}).get("fitted", False)),
        "process_s_from_personal_PSG_SWA": bool((process_s_calibration or {}).get("fitted", False)),
        "circadian_phase_from_biological_anchor": bool(
            circadian_cfg.get("phase_origin_at")
            and str(circadian_cfg.get("phase_origin_source", "unanchored")).lower() not in {"", "unanchored", "unknown", "estimated_without_marker"}
        ),
        "personal_PSG_cycle_distribution_and_phase": bool(
            personal_cycle_data_available and cycle_phase_available
        ),
        "personal_PSG_sleep_stage_profile": bool(
            stage_profile is not None and stage_profile.source == "PSG"
        ),
    }
    personal_signal_count = sum(personal_signals.values())
    if all(personal_signals.values()):
        recommendation_status = "high_personalization_requires_external_validation"
    elif personal_signal_count >= 2:
        recommendation_status = "partially_personalized"
    else:
        recommendation_status = "provisional_not_personalized"

    active_components = ["process_s"]
    if process_c_alertness(window_start, circadian_cfg) is not None:
        active_components.append("process_c")
    if cycle_phase_available:
        active_components.append("variable_cycle_alignment")
    if stage_profile is not None:
        active_components.append("PSG_stage_profile")
    if any(row.light_readiness_score is not None for row in results):
        active_components.append("prewake_melanopic_EDI_heuristic")
    active_components.append("sleep_duration_constraints_and_target")

    top_candidate = results[0]
    top_candidate_at_window_edge = (
        abs((parse_dt(top_candidate.utc_time) - window_end).total_seconds()) < 0.5
        or abs((parse_dt(top_candidate.utc_time) - window_start).total_seconds()) < 0.5
    )
    if recommendation_status == "provisional_not_personalized":
        confidence_flags.append("insufficient_personal_physiological_signals_for_an_ideal_wake_time")
    if top_candidate_at_window_edge and not personal_signals["circadian_phase_from_biological_anchor"]:
        confidence_flags.append("top_candidate_is_at_alarm_window_edge_without_personal_circadian_anchor;_extend_window_or_collect_phase_data_before_interpreting_as_optimal")
    confidence_flags.extend([
        "score_is_relative_model_ranking_not_probability_of_brain_readiness",
        "score_quantiles_capture_sleep_onset_and_cycle_monte_carlo_variability_not_parameter_or_model_uncertainty",
    ])

    meta = {
        "model_version": VERSION,
        "recommendation_status": recommendation_status,
        "personal_signal_coverage": {
            "count": personal_signal_count,
            "total": len(personal_signals),
            "signals": personal_signals,
        },
        "active_score_components": active_components,
        "top_candidate_at_alarm_window_edge": top_candidate_at_window_edge,
        "timezone": timezone_name,
        "sleep_onset": {
            "mean_local": fmt_dt(onset_est.mean, timezone_name),
            "q05_local": fmt_dt(datetime.fromtimestamp(_quantile([x.timestamp() for x in onset_samples], 0.05), tz=timezone.utc), timezone_name),
            "q50_local": fmt_dt(datetime.fromtimestamp(_quantile([x.timestamp() for x in onset_samples], 0.50), tz=timezone.utc), timezone_name),
            "q95_local": fmt_dt(datetime.fromtimestamp(_quantile([x.timestamp() for x in onset_samples], 0.95), tz=timezone.utc), timezone_name),
            "source": onset_est.source,
            "notes": list(onset_est.notes),
            "calibration": sleep_onset_calibration or {"fitted": False, "source": "configured_latency_prior"},
        },
        "process_s_at_bed": s_at_bed,
        "process_s_history_notes": history_notes,
        "process_s_calibration": process_s_calibration or {"fitted": False, "source": "configured_parameters"},
        "cycle_distribution": {
            "mean_minutes": cycle_distribution.mean_minutes,
            "coefficient_of_variation": cycle_distribution.cv,
            "lognormal_mu": cycle_distribution.log_mu,
            "lognormal_sigma": cycle_distribution.log_sigma,
            "source": cycle_distribution.source,
            "observations": cycle_distribution.observations,
            "by_cycle_index": {
                str(index): {"mean_minutes": params[0], "cv": params[1], "observations": params[2]}
                for index, params in cycle_distribution.by_cycle_index.items()
            },
            "sampling": "empirical_bootstrap" if cycle_distribution.empirical_values else "lognormal_moment_match",
            "first_n2_offset_observations": len(first_n2_offsets),
            "cycle_origin_source": cycle_origin_source or None,
            "cycle_alignment_active": cycle_phase_available,
            "personal_cycle_data_available": personal_cycle_data_available,
            "population_prior_alignment_opt_in": use_population_prior,
        },
        "stage_profile": None if stage_profile is None else {
            "source": stage_profile.source,
            "epochs": stage_profile.epochs,
            "nights": stage_profile.nights,
            "bin_minutes": stage_profile.bin_minutes,
        },
        "history_coverage_days": history_coverage,
        "simulation_samples": n_sim,
        "alarm_sleep_constraints": {
            "minimum_sleep_hours": min_sleep_h,
            "target_sleep_hours": target_sleep_h,
            "minimum_sleep_probability": min_sleep_probability,
        },
        "light_scoring": {
            "eye_state": str(light_cfg.get("eye_state", "closed")),
            "prewake_lookback_minutes": int(light_cfg.get("prewake_lookback_minutes", 60)),
            "dose_scale_lux_hours": float(light_cfg.get("dose_scale_lux_hours", 30.0)),
            "minimum_coverage_fraction": float(light_cfg.get("minimum_coverage_fraction", 0.80)),
            "score_weight": float(weights.get("light", 0.05)),
            "interpretation": "Configured exposure-ranking heuristic; not a validated circadian phase-response model.",
        },
        "confidence_flags": confidence_flags,
        "decision_interpretation": "Relative model ranking among feasible candidate alarms; not a clinically validated readiness probability. A provisional result is not an individualized ideal wake time.",
    }
    return results, meta


def write_candidate_csv(path: Path, candidates: Sequence[CandidateResult]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fields = list(CandidateResult.__dataclass_fields__.keys())
    with path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields)
        writer.writeheader()
        for item in candidates:
            writer.writerow({k: getattr(item, k) for k in fields})


def default_config() -> dict[str, Any]:
    return {
        "timezone": "Europe/Moscow",
        "sleep_onset": {
            "last_activity_semantics": "last_movement",
            "activity_epoch_minutes": 1.0,
            "latency_mean_minutes": 10.0,
            "latency_sd_minutes": 8.0,
            "latency_max_minutes": 60.0,
            "manual_sleep_onset_sd_minutes": 1.0,
            "accepted_calibration_sources": ["PSG"],
            "min_personal_observations": 5,
            "min_personal_nights": 3,
            "calibration_max_latency_minutes": 120.0
        },
        "process_s": {
            "tau_wake_hours": 18.2,
            "tau_sleep_hours": 4.2,
            "initial_state": 0.5,
            "recommended_history_days": 7.0
        },
        "process_c": {
            "period_hours": 24.0,
            "phase_origin_at": None,
            "phase_origin_source": "unanchored",
            "harmonics": [0.97, 0.22, 0.07, 0.03, 0.001]
        },
        "cycle": {
            "mean_minutes": 99.5,
            "coefficient_of_variation": 0.293,
            "source": "population_prior_2023_PSG_cycle_study",
            "boundary_tolerance_minutes": 8.0,
            "min_personal_observations": 5,
            "min_observations_per_cycle_index": 3,
            "allow_population_prior_alignment": False,
            "accepted_methods": ["PSG"]
        },
        "stages": {
            "accepted_methods": ["PSG"],
            "minimum_nights": 3,
            "bin_minutes": 5,
            "dirichlet_alpha": 0.5
        },
        "alarm": {
            "minimum_sleep_hours": 8.0,
            "target_sleep_hours": 9.0,
            "minimum_sleep_probability": 0.90,
            "candidate_step_minutes": 1
        },
        "score_weights": {
            "homeostatic": 0.35,
            "circadian": 0.20,
            "cycle": 0.10,
            "stage": 0.15,
            "sleep_adequacy": 0.20,
            "light": 0.05
        },
        "simulation": {
            "samples": 3000,
            "random_seed": 20261218
        },
        "calibration": {
            "swa_min_points": 20,
            "swa_min_nights": 5,
            "tau_wake_hours_min": 10.0,
            "tau_wake_hours_max": 30.0,
            "tau_wake_hours_step": 0.5,
            "tau_sleep_hours_min": 1.0,
            "tau_sleep_hours_max": 6.0,
            "tau_sleep_hours_step": 0.1
        },
        "light": {
            "eye_state": "closed",
            "prewake_lookback_minutes": 60,
            "max_gap_minutes": 10.0,
            "minimum_coverage_fraction": 0.80,
            "dose_scale_lux_hours": 30.0
        }
    }


def _write_template_files(folder: Path) -> None:
    folder.mkdir(parents=True, exist_ok=True)
    config_path = folder / "wake_config.json"
    config_path.write_text(json.dumps(default_config(), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    templates = {
        "sleep_history_template.csv": "night_id,bed_entry_at,last_activity_at,sleep_onset_at,wake_at,source\n",
        "cycle_observations_template.csv": "night_id,cycle_index,duration_minutes,first_n2_offset_minutes,method\n",
        "sleep_stages_template.csv": "night_id,minute_from_onset,stage,method\n",
        "light_profile_template.csv": "timestamp,melanopic_edi_eye_open_lux,melanopic_edi_eye_closed_lux,source\n",
        "swa_observations_template.csv": "night_id,timestamp,swa,method\n",
    }
    for name, content in templates.items():
        (folder / name).write_text(content, encoding="utf-8")


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Circadian-aware probabilistic wake-up optimizer")
    parser.add_argument("--write-templates", type=Path, help="Write starter config and CSV templates to directory")
    parser.add_argument("--config", type=Path, default=Path("wake_config.json"))
    parser.add_argument("--sleep-history", type=Path)
    parser.add_argument("--cycle-observations", type=Path)
    parser.add_argument("--sleep-stages", type=Path)
    parser.add_argument("--swa-observations", type=Path)
    parser.add_argument("--light-profile", type=Path)
    parser.add_argument("--bed-entry-at", help="Current night bed entry, ISO-8601 with offset")
    parser.add_argument("--last-activity-at", help="Last detected movement / start of inactivity, ISO-8601 with offset")
    parser.add_argument("--sleep-onset-at", help="Optional independently observed sleep onset, ISO-8601 with offset")
    parser.add_argument("--alarm-window-start", help="Earliest allowed alarm, ISO-8601 with offset")
    parser.add_argument("--alarm-window-end", help="Latest allowed alarm, ISO-8601 with offset")
    parser.add_argument("--out", type=Path, default=Path("wake_candidates.csv"))
    parser.add_argument("--json-out", type=Path, default=Path("wake_recommendation.json"))
    args = parser.parse_args(argv)

    if args.write_templates:
        _write_template_files(args.write_templates)
        print(f"Templates written to {args.write_templates}")
        return 0

    required = [args.bed_entry_at, args.alarm_window_start, args.alarm_window_end]
    if not all(required):
        parser.error("--bed-entry-at, --alarm-window-start and --alarm-window-end are required unless --write-templates is used")
    if not args.config.exists():
        raise ModelInputError(f"Configuration file not found: {args.config}")
    config = json.loads(args.config.read_text(encoding="utf-8"))
    timezone_name = str(config.get("timezone", "Europe/Moscow"))
    bed = parse_dt(args.bed_entry_at, field="bed_entry_at")
    last_activity = parse_dt(args.last_activity_at, field="last_activity_at")
    sleep_onset = parse_dt(args.sleep_onset_at, field="sleep_onset_at")
    start = parse_dt(args.alarm_window_start, field="alarm_window_start")
    end = parse_dt(args.alarm_window_end, field="alarm_window_end")
    assert bed and start and end
    current = SleepSession(bed, last_activity, None, sleep_onset, "manual_sleep_onset" if sleep_onset else "activity_inferred", "current")
    history = load_sleep_history(args.sleep_history, timezone_name)
    sleep_onset_calibration = fit_sleep_onset_latency(history, config)
    cycle_dist = fit_cycle_distribution(config, args.cycle_observations)
    stage_profile = load_stage_profile(args.sleep_stages, config)
    light = _load_light_profile(args.light_profile)
    swa_observations = load_swa_observations(args.swa_observations)
    process_s_calibration = fit_process_s_from_swa(history, swa_observations, config)
    candidates, metadata = recommend_alarm(
        current_session=current,
        history=history,
        config=config,
        window_start=start,
        window_end=end,
        cycle_distribution=cycle_dist,
        stage_profile=stage_profile,
        light_samples=light,
        process_s_calibration=process_s_calibration,
        sleep_onset_calibration=sleep_onset_calibration,
    )
    write_candidate_csv(args.out, candidates)
    best = candidates[0]
    payload = {
        "metadata": metadata,
        "recommendation": {
            **best.__dict__,
            "alternatives": [candidate.__dict__ for candidate in candidates[1:6]],
        },
    }
    args.json_out.parent.mkdir(parents=True, exist_ok=True)
    args.json_out.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    status = metadata.get("recommendation_status", "provisional_not_personalized")
    if status == "high_personalization_requires_external_validation":
        print(f"Top-ranked personalized candidate (still requires external validation): {best.local_time}")
    elif status == "partially_personalized":
        print(f"Top-ranked partially personalized candidate: {best.local_time}")
    else:
        print(f"Top-ranked PROVISIONAL candidate (not an individualized ideal alarm): {best.local_time}")
    print(f"UNIX POSIX: {best.unix_posix_s:.6f}")
    print(f"Model score: {best.score_mean:.4f} [{best.score_q05:.4f}, {best.score_q95:.4f}]")
    print(f"P(minimum sleep met): {best.probability_min_sleep_met:.3f}")
    print(f"Sleep target adequacy: {best.sleep_target_adequacy:.3f}")
    if best.cycle_boundary_probability is None:
        print("Cycle-boundary alignment: unavailable (PSG first-N2 origin is missing)")
    else:
        print(f"Cycle-boundary probability: {best.cycle_boundary_probability:.3f}")
    if best.light_readiness_score is not None:
        print(f"Pre-wake melanopic light score: {best.light_readiness_score:.3f}")
    print(f"CSV: {args.out}")
    print(f"JSON: {args.json_out}")
    print(f"Personal signal coverage: {metadata['personal_signal_coverage']['count']}/5")
    print(f"Active score components: {', '.join(metadata['active_score_components'])}")
    if metadata["confidence_flags"]:
        print("Confidence flags:")
        for flag in metadata["confidence_flags"]:
            print(f"  - {flag}")
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (ModelInputError, OSError, json.JSONDecodeError, ValueError) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(2)
