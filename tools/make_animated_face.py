"""Animated "Claude Life" watch face for the CMF Watch Pro 2.

Between sunrise and sunset the pixel mascot types at a keyboard; after sunset (and on the
always-on screen) it sleeps on a hill under the moon while Zz and a dream drift up.

Both tricks are copied from Nothing's own faces in firmware 1.0.0.73 (no firmware change):
  * animation = widget 0x82 with a list of frames (ref kind 0x01) and a 0x5c timing block,
                as in "Prismatic Time" (local277);
  * day/night = the watch's sunrise/sunset flags, with Sun Circle's (local274) exact conditions:
                it shows the sun when value 0x83 == 0 and the moon when value 0x82 == 0. The watch
                works these out from the sunrise/sunset times our weather update sends.

    python tools/make_animated_face.py TEMPLATE.bin OUT_DIR
"""
from __future__ import annotations

import math
import os
import struct
import sys

from PIL import Image, ImageDraw

sys.path.insert(0, os.path.dirname(__file__))
import make_watchfaces as M  # noqa: E402

W = M.W
S = M.S
ORANGE = M.CLAUDE_ORANGE
DAY_WHEN = (0x83, 0x01, 0)                        # Sun Circle shows its sun when 0x83 == 0
NIGHT_WHEN = (0x82, 0x01, 0)                      # ... and its moon when 0x82 == 0
EQ = 0x01                                         # operators: 01 ==, 03 >, 05 >=, 06 <=
# Timing block 0x5c, second u16: Prismatic Time plays 43 full-screen JPEG frames and puts 43
# there, i.e. the frame count (the watch picks the pace). A larger number than the frames we
# ship left the watch stuck on frame 1. *_MS below is only used for the preview GIFs.
TYPING_FRAMES, TYPING_MS = 8, 160
SLEEP_FRAMES, SLEEP_MS = 24, 200
JPEG_CF = 1                                       # resource format 1 = baseline JPEG (4:2:0)

DARK = (34, 28, 26)


# ---------------------------------------------------------------- drawing (side view, full screen)

def chair(d):
    c, c2 = (70, 64, 70), (50, 46, 52)
    d.rounded_rectangle([52, 286, 62, 352], radius=5, fill=c)            # backrest
    d.rounded_rectangle([54, 344, 116, 354], radius=5, fill=c)           # seat
    d.rectangle([82, 354, 88, 380], fill=c2)                             # pole
    d.rounded_rectangle([62, 378, 108, 383], radius=2, fill=c2)          # base
    for wx in (64, 106):
        d.ellipse([wx - 4, 382, wx + 4, 390], fill=(30, 28, 32))         # wheels


def desk(d):
    top, leg = (176, 128, 98), (150, 106, 80)
    d.rounded_rectangle([132, 334, 214, 341], radius=3, fill=top)
    d.rectangle([204, 341, 210, 388], fill=leg)


