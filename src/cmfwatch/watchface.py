"""CMF Watch Pro 2 watch-face packages (.wfdl / .bin): read, re-skin, write.

Format facts come from the community reverse-engineering in
rgvxsthi/cmf-watch-utils (AGPL-3.0, "fwkit/wfdl.py" and the WFDL docs), which
were checked on real watches. This is our own implementation of those facts.

Layout:
    0x00  36 B header (crc, magic 01 00 00 00, 15-byte name, lengths, crcs)
    0x24  0x20, u16 tree length, TLV tree  [tag u8][len u16][value]
          resources: [u32 cf|w<<10|h<<21][u32 size][raw LZ4 block] ...
    end-36  footer = copy of the header

We only replace pictures inside a layout that is known to load on the watch;
the widget tree is kept and only its image offsets / block sizes are rewritten.
"""
from __future__ import annotations

import struct
from dataclasses import dataclass, field

HDR = 36
MAX_DIM = 480
LEAF = {0x02, 0x40, 0x48, 0x5A, 0x5B, 0x5F}
BPP = {4: 2.0, 5: 3.0, 13: 0.5, 14: 1.0}


def crc32_raw(data: bytes) -> int:
    import zlib
    # zlib's crc32 = ~raw(~0 init); raw with init 0 and no final xor:
    return (zlib.crc32(data, 0xFFFFFFFF) ^ 0xFFFFFFFF) & 0xFFFFFFFF


def _crc32_raw_slow(data: bytes) -> int:
    c = 0
    for b in data:
        c ^= b
        for _ in range(8):
            c = (c >> 1) ^ (0xEDB88320 if c & 1 else 0)
    return c


def raw_size(cf: int, w: int, h: int) -> int:
    return (w * h + 1) // 2 if cf == 13 else int(w * h * BPP[cf])


# ---------------- LZ4 (raw block, as the watch's LZ4_decompress_safe wants) ----------------

def lz4_decompress(src: bytes, capacity: int) -> bytes:
    out = bytearray()
    i, n = 0, len(src)
    while i < n:
        tok = src[i]; i += 1
        lit = tok >> 4
        if lit == 15:
            while True:
                b = src[i]; i += 1; lit += b
                if b != 255:
                    break
        out += src[i:i + lit]; i += lit
        if i >= n:
            break
        off = src[i] | (src[i + 1] << 8); i += 2
        ml = (tok & 15) + 4
        if tok & 15 == 15:
            while True:
                b = src[i]; i += 1; ml += b
                if b != 255:
                    break
        s = len(out) - off
        if off <= 0 or s < 0:
            raise ValueError("bad LZ4 offset")
        for k in range(ml):
            out.append(out[s + k])
    if len(out) != capacity:
        raise ValueError("LZ4 size %d != %d" % (len(out), capacity))
    return bytes(out)


def lz4_compress(raw: bytes) -> bytes:
    """Vendor-style LZ4 HC block (the lz4 library honours the end-of-block rules)."""
    import lz4.block
    blk = lz4.block.compress(bytes(raw), store_size=False, mode="high_compression", compression=12)
    assert lz4_decompress(blk, len(raw)) == bytes(raw)
    return blk


# ---------------- pixels ----------------

