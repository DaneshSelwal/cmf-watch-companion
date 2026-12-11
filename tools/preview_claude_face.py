"""Renders a still preview (day or night) of a Claude Sun face: [WX=code] python preview_claude_face.py face.bin out.png 0|1 [H:MM sleep]"""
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
import os
wx = int(os.environ.get("WX", "1"))     # CMF weather code (value 0x30) to preview, e.g. WX=11 for snow
if os.environ.get("LITE"):                # Claude Lite: one weather picture, no sky strips
    im.alpha_composite(F.lite_weather_icon(wx), F.LITE_WX_XY)
else:
    if wx in F.SUN_CODES: im.alpha_composite(F.sky_body(24 if night else 22, night), (F.SKY_X, F.SKY_Y))
    im.alpha_composite(F.weather_layer(F.weather_kind(wx), int(os.environ.get("WXF", "0"))), (F.SKY_X, F.SKY_Y))   # WXF = animation frame
hh, mm = ("23", "40") if night else ("10", "08")
parts = [20 + int(hh[0]), 20 + int(hh[1]), 30, 20 + int(mm[0]), 20 + int(mm[1])]; gaps = [0, 0, 0, 10, 0]
bx, by, bw = F.TIME_BOX; tot = sum(R[q].w for q in parts) + 10; x = bx + (bw - tot) // 2
for q, g in zip(parts, gaps): x += g; im.alpha_composite(img(q), (x, by)); x += R[q].w
im.alpha_composite(img(2), F.DATE_XY); im.alpha_composite(img(11), (F.DATE_XY[0] + 20, F.DATE_XY[1])); im.alpha_composite(img(15), F.WDAY_XY)
x = F.TEMP_BOX[0] + 136 - (40 + 8 + 66); y = F.TEMP_BOX[1]; im.alpha_composite(img(43 + wx), (x, y)); x += 48   # the face's weather icon follows the code
for g in (34, 37, 42): im.alpha_composite(img(g), (x, y)); x += 22
row(im, "3.6", 71, *F.DIST_BOX); row(im, "6,240", 73, *F.STEPS_BOX)
if len(sys.argv) > 4:   # sleep row, drawn from the face's own widgets (bed, 0x42 hours, 0x43 minutes)
    import struct
    hrs, mins = (int(v) for v in sys.argv[4].split(":"))
    for top in wf.tree[0].children:
        if top.tag != 0x30 or not top.children: continue
        st = top.children[0]
        if st.tag != 0x01 or not st.ref or len(st.value) < 18: continue
        x, y = struct.unpack_from("<hh", st.value, 0); vid = st.value[4 + 9]; pics = st.ref[2]
        if vid == 0x42: im.alpha_composite(img(pics[hrs]), (x, y))
        elif vid == 0x43: im.alpha_composite(img(pics[mins]), (x, y))
        elif vid == 0 and len(pics) == 1 and (x, y)[1] == F.SLEEP_BOX[1]: im.alpha_composite(img(pics[0]), (x, y))
m = Image.new("L", im.size, 0); ImageDraw.Draw(m).ellipse([0, 0, 465, 465], fill=255)
o = Image.new("RGBA", im.size, (0, 0, 0, 0)); o.paste(im, (0, 0), m); o.save(out)
