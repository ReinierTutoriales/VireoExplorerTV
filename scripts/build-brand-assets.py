#!/usr/bin/env python3
"""Generates the VireoExplorerTV brand assets with the VireoFlux TV brand generator.

Adapted from ReinierTutoriales/VireoFlux-TV tooling/build-brand-assets.py at f6cf9c6. The emblem,
colours, rounded README artwork, TV banner and launcher icon geometry are unchanged; only the
wordmark text differs. The wordmark is set in Google Sans Flex (SIL OFL 1.1, the pinned upstream
file checked by SHA-256) at weight 700 and converted to outlines; no font ships in the app.

Outputs:
  assets/brand/vireoexplorer-readme.svg      rounded README artwork, 1280 x 548
  app/src/main/res/drawable/banner.xml       TV banner, 160 x 90 dp (320 x 180 viewport), full bleed
  app/src/main/res/... vireo_launcher*       adaptive (65 dp emblem on 108 dp) and legacy 48 dp icons

Usage: python3 scripts/build-brand-assets.py --font GoogleSansFlex[ROND,opsz,slnt,wdth,wght].ttf [--check]
  --font is ofl/googlesansflex from google/fonts at FONT_COMMIT.
With --check nothing is written; the command fails if any output differs from what it would write.
"""

import argparse
import hashlib
import io
import pathlib
import sys

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

ROOT = pathlib.Path(__file__).resolve().parent.parent
FONT_COMMIT = "1179807583d55291a13604e30b6affd988d08bb4"
FONT_SHA256 = "a9ac770798857d5e8ac593ced42b22e40a7c08cec98319f92b0eccc2783a77ba"
# Text optical size, normal width, no rounding, upright, bold.
FONT_AXES = {"opsz": 24, "wdth": 100, "ROND": 0, "slnt": 0, "wght": 700}


# Emblem, reference units, centre at (0, 0), y down.
RING_OUTER = 245.0
RING_INNER = 200.0
# The V: a long left stroke down to the base, and a right arm ending in a play arrow with a
# triangular notch, clockwise from the top left corner.
V_POINTS = [
    (-117, -128), (-48, -104), (17, 60), (75, -9), (7, -32),
    (39, -68), (149, -29), (-10, 160),
]

# Brand colours, sampled from the reference artwork.
NIGHT = "#000000"
CYAN = "#05F1F5"
WORD = "#FFFFFF"
BADGE = "#008083"
SAFE_RADIUS_DP = 32.5      # inside the 66 dp safe zone
WORDMARK = "ireoExplorer"


def fmt(value: float) -> str:
    text = f"{value:.2f}".rstrip("0").rstrip(".")
    return "0" if text in ("-0", "") else text


def circle(cx: float, cy: float, r: float, sweep: int = 0) -> str:
    return (f"M{fmt(cx - r)},{fmt(cy)}a{fmt(r)},{fmt(r)} 0 1,{sweep} {fmt(2 * r)},0"
            f"a{fmt(r)},{fmt(r)} 0 1,{sweep} {fmt(-2 * r)},0Z")


def emblem_paths(cx: float, cy: float, outer: float) -> tuple[str, str]:
    """Ring (opposite winding) and V path data for an emblem centred at (cx, cy) with ring radius `outer`."""
    s = outer / RING_OUTER
    ring = circle(cx, cy, outer) + circle(cx, cy, RING_INNER * s, sweep=1)
    pts = [(cx + x * s, cy + y * s) for x, y in V_POINTS]
    v = "M" + "L".join(f"{fmt(x)},{fmt(y)}" for x, y in pts) + "Z"
    return ring, v


def load_font(path: pathlib.Path) -> TTFont:
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    if digest != FONT_SHA256:
        sys.exit(f"font sha256 {digest} != pinned {FONT_SHA256}")
    return instancer.instantiateVariableFont(TTFont(io.BytesIO(data)), FONT_AXES)


def text_path(font: TTFont, text: str, x: float, baseline: float, size: float, stretch: float = 1) -> tuple[str, float]:
    """Outline path of `text` at `size` px from (x, baseline), and its advance width."""
    glyphs = font.getGlyphSet()
    cmap = font.getBestCmap()
    scale = size / font["head"].unitsPerEm
    parts = []
    pen_x = 0.0
    for char in text:
        name = cmap[ord(char)]
        pen = SVGPathPen(glyphs, ntos=fmt)
        glyphs[name].draw(TransformPen(pen, (scale, 0, 0, -scale * stretch, x + pen_x * scale, baseline)))
        parts.append(pen.getCommands())
        pen_x += glyphs[name].width
    return "".join(parts), pen_x * scale


