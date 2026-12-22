#!/usr/bin/env python3
"""Regenerate the four equirectangular Earth textures from pinned public-domain data."""

from __future__ import annotations

import argparse
from pathlib import Path
import struct
import zlib

import numpy as np
import rasterio
from rasterio.enums import Resampling
from rasterio.transform import from_bounds
from rasterio.warp import reproject


WIDTH = 1024
HEIGHT = 512
MAX_LAND_ELEVATION_METERS = 6100.0


def resize_nasa_image(source: Path, destination: Path) -> None:
    with rasterio.open(source) as dataset:
        if dataset.width != dataset.height * 2:
            raise ValueError(
                f"Expected a 2:1 equirectangular NASA map: {source} "
                f"({dataset.width}x{dataset.height})"
            )
        if dataset.count != 3 or any(dtype != "uint8" for dtype in dataset.dtypes):
            raise ValueError(f"Expected an 8-bit RGB NASA map: {source}")
        resized = dataset.read(
            indexes=(1, 2, 3),
            out_shape=(3, HEIGHT, WIDTH),
            resampling=Resampling.lanczos,
        )

    profile = {
        "driver": "JPEG",
        "width": WIDTH,
        "height": HEIGHT,
        "count": 3,
        "dtype": "uint8",
        "photometric": "RGB",
        "QUALITY": 92,
    }
    with rasterio.open(destination, "w", **profile) as output:
        output.write(resized)


def _png_chunk(kind: bytes, payload: bytes) -> bytes:
    return (
        struct.pack(">I", len(payload))
        + kind
        + payload
        + struct.pack(">I", zlib.crc32(kind + payload) & 0xFFFFFFFF)
    )


def write_grayscale_png(destination: Path, pixels: np.ndarray) -> None:
    if pixels.dtype != np.uint8 or pixels.ndim != 2:
        raise ValueError("Grayscale PNG input must be a two-dimensional uint8 array")
    height, width = pixels.shape
    if (width, height) != (WIDTH, HEIGHT):
        raise ValueError(f"Unexpected grayscale PNG dimensions: {width}x{height}")

    # PNG filter type 0 (None) for every row; use the standard library only.
    scanlines = b"".join(b"\x00" + row.tobytes() for row in pixels)
    header = struct.pack(">IIBBBBB", width, height, 8, 0, 0, 0, 0)
    destination.write_bytes(
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", header)
        + _png_chunk(b"IDAT", zlib.compress(scanlines, level=9))
        + _png_chunk(b"IEND", b"")
    )


def generate_elevation_and_water(source: Path, output_dir: Path) -> None:
    with rasterio.open(source) as dataset:
        if (dataset.width, dataset.height) != (21600, 10800):
            raise ValueError(f"Unexpected ETOPO grid: {dataset.width}x{dataset.height}")
        if dataset.bounds.left != -180 or dataset.bounds.right != 180:
            raise ValueError(f"Unexpected ETOPO longitude bounds: {dataset.bounds}")
        if dataset.bounds.bottom != -90 or dataset.bounds.top != 90:
            raise ValueError(f"Unexpected ETOPO latitude bounds: {dataset.bounds}")

        destination_transform = from_bounds(-180, -90, 180, 90, WIDTH, HEIGHT)
        elevation = np.zeros((HEIGHT, WIDTH), dtype=np.float32)
        reproject(
            source=rasterio.band(dataset, 1),
            destination=elevation,
            src_transform=dataset.transform,
            src_crs=dataset.crs,
            src_nodata=dataset.nodata,
            dst_transform=destination_transform,
            dst_crs=dataset.crs,
            dst_nodata=0.0,
            resampling=Resampling.average,
        )

        # Positive ETOPO ice-surface elevation is land. Negative elevation is used as
        # a water-like mask; dry below-sea-level terrain is an acknowledged approximation.
        # Area averaging preserves fractional coastline pixels.
        source_elevation = dataset.read(1)
        source_water = (source_elevation < 0.0).astype(np.uint8)
        water_fraction = np.zeros((HEIGHT, WIDTH), dtype=np.float32)
        reproject(
            source=source_water,
            destination=water_fraction,
            src_transform=dataset.transform,
            src_crs=dataset.crs,
            dst_transform=destination_transform,
            dst_crs=dataset.crs,
            resampling=Resampling.average,
        )

    del source_elevation, source_water

    water_share = float(water_fraction.mean())
    if not 0.65 <= water_share <= 0.80:
        raise ValueError(f"Implausible global water fraction: {water_share:.4f}")

    water_pixels = np.rint(np.clip(water_fraction, 0.0, 1.0) * 255.0).astype(np.uint8)
    write_grayscale_png(output_dir / "earth_water.png", water_pixels)

    land_height = np.clip(elevation, 0.0, MAX_LAND_ELEVATION_METERS)
    bump_pixels = np.rint(land_height / MAX_LAND_ELEVATION_METERS * 255.0).astype(np.uint8)
    if int(bump_pixels.max()) < 240 or int(bump_pixels.min()) != 0:
        raise ValueError("ETOPO elevation normalization produced an invalid bump map")
    write_grayscale_png(output_dir / "earth_bump.png", bump_pixels)

    print(
        "ETOPO texture summary: "
        f"water={water_share:.2%}, "
        f"bump_range={int(bump_pixels.min())}..{int(bump_pixels.max())}"
    )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--day", type=Path, required=True)
    parser.add_argument("--night", type=Path, required=True)
    parser.add_argument("--etopo", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    args = parser.parse_args()

    args.output_dir.mkdir(parents=True, exist_ok=True)
    resize_nasa_image(args.day, args.output_dir / "earth_day.jpg")
    resize_nasa_image(args.night, args.output_dir / "earth_night.jpg")
    generate_elevation_and_water(args.etopo, args.output_dir)

    for name in ("earth_day.jpg", "earth_night.jpg", "earth_bump.png", "earth_water.png"):
        with rasterio.open(args.output_dir / name) as image:
            if (image.width, image.height) != (WIDTH, HEIGHT):
                raise ValueError(
                    f"Unexpected generated texture dimensions for {name}: "
                    f"{image.width}x{image.height}"
                )
        print(f"generated {args.output_dir / name}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
