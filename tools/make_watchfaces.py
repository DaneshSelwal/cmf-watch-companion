"""Make our own CMF Watch Pro 2 watch faces.

Takes a digital watch face that is known to load on the watch (the layout:
time, date, weather, three stat rows, always-on screen) and redraws its
pictures in our own designs: every picture (digits, labels, icons, backgrounds,
previews) is drawn here from scratch; only the widget layout is kept.

    python tools/make_watchfaces.py TEMPLATE.bin OUT_DIR

The template is not part of this repo (it's Nothing's file). The outputs are
bundled in the app (android/app/src/main/assets/faces). Needs Pillow and lz4.
"""
from __future__ import annotations

import math
import os
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "src"))
import importlib.util  # noqa: E402

_spec = importlib.util.spec_from_file_location(
    "watchface", os.path.join(os.path.dirname(__file__), "..", "src", "cmfwatch", "watchface.py"))
W = importlib.util.module_from_spec(_spec)
sys.modules["watchface"] = W
_spec.loader.exec_module(W)

# ---------------------------------------------------------------- glyphs

# Our own 5x7 pixel font (rows top to bottom, '#' = lit).
PIX = {
    "0": [".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "1": ["..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."],
    "2": [".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"],
    "3": ["####.", "....#", "....#", ".###.", "....#", "....#", "####."],
    "4": ["...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."],
    "5": ["#####", "#....", "####.", "....#", "....#", "#...#", ".###."],
    "6": ["..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."],
    "7": ["#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."],
    "8": [".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."],
    "9": [".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."],
    ":": [".....", "..#..", "..#..", ".....", "..#..", "..#..", "....."],
    ",": [".....", ".....", ".....", ".....", "..#..", "..#..", ".#..."],
    ".": [".....", ".....", ".....", ".....", ".....", "..#..", "..#.."],
    "-": [".....", ".....", ".....", "#####", ".....", ".....", "....."],
    "%": ["##...", "##..#", "...#.", "..#..", ".#...", "#..##", "...##"],
    "°": [".##..", "#..#.", ".##..", ".....", ".....", ".....", "....."],
    "A": [".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "B": ["####.", "#...#", "#...#", "####.", "#...#", "#...#", "####."],
    "C": [".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."],
    "D": ["####.", "#...#", "#...#", "#...#", "#...#", "#...#", "####."],
    "E": ["#####", "#....", "#....", "####.", "#....", "#....", "#####"],
    "F": ["#####", "#....", "#....", "####.", "#....", "#....", "#...."],
    "H": ["#...#", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"],
    "I": [".###.", "..#..", "..#..", "..#..", "..#..", "..#..", ".###."],
    "K": ["#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"],
    "L": ["#....", "#....", "#....", "#....", "#....", "#....", "#####"],
    "M": ["#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"],
    "N": ["#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#"],
    "O": [".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "P": ["####.", "#...#", "#...#", "####.", "#....", "#....", "#...."],
    "Q": [".###.", "#...#", "#...#", "#...#", "#.#.#", "#..#.", ".##.#"],
    "R": ["####.", "#...#", "#...#", "####.", "#.#..", "#..#.", "#...#"],
    "S": [".####", "#....", "#....", ".###.", "....#", "....#", "####."],
    "T": ["#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."],
    "U": ["#...#", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."],
    "W": ["#...#", "#...#", "#...#", "#.#.#", "#.#.#", "##.##", "#...#"],
    "Y": ["#...#", "#...#", ".#.#.", "..#..", "..#..", "..#..", "..#.."],
}

# 7-segment: which segments each digit lights (a top, b upper-right, c lower-right, d bottom, e lower-left, f upper-left, g middle)
SEG = {"0": "abcdef", "1": "bc", "2": "abged", "3": "abgcd", "4": "fgbc", "5": "afgcd",
       "6": "afgedc", "7": "abc", "8": "abcdefg", "9": "abcdfg", "-": "g"}


def rgba(hexcol: str, a: int = 255):
    h = hexcol.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), a)


def pixel_text(text: str, w: int, h: int, color, align="center", gap_frac=0.18, round_dots=False):
    """Draw text in our pixel font, scaled to fit a w x h box (7 rows tall)."""
    cols = sum(5 for _ in text) + (len(text) - 1)
    cell = min(h / 7.0, w / max(cols, 1))
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    tw = cols * cell
    x0 = {"center": (w - tw) / 2, "left": 0, "right": w - tw}[align]
    y0 = (h - 7 * cell) / 2
    g = max(1.0, cell * gap_frac)
    for k, ch in enumerate(text):
        rows = PIX.get(ch, PIX["-"])
        for r, row in enumerate(rows):
            for c, v in enumerate(row):
                if v == "#":
                    x = x0 + (k * 6 + c) * cell
                    y = y0 + r * cell
                    box = [x + g / 2, y + g / 2, x + cell - g / 2, y + cell - g / 2]
                    if round_dots:
                        d.ellipse(box, fill=color)
                    else:
                        d.rectangle(box, fill=color)
    return img


def seg_digit(ch: str, w: int, h: int, color, ghost=None):
    """A 7-segment digit with bevelled segments."""
    s = 4  # supersample
    W_, H_ = w * s, h * s
    img = Image.new("RGBA", (W_, H_), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    t = W_ * 0.17           # segment thickness
    m = W_ * 0.08           # margin
    L, R, T, B = m, W_ - m, m, H_ - m
    M = H_ / 2

    def hseg(y):
        return [(L + t * 0.6, y), (L + t * 1.1, y - t / 2), (R - t * 1.1, y - t / 2), (R - t * 0.6, y),
                (R - t * 1.1, y + t / 2), (L + t * 1.1, y + t / 2)]

    def vseg(x, y1, y2):
        return [(x, y1 + t * 0.6), (x + t / 2, y1 + t * 1.1), (x + t / 2, y2 - t * 1.1), (x, y2 - t * 0.6),
                (x - t / 2, y2 - t * 1.1), (x - t / 2, y1 + t * 1.1)]

    segs = {
        "a": hseg(T + t / 2), "g": hseg(M), "d": hseg(B - t / 2),
        "f": vseg(L + t / 2, T, M), "b": vseg(R - t / 2, T, M),
        "e": vseg(L + t / 2, M, B), "c": vseg(R - t / 2, M, B),
    }
    lit = SEG.get(ch, "")
    for name, poly in segs.items():
        if name in lit:
            d.polygon(poly, fill=color)
        elif ghost:
            d.polygon(poly, fill=ghost)
    return img.resize((w, h), Image.LANCZOS)


FONTS = {
    "din": "/System/Library/Fonts/Supplemental/DIN Condensed Bold.ttf",
    "din_alt": "/System/Library/Fonts/Supplemental/DIN Alternate Bold.ttf",
    "futura": ("/System/Library/Fonts/Supplemental/Futura.ttc", 4),  # Condensed ExtraBold
    "avenir": ("/System/Library/Fonts/Avenir Next Condensed.ttc", 8),
}


def font(name: str, size: int):
    f = FONTS[name]
    if isinstance(f, tuple):
        return ImageFont.truetype(f[0], size, index=f[1])
    return ImageFont.truetype(f, size)


def font_text(text: str, w: int, h: int, color, face="din", align="center", fill_h=0.92, ref="0"):
    """Text in a TrueType font, as large as fits the box. Size and baseline come from [ref], so
    punctuation ('.', ',', '-', '°') sits where it would next to a digit instead of being blown up."""
    s = 4
    size = int(h * s * 1.4)
    sample = ref if len(text) == 1 else text
    while size > 4:
        f = font(face, size)
        x0, y0, x1, y1 = f.getbbox(sample)
        tx0, _, tx1, _ = f.getbbox(text)
        if max(x1 - x0, tx1 - tx0) <= w * s and (y1 - y0) <= h * s * fill_h:
            break
        size -= 2
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    _, ry0, _, ry1 = f.getbbox(sample)
    x0, _, x1, _ = f.getbbox(text)
    tw = x1 - x0
    x = {"center": (w * s - tw) / 2, "left": 0, "right": w * s - tw}[align] - x0
    d.text((x, (h * s - (ry1 - ry0)) / 2 - ry0), text, font=f, fill=color)
    return img.resize((w, h), Image.LANCZOS)


def tint(img: Image.Image, color) -> Image.Image:
    """Keep the shape (alpha), replace the colour."""
    a = img.convert("RGBA").split()[3]
    out = Image.new("RGBA", img.size, color[:3] + (255,))
    out.putalpha(a)
    return out



# ---------------------------------------------------------------- our own icons (drawn at 4x, white)

def _canvas(w, h):
    return Image.new("RGBA", (w * 4, h * 4), (0, 0, 0, 0))


def _done(im, w, h):
    return im.resize((w, h), Image.LANCZOS)


def _sun(d, cx, cy, r, rays=True):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill="white")
    if rays:
        for k in range(8):
            a = math.radians(k * 45)
            d.line([(cx + (r + 10) * math.cos(a), cy + (r + 10) * math.sin(a)),
                    (cx + (r + 22) * math.cos(a), cy + (r + 22) * math.sin(a))], fill="white", width=8)


def _cloud(d, x, y, s=1.0, fill="white"):
    def e(a, b, c, dd):
        d.ellipse([x + a * s, y + b * s, x + c * s, y + dd * s], fill=fill)
    e(0, 40, 60, 100); e(30, 14, 100, 84); e(70, 36, 124, 100)
    d.rectangle([x + 30 * s, y + 60 * s, x + 100 * s, y + 100 * s], fill=fill)


def _moon(d, cx, cy, r):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], fill="white")
    d.ellipse([cx - r + r * 0.7, cy - r - r * 0.25, cx + r + r * 0.7, cy + r - r * 0.25], fill=(0, 0, 0, 0))


def weather_icon(code, w=40, h=40):
    im = _canvas(w, h)
    d = ImageDraw.Draw(im)
    if code == 1 or code == 19:
        _sun(d, 80, 80, 30 if code == 1 else 36, rays=True)
    elif code == 2:
        _sun(d, 104, 54, 22, rays=False); _cloud(d, 12, 40, 1.0)
    elif code == 3:
        _cloud(d, 18, 26, 1.0)
    elif code in (4, 14):
        _cloud(d, 18, 6, 1.0)
        for x in (44, 80, 116):
            if code == 14 and x == 80:
                d.ellipse([x - 9, 124, x + 9, 142], fill="white")
            else:
                d.line([(x, 118), (x - 10, 148)], fill="white", width=9)
    elif code == 5 or code == 11:
        for k in range(3):
            a = math.radians(k * 60)
            d.line([(80 - 56 * math.cos(a), 80 - 56 * math.sin(a)), (80 + 56 * math.cos(a), 80 + 56 * math.sin(a))], fill="white", width=10)
        d.ellipse([70, 70, 90, 90], fill="white")
    elif code in (6, 25, 22):
        if code == 22:
            _moon(d, 50, 50, 30)
        for k, y in enumerate((70, 98, 126) if code == 22 else (44, 72, 100, 128)):
            d.rounded_rectangle([20 + (k % 2) * 16, y, 140 - (k % 2) * 8, y + 12], radius=6, fill="white")
    elif code == 9:
        d.polygon([(92, 8), (40, 92), (76, 92), (60, 152), (124, 60), (86, 60), (108, 8)], fill="white")
    elif code == 20:
        d.rounded_rectangle([66, 14, 94, 110], radius=14, fill="white")
        d.ellipse([52, 96, 108, 152], fill="white")
        d.rectangle([74, 30, 86, 100], fill=(0, 0, 0, 0))
    elif code == 21:
        for y, ln in ((50, 110), (82, 130), (114, 90)):
            d.line([(16, y), (16 + ln, y)], fill="white", width=10)
            d.arc([ln - 4, y - 24, ln + 28, y + 4], 180, 90, fill="white", width=10) if y != 82 else None
    elif code == 23:
        _moon(d, 76, 80, 50)
    elif code == 24:
        _moon(d, 56, 50, 34); _cloud(d, 30, 50, 0.95)
    elif code == 26:
        _sun(d, 56, 56, 26, rays=True); _cloud(d, 34, 56, 0.9)
    else:  # no data
        d.rounded_rectangle([50, 74, 110, 86], radius=6, fill="white")
    return _done(im, w, h)


def stat_icon(kind, w=40, h=40):
    im = _canvas(w, h)
    d = ImageDraw.Draw(im)
    if kind == "distance":   # map pin
        d.ellipse([44, 12, 116, 84], fill="white"); d.polygon([(48, 64), (112, 64), (80, 150)], fill="white")
        d.ellipse([66, 34, 94, 62], fill=(0, 0, 0, 0))
    elif kind == "steps":    # two footprints
        for ox, oy in ((30, 20), (86, 60)):
            d.ellipse([ox, oy, ox + 40, oy + 60], fill="white")
            d.ellipse([ox + 6, oy + 66, ox + 34, oy + 90], fill="white")
    elif kind == "heart":
        d.ellipse([16, 28, 84, 96], fill="white"); d.ellipse([76, 28, 144, 96], fill="white")
        d.polygon([(20, 76), (140, 76), (80, 142)], fill="white")
    elif kind == "kcal":     # flame
        d.ellipse([36, 60, 124, 148], fill="white")
        d.polygon([(40, 104), (80, 8), (120, 104)], fill="white")
        d.ellipse([62, 100, 98, 136], fill=(0, 0, 0, 0))
    elif kind == "battery":
        d.rounded_rectangle([20, 46, 128, 114], radius=12, outline="white", width=10)
        d.rectangle([128, 66, 142, 94], fill="white"); d.rectangle([36, 62, 92, 98], fill="white")
    elif kind == "stand":
        d.ellipse([66, 10, 94, 38], fill="white")
        d.line([(80, 46), (80, 104)], fill="white", width=16)
        d.line([(30, 56), (130, 56)], fill="white", width=12)
        d.line([(80, 100), (58, 150)], fill="white", width=12); d.line([(80, 100), (102, 150)], fill="white", width=12)
    elif kind == "air":      # three wavy lines
        for y in (46, 80, 114):
            d.arc([20, y - 14, 80, y + 14], 180, 360, fill="white", width=10)
            d.arc([76, y - 14, 136, y + 14], 0, 180, fill="white", width=10)
    return _done(im, w, h)


STAT_KINDS = ["distance", "steps", "heart", "kcal", "battery", "stand", "air"]   # resources 82..88


def highlight_bar(w, h, color):
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(im).rounded_rectangle([1, 1, w - 2, h - 2], radius=h // 2 - 1, outline=color, width=2)
    return im

# ---------------------------------------------------------------- backgrounds

S = 466
C = S / 2


def bg_ember(theme):
    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))
    d = ImageDraw.Draw(im)
    acc = theme["accent"]
    for y in range(9, S, 16):
        for x in range(9, S, 16):
            if math.hypot(x - C, y - C) < 226:
                d.ellipse([x - 1.2, y - 1.2, x + 1.2, y + 1.2], fill=(34, 34, 34, 255))
    # accent arc on the left, away from the stats
    d.arc([14, 14, S - 14, S - 14], 128, 232, fill=acc, width=5)
    for k in range(13):
        a = math.radians(128 + k * 8.666)
        r1, r2 = 200, 214
        d.line([(C + r1 * math.cos(a), C + r1 * math.sin(a)), (C + r2 * math.cos(a), C + r2 * math.sin(a))],
               fill=(90, 90, 90, 255), width=2)
    return im


def bg_arctic(theme):
    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))
    px = im.load()
    for y in range(S):
        for x in range(S):
            r = math.hypot(x - C * 0.75, y - C * 0.55) / 330
            k = max(0.0, 1 - r) ** 1.8
            px[x, y] = (int(6 + 14 * k), int(14 + 40 * k), int(24 + 70 * k), 255)
    d = ImageDraw.Draw(im)
    acc = theme["accent"]
    d.ellipse([10, 10, S - 10, S - 10], outline=(40, 70, 95, 255), width=2)
    for i in range(60):
        a = math.radians(i * 6 - 90)
        r1 = 214 if i % 5 else 202
        col = acc if i % 15 == 0 else (70, 110, 140, 255)
        d.line([(C + r1 * math.cos(a), C + r1 * math.sin(a)), (C + 222 * math.cos(a), C + 222 * math.sin(a))],
               fill=col, width=3 if i % 5 == 0 else 1)
    return im


def bg_neon(theme):
    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))
    d = ImageDraw.Draw(im)
    for y in range(0, S, 6):
        d.line([(0, y), (S, y)], fill=(10, 14, 8, 255), width=1)
    acc = theme["accent"]
    glow = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    g = ImageDraw.Draw(glow)
    g.arc([18, 18, S - 18, S - 18], 150, 210, fill=acc, width=6)
    g.arc([18, 18, S - 18, S - 18], -30, 30, fill=acc, width=6)
    glow = Image.alpha_composite(glow.filter(ImageFilter.GaussianBlur(6)), glow)
    im.alpha_composite(glow)
    return im


def bg_sunset(theme):
    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))
    px = im.load()
    stops = [(0.0, (0, 0, 0)), (0.55, (8, 4, 20)), (0.78, (60, 16, 70)), (0.92, (150, 40, 80)), (1.0, (230, 110, 50))]
    for y in range(S):
        t = y / (S - 1)
        for i in range(len(stops) - 1):
            if stops[i][0] <= t <= stops[i + 1][0]:
                a, b = stops[i], stops[i + 1]
                k = (t - a[0]) / (b[0] - a[0])
                col = tuple(int(a[1][j] + (b[1][j] - a[1][j]) * k) for j in range(3))
                break
        for x in range(S):
            px[x, y] = col + (255,)
    d = ImageDraw.Draw(im)
    # sun disc low on the left, mountains along the bottom
    d.ellipse([60, 330, 150, 420], fill=(255, 170, 70, 255))
    d.polygon([(0, 466), (0, 400), (70, 372), (130, 404), (200, 360), (290, 410), (360, 380), (466, 420), (466, 466)],
              fill=(18, 6, 26, 255))
    return im


# ---------------------------------------------------------------- Claude mascot (our own pixel drawing)

CLAWD = [
    ".###########.",
    ".###########.",
    ".###########.",
    "##E#######E##",
    "#############",
    ".###########.",
    ".###########.",
    ".###########.",
    ".#.#.....#.#.",
    ".#.#.....#.#.",
]
CLAUDE_ORANGE = (217, 119, 87, 255)


def clawd(pose: str, u: int, body=CLAUDE_ORANGE, eye=(25, 22, 20, 255)) -> Image.Image:
    """Pixel mascot, u px per cell. pose: 'jump' (legs tucked, arms up a row) or 'sleep' (eyes shut, sitting)."""
    rows = [r for r in CLAWD]
    if pose == "jump":
        rows = rows[:8] + [".#.#.....#.#."]            # short legs mid-air
        rows[2], rows[3] = "##E#######E##", "#############"  # arms raised one row
        rows[4] = ".###########."
    if pose == "sleep":
        rows = rows[:8]                                 # sitting: no legs
    im = Image.new("RGBA", (13 * u, len(rows) * u), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch == "#" or ch == "E":
                d.rectangle([x * u, y * u, (x + 1) * u - 1, (y + 1) * u - 1], fill=body)
            if ch == "E":
                if pose == "sleep":   # closed eye: a short dark line
                    d.rectangle([x * u, y * u + u * 6 // 10, (x + 1) * u - 1, y * u + u * 8 // 10], fill=eye)
                else:
                    d.rectangle([x * u, y * u, (x + 1) * u - 1, (y + 1) * u - 1], fill=eye)
    return im


def _hills(d, near, far):
    d.polygon([(0, 466), (0, 392), (90, 378), (170, 398), (260, 372), (360, 396), (466, 380), (466, 466)], fill=far)
    d.polygon([(0, 466), (0, 418), (120, 404), (230, 424), (340, 408), (466, 426), (466, 466)], fill=near)


def _gradient(stops):
    im = Image.new("RGBA", (S, S), (0, 0, 0, 255))
    px = im.load()
    for y in range(S):
        t = y / (S - 1)
        for i in range(len(stops) - 1):
            if stops[i][0] <= t <= stops[i + 1][0]:
                a, b = stops[i], stops[i + 1]
                k = (t - a[0]) / (b[0] - a[0])
                col = tuple(int(a[1][j] + (b[1][j] - a[1][j]) * k) for j in range(3))
                break
        for x in range(S):
            px[x, y] = col + (255,)
    return im


def bg_claude_day(theme):
    """Morning: near-white sky warming to peach, soft hills, the mascot mid-jump where the sun was."""
    im = _gradient([(0.0, (255, 255, 255)), (0.55, (253, 248, 240)), (0.85, (250, 226, 205)), (1.0, (244, 205, 178))])
    d = ImageDraw.Draw(im)
    _hills(d, (226, 170, 140, 255), (238, 196, 170, 255))
    # shadow on the hill, motion lines under the jumping mascot
    d.ellipse([78, 392, 146, 402], fill=(205, 150, 122, 255))
    for x in (92, 112, 132):
        d.line([(x, 368), (x, 380)], fill=(214, 160, 132, 255), width=3)
    im.alpha_composite(clawd("jump", 8), (60, 286))
    return im


def bg_claude_night(theme):
    """Night: deep blue sky, stars, a crescent moon, the mascot asleep on the hill."""
    im = _gradient([(0.0, (6, 8, 22)), (0.6, (16, 18, 44)), (0.9, (34, 30, 66)), (1.0, (46, 36, 74))])
    d = ImageDraw.Draw(im)
    import random
    rnd = random.Random(7)
    for _ in range(70):
        x, y = rnd.randrange(30, 436), rnd.randrange(30, 360)
        if 50 <= y <= 215 and 50 <= x <= 416:   # keep stars out of the time
            continue
        r = rnd.choice([1, 1, 1, 2])
        c = rnd.randrange(150, 255)
        d.ellipse([x - r / 2, y - r / 2, x + r / 2, y + r / 2], fill=(c, c, min(255, c + 20), 255))
    d.ellipse([92, 58, 132, 98], fill=(250, 236, 200, 255))
    d.ellipse([104, 52, 142, 90], fill=(10, 12, 30, 255))
    _hills(d, (22, 20, 44, 255), (32, 28, 58, 255))
    im.alpha_composite(clawd("sleep", 8, body=(196, 104, 76, 255)), (60, 330))
    for (x, y, sz) in ((122, 296, 16), (136, 270, 22), (152, 238, 28)):
        d.text((x, y), "z", font=font("avenir", sz), fill=(170, 170, 210, 255))
    return im


THEMES = [
    {"name": "Ember Pixel", "accent": rgba("#FF5A1F"), "text": rgba("#FFFFFF"), "dim": rgba("#7A3A22"),
     "digits": "pixel", "bg": bg_ember},
    {"name": "Arctic", "accent": rgba("#6FD3FF"), "text": rgba("#EAF6FF"), "dim": rgba("#3D6378"),
     "digits": "font:din", "bg": bg_arctic},
    {"name": "Neon Grid", "accent": rgba("#B6FF3B"), "text": rgba("#E8FFD0"), "dim": rgba("#3E5A1A"),
     "digits": "seg", "bg": bg_neon},
    {"name": "Sunset", "accent": rgba("#FFB347"), "text": rgba("#FFFFFF"), "dim": rgba("#6E4A2A"),
     "digits": "font:futura", "bg": bg_sunset},
    {"name": "Claude Day", "accent": CLAUDE_ORANGE, "text": rgba("#2A2420"), "dim": rgba("#9C8576"),
     "digits": "font:futura", "bg": bg_claude_day, "aod": rgba("#C9C2BC"), "aod_acc": rgba("#D98F70")},
    {"name": "Claude Night", "accent": rgba("#F0A07C"), "text": rgba("#ECEBF5"), "dim": rgba("#7C7AA8"),
     "digits": "font:futura", "bg": bg_claude_night},
]

# ---------------------------------------------------------------- template slots

DAYS = ["SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"]
UNITS = {70: ".", 71: "KM", 72: "MI", 73: "STEPS", 74: "-", 75: "BPM", 76: "KCAL", 77: "%", 78: "BATT", 79: "STAND", 80: "AQI"}
SMALL_DIGITS = list("0123456789") + [","]      # 2..12 and 90..99 (no comma)
WEATHER_DIGITS = ["-"] + list("0123456789") + ["°"]  # 31..42


def digit(theme, ch, w, h, color, big=False):
    st = theme["digits"]
    if st == "pixel":
        return pixel_text(ch, w, h, color)
    if st == "seg" and ch in SEG:
        ghost = tuple(int(c * 0.12) for c in color[:3]) + (255,) if big else None
        return seg_digit(ch, w, h, color, ghost)
    if st == "seg":
        return pixel_text(ch, w, h, color, round_dots=True)
    face = st.split(":")[1]
    return font_text(ch, w, h, color, face=face)


def label(theme, text, w, h, color, align="left"):
    if theme["digits"] in ("pixel", "seg"):
        return pixel_text(text, w, h, color, align=align, round_dots=theme["digits"] == "seg")
    return font_text(text, w, h, color, face=theme["digits"].split(":")[1], align=align, fill_h=0.8)


def make_face(template: bytes, theme) -> tuple[bytes, Image.Image]:
    wf = W.parse(template)
    preview = paint_face(wf, theme)
    return wf.build(), preview


def paint_face(wf, theme) -> Image.Image:
    """Redraw every picture of the parsed template in [theme]; returns the preview."""
    R = wf.resources
    acc, txt, dim = theme["accent"], theme["text"], theme["dim"]

    def put(i, img):
        wf.set_image(i, img)

    bg = theme["bg"](theme)
    put(1, bg)
    for k, ch in enumerate(SMALL_DIGITS):                      # small digits (date, stats)
        put(2 + k, digit(theme, ch, R[2 + k].w, R[2 + k].h, txt))
    for k, day in enumerate(DAYS):                             # weekdays
        put(13 + k, label(theme, day, R[13 + k].w, R[13 + k].h, acc))
    for k in range(10):                                        # big time digits
        put(20 + k, digit(theme, str(k), R[20 + k].w, R[20 + k].h, acc, big=True))
    put(30, digit(theme, ":", R[30].w, R[30].h, acc))
    for k, ch in enumerate(WEATHER_DIGITS):                    # weather temperature
        put(31 + k, digit(theme, ch, R[31 + k].w, R[31 + k].h, txt))
    for i in range(43, 70):                                    # weather icons, index = CMF code
        put(i, tint(weather_icon(i - 43, R[i].w, R[i].h), acc))
    for i, text in UNITS.items():                              # units
        put(i, label(theme, text, R[i].w, R[i].h, dim if text not in (".", "-", ",") else txt))
    put(81, highlight_bar(R[81].w, R[81].h, acc))              # complication highlight
    for k, i in enumerate(range(82, 89)):                      # stat icons
        put(i, tint(stat_icon(STAT_KINDS[k], R[i].w, R[i].h), txt))
    # always-on: dimmer copies
    aod = theme.get("aod") or tuple(int(c * 0.55) for c in txt[:3]) + (255,)
    aod_acc = theme.get("aod_acc") or tuple(int(c * 0.6) for c in acc[:3]) + (255,)
    for k in range(10):
        put(90 + k, digit(theme, str(k), R[90 + k].w, R[90 + k].h, aod))
    for k, day in enumerate(DAYS):
        put(100 + k, label(theme, day, R[100 + k].w, R[100 + k].h, aod))
    for k in range(10):
        put(107 + k, digit(theme, str(k), R[107 + k].w, R[107 + k].h, aod_acc, big=False))
    put(117, digit(theme, ":", R[117].w, R[117].h, aod_acc))

    preview = render_preview(wf, theme, bg)
    put(0, preview.resize((R[0].w, R[0].h), Image.LANCZOS))
    put(89, render_preview(wf, theme, bg, aod_mode=True).resize((R[89].w, R[89].h), Image.LANCZOS))
    wf.set_name(theme["name"])
    return preview


def render_preview(wf, theme, bg, aod_mode=False):
    """Approximate the watch's rendering of the layout (for the picker thumbnail and for checking)."""
    R = wf.resources
    im = bg.copy()
    if aod_mode:
        im = Image.blend(Image.new("RGBA", im.size, (0, 0, 0, 255)), im, 0.35)
    off = 90 if aod_mode else 2
    big = 107 if aod_mode else 20
    colon = 117 if aod_mode else 30
    days = 100 if aod_mode else 13

    def img(i):
        return wf.resources[i].image()

    # time, centred in its frame (56,119,348/226,80)
    parts = [big + 1, big + 0, colon, big + 0, big + 8] if aod_mode else [big + 1, big + 0, colon, big + 0, big + 8, colon, big + 3, big + 0]
    gaps = [0, 0, 0, 10, 0, 0, 10, 0] if not aod_mode else [0, 0, 0, 10, 0]
    fw = 226 if aod_mode else 348
    total = sum(R[p].w for p in parts) + sum(gaps)
    x = 56 + (fw - total) // 2
    for p, g in zip(parts, gaps):
        x += g
        im.alpha_composite(img(p), (x, 119))
        x += R[p].w
    # date "09" right-aligned to 338, weekday at 346
    im.alpha_composite(img(off + 0), (298, 76))
    im.alpha_composite(img(off + 9), (318, 76))
    im.alpha_composite(img(days + 2), (346, 79))
    if not aod_mode:
        rows = [("3.6", 71), ("6,240", 73), ("68", 75)]
        for k, (val, unit) in enumerate(rows):
            glyphs = [{"," : 12, ".": 70}.get(c, 2 + int(c) if c.isdigit() else 70) for c in val]
            w_ = sum(R[g].w for g in glyphs) + 8 + R[unit].w
            x = 406 - w_
            y = 228 + 40 * k
            for g in glyphs:
                im.alpha_composite(img(g), (x, y)); x += R[g].w
            im.alpha_composite(img(unit), (x + 8, y))
        # weather: icon + 25°
        x = 409 - (40 + 8 + 22 * 3)
        im.alpha_composite(img(44), (x, 356)); x += 48
        for g in (34, 37, 42):
            im.alpha_composite(img(g), (x, 356)); x += 22
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).ellipse([0, 0, S - 1, S - 1], fill=255)
    out = Image.new("RGBA", im.size, (0, 0, 0, 255))
    out.paste(im, (0, 0), mask)
    return out


def main():
    template = open(sys.argv[1], "rb").read()
    out = sys.argv[2]
    os.makedirs(out, exist_ok=True)
    W.parse(template)
    previews = []
    for theme in THEMES:
        blob, preview = make_face(template, theme)
        fn = theme["name"].replace(" ", "") + ".bin"
        open(os.path.join(out, fn), "wb").write(blob)
        preview.save(os.path.join(out, fn[:-4] + ".png"))
        w2 = W.parse(blob)
        # every picture must decode to its exact size (a bad block shows a black face)
        for r in w2.resources:
            W.lz4_decompress(r.data, W.raw_size(r.cf, r.w, r.h))
        print(f"{fn}: {len(blob)} bytes, name {w2.name!r}, id {W.dial_id(w2.name)}")
        previews.append(preview)
    sheet = Image.new("RGBA", (S * 2 + 20, (S + 20) * ((len(previews) + 1) // 2)), (40, 40, 40, 255))
    for k, p in enumerate(previews):
        sheet.alpha_composite(p, ((k % 2) * (S + 20), (k // 2) * (S + 20)))
    sheet.save(os.path.join(out, "all_faces.png"))
    ic = Image.new("RGBA", (40 * 9 + 80, 50 * 4), (40, 40, 40, 255))
    for code in range(27):
        ic.alpha_composite(weather_icon(code), ((code % 9) * 50, (code // 9) * 50))
    for k, kind in enumerate(STAT_KINDS):
        ic.alpha_composite(stat_icon(kind), (k * 50, 150))
    ic.resize((ic.width * 3, ic.height * 3), Image.NEAREST).save(os.path.join(out, "icons.png"))


if __name__ == "__main__":
    main()