def bot(d, body, eye="open", arm_up=(0, 0), breathe=0, lean=0, arms=True):
    """Pixel Claude from the side, sitting, facing right. u = 8 px cells."""
    u = 8
    x0, y1 = 66 + lean, 346
    top = 298 + breathe
    far = tuple(max(0, int(v * 0.72)) for v in body[:3])
    # far arm (behind the body), then legs, body, near arm
    hand_far = (154, 324 - 4 * arm_up[1])
    if arms:
        d.line([(x0 + 6 * u, 322 + breathe), hand_far], fill=far, width=7)
    d.rectangle([x0 + 5 * u, 338, x0 + 9 * u + 4, 346], fill=far)        # far thigh
    d.rectangle([x0 + 8 * u + 2, 346, x0 + 9 * u + 4, 382], fill=far)    # far shin
    d.rectangle([x0 + 4 * u, 338, x0 + 9 * u, 346], fill=body)           # near thigh
    d.rectangle([x0 + 8 * u - 2, 346, x0 + 9 * u, 384], fill=body)       # near shin
    d.rectangle([x0 + 8 * u - 2, 380, x0 + 10 * u, 386], fill=body)      # foot
    d.rectangle([x0, top, x0 + 7 * u, y1], fill=body)                    # body block
    # eye near the front of the head
    ex, ey = x0 + 5 * u, top + 2 * u
    if eye == "open":
        d.rectangle([ex, ey, ex + u - 1, ey + u + 1], fill=DARK)
    elif eye == "blink":
        d.rectangle([ex, ey + u // 2, ex + u - 1, ey + u // 2 + 2], fill=DARK)
    else:                                                                 # asleep: a short low line
        d.rectangle([ex - 1, ey + u // 2 + 2, ex + u, ey + u // 2 + 4], fill=DARK)
    hand = (156, 324 - 4 * arm_up[0])
    if arms:
        d.line([(x0 + 6 * u, 324 + breathe), hand], fill=body, width=8)
    return hand


def laptop(d, open_=True, glow=0):
    base, lid = (60, 60, 66), (88, 88, 96)
    d.rounded_rectangle([140, 328, 190, 334], radius=2, fill=base)
    if open_:
        d.polygon([(186, 330), (191, 330), (198, 286), (193, 286)], fill=lid)    # lid seen edge-on
        d.ellipse([194, 304, 198, 308], fill=ORANGE)                           # logo glow on the back
        if glow:
            d.polygon([(192, 292), (186, 326), (120, 330), (114, 300)], fill=(255, 226, 190, 60))
    else:
        d.rounded_rectangle([140, 324, 190, 329], radius=2, fill=lid)


def code_bits(d, s, n):
    """Little code symbols rising out of the screen and fading, one loop per animation cycle."""
    f = M.font("avenir", 15)
    for k, sym in enumerate(("</>", "{ }", "( )")):
        t = ((s + k * n / 3) % n) / n
        x = 168 - k * 12 + int(10 * t)
        y = 280 - int(58 * t)
        a = int(255 * min(1.0, 3 * (1 - t)) * min(1.0, 4 * t + 0.25))
        col = [ORANGE[:3], (120, 170, 130), (130, 150, 220)][k]
        d.text((x, y), sym, font=f, fill=col + (a,))


def zs(d, s, n, x0=126, y0=290):
    """Three z's that float up from the sleeper, grow, and fade away."""
    for k in range(3):
        t = ((s + k * n / 3) % n) / n
        size = 14 + int(18 * t)
        x = x0 + int(40 * t) + k * 3
        y = y0 - int(80 * t)
        a = int(255 * min(1.0, 5 * t) * (1 - t) ** 0.7)
        d.text((x, y), "z", font=M.font("avenir", size), fill=(200, 200, 240, a))


def bg_day(theme=None):
    """Morning: white sky warming to peach, soft hills, a floor for the desk and chair."""
    im = M._gradient([(0.0, (255, 255, 255)), (0.55, (253, 248, 240)), (0.85, (250, 226, 205)), (1.0, (244, 205, 178))])
    d = ImageDraw.Draw(im)
    if os.environ.get("SKY"):                      # small sandy mountains on the horizon
        d.polygon([(0, 390), (30, 352), (70, 334), (110, 356), (150, 330), (196, 312), (240, 346), (280, 326),
                   (330, 300), (380, 336), (420, 318), (466, 350), (466, 400), (0, 400)], fill=(244, 214, 190, 255))
        d.polygon([(0, 396), (60, 362), (120, 380), (200, 350), (270, 372), (350, 346), (420, 370), (466, 360),
                   (466, 410), (0, 410)], fill=(240, 204, 178, 255))
    M._hills(d, (226, 170, 140, 255), (238, 196, 170, 255))
    d.rectangle([40, 388, 230, 392], fill=(206, 150, 120, 255))
    return im


def bg_night(theme=None):
    """Night: deep blue sky, stars, crescent moon, dark hills (also the always-on screen)."""
    im = M._gradient([(0.0, (6, 8, 22)), (0.6, (16, 18, 44)), (0.9, (34, 30, 66)), (1.0, (46, 36, 74))])
    d = ImageDraw.Draw(im)
    import random
    rnd = random.Random(7)
    for _ in range(70):
        x, y = rnd.randrange(30, 436), rnd.randrange(30, 360)
        if 50 <= y <= 215 and 50 <= x <= 416:
            continue
        if 40 <= x <= 230 and 200 <= y <= 400:
            continue
        r = rnd.choice([1, 1, 1, 2])
        c = rnd.randrange(150, 255)
        d.ellipse([x - r / 2, y - r / 2, x + r / 2, y + r / 2], fill=(c, c, min(255, c + 20), 255))
    if os.environ.get("SKY"):                      # the moving moon comes from the sky layer
        d.polygon([(0, 390), (30, 352), (70, 334), (110, 356), (150, 330), (196, 312), (240, 346), (280, 326),
                   (330, 300), (380, 336), (420, 318), (466, 350), (466, 400), (0, 400)], fill=(40, 36, 72, 255))
    else:
        d.ellipse([92, 58, 132, 98], fill=(250, 236, 200, 255))
        d.ellipse([104, 52, 142, 90], fill=(10, 12, 30, 255))
    M._hills(d, (22, 20, 44, 255), (32, 28, 58, 255))
    d.rectangle([40, 388, 230, 392], fill=(40, 34, 70, 255))
    return im


def day_frame(s: int, dark: bool = False) -> Image.Image:
    """Typing: hands alternate every frame, a blink now and then, code floats up.
    dark=True: the same scene under the night sky (evening, before Claude goes to sleep)."""
    im = bg_night() if dark else bg_day()
    d = ImageDraw.Draw(im, "RGBA")
    chair(d)
    desk(d)
    laptop(d, True, glow=0)          # no light beam: it smudged on the watch
    hand = bot(d, ORANGE[:3], eye="blink" if s == 5 else "open", arm_up=(s % 2, 1 - s % 2))
    # tap marks under the hand that is down
    hx = hand[0] + 4
    d.line([(hx, 322), (hx + 5, 317)], fill=(240, 160, 120), width=2)
    if not os.environ.get("NO_CODE_BITS"):   # floating ( ) { } </> (the boss wants them)
        code_bits(d, s, TYPING_FRAMES)
    return im


def bed(d):
    """A small wooden bed seen from the side: headboard on the left, mattress, legs."""
    wood, wood2 = (150, 106, 80), (120, 84, 64)
    d.rounded_rectangle([58, 300, 70, 386], radius=4, fill=wood)            # headboard
    d.rounded_rectangle([222, 334, 232, 386], radius=4, fill=wood)          # footboard
    d.rectangle([62, 356, 230, 368], fill=wood2)                            # frame
    for lx in (64, 222):
        d.rectangle([lx, 368, lx + 6, 388], fill=wood2)                     # legs
    d.rounded_rectangle([68, 340, 224, 358], radius=6, fill=(236, 232, 244)) # mattress


def lying_bot(d, body, breathe=0):
    """Claude lying on its back under a blanket, head on the pillow."""
    d.rounded_rectangle([72, 326, 106, 342], radius=7, fill=(250, 248, 255))    # pillow
    top = 314 - breathe
    d.rectangle([84, top, 176, 342], fill=body)                                 # body block, lying down
    ex, ey = 96, top + 10
    d.rectangle([ex - 1, ey + 2, ex + 9, ey + 4], fill=DARK)                    # closed eye
    # blanket over the body from the chest down, folded edge
    d.rounded_rectangle([116, top + 6, 224, 352], radius=8, fill=(96, 110, 190))
    d.rectangle([116, top + 6, 124, 352], fill=(128, 142, 220))


def night_frame(s: int) -> Image.Image:
    """Asleep in bed under a blanket, slow breathing, z's drifting away."""
    im = bg_night()
    d = ImageDraw.Draw(im, "RGBA")
    bed(d)
    breathe = 2 if (s // 6) % 2 else 0
    lying_bot(d, (196, 104, 76), breathe)
    zs(d, s, SLEEP_FRAMES, x0=100, y0=292)
    return im


CLOCK_C, CLOCK_R = (96, 246), 38                     # small clock held over the bot's head


def hold_frame() -> Image.Image:
    """Bot in its chair holding a little clock up with both arms; the hands are widgets on top."""
    im = bg_day()
    d = ImageDraw.Draw(im, "RGBA")
    chair(d)
    desk(d)
    laptop(d, True, glow=1)
    body = ORANGE[:3]
    bot(d, body, arms=False)
    # hide the typing arms: repaint them raised
    x0, u = 66, 8
    cx, cy = CLOCK_C
    far = tuple(int(v * 0.72) for v in body)
    d.line([(x0 + 1 * u, 306), (cx - CLOCK_R + 4, cy + 10)], fill=far, width=7)
    d.line([(x0 + 6 * u, 306), (cx + CLOCK_R - 4, cy + 10)], fill=body, width=8)
    d.ellipse([cx - CLOCK_R, cy - CLOCK_R, cx + CLOCK_R, cy + CLOCK_R], fill=(250, 244, 236), outline=DARK, width=4)
    import math
    for k in range(12):
        a = k * math.pi / 6
        r1 = CLOCK_R - (10 if k % 3 == 0 else 7)
        d.line([(cx + r1 * math.sin(a), cy - r1 * math.cos(a)),
                (cx + (CLOCK_R - 5) * math.sin(a), cy - (CLOCK_R - 5) * math.cos(a))], fill=DARK, width=2)
    return im


SMALL_HANDS = (  # (value id, length, tail, width, colour, tip colour)
    (0x0a, 16, 3, 4, DARK, None),
    (0x0e, 26, 4, 3, DARK, None),
    (0x12, 30, 6, 2, ORANGE, None),
)


def hand_image(length: int, tail: int, width: int, color, tip=None) -> Image.Image:
    """A watch hand pointing up; the pivot sits [tail] px above the bottom edge."""
    w = width + 8
    im = Image.new("RGBA", (w, length + tail), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    cx = w // 2
    d.rounded_rectangle([cx - width // 2, 0, cx + width // 2, length + tail], radius=width // 2, fill=color)
    if tip:
        d.rounded_rectangle([cx - width // 2, 0, cx + width // 2, length // 4], radius=width // 2, fill=tip)
    d.ellipse([cx - width, length - width, cx + width, length + width], fill=color)
    return im


# Hands exactly as Prismatic Time does them: widget 0x70 = picture rotated by a value around a
# pivot (node 0x05: 01, pivot x, pivot y inside the picture). Value ids: 0x0a hour, 0x0e minute,
# 0x12 second, each with max 60 in the meta.
HANDS = (  # (value id, length, tail, width, colour, tip colour)
    (0x0a, 120, 18, 10, (250, 244, 236, 235), ORANGE),
    (0x0e, 170, 20, 8, (250, 244, 236, 235), None),
    (0x12, 196, 34, 3, ORANGE, None),
)


def hand_widget(res: int, value_id: int, img: Image.Image, tail: int, centre=None, when=None) -> W.Node:
    px, py = img.width // 2, img.height - tail
    cx, cy = centre or (S // 2, S // 2)
    x, y = cx - px, cy - py
    meta = bytes(9) + bytes([value_id, 0]) + (60).to_bytes(3, "little")
    ref = bytes([0x61]) + struct.pack("<HI", 1, 0) + bytes(2)
    st = W.Node(0x01, struct.pack("<hh", x, y) + meta + ref, ref=(18, 0x61, [res]))
    pivot = W.Node(0x05, bytes([1]) + struct.pack("<HH", px, py))
    kids = [st] + ([when] if when else []) + [pivot]
    return W.Node(0x70, b"".join(tlv(c.tag, c.value) for c in kids), children=kids)


ORBIT_C, ORBIT_R = (168, 292), 32                  # code symbols circle the laptop on the gliding second value


def orbit_image() -> Image.Image:
    """Square picture rotated around its centre by the seconds value: three glowing dots on a ring
    (dots look the same at any angle, unlike text)."""
    side = 2 * ORBIT_R + 26
    im = Image.new("RGBA", (side * 4, side * 4), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    c = side * 2
    for k, col in enumerate((ORANGE[:3], (120, 190, 140), (130, 160, 235))):
        a = k * 2 * math.pi / 3
        x, y = c + 4 * ORBIT_R * math.sin(a), c - 4 * ORBIT_R * math.cos(a)
        d.ellipse([x - 22, y - 22, x + 22, y + 22], fill=col + (70,))
        d.ellipse([x - 12, y - 12, x + 12, y + 12], fill=col + (255,))
    return im.resize((side, side), Image.LANCZOS)


WEATHER_XY, WEATHER_SIZE = (112, 22), 76             # big weather picture in the sky, value 0x30 = CMF code


def sky_weather(code: int) -> Image.Image:
    """The template's white weather icon, coloured so it reads on the light day sky."""
    icon = M.weather_icon(code).resize((WEATHER_SIZE, WEATHER_SIZE), Image.LANCZOS)
    if code in (1, 19):
        col = (246, 168, 52)                       # sun
    elif code in (2, 26):
        col = (236, 150, 70)                       # sun with cloud
    elif code in (4, 14, 9, 20):
        col = (104, 136, 200)                      # rain, showers, storm
    else:
        col = (150, 156, 178)                      # cloud, fog, wind, snow, night
    out = Image.new("RGBA", icon.size, col + (0,))
    out.putalpha(icon.getchannel("A"))
    return out


SKY_X, SKY_Y, SKY_W, SKY_H = 33, 14, 400, 136      # strip above the time for sun, moon and clouds


def sky_canvas():
    im = Image.new("RGBA", (SKY_W * 2, SKY_H * 2), (0, 0, 0, 0))
    return im, ImageDraw.Draw(im)


def sun_by_hour(h: int) -> Image.Image:
    """Picture for hour h (value 0x07): the sun rises on the left at 6, tops out at 12, sets at 18;
    at night a pale moon takes the same path."""
    im, d = sky_canvas()
    day = 6 <= h < 18
    t = ((h - 6) % 12 + 0.5) / 12
    x = 2 * (40 + t * (SKY_W - 80))
    y = 2 * (SKY_H - 30 - math.sin(math.pi * t) * (SKY_H - 62))
    if day:
        r = 34
        d.ellipse([x - r - 16, y - r - 16, x + r + 16, y + r + 16], fill=(255, 214, 140, 70))
        d.ellipse([x - r, y - r, x + r, y + r], fill=(248, 172, 60, 255))
    else:
        r = 28
        d.ellipse([x - r, y - r, x + r, y + r], fill=(206, 200, 222, 255))
        d.ellipse([x - r + 18, y - r - 8, x + r + 18, y + r - 8], fill=(0, 0, 0, 0))
    return im.resize((SKY_W, SKY_H), Image.LANCZOS)


def sky_body(p: int, moon: bool) -> Image.Image:
    """Sun Circle logic: p = 0..60 is how far through the day (sun) or night (moon) we are.
    The sun climbs from the left horizon to the top and sets on the right; the moon starts high
    and comes down to the right horizon."""
    im, d = sky_canvas()
    t = p / 60
    if moon:
        t = 0.35 + 0.65 * t                         # from near the top down to the right
    x = 2 * (34 + t * (SKY_W - 68))
    y = 2 * (SKY_H - 24 - math.sin(math.pi * t) * (SKY_H - 58))
    if moon:
        r = 26
        d.ellipse([x - r - 12, y - r - 12, x + r + 12, y + r + 12], fill=(200, 200, 230, 40))
        d.ellipse([x - r, y - r, x + r, y + r], fill=(226, 222, 240, 255))
        d.ellipse([x - r + 16, y - r - 8, x + r + 16, y + r - 8], fill=(0, 0, 0, 0))
    else:
        r = 32
        d.ellipse([x - r - 18, y - r - 18, x + r + 18, y + r + 18], fill=(255, 210, 140, 70))
        d.ellipse([x - r, y - r, x + r, y + r], fill=(248, 168, 56, 255))
    return im.resize((SKY_W, SKY_H), Image.LANCZOS)


SUN_UP, SUN_DOWN = ((0x83, 0x01, 0),), ((0x82, 0x01, 0),)   # Sun Circle: sun when 0x83 == 0, moon when 0x82 == 0


CLOUD_SPOTS = [(20, 40, 0.55), (300, 10, 0.5), (150, 56, 0.6), (420, 64, 0.5), (560, 24, 0.6), (690, 70, 0.5),
               (80, 150, 0.45), (250, 140, 0.5), (470, 150, 0.45), (640, 140, 0.5)]


# CMF weather codes (value 0x30), as the phone sends them (Features.wmoToCmf) and as the template's icons draw them.
WX_CLEAR = (0, 1, 19, 20, 23)          # no data, sunny, hot sun, hot, clear night: sun/moon, no clouds
WX_PARTLY = (2, 26, 24)                # sun or moon behind a few clouds
WX_WIND = (21,)                        # sun/moon, a couple of clouds and wind lines
SUN_CODES = WX_CLEAR + WX_PARTLY + WX_WIND   # every other code hides the sun and moon
WX_OVERCAST, WX_RAIN, WX_SLEET, WX_SNOW = (3,), (4,), (14,), (5, 11)
WX_FOG, WX_STORM = (6, 25, 22), (9,)


def _flake(d, x, y, r, fill, w=4):
    """Six-armed snowflake with small side ticks."""
    for k in range(3):
        a = math.radians(k * 60 + 90)
        dx, dy = r * math.cos(a), r * math.sin(a)
        d.line([(x - dx, y - dy), (x + dx, y + dy)], fill=fill, width=w)
        for sgn in (1, -1):
            ex, ey = x + sgn * dx * 0.6, y + sgn * dy * 0.6
            for t in (-35, 35):
                b = a + math.radians(t) + (0 if sgn > 0 else math.pi)
                d.line([(ex, ey), (ex + r * 0.35 * math.cos(b), ey + r * 0.35 * math.sin(b))], fill=fill, width=w - 1)
    d.ellipse([x - w, y - w, x + w, y + w], fill=fill)


def _cloud_bank(d, col, n=len(CLOUD_SPOTS), top=0, dx=0):
    for i, (x, y, sc) in enumerate(CLOUD_SPOTS[:n]):
        M._cloud(d, x + (dx if i % 2 == 0 else -dx * 0.6), y + top, sc * 1.6, fill=col)


WX_FRAMES = 4                    # weather pictures per kind; the watch steps through them by the seconds value


def weather_kind(code: int) -> str:
    for kind, codes in (("clear", WX_CLEAR), ("partly", WX_PARTLY), ("wind", WX_WIND), ("fog", WX_FOG),
                        ("snow", WX_SNOW), ("sleet", WX_SLEET), ("rain", WX_RAIN), ("storm", WX_STORM)):
        if code in codes:
            return kind
    return "overcast"                # overcast, and any code we don't know: grey sky, no sun


def weather_layer(kind: str, f: int = 0) -> Image.Image:
    """Weather picture f (0..WX_FRAMES-1) for one kind. Clouds drift a little to and fro, rain and snow fall
    and loop, fog slides, lightning flashes once per cycle. Drawn at 2x on the sky strip."""
    im, d = sky_canvas()
    ph = f / WX_FRAMES
    sway = math.sin(2 * math.pi * ph)                          # -1..1, back where it started after a cycle
    light, mid, dark, storm = (214, 216, 228, 240), (168, 174, 194, 245), (128, 134, 156, 250), (98, 100, 122, 252)
    rain = (110, 150, 220, 240)
    def drops(n, step, y0, band, ln):
        for k in range(n):
            x = 30 + k * step
            y = y0 + ((k * 23 + ph * band) % band)
            d.line([(x, y), (x - 10, y + ln)], fill=rain, width=5)
    def flakes(n, step, y0, band, r_big, r_small, every=1, start=0):
        for k in range(start, n, every):
            x = 50 + k * step + 6 * math.sin(2 * math.pi * (ph + k / 5))
            y = y0 + ((k * 31 + ph * band) % band)
            r = r_big if k % 2 else r_small
            # dark outline under a white flake: readable on the light day sky and the dark night sky
            _flake(d, x, y, r + 2, (92, 118, 170, 255), w=9)
            _flake(d, x, y, r, (255, 255, 255, 255))
    if kind == "clear":
        pass
    elif kind == "partly":
        _cloud_bank(d, light, 3, dx=14 * sway)
    elif kind == "wind":
        _cloud_bank(d, light, 2, dx=22 * sway)
        for i, (y, x0, ln) in enumerate(((120, 120, 360), (170, 300, 420), (215, 80, 300))):
            x0 += int(30 * math.sin(2 * math.pi * (ph + i / 3)))
            d.line([(x0, y), (x0 + ln, y)], fill=(236, 238, 246, 220), width=7)
            d.arc([x0 + ln - 30, y - 44, x0 + ln + 30, y + 4], 180, 90, fill=(236, 238, 246, 220), width=7)
    elif kind == "fog":
        for k, y in enumerate(range(40, 260, 34)):
            off = 22 * math.sin(2 * math.pi * (ph + k / 4))
            x0 = 30 + (k % 2) * 60 + off
            d.rounded_rectangle([x0, y, SKY_W * 2 - 30 - (k % 3) * 50 + off, y + 16], radius=8, fill=(208, 210, 222, 190))
    elif kind == "snow":
        _cloud_bank(d, light, top=-20, dx=8 * sway)
        flakes(11, 70, 172, 88, 15, 11)
    elif kind == "sleet":
        _cloud_bank(d, mid, top=-20, dx=8 * sway)
        drops(14, 54, 180, 70, 36)
        flakes(14, 54, 176, 84, 12, 10, every=2, start=1)
    elif kind == "rain":
        _cloud_bank(d, dark, top=-20, dx=8 * sway)
        drops(22, 36, 176, 76, 38)
    elif kind == "storm":
        _cloud_bank(d, storm, top=-20, dx=8 * sway)
        drops(22, 36, 180, 72, 34)
        if f == 0:                                             # lightning: one flash per cycle
            for ox in (250, 560):
                d.polygon([(ox, 150), (ox - 34, 210), (ox - 8, 210), (ox - 24, 262), (ox + 24, 196), (ox - 2, 196), (ox + 16, 150)],
                          fill=(252, 206, 84, 255))
    else:
        _cloud_bank(d, mid, dx=10 * sway)
    return im.resize((SKY_W, SKY_H), Image.LANCZOS)


def clouds_for(code: int) -> Image.Image:
    """Still weather picture for CMF code (value 0x30), used by previews. Sun and moon are hidden by their own
    conditions for every code outside SUN_CODES, so a snowy day never shows the sun (10 Dec bug:
    snow, code 11, was in the 'clear' list and the snow drawing used codes the phone never sends)."""
    return weather_layer(weather_kind(code), 0)


def weather_widgets(add) -> list:
    """Moving weather: for each known weather code, a picture picked by the seconds value (frame = second % 4),
    shown only when value 0x30 is that code. Codes we don't know fall back to a still grey sky."""
    meta_sec = bytes(9) + bytes([0x0F, 0]) + (60).to_bytes(3, "little")
    frames = {}
    out = []
    known = WX_CLEAR + WX_PARTLY + WX_WIND + WX_FOG + WX_SNOW + WX_SLEET + WX_RAIN + WX_STORM + WX_OVERCAST
    for c in known:
        kind = weather_kind(c)
        if kind == "clear":
            continue
        if kind not in frames:
            frames[kind] = [add(weather_layer(kind, f)) for f in range(WX_FRAMES)]
        out.append(image_widget(SKY_X, SKY_Y, meta_sec, [frames[kind][sec % WX_FRAMES] for sec in range(60)], cond((0x30, EQ, c))))
    blank = add(weather_layer("clear"))
    grey = frames.get("overcast", [add(weather_layer("overcast"))])[0]
    still = [blank if c in known else grey for c in range(27)]
    out.append(image_widget(SKY_X, SKY_Y, bytes(9) + bytes([0x30, 0]) + bytes(3), still))
    return out


def set_box(group: W.Node, x: int, y: int, w: int | None = None):
    for c in group.children:
        if c.tag == 0x48:
            c.value = struct.pack("<hh", x, y) + (struct.pack("<h", w) if w else c.value[4:6]) + c.value[6:]


GE, LE = 0x05, 0x06
DAY_TERMS = [((0x07, GE, 6), (0x07, LE, 17))]                                                # 06:00-17:59 light sky
EVENING_TERMS = [((0x07, GE, 18), (0x07, LE, 21)), ((0x07, EQ, 22), (0x0B, LE, 44))]         # 18:00-22:44 dark sky, typing
TYPING_TERMS = DAY_TERMS + EVENING_TERMS
NIGHT_TERMS = [((0x07, GE, 23),), ((0x07, LE, 5),), ((0x07, EQ, 22), (0x0B, GE, 45))]          # 22:45-05:59
TIME_BOX, DATE_XY, WDAY_XY = (196, 150, 248), (322, 236), (370, 239)
TEMP_BOX, DIST_BOX, STEPS_BOX = (286, 278), (166, 366), (112, 406)
SLEEP_BOX = (196, 322)          # last night's sleep, in the gap between temperature and distance


def bed_icon(h=34) -> Image.Image:
    """Small orange bed (headboard, pillow, blanket) for the sleep row."""
    im = Image.new("RGBA", (30, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    o = (224, 135, 95, 255)
    d.rounded_rectangle([1, 9, 5, 30], radius=2, fill=o)      # headboard
    d.rectangle([1, 23, 29, 26], fill=o)                      # frame
    d.rectangle([26, 23, 29, 30], fill=o)                     # foot leg
    d.ellipse([7, 15, 13, 21], fill=o)                        # head on the pillow
    d.rounded_rectangle([14, 14, 29, 22], radius=4, fill=o)   # blanket
    return im


def sleep_label(digit_img, text: str, unit: str) -> Image.Image:
    """'7' + 'H' drawn with the face's own row digits and the dim unit font, as one picture."""
    parts = [digit_img(int(c)) for c in text] + [Image.new("RGBA", (5, 34)), M.label(THEME, unit, 22 if unit == "H" else 26, 34, THEME["dim"])]
    im = Image.new("RGBA", (sum(p.width for p in parts), 34))
    x = 0
    for p in parts:
        im.alpha_composite(p.convert("RGBA"), (x, 0)); x += p.width
    return im


def sleep_row(add, digit_img) -> list:
    """[bed] 7H 39M from the watch's sleep values (0x42 hours, 0x43 minutes). Every value is a
    ready picture the watch picks by number (like the seconds), so the watch does no layout."""
    hrs = [sleep_label(digit_img, str(h), "H") for h in range(25)]
    mins = [sleep_label(digit_img, "%02d" % m, "M") for m in range(60)]
    hw, mw = max(i.width for i in hrs), max(i.width for i in mins)
    def pad(i, w, right):   # same size pictures; hours sit right against the minutes
        c = Image.new("RGBA", (w, 34)); c.alpha_composite(i, (w - i.width if right else 0, 0)); return c
    x_end = SLEEP_BOX[0] + 228
    x_m = x_end - mw; x_h = x_m - 10 - hw; x_bed = x_h - 34
    y = SLEEP_BOX[1]
    meta = lambda v, n: bytes(9) + bytes([v, 0]) + n.to_bytes(3, "little")
    return [image_widget(x_bed, y, bytes(14), [add(bed_icon())]),
            image_widget(x_h, y, meta(0x42, 24), [add(pad(i, hw, True)) for i in hrs]),
            image_widget(x_m, y, meta(0x43, 59), [add(pad(i, mw, False)) for i in mins])]


def jpeg(img: Image.Image) -> bytes:
    import io
    b = io.BytesIO()
    img.convert("RGB").save(b, "JPEG", quality=90, subsampling=2, progressive=False, optimize=False)
    return b.getvalue()


THEME = {"name": os.environ.get("FACE_NAME", "Claude Typing"), "accent": ORANGE, "text": M.rgba("#E0875F"), "dim": M.rgba("#958BA6"),
         "digits": "font:futura", "bg": bg_night, "aod": M.rgba("#8C88A8"), "aod_acc": M.rgba("#C07A5C")}


# ---------------------------------------------------------------- tree editing

def tlv(tag: int, value: bytes) -> bytes:
    return bytes([tag]) + struct.pack("<H", len(value)) + value


def cond(*terms) -> W.Node:
    """Visibility node: all terms must hold. term = (value id, operator, number)."""
    v = bytes([len(terms)])
    for vid, op, num in terms:
        v += bytes([vid, op]) + (num & 0xFFFFFF).to_bytes(3, "little")
    return W.Node(0x02, v)


def image_widget(x: int, y: int, meta14: bytes, res_idx: list[int], when=None) -> W.Node:
    """0x30 image widget: struct (x, y, meta, frames) plus an optional visibility condition."""
    ref = bytes([0x61]) + struct.pack("<HI", len(res_idx), 0) + bytes(2 * len(res_idx))
    st = W.Node(0x01, struct.pack("<hh", x, y) + meta14 + ref, ref=(18, 0x61, list(res_idx)))
    kids = [st] + ([when] if when else [])
    return W.Node(0x30, b"".join(tlv(c.tag, c.value) for c in kids), children=kids)


def relink(n: W.Node):
    """After editing children, recompute a container's value so build() re-renders it."""
    if n.children is not None and n.tag not in W.LEAF and n.ref is None:
        for c in n.children:
            relink(c)
        n.value = b"".join(tlv(c.tag, c.value) for c in n.children)


def anim_widget(x: int, y: int, w: int, h: int, res_idx: list[int], frame_ms: int, when=None) -> W.Node:
    """0x82 animation widget, laid out exactly like Prismatic Time's: struct + condition + timing."""
    n = len(res_idx)
    ref = bytes([0x01]) + struct.pack("<HI", n, 0) + bytes(4 * (n - 1))
    meta = struct.pack("<HH", w, h) + bytes(10)
    st = W.Node(0x01, struct.pack("<hh", x, y) + meta + ref, ref=(18, 0x01, list(res_idx)))
    timing = W.Node(0x5C, struct.pack("<HH", 2, n) + bytes(16) + bytes([0x41]) + bytes(4))
    kids = [st] + ([when] if when else []) + [timing]
    return W.Node(0x82, b"".join(tlv(c.tag, c.value) for c in kids), children=kids)


# ---------------------------------------------------------------- Claude Lite (fits the watch's memory)
# Claude Sun 6-8 restarted the watch (11 Dec). They were far outside Nothing's own faces: ~530 pictures,
# two full-screen see-through backgrounds (~650 KB each to draw), 150+ full-width sky strips, and Sun 8
# changed a second large picture every second. Lite keeps to what Nothing's faces do:
#   * backgrounds are plain RGB565 (format 4), like every Nothing face: night = the template's own
#     background picture (res 1), day = one more on top, shown while the sun is up;
#   * one weather picture (110x110, 27 of them picked by the weather value, as Multifunction does)
#     instead of sun/moon strips and weather layers;
#   * Claude's corner: 8 small opaque frames each for day and night, picked by second % 8;
#   * no sleep row, no unused pictures.

LITE_WX_XY, LITE_WX = (178, 26), 110


def lite_weather_icon(code: int) -> Image.Image:
    """Colour weather picture for CMF code, drawn at 4x. Night codes (22, 23, 24) get the moon."""
    n = LITE_WX * 4
    im = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    kind = weather_kind(code)
    night = code in (22, 23, 24)
    sun_c, glow = (248, 168, 56, 255), (255, 214, 140, 90)
    cloud_l, cloud_d, cloud_s = (226, 228, 238, 255), (160, 166, 188, 255), (118, 122, 146, 255)
    rain, white, outline = (100, 146, 226, 255), (255, 255, 255, 255), (92, 118, 170, 255)
    def sun(cx, cy, r):
        d.ellipse([cx - r - 28, cy - r - 28, cx + r + 28, cy + r + 28], fill=glow)
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=sun_c)
    def moon(cx, cy, r):
        d.ellipse([cx - r - 20, cy - r - 20, cx + r + 20, cy + r + 20], fill=(200, 200, 230, 60))
        d.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(232, 228, 246, 255))
        d.ellipse([cx - r + r * 0.65, cy - r - r * 0.3, cx + r + r * 0.65, cy + r - r * 0.3], fill=(0, 0, 0, 0))
    def cloud(x, y, sc, col):
        M._cloud(d, x, y, sc, fill=col)
    if kind == "clear":
        moon(220, 220, 120) if night else sun(220, 220, 110)
        if code in (19, 20):                       # hot: a second ring of glow
            d.ellipse([60, 60, 380, 380], outline=(255, 190, 90, 160), width=10)
    elif kind == "partly":
        moon(150, 140, 86) if night else sun(160, 140, 84)
        cloud(110, 150, 2.3, cloud_l)
    elif kind == "wind":
        sun(150, 130, 70) if not night else moon(150, 130, 70)
        for y, x0, ln in ((250, 60, 260), (310, 100, 300), (370, 40, 220)):
            d.line([(x0, y), (x0 + ln, y)], fill=cloud_l, width=18)
            d.arc([x0 + ln - 40, y - 60, x0 + ln + 40, y + 10], 200, 90, fill=cloud_l, width=18)
    elif kind == "fog":
        if night:
            moon(150, 120, 70)
        for k, y in enumerate((170, 230, 290, 350)):
            d.rounded_rectangle([40 + (k % 2) * 40, y, 400 - (k % 3) * 30, y + 30], radius=15, fill=(210, 212, 226, 230))
    elif kind in ("snow", "sleet", "rain", "storm", "overcast"):
        col = {"snow": cloud_l, "sleet": cloud_d, "rain": cloud_d, "storm": cloud_s, "overcast": cloud_d}[kind]
        if kind == "overcast":
            cloud(170, 50, 1.8, cloud_l)
        cloud(50, 70, 2.6, col)
        if kind in ("rain", "storm", "sleet"):
            for k, x in enumerate((120, 200, 280, 360)):
                if kind == "sleet" and k % 2:
                    continue
                d.line([(x, 330), (x - 26, 420)], fill=rain, width=18)
        if kind in ("snow", "sleet"):
            for k, (x, y) in enumerate(((120, 360), (220, 390), (320, 360)) if kind == "snow" else ((200, 380), (360, 380))):
                _flake(d, x, y, 34, outline, w=18)
                _flake(d, x, y, 30, white, w=10)
        if kind == "storm":
            d.polygon([(250, 270), (190, 370), (236, 370), (206, 440), (300, 340), (252, 340), (284, 270)], fill=(252, 206, 84, 255))
    else:
        cloud(50, 70, 2.6, cloud_d)
    return im.resize((LITE_WX, LITE_WX), Image.LANCZOS)


def lite_layers(wf, kids, add, box) -> list:
    """Layer list for Claude Lite (see the note above)."""
    R = wf.resources
    night_bg = night_frame(0).convert("RGB")
    wf.set_image(1, night_bg, 4)                                    # template background = night scene
    day_bg = add(day_frame(0).convert("RGB"), cf=4)
    layers = [kids[2], image_widget(0, 0, bytes(14), [day_bg], cond(*SUN_UP))]
    icons = [add(lite_weather_icon(c)) for c in range(27)]
    layers.append(image_widget(*LITE_WX_XY, bytes(9) + bytes([0x30, 0]) + bytes(3), icons))
    meta_s = bytes(9) + bytes([0x0F, 0]) + (60).to_bytes(3, "little")
    day_f = [add(day_frame(f).convert("RGB").crop(box), cf=4) for f in range(TYPING_FRAMES)]
    night_f = [add(night_frame(f * SLEEP_FRAMES // 8).convert("RGB").crop(box), cf=4) for f in range(8)]
    layers.append(image_widget(box[0], box[1], meta_s, [day_f[sec % len(day_f)] for sec in range(60)], cond(*SUN_UP)))
    layers.append(image_widget(box[0], box[1], meta_s, [night_f[sec % len(night_f)] for sec in range(60)], cond(*SUN_DOWN)))
    date, wday, time_, temp = kids[3], kids[4], kids[5], kids[6]
    time_.children = time_.children[:-2]                             # HH:MM, no seconds
    set_box(time_, *TIME_BOX)
    set_box(date, *DATE_XY)
    wday.children[0].value = struct.pack("<hh", *WDAY_XY) + wday.children[0].value[4:]
    set_box(temp, *TEMP_BOX)
    row_dist, row_steps = kids[7:14] + [kids[28]], kids[14:21] + [kids[29]]
    for rows, xy in ((row_dist, DIST_BOX), (row_steps, STEPS_BOX)):
        for g in rows:
            if g.tag == 0x68:
                set_box(g, *xy)
            else:
                g.children[0].value = struct.pack("<hh", *xy) + g.children[0].value[4:]
    return kids[:2] + layers + [date, wday, time_, temp] + row_dist + row_steps


def build(template: bytes):
    wf = W.parse(template)
    M.paint_face(wf, THEME)                           # res 1 = night background (shared with always-on)
    R = wf.resources

    def add(img, cf=5):
        R.append(W.Resource(cf, img.width, img.height, W.lz4_compress(W.encode(img, cf))))
        return len(R) - 1

    def add_jpeg(img):
        R.append(W.Resource(JPEG_CF, img.width, img.height, jpeg(img)))
        return len(R) - 1

    LITE = bool(os.environ.get("LITE"))
    typing = [] if LITE else [add_jpeg(day_frame(f)) for f in range(TYPING_FRAMES)]
    sleeping = [] if LITE else [add_jpeg(night_frame(f)) for f in range(SLEEP_FRAMES)]

    main = wf.tree[0]
    kids = list(main.children)
    # kids[2] is the template's background (res 1 = night sky): it stays as the base layer, so the
    # face is never blank before the watch knows sunrise/sunset. The two full-screen animations sit
    # right above it, under the time and data, as in Prismatic Time.
    anims = [] if LITE else [anim_widget(0, 0, S, S, typing, TYPING_MS, cond(DAY_WHEN)),
                             anim_widget(0, 0, S, S, sleeping, SLEEP_MS, cond(NIGHT_WHEN))]
    hands = []
    for vid, length, tail, width, col, tip in HANDS:
        img = hand_image(length, tail, width, col, tip)
        hands.append(hand_widget(add(img), vid, img, tail))
    # The watch turns hands but has never played our 0x82 frames, so the bot's corner is also an
    # image widget driven by the seconds value (like the weekday picture): 60 crops, one per second.
    box = (50, 200, 240, 392)
    ticks = [] if LITE else [add(day_frame(sec % TYPING_FRAMES).crop(box)) for sec in range(60)]
    tick = None if LITE else image_widget(box[0], box[1], bytes(9) + bytes([0x0F, 0]) + (60).to_bytes(3, "little"), ticks)
    if os.environ.get("HOLD"):
        # Bot holds a small clock; its hands are the same rotating widgets as the big ones.
        held = add_jpeg(hold_frame())
        hands = []
        for vid, length, tail, width, col, tip in SMALL_HANDS:
            img = hand_image(length, tail, width, col, tip)
            hands.append(hand_widget(add(img), vid, img, tail, CLOCK_C))
        anims = [anim_widget(0, 1, S, S - 2, [held], TYPING_MS)]
        main.children = kids[:2] + anims + kids[3:] + hands
    elif LITE:
        main.children = lite_layers(wf, kids, add, box)
    elif os.environ.get("BARE"):
        # Test layout copied from Prismatic Time: the animation is the first layer, no condition,
        # no background picture under it, placed at y=1 with h=464 exactly as Nothing does.
        anims = [anim_widget(0, 1, S, S - 2, typing, TYPING_MS)]
        if os.environ.get("NO_HANDS"):
            hands = []
        sky = []
        if os.environ.get("WEATHER"):
            pics = [add(sky_weather(c)) for c in range(27)]
            sky = [image_widget(*WEATHER_XY, bytes(9) + bytes([0x30, 0]) + bytes(3), pics)]
        if os.environ.get("ORBIT"):
            img = orbit_image()
            r = add(img)
            if os.environ.get("SKY"):                   # dots only while Claude is typing
                hands += [hand_widget(r, 0x12, img, img.height // 2, ORBIT_C, cond(*t)) for t in TYPING_TERMS]
            else:
                hands.append(hand_widget(r, 0x12, img, img.height // 2, ORBIT_C))
        rest = kids[3:]
        if os.environ.get("SKY"):
            # sun/moon by hour and clouds by weather instead of the single weather picture
            # (with SUNC these are replaced below, so they're not built: unused pictures still take space on the watch)
            sky = [] if os.environ.get("SUNC") else [
                image_widget(SKY_X, SKY_Y, bytes(9) + bytes([0x07, 0]) + bytes(3), [add(sun_by_hour(h)) for h in range(24)]),
                image_widget(SKY_X, SKY_Y, bytes(9) + bytes([0x30, 0]) + bytes(3), [add(clouds_for(c)) for c in range(27)])]
            date, wday, time_, temp = kids[3], kids[4], kids[5], kids[6]
            time_.children = time_.children[:-2]            # HH:MM, no seconds
            set_box(time_, *TIME_BOX)                       # time and date on the right
            set_box(date, *DATE_XY)
            wday.children[0].value = struct.pack("<hh", *WDAY_XY) + wday.children[0].value[4:]
            set_box(temp, *TEMP_BOX)                        # temperature on the left, above Claude
            # day/night: full backgrounds and per-second crops, each shown by clock conditions
            night_ticks = [add(night_frame(sec % SLEEP_FRAMES).crop(box)) for sec in range(60)]
            sunc = bool(os.environ.get("SUNC"))
            eve_ticks = [] if sunc else [add(day_frame(sec % TYPING_FRAMES, dark=True).crop(box)) for sec in range(60)]
            bg_d, bg_n = add(day_frame(0)), add(night_frame(0))
            bg_e = None if sunc else add(day_frame(0, dark=True))
            meta_s = bytes(9) + bytes([0x0F, 0]) + (60).to_bytes(3, "little")
            anims = [image_widget(0, 0, bytes(14), [bg_d], cond(*t)) for t in DAY_TERMS] + \
                    [image_widget(0, 0, bytes(14), [bg_e], cond(*t)) for t in EVENING_TERMS] + \
                    [image_widget(0, 0, bytes(14), [bg_n], cond(*t)) for t in NIGHT_TERMS]
            # sky (sun/moon, clouds) goes over the backgrounds, Claude's corner over the sky
            sky = anims[:0] + sky + [image_widget(box[0], box[1], meta_s, ticks, cond(*t)) for t in DAY_TERMS] + \
                        [image_widget(box[0], box[1], meta_s, eve_ticks, cond(*t)) for t in EVENING_TERMS] + \
                        [image_widget(box[0], box[1], meta_s, night_ticks, cond(*t)) for t in NIGHT_TERMS]
            row_dist, row_steps = kids[7:14] + [kids[28]], kids[14:21] + [kids[29]]
            for rows, xy in ((row_dist, DIST_BOX), (row_steps, STEPS_BOX)):
                for g in rows:
                    if g.tag == 0x68:
                        set_box(g, *xy)
                    else:
                        g.children[0].value = struct.pack("<hh", *xy) + g.children[0].value[4:]
            if os.environ.get("SUNC"):
                # day/night and the sun/moon path from the watch's sunrise/sunset values, as
                # Sun Circle does (independent of 12/24-hour time); Claude sleeps after sunset
                meta_p = lambda v: bytes(9) + bytes([v, 0]) + (60).to_bytes(3, "little")
                anims = [image_widget(0, 0, bytes(14), [bg_d], cond(*SUN_UP)),
                         image_widget(0, 0, bytes(14), [bg_n], cond(*SUN_DOWN))]
                # Sun and moon only in clear / partly cloudy / windy weather: one widget per weather code
                # (conditions AND their terms), all sharing the same pictures. Nothing's Multifunction face
                # also uses conditions on the weather value 0x30.
                suns = [add(sky_body(q, False)) for q in range(61)]
                moons = [add(sky_body(q, True)) for q in range(61)]
                sky = [image_widget(SKY_X, SKY_Y, meta_p(0x82), suns, cond(*SUN_UP, (0x30, EQ, c))) for c in SUN_CODES] + \
                      [image_widget(SKY_X, SKY_Y, meta_p(0x83), moons, cond(*SUN_DOWN, (0x30, EQ, c))) for c in SUN_CODES] + \
                      weather_widgets(add) + [
                       image_widget(box[0], box[1], meta_s, ticks, cond(*SUN_UP)),
                       image_widget(box[0], box[1], meta_s, night_ticks, cond(*SUN_DOWN))]
            rest = [date, wday, time_, temp] + row_dist + row_steps   # third row (heart rate) dropped
            if os.environ.get("SLEEP"):
                rest += sleep_row(add, lambda d: R[2 + d].image())
            tick = None
        main.children = kids[:2] + anims + sky + ([tick] if tick else []) + rest + hands
    else:
        main.children = kids[:3] + anims + [tick] + kids[3:] + hands
    relink(main)
    # always-on: the sleeping scene, still
    aod = wf.tree[1]
    aod_kids = list(aod.children)
    still = add(night_frame(0).crop((40, 200, 232, 400)))
    aod.children = aod_kids[:2] + [image_widget(40, 200, bytes(14), [still])] + aod_kids[2:]
    relink(aod)

    day_prev = M.render_preview(wf, THEME, day_frame(2))
    night_prev = M.render_preview(wf, THEME, night_frame(0))
    wf.set_image(0, day_prev.resize((R[0].w, R[0].h), Image.LANCZOS))
    aod_prev = M.render_preview(wf, THEME, night_frame(0), aod_mode=True)
    wf.set_image(89, aod_prev.resize((R[89].w, R[89].h), Image.LANCZOS))
    wf.set_name(THEME["name"])

    # build() asserts the tree length is unchanged; give it the new length
    body = b"".join(tlv(n.tag, n.value) for n in wf.tree)
    wf.tree_sec = bytes(3 + len(body))
    h = bytearray(wf.header)
    h[0x17] = 0          # attribute byte: 0 in Prismatic Time and Sun Circle (animated), 0x0e in the template
    wf.header = bytes(h)
    return wf.build(), wf, day_prev, night_prev


def main():
    template = open(sys.argv[1], "rb").read()
    out = sys.argv[2]
    os.makedirs(out, exist_ok=True)
    blob, wf, day, night = build(template)
    open(os.path.join(out, "ClaudeTyping.bin"), "wb").write(blob)
    day.save(os.path.join(out, "ClaudeTyping.png"))
    night.save(os.path.join(out, "ClaudeTyping_night.png"))
    w2 = W.parse(blob)
    import io
    for r in w2.resources:
        if r.cf == JPEG_CF:
            Image.open(io.BytesIO(r.data)).load()
        else:
            W.lz4_decompress(r.data, W.raw_size(r.cf, r.w, r.h))
    print(f"ClaudeTyping.bin: {len(blob)} bytes, {len(w2.resources)} pictures, id {W.dial_id(w2.name)}")
    # animated previews at the real frame timing
    for name, fr, count, ms in (("day", day_frame, TYPING_FRAMES, TYPING_MS), ("night", night_frame, SLEEP_FRAMES, SLEEP_MS)):
        frames = [M.render_preview(wf, THEME, fr(s)).convert("RGB").resize((300, 300), Image.LANCZOS) for s in range(count)]
        frames[0].save(os.path.join(out, f"ClaudeTyping_{name}.gif"), save_all=True, append_images=frames[1:], duration=ms, loop=0)


if __name__ == "__main__":
    main()
