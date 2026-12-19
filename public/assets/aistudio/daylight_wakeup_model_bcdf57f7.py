#!/usr/bin/env python3
"""Parametric indoor diffuse-daylight model for a bedroom.

Model scope
-----------
* CIE Standard General Sky types 1-15 or traditional overcast type 16,
  normalized by diffuse horizontal illuminance supplied in the weather CSV.
* Window transmission and azimuth-dependent external skyline obstruction.
* A room-box diffuse-radiosity model (iterative inter-reflections).
* Eye-point position derived from bed distance, lateral offset, yaw and
  head-to-eye offset.
* Vertical eye-plane illuminance, with configurable orientation.
* Threshold crossing with a sustained-duration condition.

This is a configurable engineering model, not a measured prediction until
window/room geometry, skyline and outdoor sky illuminance are calibrated.
It intentionally does not invent cloud luminance, glazing transmission,
room dimensions, or a real skyline when those data are absent.

No third-party Python packages are required.
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import re
import sys
import urllib.parse
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable, Sequence
from zoneinfo import ZoneInfo

PI = math.pi
EPS = 1e-12
EARTH_RADIUS_M = 6_371_008.8

Vec3 = tuple[float, float, float]
Vec2 = tuple[float, float]


def add(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] + b[0], a[1] + b[1], a[2] + b[2])


def sub(a: Vec3, b: Vec3) -> Vec3:
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def scale(a: Vec3, k: float) -> Vec3:
    return (a[0] * k, a[1] * k, a[2] * k)


def dot(a: Vec3, b: Vec3) -> float:
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def norm(a: Vec3) -> float:
    return math.sqrt(dot(a, a))


def unit(a: Vec3) -> Vec3:
    n = norm(a)
    if n <= EPS:
        raise ValueError("Cannot normalize a zero-length vector")
    return scale(a, 1.0 / n)


def clamp(x: float, lo: float, hi: float) -> float:
    return min(hi, max(lo, x))


def parse_number_with_unit(value: object) -> float | None:
    """Parse OSM values such as '18', '18 m', '60 ft'."""
    if value is None:
        return None
    match = re.search(r"[-+]?(?:\d+(?:\.\d*)?|\.\d+)", str(value).strip())
    if not match:
        return None
    number = float(match.group(0))
    text = str(value).lower()
    if "ft" in text or "feet" in text or "foot" in text:
        number *= 0.3048
    return number


@dataclass(frozen=True)
class WeatherSample:
    timestamp_utc: datetime
    diffuse_horizontal_illuminance_lux: float
    source: str = "unspecified"
    cie_sky_type: int | None = None


@dataclass(frozen=True)
class SkyState:
    cie_sky_type: int
    zenith_luminance_cd_m2: float
    sun_altitude_deg: float
    sun_azimuth_deg: float
    note: str


@dataclass(frozen=True)
class Skyline:
    azimuths_deg: tuple[float, ...]
    elevations_deg: tuple[float, ...]
    provenance: str = "unknown"

    def elevation_at(self, azimuth_deg: float) -> float:
        """Circular linear interpolation of the obstruction profile."""
        if not self.azimuths_deg:
            return 0.0
        az = azimuth_deg % 360.0
        pairs = sorted(zip(self.azimuths_deg, self.elevations_deg))
        xs = [p[0] % 360.0 for p in pairs]
        ys = [p[1] for p in pairs]
        # Normalize and de-duplicate azimuths, keeping the highest obstruction.
        merged: dict[float, float] = {}
        for x, y in zip(xs, ys):
            merged[x] = max(y, merged.get(x, -90.0))
        xs = sorted(merged)
        ys = [merged[x] for x in xs]
        if len(xs) == 1:
            return ys[0]
        # Extend the circular series on both ends.
        ext_x = [xs[-1] - 360.0] + xs + [xs[0] + 360.0]
        ext_y = [ys[-1]] + ys + [ys[0]]
        q = az
        if q < xs[0]:
            q += 360.0
        for i in range(1, len(ext_x)):
            if ext_x[i - 1] <= q <= ext_x[i]:
                span = ext_x[i] - ext_x[i - 1]
                if span <= EPS:
                    return ext_y[i]
                t = (q - ext_x[i - 1]) / span
                return ext_y[i - 1] + t * (ext_y[i] - ext_y[i - 1])
        return ys[0]


@dataclass(frozen=True)
class WindowPatch:
    pos: Vec3  # room-local coordinates: x along facade, y inward, z up
    area_m2: float


@dataclass(frozen=True)
class SurfacePatch:
    pos: Vec3
    normal: Vec3
    area_m2: float
    reflectance: float
    name: str


@dataclass(frozen=True)
class EyeGeometry:
    pos: Vec3
    normal: Vec3
    bed_center: Vec3
    bed_yaw_deg: float


def cie_overcast_zenith_luminance(diffuse_horizontal_illuminance_lux: float) -> float:
    """CIE overcast sky: E_dh = (7*pi/9)*L_zenith.

    Returns zenith luminance in cd/m². The angular distribution is
    L(altitude)/Lz = (1 + 2 sin(altitude))/3.
    """
    if diffuse_horizontal_illuminance_lux < 0:
        raise ValueError("Diffuse horizontal illuminance cannot be negative")
    return diffuse_horizontal_illuminance_lux * 9.0 / (7.0 * PI)


def cie_overcast_sky_luminance(altitude_deg: float, l_zenith_cd_m2: float) -> float:
    if altitude_deg <= 0.0 or l_zenith_cd_m2 <= 0.0:
        return 0.0
    return l_zenith_cd_m2 * (1.0 + 2.0 * math.sin(math.radians(altitude_deg))) / 3.0


# CIE Standard General Sky parameter groups (types 1-15).
# The traditional overcast distribution is type 16 and has its own formula.
_CIE_GRADATION = {
    "I": (4.0, -0.70),
    "II": (1.1, -0.80),
    "III": (0.0, -1.00),
    "IV": (-1.0, -0.55),
    "V": (-1.0, -0.32),
    "VI": (-1.0, -0.15),
}
_CIE_INDICATRIX = {
    1: (0.0, -1.0, 0.0),
    2: (2.0, -1.5, 0.15),
    3: (5.0, -2.5, 0.30),
    4: (10.0, -3.0, 0.45),
    5: (16.0, -3.0, 0.30),
    6: (24.0, -2.8, 0.15),
}
_CIE_TYPE_GROUPS = {
    1: ("I", 1), 2: ("I", 2),
    3: ("II", 1), 4: ("II", 2),
    5: ("III", 1), 6: ("III", 2),
    7: ("III", 3), 8: ("III", 4),
    9: ("IV", 2), 10: ("IV", 3), 11: ("IV", 4),
    12: ("V", 4), 13: ("V", 5),
    14: ("VI", 5), 15: ("VI", 6),
}


def solar_position_noaa_utc(
    timestamp_utc: datetime, latitude_deg: float, longitude_deg: float
) -> tuple[float, float]:
    """Approximate geocentric solar altitude/azimuth for sky-distribution shape.

    Azimuth is clockwise from true north. This is not the high-precision
    sunrise engine; its role here is to orient the sky-luminance distribution.
    """
    dt = timestamp_utc.astimezone(timezone.utc)
    day = dt.timetuple().tm_yday
    year_days = 366 if (dt.year % 4 == 0 and (dt.year % 100 != 0 or dt.year % 400 == 0)) else 365
    hour = dt.hour + dt.minute / 60.0 + (dt.second + dt.microsecond / 1e6) / 3600.0
    gamma = 2.0 * PI / year_days * (day - 1 + (hour - 12.0) / 24.0)
    eq_time = 229.18 * (
        0.000075 + 0.001868 * math.cos(gamma) - 0.032077 * math.sin(gamma)
        - 0.014615 * math.cos(2 * gamma) - 0.040849 * math.sin(2 * gamma)
    )
    decl = (
        0.006918 - 0.399912 * math.cos(gamma) + 0.070257 * math.sin(gamma)
        - 0.006758 * math.cos(2 * gamma) + 0.000907 * math.sin(2 * gamma)
        - 0.002697 * math.cos(3 * gamma) + 0.001480 * math.sin(3 * gamma)
    )
    solar_minutes = hour * 60.0 + eq_time + 4.0 * longitude_deg
    hour_angle = math.radians(solar_minutes / 4.0 - 180.0)
    lat = math.radians(latitude_deg)
    cos_zenith = clamp(
        math.sin(lat) * math.sin(decl)
        + math.cos(lat) * math.cos(decl) * math.cos(hour_angle),
        -1.0, 1.0,
    )
    altitude = 90.0 - math.degrees(math.acos(cos_zenith))
    azimuth = (
        math.degrees(math.atan2(
            math.sin(hour_angle),
            math.cos(hour_angle) * math.sin(lat) - math.tan(decl) * math.cos(lat),
        )) + 180.0
    ) % 360.0
    return altitude, azimuth


def cie_general_relative_luminance(
    sky_altitude_deg: float,
    sky_azimuth_deg: float,
    sun_altitude_deg: float,
    sun_azimuth_deg: float,
    sky_type: int,
) -> float:
    """Relative sky-element luminance L/Lz for CIE general sky types 1-16."""
    if sky_altitude_deg <= 0.0:
        return 0.0
    if sky_type == 16:
        return (1.0 + 2.0 * math.sin(math.radians(sky_altitude_deg))) / 3.0
    if sky_type not in _CIE_TYPE_GROUPS:
        raise ValueError("CIE sky type must be between 1 and 16")
    a_group, b_group = _CIE_TYPE_GROUPS[sky_type]
    a, b = _CIE_GRADATION[a_group]
    c, d, e = _CIE_INDICATRIX[b_group]

    z = math.radians(90.0 - sky_altitude_deg)
    zs = math.radians(90.0 - sun_altitude_deg)
    da = math.radians(sky_azimuth_deg - sun_azimuth_deg)
    cos_chi = clamp(math.cos(zs) * math.cos(z) + math.sin(zs) * math.sin(z) * math.cos(da), -1.0, 1.0)
    chi = math.acos(cos_chi)

    cos_z = max(1e-9, math.cos(z))
    grad = (1.0 + a * math.exp(b / cos_z)) / (1.0 + a * math.exp(b))

    def indicatrix(angle: float) -> float:
        return 1.0 + c * (math.exp(d * angle) - math.exp(d * PI / 2.0)) + e * math.cos(angle) ** 2

    f_sun = indicatrix(zs)
    if abs(f_sun) < 1e-12:
        raise ArithmeticError("Degenerate CIE sky indicatrix normalization")
    return max(0.0, grad * indicatrix(chi) / f_sun)


def cie_general_horizontal_normalization(
    sky_type: int, sun_altitude_deg: float, sun_azimuth_deg: float,
    altitude_steps: int = 90, azimuth_steps: int = 360,
) -> float:
    """Numerically integrate DHI per unit zenith luminance (sr)."""
    if sky_type == 16:
        return 7.0 * PI / 9.0
    d_alt = (PI / 2.0) / altitude_steps
    d_az = 2.0 * PI / azimuth_steps
    total = 0.0
    for i in range(altitude_steps):
        alt = (i + 0.5) * d_alt
        alt_deg = math.degrees(alt)
        weight = math.sin(alt) * math.cos(alt) * d_alt * d_az
        for j in range(azimuth_steps):
            # Align the periodic azimuth quadrature with the solar meridian;
            # the CIE distribution is rotationally symmetric around that axis.
            az_deg = sun_azimuth_deg + (j / azimuth_steps) * 360.0 - 180.0
            rel = cie_general_relative_luminance(
                alt_deg, az_deg, sun_altitude_deg, sun_azimuth_deg, sky_type
            )
            total += rel * weight
    return total


def make_sky_state(sample: WeatherSample, config: dict) -> SkyState:
    loc = config["location"]
    model = config.get("model", {})
    sky_model = model.get("sky_model", "cie_general")
    if sky_model == "cie_overcast":
        requested_type = 16
    elif sky_model == "cie_general":
        requested_type = sample.cie_sky_type or int(model.get("cie_sky_type", 16))
    else:
        raise ValueError("model.sky_model must be 'cie_general' or 'cie_overcast'")
    if not 1 <= requested_type <= 16:
        raise ValueError("CIE sky type must be between 1 and 16")
    sun_alt, sun_az = solar_position_noaa_utc(
        sample.timestamp_utc,
        float(loc["latitude_deg"]),
        float(loc["longitude_deg"]),
    )
    # CIE general sky types 1-15 describe daylight distributions around a sun
    # above the horizon. During pre-sunrise twilight use the azimuth-symmetric
    # traditional overcast type 16 as an explicitly approximate fallback.
    if requested_type != 16 and sun_alt <= 0.0:
        sky_type = 16
        note = f"requested_type_{requested_type}_replaced_by_type_16_for_sun_below_horizon"
    else:
        sky_type = requested_type
        note = "CIE_standard_general_sky"
    if sky_type == 16:
        norm_factor = 7.0 * PI / 9.0
    else:
        norm_factor = cie_general_horizontal_normalization(
            sky_type,
            sun_alt,
            sun_az,
            int(model.get("sky_normalization_altitude_steps", 90)),
            int(model.get("sky_normalization_azimuth_steps", 360)),
        )
    if norm_factor <= 0.0:
        raise ArithmeticError("CIE sky normalization factor is not positive")
    lz = sample.diffuse_horizontal_illuminance_lux / norm_factor
    return SkyState(sky_type, lz, sun_alt, sun_az, note)


def sky_luminance_for_direction(
    altitude_deg: float, azimuth_deg: float, state: SkyState
) -> float:
    return state.zenith_luminance_cd_m2 * cie_general_relative_luminance(
        altitude_deg,
        azimuth_deg,
        state.sun_altitude_deg,
        state.sun_azimuth_deg,
        state.cie_sky_type,
    )


def local_basis(window_azimuth_deg: float) -> tuple[Vec2, Vec2]:
    """Return (tangent, inward) ENU unit vectors for the room-local x/y axes."""
    a = math.radians(window_azimuth_deg % 360.0)
    outward = (math.sin(a), math.cos(a))  # east, north
    tangent = (math.cos(a), -math.sin(a))  # clockwise +90° from outward
    inward = (-outward[0], -outward[1])
    return tangent, inward


def local_direction_to_az_alt(
    dx_local: float, dy_local: float, dz: float, window_azimuth_deg: float
) -> tuple[float, float]:
    tangent, inward = local_basis(window_azimuth_deg)
    east = tangent[0] * dx_local + inward[0] * dy_local
    north = tangent[1] * dx_local + inward[1] * dy_local
    horizontal = math.hypot(east, north)
    azimuth = math.degrees(math.atan2(east, north)) % 360.0
    altitude = math.degrees(math.atan2(dz, horizontal))
    return azimuth, altitude


def world_bearing_to_local_normal(
    azimuth_deg: float, elevation_deg: float, window_azimuth_deg: float
) -> Vec3:
    az = math.radians(azimuth_deg)
    el = math.radians(elevation_deg)
    world = (
        math.cos(el) * math.sin(az),
        math.cos(el) * math.cos(az),
        math.sin(el),
    )
    tangent, inward = local_basis(window_azimuth_deg)
    local_x = world[0] * tangent[0] + world[1] * tangent[1]
    local_y = world[0] * inward[0] + world[1] * inward[1]
    return unit((local_x, local_y, world[2]))


def compute_eye_geometry(config: dict) -> EyeGeometry:
    window = config["window"]
    bed = config["bed"]
    model = config.get("model", {})
    yaw = float(bed.get("rotation_deg", 0.0))
    yaw_r = math.radians(yaw)
    distance = float(bed["distance_from_window_m"])
    lateral = float(bed.get("lateral_offset_m", 0.0))
    head_offset = float(bed.get("head_offset_from_center_m", 0.0))
    head_sign = float(bed.get("head_end_sign", 1.0))
    if distance < 0 or head_offset < 0:
        raise ValueError("Bed distance and head offset must be non-negative")

    # Bed axis at yaw=0 points inward, away from the window.
    eye_x = lateral + head_sign * head_offset * math.sin(yaw_r)
    eye_y = distance + head_sign * head_offset * math.cos(yaw_r)
    eye_z = float(bed["eye_height_above_floor_m"])
    center = (lateral, distance, eye_z)
    eye_pos = (eye_x, eye_y, eye_z)

    eye_az = bed.get("eye_plane_azimuth_deg")
    eye_el = float(bed.get("eye_plane_elevation_deg", 0.0))
    if eye_az is None:
        # Default: vertical eye plane points toward the centre of the window.
        dx, dy = -eye_x, -eye_y
        eye_az, _ = local_direction_to_az_alt(
            dx, dy, float(window["sill_height_m"]) + float(window["height_m"]) / 2.0 - eye_z,
            float(window["azimuth_deg"]),
        )
    eye_normal = world_bearing_to_local_normal(
        float(eye_az), eye_el, float(window["azimuth_deg"])
    )
    return EyeGeometry(eye_pos, eye_normal, center, yaw)


def make_window_patches(config: dict) -> list[WindowPatch]:
    w = config["window"]
    nx = int(config.get("model", {}).get("window_grid_x", 9))
    nz = int(config.get("model", {}).get("window_grid_z", 7))
    if nx < 1 or nz < 1:
        raise ValueError("Window grid dimensions must be positive")
    fraction = float(w.get("open_area_fraction", 1.0))
    if not 0.0 < fraction <= 1.0:
        raise ValueError("window.open_area_fraction must be in (0, 1]")
    width = float(w["width_m"]) * fraction
    height = float(w["height_m"]) * fraction
    x0 = -width / 2.0
    patch_area = width * height / (nx * nz)
    z0 = float(w["sill_height_m"]) + (float(w["height_m"]) - height) / 2.0
    patches: list[WindowPatch] = []
    for ix in range(nx):
        x = x0 + (ix + 0.5) * width / nx
        for iz in range(nz):
            z = z0 + (iz + 0.5) * height / nz
            patches.append(WindowPatch((x, 0.0, z), patch_area))
    return patches


def _surface_grid(
    name: str,
    origin: Vec3,
    u: Vec3,
    v: Vec3,
    u_length: float,
    v_length: float,
    nu: int,
    nv: int,
    normal: Vec3,
    reflectance: float,
) -> list[SurfacePatch]:
    area = u_length * v_length / (nu * nv)
    result = []
    for i in range(nu):
        for j in range(nv):
            p = add(
                origin,
                add(
                    scale(u, (i + 0.5) * u_length / nu),
                    scale(v, (j + 0.5) * v_length / nv),
                ),
            )
            result.append(SurfacePatch(p, normal, area, reflectance, name))
    return result


def make_room_surface_patches(config: dict) -> list[SurfacePatch]:
    room = config["room"]
    model = config.get("model", {})
    width = float(room["width_m"])
    depth = float(room["depth_m"])
    height = float(room["height_m"])
    nx = int(model.get("room_grid_x", 5))
    ny = int(model.get("room_grid_y", 5))
    nz = int(model.get("room_grid_z", 4))
    rho = room["reflectance"]
    if min(width, depth, height) <= 0 or min(nx, ny, nz) < 1:
        raise ValueError("Room dimensions and patch-grid divisions must be positive")
    patches: list[SurfacePatch] = []
    # Left and right walls.
    patches += _surface_grid("left_wall", (-width / 2, 0, 0), (0, 1, 0), (0, 0, 1), depth, height, ny, nz, (1, 0, 0), float(rho["walls"]))
    patches += _surface_grid("right_wall", (width / 2, 0, 0), (0, 1, 0), (0, 0, 1), depth, height, ny, nz, (-1, 0, 0), float(rho["walls"]))
    # Far wall.
    patches += _surface_grid("far_wall", (-width / 2, depth, 0), (1, 0, 0), (0, 0, 1), width, height, nx, nz, (0, -1, 0), float(rho["walls"]))
    # Floor and ceiling.
    patches += _surface_grid("floor", (-width / 2, 0, 0), (1, 0, 0), (0, 1, 0), width, depth, nx, ny, (0, 0, 1), float(rho["floor"]))
    patches += _surface_grid("ceiling", (-width / 2, 0, height), (1, 0, 0), (0, 1, 0), width, depth, nx, ny, (0, 0, -1), float(rho["ceiling"]))

    # Near wall around the window. Four rectangles avoid placing wall patches
    # in the aperture. This wall faces into the room (+y).
    win = config["window"]
    win_w = float(win["width_m"])
    sill = float(win["sill_height_m"])
    win_h = float(win["height_m"])
    head = sill + win_h
    rho_front = float(rho.get("window_wall", rho["walls"]))
    if win_w < width:
        side_w = (width - win_w) / 2.0
        if side_w > 0:
            patches += _surface_grid("near_wall_left", (-width / 2, 0, 0), (1, 0, 0), (0, 0, 1), side_w, height, max(1, nx // 2), nz, (0, 1, 0), rho_front)
            patches += _surface_grid("near_wall_right", (win_w / 2, 0, 0), (1, 0, 0), (0, 0, 1), side_w, height, max(1, nx // 2), nz, (0, 1, 0), rho_front)
    if sill > 0:
        patches += _surface_grid("near_wall_below_window", (-win_w / 2, 0, 0), (1, 0, 0), (0, 0, 1), win_w, sill, nx, max(1, nz // 2), (0, 1, 0), rho_front)
    if height > head:
        patches += _surface_grid("near_wall_above_window", (-win_w / 2, 0, head), (1, 0, 0), (0, 0, 1), win_w, height - head, nx, max(1, nz // 2), (0, 1, 0), rho_front)
    return patches


def sky_direction_from_receiver(
    receiver: Vec3, window_point: Vec3, window_azimuth_deg: float
) -> tuple[float, float, Vec3, float]:
    vec = sub(window_point, receiver)
    r = norm(vec)
    d = scale(vec, 1.0 / r)
    az, alt = local_direction_to_az_alt(d[0], d[1], d[2], window_azimuth_deg)
    return az, alt, d, r


def window_radiance_for_ray(
    receiver: Vec3,
    window_point: Vec3,
    window_azimuth_deg: float,
    sky_state: SkyState,
    skyline: Skyline,
    transmittance: float,
) -> tuple[float, float, float]:
    az, alt, direction_receiver_to_window, distance = sky_direction_from_receiver(
        receiver, window_point, window_azimuth_deg
    )
    if alt <= max(0.0, skyline.elevation_at(az)):
        return 0.0, distance, 0.0
    luminance = sky_luminance_for_direction(alt, az, sky_state) * transmittance
    return luminance, distance, alt


def irradiance_from_window(
    receiver_pos: Vec3,
    receiver_normal: Vec3,
    window_patches: Sequence[WindowPatch],
    config: dict,
    sky_state: SkyState,
    skyline: Skyline,
) -> float:
    win = config["window"]
    azimuth = float(win["azimuth_deg"])
    tau = float(win["visible_transmittance"])
    total = 0.0
    for patch in window_patches:
        luminance, distance, _ = window_radiance_for_ray(
            receiver_pos, patch.pos, azimuth, sky_state, skyline, tau
        )
        if luminance <= 0.0:
            continue
        # From pane to receiver, inward normal is local +y.
        pane_to_receiver = unit(sub(receiver_pos, patch.pos))
        cos_window = max(0.0, pane_to_receiver[1])
        # Receiver normal points from its surface into the room.
        receiver_to_window = scale(pane_to_receiver, -1.0)
        cos_receiver = max(0.0, dot(receiver_normal, receiver_to_window))
        total += luminance * cos_window * cos_receiver * patch.area_m2 / (distance * distance)
    return total


def build_view_factor_matrix(patches: Sequence[SurfacePatch]) -> list[list[float]]:
    """Point-patch view-factor kernel F[i][j] = E_i due to unit L_j."""
    matrix = [[0.0 for _ in patches] for _ in patches]
    for i, receiver in enumerate(patches):
        for j, source in enumerate(patches):
            if i == j:
                continue
            delta = sub(source.pos, receiver.pos)
            r = norm(delta)
            direction = scale(delta, 1.0 / r)
            cos_receiver = max(0.0, dot(receiver.normal, direction))
            cos_source = max(0.0, dot(source.normal, scale(direction, -1.0)))
            if cos_receiver > 0.0 and cos_source > 0.0:
                matrix[i][j] = cos_receiver * cos_source * source.area_m2 / (r * r)
    return matrix


def solve_diffuse_radiosity(
    direct_irradiance: Sequence[float],
    patches: Sequence[SurfacePatch],
    view_factors: Sequence[Sequence[float]],
    max_iterations: int = 60,
    tolerance: float = 1e-7,
) -> tuple[list[float], int, bool]:
    """Solve L_i = rho_i/pi * (E_window_i + sum_j F_ij L_j)."""
    luminance = [p.reflectance * max(0.0, direct_irradiance[i]) / PI for i, p in enumerate(patches)]
    converged = False
    for iteration in range(1, max_iterations + 1):
        updated = []
        max_delta = 0.0
        for i, patch in enumerate(patches):
            incident = max(0.0, direct_irradiance[i])
            row = view_factors[i]
            incident += sum(row[j] * luminance[j] for j in range(len(patches)))
            value = patch.reflectance * incident / PI
            updated.append(value)
            max_delta = max(max_delta, abs(value - luminance[i]))
        luminance = updated
        if max_delta <= tolerance:
            converged = True
            return luminance, iteration, converged
    return luminance, max_iterations, converged


def illuminance_at_eye_from_surfaces(
    eye: EyeGeometry, patches: Sequence[SurfacePatch], luminances: Sequence[float]
) -> float:
    total = 0.0
    for patch, luminance in zip(patches, luminances):
        delta = sub(patch.pos, eye.pos)
        r = norm(delta)
        direction_eye_to_patch = scale(delta, 1.0 / r)
        cos_eye = max(0.0, dot(eye.normal, direction_eye_to_patch))
        cos_patch = max(0.0, dot(patch.normal, scale(direction_eye_to_patch, -1.0)))
        if cos_eye > 0.0 and cos_patch > 0.0:
            total += luminance * cos_eye * cos_patch * patch.area_m2 / (r * r)
    return total


def read_skyline_csv(path: Path | None) -> Skyline:
    if path is None or not path.exists():
        # Explicitly a placeholder: flat astronomical horizon, no local skyline.
        return Skyline(tuple(range(0, 360, 5)), tuple(0.0 for _ in range(72)), "flat-placeholder")
    azimuths, elevations = [], []
    with path.open("r", newline="", encoding="utf-8-sig") as f:
        reader = csv.DictReader(f)
        required = {"azimuth_deg", "obstruction_elevation_deg"}
        if not required.issubset(reader.fieldnames or []):
            raise ValueError(f"Skyline CSV must contain columns {sorted(required)}")
        for row in reader:
            az = float(row["azimuth_deg"]) % 360.0
            el = float(row["obstruction_elevation_deg"])
            if not -10.0 <= el <= 90.0:
                raise ValueError(f"Skyline elevation outside [-10, 90] degrees: {el}")
            azimuths.append(az)
            elevations.append(el)
    if not azimuths:
        raise ValueError("Skyline CSV contains no samples")
    return Skyline(tuple(azimuths), tuple(elevations), f"csv:{path}")


def parse_timestamp(value: str) -> datetime:
    text = value.strip().replace("Z", "+00:00")
    dt = datetime.fromisoformat(text)
    if dt.tzinfo is None:
        raise ValueError(f"Timestamp must include UTC offset or Z: {value}")
    return dt.astimezone(timezone.utc)


def read_weather_csv(path: Path) -> list[WeatherSample]:
    result: list[WeatherSample] = []
    with path.open("r", newline="", encoding="utf-8-sig") as f:
        reader = csv.DictReader(f)
        fields = set(reader.fieldnames or [])
        if "timestamp_utc" not in fields:
            raise ValueError("Weather CSV requires timestamp_utc")
        has_lux = "diffuse_horizontal_illuminance_lux" in fields
        has_wm2 = "diffuse_radiation_w_m2" in fields and "luminous_efficacy_lm_per_w" in fields
        if not has_lux and not has_wm2:
            raise ValueError(
                "Weather CSV requires diffuse_horizontal_illuminance_lux, or both "
                "diffuse_radiation_w_m2 and luminous_efficacy_lm_per_w"
            )
        for row in reader:
            if not row.get("timestamp_utc"):
                continue
            if has_lux and row.get("diffuse_horizontal_illuminance_lux", "").strip():
                lux = float(row["diffuse_horizontal_illuminance_lux"])
                source = row.get("source", "lux-input") or "lux-input"
            elif has_wm2 and row.get("diffuse_radiation_w_m2", "").strip() and row.get("luminous_efficacy_lm_per_w", "").strip():
                # This conversion is a configurable approximation; for twilight,
                # measured illuminance in lux is preferred.
                lux = float(row["diffuse_radiation_w_m2"]) * float(row["luminous_efficacy_lm_per_w"])
                source = row.get("source", "irradiance-converted") or "irradiance-converted"
            else:
                continue
            if lux < 0:
                raise ValueError("Diffuse horizontal illuminance cannot be negative")
            sky_type_text = row.get("cie_sky_type", "").strip()
            sky_type = int(sky_type_text) if sky_type_text else None
            if sky_type is not None and not 1 <= sky_type <= 16:
                raise ValueError(f"Invalid CIE sky type {sky_type}; expected 1..16")
            result.append(WeatherSample(parse_timestamp(row["timestamp_utc"]), lux, source, sky_type))
    result.sort(key=lambda x: x.timestamp_utc)
    if not result:
        raise ValueError("Weather CSV contains no usable samples")
    for a, b in zip(result, result[1:]):
        if a.timestamp_utc == b.timestamp_utc:
            raise ValueError(f"Duplicate weather timestamp: {a.timestamp_utc.isoformat()}")
    return result


def interpolate_weather(samples: Sequence[WeatherSample], step_minutes: int) -> list[WeatherSample]:
    if step_minutes <= 0:
        raise ValueError("step_minutes must be positive")
    if len(samples) < 2:
        return list(samples)
    step = step_minutes * 60
    start = samples[0].timestamp_utc.timestamp()
    end = samples[-1].timestamp_utc.timestamp()
    by_epoch = [s.timestamp_utc.timestamp() for s in samples]
    result = []
    i = 0
    t = start
    while t <= end + 1e-6:
        while i < len(by_epoch) - 2 and by_epoch[i + 1] < t:
            i += 1
        a, b = samples[i], samples[min(i + 1, len(samples) - 1)]
        ta, tb = by_epoch[i], by_epoch[min(i + 1, len(samples) - 1)]
        if tb <= ta:
            lux = a.diffuse_horizontal_illuminance_lux
        else:
            f = clamp((t - ta) / (tb - ta), 0.0, 1.0)
            lux = a.diffuse_horizontal_illuminance_lux + f * (b.diffuse_horizontal_illuminance_lux - a.diffuse_horizontal_illuminance_lux)
        sky_type = a.cie_sky_type if (tb <= ta or f < 0.5) else b.cie_sky_type
        result.append(WeatherSample(datetime.fromtimestamp(t, timezone.utc), lux, "linear-interpolation", sky_type))
        t += step
    if result[-1].timestamp_utc != samples[-1].timestamp_utc:
        result.append(samples[-1])
    return result


def compute_one_timestep(
    sample: WeatherSample,
    config: dict,
    skyline: Skyline,
    window_patches: Sequence[WindowPatch],
    room_patches: Sequence[SurfacePatch],
    view_factors: Sequence[Sequence[float]],
    eye: EyeGeometry,
) -> dict:
    sky_state = make_sky_state(sample, config)
    # Direct diffuse path through the window to the eye plane.
    direct_window = irradiance_from_window(
        eye.pos, eye.normal, window_patches, config, sky_state, skyline
    )
    # Irradiance of all diffuse room surfaces from the window.
    surface_direct = [
        irradiance_from_window(p.pos, p.normal, window_patches, config, sky_state, skyline)
        for p in room_patches
    ]
    radiosity, iterations, converged = solve_diffuse_radiosity(
        surface_direct,
        room_patches,
        view_factors,
        max_iterations=int(config.get("model", {}).get("radiosity_max_iterations", 60)),
        tolerance=float(config.get("model", {}).get("radiosity_tolerance", 1e-7)),
    )
    reflected = illuminance_at_eye_from_surfaces(eye, room_patches, radiosity)
    local = ZoneInfo(config["location"]["timezone"])
    local_dt = sample.timestamp_utc.astimezone(local)
    unix = sample.timestamp_utc.timestamp()
    return {
        "timestamp_utc": sample.timestamp_utc.isoformat().replace("+00:00", "Z"),
        "local_time": local_dt.isoformat(),
        "unix_posix_s": f"{unix:.6f}",
        "dhi_lux": f"{sample.diffuse_horizontal_illuminance_lux:.6f}",
        "sun_altitude_deg": f"{sky_state.sun_altitude_deg:.6f}",
        "sun_azimuth_deg": f"{sky_state.sun_azimuth_deg:.6f}",
        "cie_sky_type_used": str(sky_state.cie_sky_type),
        "sky_model_note": sky_state.note,
        "window_direct_diffuse_lux": f"{direct_window:.6f}",
        "room_reflected_diffuse_lux": f"{reflected:.6f}",
        "eye_total_diffuse_lux": f"{direct_window + reflected:.6f}",
        "skyline_provenance": skyline.provenance,
        "weather_source": sample.source,
        "radiosity_iterations": str(iterations),
        "radiosity_converged": str(converged).lower(),
    }


def threshold_crossing(
    rows: Sequence[dict], threshold_lux: float, hold_minutes: float,
    timezone_name: str = "Europe/Moscow",
) -> dict | None:
    """Find first interpolated threshold crossing sustained for hold_minutes.

    The output is constrained by the temporal resolution of the weather data.
    A linearly interpolated crossing is not a sub-sample measurement.
    """
    if len(rows) < 2:
        return None
    times = [datetime.fromisoformat(r["timestamp_utc"].replace("Z", "+00:00")).timestamp() for r in rows]
    vals = [float(r["eye_total_diffuse_lux"]) for r in rows]
    hold_s = hold_minutes * 60.0
    if vals[0] >= threshold_lux:
        cross = times[0]
        status = "already_above_at_input_start"
        i = 0
    else:
        status = "crossing_sustained_at_sample_resolution"
        i = 1
    for i in range(i, len(rows)):
        crossed = (i == 0 and vals[0] >= threshold_lux) or (
            i > 0 and vals[i - 1] < threshold_lux <= vals[i]
        )
        if crossed:
            if i == 0:
                cross = times[0]
            elif vals[i] == vals[i - 1]:
                cross = times[i]
            else:
                f = (threshold_lux - vals[i - 1]) / (vals[i] - vals[i - 1])
                cross = times[i - 1] + f * (times[i] - times[i - 1])
            end = cross + hold_s
            # Verify all input samples and the linearly interpolated hold endpoint.
            j = i
            sustained = True
            while j < len(times) and times[j] < end:
                if vals[j] < threshold_lux:
                    sustained = False
                    break
                j += 1
            if sustained:
                if times[-1] < end:
                    sustained = False
                elif j < len(times):
                    if j == 0:
                        endpoint_value = vals[0]
                    else:
                        span = times[j] - times[j - 1]
                        f_end = 0.0 if span <= 0 else (end - times[j - 1]) / span
                        endpoint_value = vals[j - 1] + f_end * (vals[j] - vals[j - 1])
                    if endpoint_value < threshold_lux:
                        sustained = False
            if sustained:
                dt_utc = datetime.fromtimestamp(cross, timezone.utc)
                dt_local = dt_utc.astimezone(ZoneInfo(timezone_name))
                return {
                    "threshold_lux": threshold_lux,
                    "hold_minutes": hold_minutes,
                    "timestamp_utc": dt_utc.isoformat().replace("+00:00", "Z"),
                    "local_time": dt_local.isoformat(),
                    "unix_posix_s": f"{cross:.6f}",
                    "validation_end_unix_posix_s": f"{end:.6f}",
                    "status": status,
                }
    return None


def write_csv(path: Path, rows: Sequence[dict]) -> None:
    if not rows:
        raise ValueError("No rows to write")
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        writer.writeheader()
        writer.writerows(rows)


def write_profile(
    config: dict,
    weather: Sequence[WeatherSample],
    skyline: Skyline,
    out_path: Path,
    thresholds: Sequence[float],
    hold_minutes: float,
    step_minutes: int | None,
) -> dict:
    source_step_seconds = min(
        (b.timestamp_utc - a.timestamp_utc).total_seconds()
        for a, b in zip(weather, weather[1:])
    ) if len(weather) > 1 else None
    if step_minutes:
        weather = interpolate_weather(weather, step_minutes)
    room = config["room"]
    window = config["window"]
    if float(window["width_m"]) > float(room["width_m"]):
        raise ValueError("Window width cannot exceed room width in this room-box model")
    tau = float(window["visible_transmittance"])
    if not 0.0 <= tau <= 1.0:
        raise ValueError("window.visible_transmittance must be between 0 and 1")
    for surface_name, reflectance in room["reflectance"].items():
        if not 0.0 <= float(reflectance) < 1.0:
            raise ValueError(f"room.reflectance.{surface_name} must be in [0, 1)")
    eye = compute_eye_geometry(config)
    if not (-float(room["width_m"]) / 2 <= eye.pos[0] <= float(room["width_m"]) / 2):
        raise ValueError("Computed eye point is outside the room width; check bed position/rotation")
    if not (0 < eye.pos[1] < float(room["depth_m"])):
        raise ValueError("Computed eye point is outside the room depth; check bed distance/rotation")
    if not (0 < eye.pos[2] < float(room["height_m"])):
        raise ValueError("Eye height must be within the room")
    window_patches = make_window_patches(config)
    room_patches = make_room_surface_patches(config)
    view_factors = build_view_factor_matrix(room_patches)
    rows = [
        compute_one_timestep(s, config, skyline, window_patches, room_patches, view_factors, eye)
        for s in weather
    ]
    write_csv(out_path, rows)

    events = {}
    for threshold in thresholds:
        events[str(threshold)] = threshold_crossing(
            rows, threshold, hold_minutes, config["location"]["timezone"]
        )
    summary = {
        "model": "CIE-general-sky-types-1..16 + window transfer + diffuse room radiosity",
        "model_version": "0.2.0",
        "address": config["location"].get("address"),
        "coordinates": {
            "address_marker_latitude_deg": config["location"]["latitude_deg"],
            "address_marker_longitude_deg": config["location"]["longitude_deg"],
            "window_offset_east_m": config["location"].get("window_offset_east_m", 0.0),
            "window_offset_north_m": config["location"].get("window_offset_north_m", 0.0),
            "window_offset_status": config["location"].get("window_offset_status", "unspecified"),
        },
        "timezone": config["location"]["timezone"],
        "observer_height": {
            "floor_index": config["location"].get("floor_index"),
            "window_height_above_ground_m": config["location"].get("window_height_above_ground_m"),
            "observer_ground_elevation_m": config["location"].get("observer_ground_elevation_m"),
        },
        "window": {
            "azimuth_deg": config["window"]["azimuth_deg"],
            "width_m": config["window"]["width_m"],
            "height_m": config["window"]["height_m"],
            "sill_height_m": config["window"]["sill_height_m"],
            "visible_transmittance": config["window"]["visible_transmittance"],
            "geometry_status": config["window"].get("orientation_status", "unspecified"),
            "glazing_status": config["window"].get("glazing_status", "unspecified"),
        },
        "room": {
            "width_m": config["room"]["width_m"],
            "depth_m": config["room"]["depth_m"],
            "height_m": config["room"]["height_m"],
            "geometry_status": config["room"].get("geometry_status", "unspecified"),
            "reflectance": config["room"]["reflectance"],
        },
        "configuration_status": {
            "location_geometry": config["location"].get("geometry_status", "unspecified"),
            "room_geometry": config["room"].get("geometry_status", "unspecified"),
            "window_orientation": config["window"].get("orientation_status", "unspecified"),
            "window_glazing": config["window"].get("glazing_status", "unspecified"),
        },
        "eye_measurement_plane": {
            "azimuth_deg": config["bed"].get("eye_plane_azimuth_deg"),
            "elevation_deg": config["bed"].get("eye_plane_elevation_deg", 90.0),
            "normal_local": list(eye.normal),
        },
        "bed": {
            "distance_from_window_m": config["bed"]["distance_from_window_m"],
            "rotation_deg": config["bed"].get("rotation_deg", 0.0),
            "lateral_offset_m": config["bed"].get("lateral_offset_m", 0.0),
            "eye_point_room_local_m": list(eye.pos),
        },
        "skyline_provenance": skyline.provenance,
        "weather_samples": len(weather),
        "weather_source_types": sorted({s.source for s in weather}),
        "source_weather_resolution_seconds": source_step_seconds,
        "output_sample_resolution_seconds": min(
            (b.timestamp_utc - a.timestamp_utc).total_seconds()
            for a, b in zip(weather, weather[1:])
        ) if len(weather) > 1 else None,
        "threshold_crossings": events,
        "limitations": [
            "CIE standard general-sky types 1..15 use the approximate NOAA solar position for angular distribution; type 16 is traditional overcast.",
            "Numerical DHI normalization for CIE types 1..15 uses configurable altitude/azimuth quadrature; this is numerical integration accuracy, not measurement accuracy.",
            "When the Sun is below the horizon, types 1..15 are replaced by type 16; this is not a physical twilight radiative-transfer model.",
            "The absolute sky brightness comes from the supplied diffuse-horizontal illuminance input.",
            "OSM-derived building heights may be inferred from building:levels and are not survey-grade.",
            "Terrain horizon comes from the supplied DTM when present; otherwise terrain is flat apart from explicit obstacle ground elevations.",
            "Direct solar beam is not included; the model targets diffuse morning sky light.",
            "Interior radiosity is diffuse-Lambertian; furniture, curtains, internal partitions and local occlusion are not modelled.",
            "Lux at the eye plane is not a validated biological wake threshold and does not model closed-eyelid spectral transmission.",
        ],
        "output_csv": str(out_path),
    }
    summary_path = out_path.with_suffix(".summary.json")
    summary_path.write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    return summary


def local_enu_from_latlon(
    lat: float, lon: float, origin_lat: float, origin_lon: float
) -> Vec2:
    lat0 = math.radians(origin_lat)
    east = EARTH_RADIUS_M * math.radians(lon - origin_lon) * math.cos(lat0)
    north = EARTH_RADIUS_M * math.radians(lat - origin_lat)
    return east, north


def ray_segment_distance(origin: Vec2, direction: Vec2, p: Vec2, q: Vec2) -> float | None:
    """Positive ray distance to a 2D segment, in metres."""
    sx, sy = q[0] - p[0], q[1] - p[1]
    px, py = p[0] - origin[0], p[1] - origin[1]
    denom = direction[0] * sy - direction[1] * sx
    if abs(denom) < 1e-10:
        return None
    t = (px * sy - py * sx) / denom
    u = (px * direction[1] - py * direction[0]) / denom
    if t >= 0 and -1e-9 <= u <= 1.0 + 1e-9:
        return t
    return None


def polygon_ray_distance(origin: Vec2, direction: Vec2, polygon: Sequence[Vec2]) -> float | None:
    hits = []
    for a, b in zip(polygon, list(polygon[1:]) + [polygon[0]]):
        t = ray_segment_distance(origin, direction, a, b)
        if t is not None:
            hits.append(t)
    return min(hits) if hits else None


def _feature_height_m(properties: dict, fallback_floor_height_m: float) -> tuple[float | None, str]:
    for key in ("height", "building:height", "render_height"):
        value = parse_number_with_unit(properties.get(key))
        if value is not None and value > 0:
            return value, f"tag:{key}"
    levels = parse_number_with_unit(properties.get("building:levels") or properties.get("levels"))
    if levels is not None and levels > 0:
        return levels * fallback_floor_height_m, "estimated:building-levels"
    return None, "missing"


def _geometry_polygons(geometry: dict) -> list[list[tuple[float, float]]]:
    kind = geometry.get("type")
    coords = geometry.get("coordinates", [])
    if kind == "Polygon":
        if coords:
            return [coords[0]]
    elif kind == "MultiPolygon":
        return [poly[0] for poly in coords if poly]
    return []


def _overpass_elements_as_features(data: dict) -> list[dict]:
    features = []
    for element in data.get("elements", []):
        if element.get("type") != "way" or not element.get("geometry"):
            continue
        points = [[p["lon"], p["lat"]] for p in element["geometry"] if "lon" in p and "lat" in p]
        if len(points) < 4:
            continue
        if points[0] != points[-1]:
            points.append(points[0])
        features.append({
            "type": "Feature",
            "properties": {**element.get("tags", {}), "osm_id": element.get("id")},
            "geometry": {"type": "Polygon", "coordinates": [points]},
        })
    return features


def build_skyline_from_features(
    features: Iterable[dict],
    latitude_deg: float,
    longitude_deg: float,
    observer_height_above_ground_m: float,
    observer_ground_elevation_m: float = 0.0,
    azimuth_step_deg: float = 1.0,
    fallback_floor_height_m: float = 3.0,
    exclude_near_origin_m: float = 4.0,
    observer_offset_east_m: float = 0.0,
    observer_offset_north_m: float = 0.0,
) -> tuple[Skyline, dict]:
    if not 0 < azimuth_step_deg <= 10:
        raise ValueError("azimuth_step_deg must be in (0, 10]")
    # Shift the observer from the address geocode to the actual window plane.
    # The equirectangular offset is adequate for the local (< few km) radius.
    origin_lat = latitude_deg + math.degrees(observer_offset_north_m / EARTH_RADIUS_M)
    origin_lon = longitude_deg + math.degrees(
        observer_offset_east_m /
        (EARTH_RADIUS_M * max(1e-9, math.cos(math.radians(latitude_deg))))
    )
    skyline_values: dict[float, float] = {}
    height_sources: dict[str, int] = {}
    missing_height = 0
    used = 0
    excluded_near_origin = 0
    def contains_origin(poly: Sequence[Vec2]) -> bool:
        inside = False
        x0, y0 = 0.0, 0.0
        j = len(poly) - 1
        for i in range(len(poly)):
            xi, yi = poly[i]
            xj, yj = poly[j]
            intersects = ((yi > y0) != (yj > y0)) and (
                x0 < (xj - xi) * (y0 - yi) / ((yj - yi) or EPS) + xi
            )
            if intersects:
                inside = not inside
            j = i
        return inside

    def distance_origin_to_polygon(poly: Sequence[Vec2]) -> float:
        if contains_origin(poly):
            return 0.0
        minimum = math.inf
        for a, b in zip(poly, list(poly[1:]) + [poly[0]]):
            vx, vy = b[0] - a[0], b[1] - a[1]
            denom = vx * vx + vy * vy
            if denom <= EPS:
                distance = math.hypot(a[0], a[1])
            else:
                t = clamp(-(a[0] * vx + a[1] * vy) / denom, 0.0, 1.0)
                qx, qy = a[0] + t * vx, a[1] + t * vy
                distance = math.hypot(qx, qy)
            minimum = min(minimum, distance)
        return minimum

    for feature in features:
        props = feature.get("properties", {}) or {}
        geometry = feature.get("geometry", {}) or {}
        polygons = _geometry_polygons(geometry)
        local_polygons = [
            [local_enu_from_latlon(float(p[1]), float(p[0]), origin_lat, origin_lon) for p in ring]
            for ring in polygons
        ]
        # The target building itself can be returned by the radius query. It
        # must not become an artificial 360-degree obstruction from its roof.
        if any(
            distance_origin_to_polygon(poly) <= exclude_near_origin_m
            for poly in local_polygons if len(poly) >= 3
        ):
            excluded_near_origin += 1
            continue
        height, source = _feature_height_m(props, fallback_floor_height_m)
        if height is None:
            missing_height += 1
            continue
        height_sources[source] = height_sources.get(source, 0) + 1
        ground = parse_number_with_unit(props.get("terrain_elevation_m") or props.get("ground_elevation_m"))
        if ground is None:
            ground = observer_ground_elevation_m  # flat-terrain assumption
        top_abs = ground + height
        used += 1
        for polygon in local_polygons:
            if len(polygon) < 3:
                continue
            for i in range(int(round(360.0 / azimuth_step_deg))):
                az = i * azimuth_step_deg
                ar = math.radians(az)
                direction = (math.sin(ar), math.cos(ar))
                distance = polygon_ray_distance((0.0, 0.0), direction, polygon)
                if distance is None or distance <= 0.5:
                    continue
                angle = math.degrees(math.atan2(top_abs - (observer_ground_elevation_m + observer_height_above_ground_m), distance))
                if angle > skyline_values.get(az, 0.0):
                    skyline_values[az] = angle
    count = int(round(360.0 / azimuth_step_deg))
    azimuths = tuple(i * azimuth_step_deg for i in range(count))
    elevations = tuple(skyline_values.get(az, 0.0) for az in azimuths)
    metadata = {
        "features_used": used,
        "features_missing_height": missing_height,
        "features_excluded_near_observer": excluded_near_origin,
        "height_sources": height_sources,
        "azimuth_step_deg": azimuth_step_deg,
        "observer_offset_east_m": observer_offset_east_m,
        "observer_offset_north_m": observer_offset_north_m,
        "observer_origin_latitude_deg": origin_lat,
        "observer_origin_longitude_deg": origin_lon,
        "terrain_assumption": "feature terrain elevation if present; otherwise flat at observer ground elevation",
        "quality": "mixed" if any(k.startswith("estimated:") for k in height_sources) or missing_height else "tagged-heights-only",
    }
    return Skyline(azimuths, elevations, "osm-geometry-derived"), metadata


def load_features(path: Path) -> list[dict]:
    data = json.loads(path.read_text(encoding="utf-8"))
    if data.get("type") == "FeatureCollection":
        return list(data.get("features", []))
    if "elements" in data:
        return _overpass_elements_as_features(data)
    raise ValueError("Input must be GeoJSON FeatureCollection or Overpass JSON with elements")




def _offset_latlon(
    latitude_deg: float, longitude_deg: float,
    east_m: float = 0.0, north_m: float = 0.0,
) -> tuple[float, float]:
    """Apply a local ENU offset to WGS84 coordinates (suitable for short offsets)."""
    lat = latitude_deg + math.degrees(north_m / EARTH_RADIUS_M)
    lon = longitude_deg + math.degrees(
        east_m / (EARTH_RADIUS_M * max(1e-9, math.cos(math.radians(latitude_deg))))
    )
    return lat, lon


def terrain_skyline_from_geotiff(
    path: Path,
    features: list[dict],
    latitude_deg: float,
    longitude_deg: float,
    window_height_above_ground_m: float,
    observer_offset_east_m: float = 0.0,
    observer_offset_north_m: float = 0.0,
    azimuth_step_deg: float = 1.0,
    radius_m: float = 3000.0,
    sample_step_m: float = 15.0,
) -> tuple[Skyline, float, dict]:
    """Build terrain horizon from a bare-earth DTM GeoTIFF.

    Optional dependencies: rasterio and pyproj. Buildings must be supplied
    separately (e.g. OSM); this function enriches their ground elevations and
    returns a terrain-only obstruction profile.
    """
    if not 0 < azimuth_step_deg <= 10:
        raise ValueError("azimuth_step_deg must be in (0, 10]")
    if radius_m <= 0 or sample_step_m <= 0:
        raise ValueError("terrain radius and sample step must be positive")
    try:
        import numpy as np
        import rasterio
        from pyproj import Geod, Transformer
    except ImportError as exc:
        raise RuntimeError(
            "GeoTIFF terrain support requires optional packages: pip install rasterio pyproj numpy"
        ) from exc

    origin_lat, origin_lon = _offset_latlon(
        latitude_deg, longitude_deg, observer_offset_east_m, observer_offset_north_m
    )
    horizon: dict[float, float] = {}
    feature_samples = 0
    feature_nodata = 0
    with rasterio.open(path) as ds:
        if ds.crs is None:
            raise ValueError("Terrain GeoTIFF must define a CRS")
        transformer = Transformer.from_crs("EPSG:4326", ds.crs, always_xy=True)
        geod = Geod(ellps="WGS84")

        def sample_elevation(lat: float, lon: float) -> float | None:
            x, y = transformer.transform(lon, lat)
            row, col = ds.index(x, y)
            if row < 0 or col < 0 or row >= ds.height or col >= ds.width:
                return None
            value = next(ds.sample([(x, y)], indexes=1, masked=True))[0]
            if np.ma.is_masked(value):
                return None
            result = float(value)
            if not math.isfinite(result) or (ds.nodata is not None and math.isclose(result, float(ds.nodata))):
                return None
            return result

        observer_ground = sample_elevation(origin_lat, origin_lon)
        if observer_ground is None:
            raise ValueError("Terrain GeoTIFF has no valid elevation at the selected window point")
        observer_abs = observer_ground + window_height_above_ground_m

        # Populate building ground elevations from the DTM where OSM does not
        # already carry an explicit terrain elevation. Approximate footprint
        # centroid is adequate for this purpose, not cadastral surveying.
        for feature in features:
            props = feature.setdefault("properties", {})
            if props.get("terrain_elevation_m") is not None or props.get("ground_elevation_m") is not None:
                continue
            polygons = _geometry_polygons(feature.get("geometry", {}) or {})
            if not polygons or not polygons[0]:
                continue
            ring = polygons[0]
            lon_c = sum(float(pt[0]) for pt in ring) / len(ring)
            lat_c = sum(float(pt[1]) for pt in ring) / len(ring)
            elevation = sample_elevation(lat_c, lon_c)
            if elevation is None:
                feature_nodata += 1
            else:
                props["terrain_elevation_m"] = elevation
                feature_samples += 1

        count = int(round(360.0 / azimuth_step_deg))
        for i in range(count):
            az = i * azimuth_step_deg
            max_angle = -10.0
            distance = sample_step_m
            while distance <= radius_m + 1e-9:
                lon_p, lat_p, _ = geod.fwd(origin_lon, origin_lat, az, distance)
                elevation = sample_elevation(lat_p, lon_p)
                if elevation is not None:
                    angle = math.degrees(math.atan2(elevation - observer_abs, distance))
                    if angle > max_angle:
                        max_angle = angle
                distance += sample_step_m
            horizon[az] = max_angle

    azimuths = tuple(i * azimuth_step_deg for i in range(int(round(360.0 / azimuth_step_deg))))
    elevations = tuple(horizon.get(az, 0.0) for az in azimuths)
    metadata = {
        "source": str(path),
        "vertical_reference": "as encoded in input raster; verify datum",
        "observer_ground_elevation_m": observer_ground,
        "observer_absolute_window_height_m": observer_abs,
        "observer_latitude_deg": origin_lat,
        "observer_longitude_deg": origin_lon,
        "radius_m": radius_m,
        "sample_step_m": sample_step_m,
        "azimuth_step_deg": azimuth_step_deg,
        "building_ground_elevations_sampled": feature_samples,
        "building_ground_elevations_nodata": feature_nodata,
        "terrain_surface_requirement": "bare-earth DTM; do not use DSM with buildings if also importing OSM buildings",
    }
    return Skyline(azimuths, elevations, f"terrain-geotiff:{path}"), observer_ground, metadata


def merge_skylines(skylines: Sequence[Skyline], azimuth_step_deg: float = 1.0) -> Skyline:
    """Combine independent obstruction sources by taking the highest horizon."""
    if not skylines:
        return Skyline(tuple(range(0, 360, 5)), tuple(0.0 for _ in range(72)), "flat-placeholder")
    if not 0 < azimuth_step_deg <= 10:
        raise ValueError("azimuth_step_deg must be in (0, 10]")
    count = int(round(360.0 / azimuth_step_deg))
    azimuths = tuple(i * azimuth_step_deg for i in range(count))
    elevations = tuple(max(s.elevation_at(az) for s in skylines) for az in azimuths)
    provenance = "+".join(s.provenance for s in skylines)
    return Skyline(azimuths, elevations, provenance)


def fetch_overpass_buildings(lat: float, lon: float, radius_m: int, timeout_s: int = 60) -> dict:
    """Fetch OSM building ways. Network is optional and may be rate-limited."""
    query = (
        "[out:json][timeout:45];"
        f'way["building"](around:{int(radius_m)},{lat:.7f},{lon:.7f});'
        f'way["building:part"](around:{int(radius_m)},{lat:.7f},{lon:.7f});'
        "out body geom;"
    )
    request = urllib.request.Request(
        "https://overpass-api.de/api/interpreter",
        data=urllib.parse.urlencode({"data": query}).encode("ascii"),
        headers={"User-Agent": "DaylightWakeupModel/0.1 (local daylight research)"},
        method="POST",
    )
    with urllib.request.urlopen(request, timeout=timeout_s) as response:
        return json.loads(response.read().decode("utf-8"))


def write_skyline_csv(path: Path, skyline: Skyline) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["azimuth_deg", "obstruction_elevation_deg"])
        writer.writerows(zip(skyline.azimuths_deg, skyline.elevations_deg))


def default_config() -> dict:
    return {
        "location": {
            "address": "Судостроительная улица, 27к3, Москва, Россия",
            "latitude_deg": 55.684391,
            "longitude_deg": 37.678478,
            "window_offset_east_m": 0.0,
            "window_offset_north_m": 0.0,
            "window_offset_status": "unknown; address marker is used until facade/window point is measured",
            "timezone": "Europe/Moscow",
            "observer_ground_elevation_m": 0.0,
            "floor_index": 7,
            "floor_to_floor_m": 2.65,
            "window_height_above_ground_m": 17.50,
            "geometry_status": "provisional; verify with floor plan or measurement",
        },
        "room": {
            "width_m": 4.5,
            "depth_m": 8.2,
            "height_m": 2.65,
            "reflectance": {"walls": 0.60, "floor": 0.25, "ceiling": 0.80, "window_wall": 0.60},
            "geometry_status": "example values; replace with measurements",
        },
        "window": {
            "azimuth_deg": 315.0,
            "width_m": 1.80,
            "height_m": 1.40,
            "sill_height_m": 0.90,
            "visible_transmittance": 0.65,
            "open_area_fraction": 1.0,
            "orientation_status": "approximate NW; confirm with compass/floor plan",
            "glazing_status": "provisional; measure or obtain glazing specification",
        },
        "bed": {
            "distance_from_window_m": 7.0,
            "lateral_offset_m": 0.0,
            "rotation_deg": 0.0,
            "head_offset_from_center_m": 0.65,
            "head_end_sign": 1.0,
            "eye_height_above_floor_m": 0.75,
            "eye_plane_azimuth_deg": None,
            "eye_plane_elevation_deg": 90.0,
            "orientation_note": "rotation changes eye position; eye-plane direction defaults toward window",
        },
        "model": {
            "sky_model": "cie_general",
            "cie_sky_type": 16,
            "window_grid_x": 9,
            "window_grid_z": 7,
            "room_grid_x": 5,
            "room_grid_y": 5,
            "room_grid_z": 4,
            "radiosity_max_iterations": 60,
            "radiosity_tolerance": 1e-7,
            "sky_normalization_altitude_steps": 90,
            "sky_normalization_azimuth_steps": 360,
            "skyline_azimuth_step_deg": 1.0,
            "osm_fallback_floor_height_m": 3.0,
            "exclude_near_origin_m": 4.0,
        },
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=Path("daylight_config.json"))
    parser.add_argument("--weather", type=Path, help="CSV with UTC diffuse horizontal illuminance")
    parser.add_argument("--skyline", type=Path, default=Path("skyline.csv"))
    parser.add_argument("--out", type=Path, default=Path("daylight_profile.csv"))
    parser.add_argument("--thresholds", default="10,30,50,100", help="Exploratory lux thresholds")
    parser.add_argument("--hold-minutes", type=float, default=10.0)
    parser.add_argument("--interpolate-minutes", type=int, default=0)
    parser.add_argument("--bed-distance-m", type=float)
    parser.add_argument("--bed-rotation-deg", type=float)
    parser.add_argument("--bed-lateral-offset-m", type=float)
    parser.add_argument("--bed-head-offset-m", type=float)
    parser.add_argument("--bed-head-end-sign", type=float, choices=(-1.0, 1.0))
    parser.add_argument("--eye-height-m", type=float)
    parser.add_argument("--window-azimuth-deg", type=float)
    parser.add_argument("--window-offset-east-m", type=float)
    parser.add_argument("--window-offset-north-m", type=float)
    parser.add_argument("--fetch-osm-radius-m", type=int, default=0,
                        help="Fetch nearby OSM building ways and create skyline.csv")
    parser.add_argument("--osm-input", type=Path, help="Local Overpass JSON or GeoJSON building data")
    parser.add_argument("--terrain-dem", type=Path, help="Bare-earth DTM GeoTIFF (optional rasterio/pyproj)")
    parser.add_argument("--terrain-radius-m", type=float, default=3000.0)
    parser.add_argument("--terrain-sample-step-m", type=float, default=15.0)
    parser.add_argument("--build-skyline-only", action="store_true")
    parser.add_argument("--write-default-config", action="store_true")
    args = parser.parse_args()

    if args.write_default_config:
        args.config.write_text(json.dumps(default_config(), ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"Wrote {args.config}")
        return 0

    config = json.loads(args.config.read_text(encoding="utf-8")) if args.config.exists() else default_config()
    if args.bed_distance_m is not None:
        config["bed"]["distance_from_window_m"] = args.bed_distance_m
    if args.bed_rotation_deg is not None:
        config["bed"]["rotation_deg"] = args.bed_rotation_deg
    if args.bed_lateral_offset_m is not None:
        config["bed"]["lateral_offset_m"] = args.bed_lateral_offset_m
    if args.bed_head_offset_m is not None:
        config["bed"]["head_offset_from_center_m"] = args.bed_head_offset_m
    if args.bed_head_end_sign is not None:
        config["bed"]["head_end_sign"] = args.bed_head_end_sign
    if args.eye_height_m is not None:
        config["bed"]["eye_height_above_floor_m"] = args.eye_height_m
    if args.window_azimuth_deg is not None:
        config["window"]["azimuth_deg"] = args.window_azimuth_deg % 360.0
    if args.window_offset_east_m is not None:
        config["location"]["window_offset_east_m"] = args.window_offset_east_m
    if args.window_offset_north_m is not None:
        config["location"]["window_offset_north_m"] = args.window_offset_north_m

    osm_path = args.osm_input
    if args.fetch_osm_radius_m > 0:
        loc = config["location"]
        data = fetch_overpass_buildings(
            float(loc["latitude_deg"]), float(loc["longitude_deg"]), args.fetch_osm_radius_m
        )
        osm_path = Path("osm_buildings_overpass.json")
        osm_path.write_text(json.dumps(data), encoding="utf-8")
        print(f"Fetched OSM data: {osm_path}")

    if osm_path or args.terrain_dem:
        loc = config["location"]
        features = load_features(osm_path) if osm_path else []
        az_step = float(config.get("model", {}).get("skyline_azimuth_step_deg", 1.0))
        east_offset = float(loc.get("window_offset_east_m", 0.0))
        north_offset = float(loc.get("window_offset_north_m", 0.0))
        skyline_sources = []
        meta = {"building_geometry": None, "terrain": None}
        observer_ground = float(loc.get("observer_ground_elevation_m", 0.0))

        if args.terrain_dem:
            terrain_skyline, observer_ground, terrain_meta = terrain_skyline_from_geotiff(
                args.terrain_dem,
                features,
                float(loc["latitude_deg"]),
                float(loc["longitude_deg"]),
                float(loc["window_height_above_ground_m"]),
                east_offset,
                north_offset,
                az_step,
                args.terrain_radius_m,
                args.terrain_sample_step_m,
            )
            skyline_sources.append(terrain_skyline)
            meta["terrain"] = terrain_meta
            loc["observer_ground_elevation_m"] = observer_ground

        if features:
            building_skyline, building_meta = build_skyline_from_features(
                features,
                float(loc["latitude_deg"]),
                float(loc["longitude_deg"]),
                float(loc["window_height_above_ground_m"]),
                observer_ground,
                az_step,
                float(config.get("model", {}).get("osm_fallback_floor_height_m", 3.0)),
                float(config.get("model", {}).get("exclude_near_origin_m", 4.0)),
                east_offset,
                north_offset,
            )
            skyline_sources.append(building_skyline)
            meta["building_geometry"] = building_meta

        skyline = merge_skylines(skyline_sources, az_step)
        write_skyline_csv(args.skyline, skyline)
        meta_path = args.skyline.with_suffix(".metadata.json")
        meta["combined_provenance"] = skyline.provenance
        meta_path.write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"Wrote skyline: {args.skyline}")
        print(json.dumps(meta, ensure_ascii=False, indent=2))
        if args.build_skyline_only:
            return 0

    if args.build_skyline_only:
        parser.error("--build-skyline-only requires --osm-input, --fetch-osm-radius-m, or --terrain-dem")
    if not args.weather:
        parser.error("--weather is required unless only building the skyline")
    weather = read_weather_csv(args.weather)
    skyline = read_skyline_csv(args.skyline)
    thresholds = [float(x.strip()) for x in args.thresholds.split(",") if x.strip()]
    summary = write_profile(
        config,
        weather,
        skyline,
        args.out,
        thresholds,
        args.hold_minutes,
        args.interpolate_minutes or None,
    )
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise
