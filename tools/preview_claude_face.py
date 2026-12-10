"""Renders a still preview (day or night) of a Claude Sun face: python preview_claude_face.py face.bin out.png 0|1 [H:MM sleep]"""
import sys, make_animated_face as F
from PIL import Image, ImageDraw
src, out, night = sys.argv[1], sys.argv[2], sys.argv[3] == "1"
wf = F.W.parse(open(src, "rb").read()); R = wf.resources
img = lambda i: R[i].image()
def row(im, val, unit, x0, y):
    gl = [{",": 12, ".": 70}.get(c, 2 + int(c) if c.isdigit() else 70) for c in val]
    w = sum(R[g].w for g in gl) + 8 + R[unit].w; x = x0 + 228 - w
    for g in gl: im.alpha_composite(img(g), (x, y)); x += R[g].w
    im.alpha_composite(img(unit), (x + 8, y))
im = (F.night_frame(4) if night else F.day_frame(2)).convert("RGBA")
im.alpha_composite(F.sky_body(24 if night else 22, night), (F.SKY_X, F.SKY_Y))
hh, mm = ("23", "40") if night else ("10", "08")
parts = [20 + int(hh[0]), 20 + int(hh[1]), 30, 20 + int(mm[0]), 20 + int(mm[1])]; gaps = [0, 0, 0, 10, 0]
bx, by, bw = F.TIME_BOX; tot = sum(R[q].w for q in parts) + 10; x = bx + (bw - tot) // 2
for q, g in zip(parts, gaps): x += g; im.alpha_composite(img(q), (x, by)); x += R[q].w
im.alpha_composite(img(2), F.DATE_XY); im.alpha_composite(img(11), (F.DATE_XY[0] + 20, F.DATE_XY[1])); im.alpha_composite(img(15), F.WDAY_XY)
x = F.TEMP_BOX[0] + 136 - (40 + 8 + 66); y = F.TEMP_BOX[1]; im.alpha_composite(img(44), (x, y)); x += 48
for g in (34, 37, 42): im.alpha_composite(img(g), (x, y)); x += 22
row(im, "3.6", 71, *F.DIST_BOX); row(im, "6,240", 73, *F.STEPS_BOX)
if len(sys.argv) > 4:   # sleep row: [bed]  7H 36M
    hrs, mins = sys.argv[4].split(":")
    parts = [F.bed_icon(), Image.new("RGBA", (6, 34))] + [img(2 + int(c)) for c in hrs] + \
            [Image.new("RGBA", (8, 34)), F.M.label(F.THEME, "H", 22, 34, F.THEME["dim"]), Image.new("RGBA", (8, 34))] + \
            [img(2 + int(c)) for c in mins] + [Image.new("RGBA", (8, 34)), F.M.label(F.THEME, "M", 26, 34, F.THEME["dim"])]
    x = F.SLEEP_BOX[0] + 228 - sum(p.width for p in parts)
    for p in parts: im.alpha_composite(p, (x, F.SLEEP_BOX[1])); x += p.width
m = Image.new("L", im.size, 0); ImageDraw.Draw(m).ellipse([0, 0, 465, 465], fill=255)
o = Image.new("RGBA", im.size, (0, 0, 0, 0)); o.paste(im, (0, 0), m); o.save(out)
