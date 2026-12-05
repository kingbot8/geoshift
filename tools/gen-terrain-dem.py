#!/usr/bin/env python3
"""Fetch AWS Open Data Terrain Tiles (Mapzen Terrarium PNG) and generate core/TerrainDemData.kt."""

from __future__ import annotations

import base64
import concurrent.futures
import gzip
import math
import pathlib
import struct
import sys
import time
import urllib.error
import urllib.request
import zlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT_FILE = ROOT / "app/src/main/java/app/geoshift/core/TerrainDemData.kt"

TILE_URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"
CHUNK_SIZE = 7500


def decode_png_rgb(data: bytes) -> tuple[int, int, int, bytearray]:
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("Invalid PNG header")
    pos = 8
    idat = bytearray()
    w = h = bd = ct = 0
    while pos < len(data):
        ln, typ = struct.unpack(">I4s", data[pos:pos + 8])
        chunk = data[pos + 8:pos + 8 + ln]
        pos += 12 + ln
        if typ == b"IHDR":
            w, h, bd, ct = struct.unpack(">IIBB", chunk[:10])
        elif typ == b"IDAT":
            idat.extend(chunk)
        elif typ == b"IEND":
            break
    if bd != 8 or ct not in (2, 6):
        raise ValueError(f"Unsupported PNG format bit_depth={bd}, color_type={ct}")
    bpp = 3 if ct == 2 else 4
    raw = zlib.decompress(bytes(idat))
    stride = w * bpp
    out = bytearray(h * stride)
    for y in range(h):
        f = raw[y * (stride + 1)]
        row = raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)]
        dst = y * stride
        prev = dst - stride
        for i in range(stride):
            x = row[i]
            a = out[dst + i - bpp] if i >= bpp else 0
            b = out[prev + i] if y > 0 else 0
            c = out[prev + i - bpp] if (y > 0 and i >= bpp) else 0
            if f == 0:
                v = x
            elif f == 1:
                v = (x + a) & 0xFF
            elif f == 2:
                v = (x + b) & 0xFF
            elif f == 3:
                v = (x + ((a + b) >> 1)) & 0xFF
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                v = (x + pr) & 0xFF
            else:
                raise ValueError(f"Unsupported PNG filter {f}")
            out[dst + i] = v
    return w, h, bpp, out


def tile_pixel(z: int, lat: float, lon: float) -> tuple[int, int, int, int, int]:
    n = 1 << z
    lat_c = max(-85.0, min(85.0, lat))
    lon_n = (((lon + 180.0) % 360.0) + 360.0) % 360.0 - 180.0
    xf = (lon_n + 180.0) / 360.0 * n
    lr = math.radians(lat_c)
    yf = (1.0 - math.log(math.tan(lr) + 1.0 / math.cos(lr)) / math.pi) / 2.0 * n
    tx = int(math.floor(xf)) % n
    ty = max(0, min(n - 1, int(math.floor(yf))))
    px = max(0, min(255, int(math.floor((xf - math.floor(xf)) * 256.0))))
    py = max(0, min(255, int(math.floor((yf - math.floor(yf)) * 256.0))))
    return z, tx, ty, px, py


def fetch_tile(key: tuple[int, int, int]) -> tuple[tuple[int, int, int], tuple[int, int, int, bytearray]]:
    z, tx, ty = key
    url = TILE_URL.format(z=z, x=tx, y=ty)
    delay = 0.5
    for attempt in range(5):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Geoshift-DEM-Generator/1.0"})
            with urllib.request.urlopen(req, timeout=20) as resp:
                return key, decode_png_rgb(resp.read())
        except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, ValueError) as e:
            if attempt == 4:
                raise RuntimeError(f"Failed fetching tile {url}: {e}") from e
            time.sleep(delay)
            delay *= 2.0
    raise AssertionError("unreachable")


def fetch_tiles(keys: set[tuple[int, int, int]]) -> dict[tuple[int, int, int], tuple[int, int, int, bytearray]]:
    tiles: dict[tuple[int, int, int], tuple[int, int, int, bytearray]] = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as pool:
        futures = [pool.submit(fetch_tile, k) for k in sorted(keys)]
        done = 0
        total = len(futures)
        for fut in concurrent.futures.as_completed(futures):
            k, decoded = fut.result()
            tiles[k] = decoded
            done += 1
            if done % 20 == 0 or done == total:
                print(f"  tiles fetched: {done}/{total}", flush=True)
    return tiles