def encode(img, cf: int) -> bytes:
    """PIL RGBA image -> raw pixels for cf 4 (RGB565), 5 (RGB565+A8), 13 (A4), 14 (A8)."""
    img = img.convert("RGBA")
    w, h = img.size
    px = img.tobytes()
    n = w * h
    if cf in (4, 5):
        step = 2 if cf == 4 else 3
        out = bytearray(n * step)
        for i in range(n):
            r, g, b, a = px[i * 4:i * 4 + 4]
            v = ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3)
            out[i * step] = v & 0xFF
            out[i * step + 1] = v >> 8
            if cf == 5:
                out[i * step + 2] = a
        return bytes(out)
    if cf == 13:
        out = bytearray((n + 1) // 2)
        for i in range(n):
            a = px[i * 4 + 3] >> 4
            out[i >> 1] |= a if i & 1 else a << 4
        return bytes(out)
    if cf == 14:
        return bytes(px[i * 4 + 3] for i in range(n))
    raise ValueError("cf %d not supported" % cf)


def decode(raw: bytes, cf: int, w: int, h: int):
    from PIL import Image
    n = w * h
    out = bytearray(n * 4)
    for i in range(n):
        if cf in (4, 5):
            st = 2 if cf == 4 else 3
            v = raw[i * st] | (raw[i * st + 1] << 8)
            out[i * 4] = ((v >> 11) & 31) * 255 // 31
            out[i * 4 + 1] = ((v >> 5) & 63) * 255 // 63
            out[i * 4 + 2] = (v & 31) * 255 // 31
            out[i * 4 + 3] = 255 if cf == 4 else raw[i * 3 + 2]
        elif cf == 13:
            nib = raw[i >> 1]
            a = (nib & 15) if i & 1 else (nib >> 4)
            out[i * 4:i * 4 + 4] = bytes((255, 255, 255, a * 17))
        elif cf == 14:
            out[i * 4:i * 4 + 4] = bytes((255, 255, 255, raw[i]))
    return Image.frombytes("RGBA", (w, h), bytes(out))


# ---------------- package ----------------

@dataclass
class Resource:
    cf: int
    w: int
    h: int
    data: bytes
    offset: int = 0

    def image(self):
        return decode(lz4_decompress(self.data, raw_size(self.cf, self.w, self.h)), self.cf, self.w, self.h)


@dataclass
class Node:
    tag: int
    value: bytes
    children: list | None = None
    ref: tuple | None = None  # (tail offset, kind, [resource indices])

    def walk(self):
        yield self
        for c in self.children or ():
            yield from c.walk()


def _u16(d, o): return d[o] | d[o + 1] << 8
def _u32(d, o): return struct.unpack_from("<I", d, o)[0]


def _nodes(data: bytes, depth=0, lenient=False):
    out, off = [], 0
    while off < len(data):
        if off + 3 > len(data):
            if lenient: return None
            raise ValueError("truncated TLV")
        tag, ln = data[off], _u16(data, off + 1)
        if off + 3 + ln > len(data):
            if lenient: return None
            raise ValueError("TLV overrun")
        v = bytes(data[off + 3:off + 3 + ln])
        n = Node(tag, v)
        if ln >= 3 and depth < 12:
            n.children = _nodes(v, depth + 1, True)
        out.append(n)
        off += 3 + ln
    return out


def _ref(v: bytes, off: int, by_off: dict, res: list):
    if off + 7 > len(v): return None
    kind, count, first = v[off], _u16(v, off + 1), _u32(v, off + 3)
    p = off + 7
    if first not in by_off or count == 0: return None
    if kind == 0x01:
        if p + 4 * (count - 1) != len(v): return None
        idx = [by_off[first]]
        for k in range(1, count):
            o = _u32(v, p + 4 * (k - 1))
            if o not in by_off: return None
            idx.append(by_off[o])
        return (off, kind, idx)
    if kind in (0x61, 0x71):
        if p + 2 * count != len(v): return None
        idx, cur = [], first
        for k in range(count):
            if cur not in by_off: return None
            i = by_off[cur]; idx.append(i)
            if k < count - 1:
                blk = len(res[i].data) + 8
                if blk != _u16(v, p + 2 * k): return None
                cur += blk
        return (off, kind, idx)
    return None


@dataclass
class Watchface:
    header: bytes
    tree: list
    tree_sec: bytes
    resources: list = field(default_factory=list)

    @property
    def name(self) -> str:
        return self.header[8:0x17].split(b"\0")[0].decode()

    def set_name(self, name: str):
        b = name.encode()[:14]
        h = bytearray(self.header)
        h[8:0x17] = b + bytes(15 - len(b))
        self.header = bytes(h)
        # The layout also names the face (node 0x86 under each screen, as in Prismatic Time). The
        # watch seems to key its picture cache on it, so a face keeping its template's name there
        # can show another face's pictures. Same length, so the tree size is unchanged.
        full = name.encode()
        for top in self.tree:
            kids = top.children or []
            before = b"".join(bytes([c.tag]) + struct.pack("<H", len(c.value)) + c.value for c in kids)
            changed = False
            for c in kids:
                if c.tag == 0x86:
                    n = len(c.value)
                    c.value = full[:n - 1] + bytes(n - min(len(full), n - 1))
                    changed = True
            if changed and before == top.value:
                top.value = b"".join(bytes([c.tag]) + struct.pack("<H", len(c.value)) + c.value for c in kids)

    def set_image(self, index: int, img, cf: int | None = None):
        r = self.resources[index]
        if img.size != (r.w, r.h):
            raise ValueError("resource %d must stay %dx%d (got %dx%d)" % (index, r.w, r.h, *img.size))
        r.cf = cf or r.cf
        r.data = lz4_compress(encode(img, r.cf))

    def build(self) -> bytes:
        for i, r in enumerate(self.resources):
            if r.w > MAX_DIM or r.h > MAX_DIM:
                raise ValueError("resource %d too large" % i)
        offs, o = [], HDR + len(self.tree_sec)
        for r in self.resources:
            offs.append(o); o += 8 + len(r.data)

        def patched(n: Node) -> bytes:
            v = bytearray(n.value)
            if n.ref:
                p, kind, idx = n.ref
                struct.pack_into("<I", v, p + 3, offs[idx[0]])
                if kind == 0x01:
                    for k, i in enumerate(idx[1:], 1):
                        struct.pack_into("<I", v, p + 7 + 4 * (k - 1), offs[i])
                else:
                    for k, i in enumerate(idx):
                        struct.pack_into("<H", v, p + 7 + 2 * k, len(self.resources[i].data) + 8)
            return bytes(v)

        def render(n: Node) -> bytes:
            val = patched(n)
            if n.children and n.tag not in LEAF and n.ref is None:
                plain = b"".join(bytes([c.tag]) + struct.pack("<H", len(c.value)) + c.value for c in n.children)
                if plain == n.value:
                    val = b"".join(render(c) for c in n.children)
            return bytes([n.tag]) + struct.pack("<H", len(val)) + val

        body = b"".join(render(n) for n in self.tree)
        tree = bytes([0x20]) + struct.pack("<H", len(body)) + body
        assert len(tree) == len(self.tree_sec), "tree length must not change"
        res = b"".join(struct.pack("<II", (r.cf & 0x1F) | (r.w << 10) | (r.h << 21), len(r.data)) + r.data for r in self.resources)
        h = bytearray(self.header)
        struct.pack_into("<I", h, 0x18, len(tree) + len(res) + HDR)
        struct.pack_into("<I", h, 0x1C, len(res))
        struct.pack_into("<I", h, 0x20, crc32_raw(res))
        struct.pack_into("<I", h, 0x00, crc32_raw(bytes(h[4:HDR]) + tree))
        out = bytes(h) + tree + res + bytes(h)
        parse(out)  # round-trip check
        return out


def parse(blob: bytes) -> Watchface:
    if len(blob) < 2 * HDR + 3 or blob[4:7] != b"\x01\x00\x00" or blob[7] not in (0, 2):
        raise ValueError("not a watch face")
    if blob[:HDR] != blob[-HDR:]:
        raise ValueError("footer differs from header")
    body = blob[HDR:-HDR]
    if body[0] != 0x20:
        raise ValueError("bad root tag")
    tl = _u16(body, 1)
    tree_sec = bytes(body[:3 + tl])
    tree = _nodes(body[3:3 + tl])
    res, by_off, off = [], {}, 3 + tl
    while off < len(body):
        hd, size = _u32(body, off), _u32(body, off + 4)
        by_off[HDR + off] = len(res)
        res.append(Resource(hd & 0x1F, (hd >> 10) & 0x7FF, (hd >> 21) & 0x7FF, bytes(body[off + 8:off + 8 + size]), HDR + off))
        off += 8 + size
    if off != len(body):
        raise ValueError("resources don't end at the footer")
    h = blob[:HDR]
    if _u32(h, 0x18) != len(blob) - HDR or _u32(h, 0x1C) != len(body) - 3 - tl:
        raise ValueError("length fields wrong")
    if crc32_raw(bytes(body[3 + tl:])) != _u32(h, 0x20) or crc32_raw(bytes(h[4:]) + tree_sec) != _u32(h, 0):
        raise ValueError("checksum wrong")
    for n in tree:
        for x in n.walk():
            if x.tag == 0x01 and len(x.value) >= 18:
                x.ref = _ref(x.value, 18, by_off, res)
            elif x.tag == 0x08 and len(x.value) >= 12:
                x.ref = _ref(x.value, 5, by_off, res)
    return Watchface(bytes(h), tree, tree_sec, res)


def dial_id(seed: str) -> int:
    """Upload id from a name (FNV-1a over UTF-16LE, as FMC / cmf-watch-utils), 10000..0x7FFFFFFE."""
    h = 0x811C9DC5
    u = seed.encode("utf-16-le")
    for i in range(0, len(u), 2):
        h ^= u[i] | (u[i + 1] << 8)
        h = (h * 0x01000193) & 0xFFFFFFFF
    return 10000 + h % (0x7FFFFFFF - 10000)
