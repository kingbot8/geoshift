#!/usr/bin/env python3
"""Render the GitHub Pages icons and share card from the Android icon."""

import base64
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from xml.etree import ElementTree

from PIL import Image

root = Path(__file__).resolve().parents[1]
site = root / "site"
res = root / "app/src/main/res"
android = "{http://schemas.android.com/apk/res/android}"


def icon_paths():
    vector = ElementTree.parse(res / "drawable/ic_launcher_foreground.xml").getroot()
    attribute_names = {
        "pathData": "d",
        "fillColor": "fill",
        "fillType": "fill-rule",
        "strokeColor": "stroke",
        "strokeWidth": "stroke-width",
        "strokeLineCap": "stroke-linecap",
    }
    for path in vector.findall("path"):
        attrs = {"fill": "none"}
        for android_name, svg_name in attribute_names.items():
            value = path.get(android + android_name)
            if value is not None:
                attrs[svg_name] = "evenodd" if value == "evenOdd" else value
        yield "<path " + " ".join(f'{name}="{value}"' for name, value in attrs.items()) + "/>"


def svg(width, height, contents, view_box=None):
    view_box = view_box or f"0 0 {width} {height}"
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" '
        f'width="{width}" height="{height}" viewBox="{view_box}">{contents}</svg>'
    )


def render(source, destination, size, temp):
    source_path = temp / "art.svg"
    png_path = temp / "art.png"
    source_path.write_text(source, encoding="utf-8")
    subprocess.run(["gdk-pixbuf-thumbnailer", "-s", str(size), source_path, png_path], check=True)
    with Image.open(png_path) as image:
        if destination.suffix == ".webp":
            image.save(destination, lossless=True, method=6)
        else:
            image.save(destination, optimize=True)


background = ElementTree.parse(res / "values/icon_colors.xml").find(
    "./color[@name='geoshift_icon_background']"
).text
mark = "".join(icon_paths())
badge = f'<rect x="18" y="18" width="72" height="72" rx="16.56" fill="{background}"/>{mark}'
screenshot = base64.b64encode((site / "shots/map.webp").read_bytes()).decode("ascii")
card = f"""
<rect width="1200" height="630" fill="#0D0D14"/>
<defs><clipPath id="phone"><rect x="760" y="64" width="394" height="701" rx="56"/></clipPath></defs>
<g transform="translate(48 72) scale(1.3333333333)">{badge}</g>
<g font-family="Inter, DejaVu Sans, WenQuanYi Zen Hei, sans-serif">
  <text x="72" y="308" fill="#F7F7FA" font-weight="700" font-size="76">Geoshift</text>
  <text x="72" y="389" fill="#F7F7FA" font-weight="700" font-size="48">系统级虚拟定位，</text>
  <text x="72" y="450" fill="#F7F7FA" font-weight="700" font-size="48">不碰你的应用</text>
  <text x="72" y="519" fill="#9999AA" font-size="25">定位 · 卫星 · Wi-Fi · 基站 · 蓝牙 均在系统侧运行</text>
  <text x="72" y="559" fill="#9999AA" font-size="25">LSPosed 2.2+ / Vector · 无需任何 Key · 开源</text>
</g>
<rect x="72" y="590" width="48" height="5" fill="{background}"/>
<image x="760" y="64" width="394" height="701" clip-path="url(#phone)"
 xlink:href="data:image/webp;base64,{screenshot}"/>
<rect x="760" y="64" width="394" height="701" rx="56" fill="none" stroke="#363645" stroke-width="2"/>
"""

with TemporaryDirectory() as directory:
    temp = Path(directory)
    for filename, size in (("favicon.png", 64), ("apple-touch-icon.png", 180), ("icon.webp", 384)):
        artwork = badge if filename != "apple-touch-icon.png" else (
            f'<rect x="18" y="18" width="72" height="72" fill="{background}"/>{mark}'
        )
        render(svg(size, size, artwork, "18 18 72 72"), site / filename, size, temp)
    render(svg(1200, 630, card), site / "og.png", 1200, temp)