def sample_grid(
    name: str,
    z: int,
    lat0: float,
    lat_step: float,
    rows: int,
    lon0: float,
    lon_step: float,
    cols: int,
) -> list[int]:
    coords = [
        tile_pixel(z, lat0 + r * lat_step, lon0 + c * lon_step)
        for r in range(rows)
        for c in range(cols)
    ]
    needed = {(z_, tx, ty) for z_, tx, ty, _, _ in coords}
    print(f"Fetching {name} ({rows}x{cols} = {len(coords)} points, {len(needed)} tiles at z={z})...", flush=True)
    tiles = fetch_tiles(needed)
    out: list[int] = []
    for z_, tx, ty, px, py in coords:
        w, _, bpp, buf = tiles[(z_, tx, ty)]
        idx = (py * w + px) * bpp
        elev = buf[idx] * 256.0 + buf[idx + 1] + buf[idx + 2] / 256.0 - 32768.0
        # Clamp ocean depths / negative seafloor readings to sea level (0 m).
        out.append(max(0, min(9000, int(round(elev)))))
    return out


def encode_grid(values: list[int], rows: int, cols: int) -> list[str]:
    buf = bytearray()
    for r in range(rows):
        prev = 0
        base = r * cols
        for c in range(cols):
            v = values[base + c]
            buf.extend(struct.pack(">h", v - prev))
            prev = v
    compressed = gzip.compress(bytes(buf), compresslevel=9, mtime=0)
    b64 = base64.b64encode(compressed).decode("ascii")
    return [b64[i:i + CHUNK_SIZE] for i in range(0, len(b64), CHUNK_SIZE)]


def decode_chunks(chunks: list[str], rows: int, cols: int) -> list[int]:
    raw = gzip.decompress(base64.b64decode("".join(chunks)))
    expected = rows * cols * 2
    if len(raw) != expected:
        raise ValueError(f"Expected {expected} bytes, got {len(raw)}")
    out = [0] * (rows * cols)
    off = 0
    for r in range(rows):
        prev = 0
        base = r * cols
        for c in range(cols):
            (delta,) = struct.unpack_from(">h", raw, off)
            off += 2
            v = prev + delta
            out[base + c] = v
            prev = v
    return out


def bilinear(grid: list[int], lat0: float, lat_step: float, rows: int, lon0: float, lon_step: float, cols: int, wrap_lon: bool, lat: float, lon: float) -> float:
    fr = max(0.0, min(rows - 1.0, (lat - lat0) / lat_step))
    r0 = min(rows - 2, int(math.floor(fr))) if rows > 1 else 0
    r1 = min(rows - 1, r0 + 1)
    tr = fr - r0

    if wrap_lon:
        fc = ((lon - lon0) / lon_step) % cols
        c0 = int(math.floor(fc)) % cols
        c1 = (c0 + 1) % cols
        tc = fc - math.floor(fc)
    else:
        fc = max(0.0, min(cols - 1.0, (lon - lon0) / lon_step))
        c0 = min(cols - 2, int(math.floor(fc))) if cols > 1 else 0
        c1 = min(cols - 1, c0 + 1)
        tc = fc - c0

    v00 = grid[r0 * cols + c0]
    v01 = grid[r0 * cols + c1]
    v10 = grid[r1 * cols + c0]
    v11 = grid[r1 * cols + c1]
    a = v00 + (v01 - v00) * tc
    b = v10 + (v11 - v10) * tc
    return a + (b - a) * tr


def estimate(global_grid: list[int], china_grid: list[int], lat: float, lon: float) -> float:
    lon_norm = ((lon + 180.0) % 360.0) - 180.0
    g = bilinear(global_grid, -60.0, 3.0, 47, -180.0, 3.0, 120, True, lat, lon_norm)
    if 18.0 <= lat <= 54.0 and 73.0 <= lon_norm <= 136.0:
        c = bilinear(china_grid, 18.0, 0.5, 73, 73.0, 0.5, 127, False, lat, lon_norm)
        edge = min(lat - 18.0, 54.0 - lat, lon_norm - 73.0, 136.0 - lon_norm)
        w = max(0.0, min(1.0, edge / 1.0))
        return g + (c - g) * w
    return g


