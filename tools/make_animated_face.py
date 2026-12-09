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
TYPING_FRAMES, TYPING_MS = 12, 300
SLEEP_FRAMES, SLEEP_MS = 20, 500

BOX = (28, 236, 150, 168)                          # x, y, w, h of the animated corner


# ---------------------------------------------------------------- drawing

def mascot(d: ImageDraw.ImageDraw, x: int, y: int, u: int, body, eyes="open", arms=(0, 0), legs=True, squash=0):
    """Our pixel Claude. arms: per side, 0 = out at the side, 1 = down (typing), -1 = up."""
    dark = (25, 22, 20, 255)
    top = y + squash * u // 2
    # body 11 cells wide, 8 rows (squash lowers the top for breathing)
    d.rectangle([x + u, top, x + 12 * u - 1, y + 8 * u - 1], fill=body)
    # arms
    for side, pos in ((0, arms[0]), (1, arms[1])):
        ax = x if side == 0 else x + 12 * u
        if pos == 0:
            d.rectangle([ax, y + 3 * u, ax + u - 1, y + 5 * u - 1], fill=body)
        elif pos == 1:
            d.rectangle([ax, y + 4 * u, ax + u - 1, y + 7 * u - 1], fill=body)
        else:
            d.rectangle([ax, y + 1 * u, ax + u - 1, y + 3 * u - 1], fill=body)
    # eyes
    for ex in (3, 9):
        if eyes == "open":
            d.rectangle([x + ex * u, y + 3 * u, x + (ex + 1) * u - 1, y + 4 * u - 1], fill=dark)
        elif eyes == "blink":
            d.rectangle([x + ex * u, y + 3 * u + u // 2, x + (ex + 1) * u - 1, y + 3 * u + u // 2 + 1], fill=dark)
        else:  # closed, sleepy curve
            d.rectangle([x + ex * u - 1, y + 3 * u + u * 6 // 10, x + (ex + 1) * u, y + 3 * u + u * 8 // 10], fill=dark)
    if legs:
        for lx in (2, 4, 8, 10):
            d.rectangle([x + lx * u, y + 8 * u, x + (lx + 1) * u - 1, y + 10 * u - 1], fill=body)


def typing_frame(s: int) -> Image.Image:
    w, h = BOX[2], BOX[3]
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    u = 6
    mx, my = 4, 66
    # monitor on the right: frame, screen, stand
    sx, sy, sw, sh = 88, 42, 56, 46
    d.rounded_rectangle([sx, sy, sx + sw, sy + sh], radius=6, fill=(46, 42, 40, 255))
    d.rectangle([sx + 5, sy + 5, sx + sw - 5, sy + sh - 5], fill=(24, 24, 30, 255))
    d.rectangle([sx + sw // 2 - 4, sy + sh, sx + sw // 2 + 4, sy + sh + 10], fill=(46, 42, 40, 255))
    d.rectangle([sx + sw // 2 - 14, sy + sh + 10, sx + sw // 2 + 14, sy + sh + 13], fill=(46, 42, 40, 255))
    # code lines grow every second over a 12-second cycle
    lines = [(0, 34, ORANGE), (6, 26, (120, 190, 140, 255)), (6, 38, (150, 170, 230, 255)),
             (0, 20, ORANGE), (6, 44, (120, 190, 140, 255)), (12, 28, (200, 200, 200, 255))]
    shown = s % 12
    chars = 0
    for k, (indent, length, col) in enumerate(lines):
        y = sy + 8 + k * 6
        if y > sy + sh - 9:
            break
        visible = max(0, min(length, (shown * 22) - chars))
        chars += length
        if visible:
            d.rectangle([sx + 9 + indent, y, sx + 9 + indent + min(visible, sw - 20 - indent), y + 2], fill=col)
    # blinking caret
    if s % 2 == 0:
        k = min(len(lines) - 1, shown * 22 // 30)
        d.rectangle([sx + sw - 16, sy + sh - 14, sx + sw - 13, sy + sh - 8], fill=(240, 240, 240, 255))
    # mascot typing: arms alternate each second, blink every 7 s
    arms = (1, 0) if s % 2 == 0 else (0, 1)
    mascot(d, mx, my, u, ORANGE, eyes="blink" if s % 7 == 3 else "open", arms=arms, legs=False)
    # keyboard in front of the body
    kx, ky, kw = 0, my + 7 * u - 4, 13 * u + 8
    d.rounded_rectangle([kx, ky, kx + kw, ky + 14], radius=4, fill=(58, 54, 52, 255))
    for r in range(2):
        for c in range(9):
            col = (120, 112, 108, 255)
            if (c + r * 5 + s) % 9 == 0:
                col = (255, 214, 170, 255)   # the key being pressed lights up
            d.rectangle([kx + 4 + c * 9, ky + 3 + r * 5, kx + 10 + c * 9, ky + 5 + r * 5], fill=col)
    # little "tap" sparks over the typing hand
    hand_x = mx + (u // 2 if arms[0] == 1 else 12 * u + u // 2)
    d.line([(hand_x - 5, ky - 6), (hand_x - 8, ky - 10)], fill=(240, 170, 130, 255), width=2)
    d.line([(hand_x + 5, ky - 6), (hand_x + 8, ky - 10)], fill=(240, 170, 130, 255), width=2)
    return im


def sleeping_frame(s: int) -> Image.Image:
    w, h = BOX[2], BOX[3]
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    u = 6
    # breathing: body rises and settles over 4 seconds
    squash = 1 if (s // 2) % 2 else 0
    mascot(d, 10, h - 8 * u - 4, u, (196, 104, 76, 255), eyes="closed", arms=(1, 1), legs=False, squash=squash)
    # three z's drifting up and to the right, each on its own 6-second loop
    for k in range(3):
        t = ((s + k * 2) % 6) / 6.0
        size = 14 + int(14 * t)
        x = 82 + int(34 * t) + k * 4
        y = 96 - int(64 * t)
        a = int(255 * (1 - t) ** 0.6)
        f = M.font("avenir", size)
        d.text((x, y), "z", font=f, fill=(190, 190, 235, a))
    # dream bubble: dots grow, then a little cloud with a twinkling star (20-second cycle)
    p = s % 20
    for k, (bx, by, r) in enumerate(((70, 92, 2), (78, 80, 3), (88, 68, 4))):
        if p >= k * 2:
            d.ellipse([bx - r, by - r, bx + r, by + r], fill=(220, 220, 245, 200))
    if p >= 6:
        cx, cy = 112, 40
        for ox, oy, r in ((-14, 2, 10), (0, -4, 13), (14, 2, 10), (0, 6, 10)):
            d.ellipse([cx + ox - r, cy + oy - r, cx + ox + r, cy + oy + r], fill=(232, 232, 250, 230))
        # a tiny star that moves across the dream
        sx = cx - 12 + ((p - 6) * 2) % 26
        star = (255, 196, 90, 255) if p % 2 else (255, 230, 160, 255)
        d.polygon([(sx, cy - 6), (sx + 2, cy - 1), (sx + 7, cy - 1), (sx + 3, cy + 2),
                   (sx + 5, cy + 7), (sx, cy + 4), (sx - 5, cy + 7), (sx - 3, cy + 2),
                   (sx - 7, cy - 1), (sx - 2, cy - 1)], fill=star)
    return im


def bg_day(theme):
    """Morning: white sky warming to peach, soft hills, a desk line under the typist."""
    im = M._gradient([(0.0, (255, 255, 255)), (0.55, (253, 248, 240)), (0.85, (250, 226, 205)), (1.0, (244, 205, 178))])
    d = ImageDraw.Draw(im)
    M._hills(d, (226, 170, 140, 255), (238, 196, 170, 255))
    d.rounded_rectangle([BOX[0] - 4, BOX[1] + 124, BOX[0] + 150, BOX[1] + 131], radius=3, fill=(190, 140, 112, 255))
    return im


def bg_night(theme):
    """Night: deep blue sky, stars, crescent moon, dark hills (also the always-on screen)."""
    im = M._gradient([(0.0, (6, 8, 22)), (0.6, (16, 18, 44)), (0.9, (34, 30, 66)), (1.0, (46, 36, 74))])
    d = ImageDraw.Draw(im)
    import random
    rnd = random.Random(7)
    for _ in range(70):
        x, y = rnd.randrange(30, 436), rnd.randrange(30, 360)
        if 50 <= y <= 215 and 50 <= x <= 416:
            continue
        if BOX[0] <= x <= BOX[0] + BOX[2] and BOX[1] <= y <= BOX[1] + BOX[3]:
            continue
        r = rnd.choice([1, 1, 1, 2])
        c = rnd.randrange(150, 255)
        d.ellipse([x - r / 2, y - r / 2, x + r / 2, y + r / 2], fill=(c, c, min(255, c + 20), 255))
    d.ellipse([92, 58, 132, 98], fill=(250, 236, 200, 255))
    d.ellipse([104, 52, 142, 90], fill=(10, 12, 30, 255))
    M._hills(d, (22, 20, 44, 255), (32, 28, 58, 255))
    return im


THEME = {"name": "Claude Life", "accent": ORANGE, "text": M.rgba("#E0875F"), "dim": M.rgba("#958BA6"),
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
    timing = W.Node(0x5C, struct.pack("<HH", 2, frame_ms) + bytes(16) + bytes([0x41]) + bytes(4))
    kids = [st] + ([when] if when else []) + [timing]
    return W.Node(0x82, b"".join(tlv(c.tag, c.value) for c in kids), children=kids)


def build(template: bytes):
    wf = W.parse(template)
    preview_night = M.paint_face(wf, THEME)          # res 1 = night background (shared with always-on)
    R = wf.resources
    bg_meta = wf.tree[0].children[2].children[0].value[4:18]

    def add(img, cf=5):
        R.append(W.Resource(cf, img.width, img.height, W.lz4_compress(W.encode(img, cf))))
        return len(R) - 1

    day_bg = add(bg_day(THEME), cf=4)
    typing = [add(typing_frame(f)) for f in range(TYPING_FRAMES)]
    sleeping = [add(sleeping_frame(f)) for f in range(SLEEP_FRAMES)]

    main = wf.tree[0]
    kids = list(main.children)
    # kids[2] is the template's background (res 1 = our night scene): it stays as the base layer,
    # so the face is never blank even before the watch knows sunrise/sunset.
    day_layer = image_widget(0, 0, bg_meta, [day_bg], cond(DAY_WHEN))
    anims = [anim_widget(BOX[0], BOX[1], BOX[2], BOX[3], typing, TYPING_MS, cond(DAY_WHEN)),
             anim_widget(BOX[0], BOX[1], BOX[2], BOX[3], sleeping, SLEEP_MS, cond(NIGHT_WHEN))]
    main.children = kids[:3] + [day_layer] + kids[3:] + anims
    relink(main)
    # always-on: night scene plus one sleeping pose (no seconds there)
    aod = wf.tree[1]
    aod_kids = list(aod.children)
    still = add(sleeping_frame(8))
    aod.children = aod_kids[:2] + [image_widget(BOX[0], BOX[1], bytes(14), [still])] + aod_kids[2:]
    relink(aod)

    # previews: day for the picker, night for always-on
    day_prev = M.render_preview(wf, THEME, bg_day(THEME))
    day_prev.alpha_composite(typing_frame(5), BOX[:2])
    night_prev = M.render_preview(wf, THEME, bg_night(THEME))
    night_prev.alpha_composite(sleeping_frame(8), BOX[:2])
    wf.set_image(0, day_prev.resize((R[0].w, R[0].h), Image.LANCZOS))
    aod_prev = M.render_preview(wf, THEME, bg_night(THEME), aod_mode=True)
    aod_prev.alpha_composite(sleeping_frame(8), BOX[:2])
    wf.set_image(89, aod_prev.resize((R[89].w, R[89].h), Image.LANCZOS))
    wf.set_name(THEME["name"])

    # build() asserts the tree length is unchanged; give it the new length
    body = b"".join(tlv(n.tag, n.value) for n in wf.tree)
    wf.tree_sec = bytes(3 + len(body))
    return wf.build(), day_prev, night_prev


def main():
    template = open(sys.argv[1], "rb").read()
    out = sys.argv[2]
    os.makedirs(out, exist_ok=True)
    blob, day, night = build(template)
    open(os.path.join(out, "ClaudeLife.bin"), "wb").write(blob)
    day.save(os.path.join(out, "ClaudeLife.png"))
    night.save(os.path.join(out, "ClaudeLife_night.png"))
    w2 = W.parse(blob)
    for r in w2.resources:
        W.lz4_decompress(r.data, W.raw_size(r.cf, r.w, r.h))
    print(f"ClaudeLife.bin: {len(blob)} bytes, {len(w2.resources)} pictures, id {W.dial_id(w2.name)}")
    # animated previews for people (GIF, one frame per second)
    for name, bgf, fr, count, ms in (("day", bg_day, typing_frame, TYPING_FRAMES, TYPING_MS),
                                     ("night", bg_night, sleeping_frame, SLEEP_FRAMES, SLEEP_MS)):
        base = (day if name == "day" else night)
        frames = []
        for s in range(count):
            im = base.copy()
            # repaint the animated corner from the clean background
            clean = bgf(THEME).crop((BOX[0], BOX[1], BOX[0] + BOX[2], BOX[1] + BOX[3]))
            im.paste(clean, BOX[:2])
            im.alpha_composite(fr(s), BOX[:2])
            frames.append(im.convert("RGB").resize((300, 300), Image.LANCZOS))
        frames[0].save(os.path.join(out, f"ClaudeLife_{name}.gif"), save_all=True, append_images=frames[1:], duration=ms, loop=0)


if __name__ == "__main__":
    main()