def plate(x: float, y: float, w: float, h: float, r: float) -> str:
    """Absolute endpoints keep opposite corners symmetric after rounding."""
    arc = f"a{fmt(r)},{fmt(r)} 0 0,1 "
    return (f"M{fmt(x+r)},{fmt(y)}H{fmt(x+w-r)}{arc}{fmt(r)},{fmt(r)}"
            f"V{fmt(y+h-r)}{arc}{fmt(-r)},{fmt(r)}H{fmt(x+r)}{arc}{fmt(-r)},{fmt(-r)}"
            f"V{fmt(y+r)}{arc}{fmt(r)},{fmt(-r)}Z")


def svg(view: str, layers: list[tuple[str, str]]) -> str:
    paths = "".join(f'<path fill="{color}" d="{path}"/>' for color, path in layers)
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{view}">{paths}</svg>\n'


def symbol(cx: float, cy: float, radius: float) -> list[tuple[str, str]]:
    return [(CYAN, path) for path in emblem_paths(cx, cy, radius)]


def artwork(font: TTFont, *, launcher: bool) -> list[tuple[str, str]]:
    # The 1272 x 538 silhouette is centred on (640,360) in the reference.
    # Use one scale for both axes. The TV banner must be full-bleed opaque so launchers
    # apply their own corner mask without showing a grey frame around transparent margins.
    scale = 0.225 if launcher else 1.0
    cx, cy = (160, 90) if launcher else (640, 274)
    if launcher:
        layers = [(NIGHT, "M0,0h320v180h-320Z")]
    else:
        x = cx - 636 * scale
        y = cy - 269 * scale
        layers = [(NIGHT, plate(x, y, 1272 * scale, 538 * scale, 190 * scale))]
    layers += symbol(cx - 372 * scale, cy, 195 * scale)
    _, advance = text_path(font, WORDMARK, 0, 0, 1)
    word, _ = text_path(font, WORDMARK, cx - 161 * scale, cy + 30 * scale, 741 * scale / advance, stretch=1.1)
    layers.append((WORD, word))
    # Keep the independent TV identifier in the app. The README shows the supplied caption.
    label, width = ("TV", 244) if launcher else ("android tv", 564)
    center = cx + 187 * scale
    layers.append((BADGE, plate(center - width * scale / 2, cy + 62 * scale,
                                width * scale, 111 * scale, 55.5 * scale)))
    size = 64 * scale * font["head"].unitsPerEm / font["OS/2"].sCapHeight
    _, advance = text_path(font, label, 0, 0, size)
    caption, _ = text_path(font, label, center - advance / 2, cy + 143 * scale, size)
    layers.append((WORD, caption))
    return layers


HEADER = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
          "<!-- Generated by scripts/build-brand-assets.py. Do not edit. VireoExplorerTV brand asset. -->\n")


def vector(width: int, height: int, layers: list[tuple[str, str]], density: int = 1) -> str:
    paths = "".join(f'    <path android:fillColor="{color}" '
                    f'android:pathData="{path}" />\n' for color, path in layers)
    return (HEADER + '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{width // density}dp" android:height="{height // density}dp"\n'
            f'    android:viewportWidth="{width}" android:viewportHeight="{height}">\n'
            + paths + "</vector>\n")


def android_files(banner: list[tuple[str, str]]) -> dict[str, str]:
    foreground = symbol(54, 54, SAFE_RADIUS_DP)
    adaptive = (HEADER + '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@drawable/vireo_launcher_background" />\n'
                '    <foreground android:drawable="@drawable/vireo_launcher_foreground" />\n'
                '    <monochrome android:drawable="@drawable/vireo_launcher_monochrome" />\n'
                '</adaptive-icon>\n')
    return {
        "mipmap-anydpi-v26/vireo_launcher.xml": adaptive,
        "mipmap/vireo_launcher.xml": vector(48, 48, [(NIGHT, circle(24, 24, 22)), *symbol(24, 24, 18)]),
        "drawable/vireo_launcher_background.xml": vector(108, 108, [(NIGHT, "M0,0h108v108h-108Z")]),
        "drawable/vireo_launcher_foreground.xml": vector(108, 108, foreground),
        "drawable/vireo_launcher_monochrome.xml": vector(108, 108, [(WORD, path) for _, path in foreground]),
        "drawable/banner.xml": vector(320, 180, banner, density=2),
    }


def outputs(font_path: pathlib.Path) -> dict[pathlib.Path, str]:
    font = load_font(font_path)
    files = {ROOT / "assets/brand/vireoexplorer-readme.svg": svg("0 0 1280 548", artwork(font, launcher=False))}
    for name, text in android_files(artwork(font, launcher=True)).items():
        files[ROOT / "app/src/main/res" / name] = text
    return files


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--font", type=pathlib.Path, required=True)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    stale = []
    for path, text in outputs(args.font).items():
        current = path.read_text(encoding="utf-8") if path.exists() else None
        if current == text:
            continue
        if args.check:
            stale.append(str(path.relative_to(ROOT)))
        else:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
    if stale:
        print("stale brand assets:", *stale, sep="\n  ")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