def format_chunks(name: str, chunks: list[str]) -> str:
    lines = [f"    private val {name} = listOf("]
    for ch in chunks:
        lines.append(f'        "{ch}",')
    lines.append("    )")
    return "\n".join(lines)


def write_kotlin(global_chunks: list[str], china_chunks: list[str]) -> None:
    content = f"""package app.geoshift.core

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * Built-in coarse offline terrain elevation grids (MSL, metres) sampled from AWS Open Data
 * Terrain Tiles (Mapzen Terrarium PNGs). Stored as gzipped row-delta Base64 chunks inside DEX so
 * both the app and Xposed system_server processes can read them without external assets.
 */
internal object TerrainDemData {{
    const val GLOBAL_LAT_MIN = -60.0
    const val GLOBAL_LAT_STEP = 3.0
    const val GLOBAL_ROWS = 47
    const val GLOBAL_LON_MIN = -180.0
    const val GLOBAL_LON_STEP = 3.0
    const val GLOBAL_COLS = 120

    const val CHINA_LAT_MIN = 18.0
    const val CHINA_LAT_MAX = 54.0
    const val CHINA_LAT_STEP = 0.5
    const val CHINA_ROWS = 73
    const val CHINA_LON_MIN = 73.0
    const val CHINA_LON_MAX = 136.0
    const val CHINA_LON_STEP = 0.5
    const val CHINA_COLS = 127

{format_chunks("globalChunks", global_chunks)}

{format_chunks("chinaChunks", china_chunks)}

    val global: ShortArray by lazy {{ decode(globalChunks, GLOBAL_ROWS, GLOBAL_COLS) }}
    val china: ShortArray by lazy {{ decode(chinaChunks, CHINA_ROWS, CHINA_COLS) }}

    private fun decode(chunks: List<String>, rows: Int, cols: Int): ShortArray = runCatching {{
        val compressed = Base64.getDecoder().decode(chunks.joinToString(""))
        val out = ShortArray(rows * cols)
        DataInputStream(GZIPInputStream(ByteArrayInputStream(compressed))).use {{ input ->
            for (r in 0 until rows) {{
                var prev = 0
                val base = r * cols
                for (c in 0 until cols) {{
                    val v = prev + input.readShort().toInt()
                    out[base + c] = v.toShort()
                    prev = v
                }}
            }}
        }}
        out
    }}.getOrElse {{ ShortArray(0) }}
}}
"""
    OUT_FILE.write_text(content, encoding="utf-8")


def main() -> int:
    global_vals = sample_grid("GLOBAL", 3, -60.0, 3.0, 47, -180.0, 3.0, 120)
    china_vals = sample_grid("CHINA", 5, 18.0, 0.5, 73, 73.0, 0.5, 127)

    global_chunks = encode_grid(global_vals, 47, 120)
    china_chunks = encode_grid(china_vals, 73, 127)

    decoded_global = decode_chunks(global_chunks, 47, 120)
    decoded_china = decode_chunks(china_chunks, 73, 127)
    assert decoded_global == global_vals
    assert decoded_china == china_vals

    g_b64_len = sum(len(c) for c in global_chunks)
    c_b64_len = sum(len(c) for c in china_chunks)
    print(f"Encoded sizes: GLOBAL={g_b64_len} chars ({len(global_chunks)} chunks), CHINA={c_b64_len} chars ({len(china_chunks)} chunks), total={(g_b64_len + c_b64_len)/1024:.1f} KB")

    checks = [
        ("Beijing", 39.9042, 116.4074),
        ("Shanghai", 31.2304, 121.4737),
        ("Chengdu", 30.6586, 104.0648),
        ("Kunming", 25.0428, 102.7097),
        ("Lhasa", 29.6525, 91.1721),
        ("Urumqi", 43.8256, 87.6168),
        ("Guangzhou", 23.1291, 113.2644),
        ("Sanya", 18.2528, 109.5119),
        ("Tokyo", 35.6762, 139.6503),
        ("NewYork", 40.7128, -74.0060),
        ("Pacific", 20.0, 140.0),
    ]
    for name, lat, lon in checks:
        print(f"  {name:10s}: {estimate(decoded_global, decoded_china, lat, lon):.1f} m")

    write_kotlin(global_chunks, china_chunks)
    print(f"Wrote {OUT_FILE}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
