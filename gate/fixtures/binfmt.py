"""Deterministic writers for the binary containers fixtures need: zip, PNG,
JPEG.  Standard library only, so fixtures can be rebuilt anywhere."""
from __future__ import annotations

import base64
import io
import struct
import zipfile
import zlib

EPOCH = (1980, 1, 1, 0, 0, 0)
ODD_DATE = (2031, 7, 19, 13, 37, 42)


def zip_bytes(members, *, comment: bytes = b"", date_time=EPOCH, stored: bool = False,
              extras: dict | None = None, comments: dict | None = None, dates: dict | None = None) -> bytes:
    """members: list of (name, bytes).  Order is preserved."""
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        for name, data in members:
            info = zipfile.ZipInfo(name, date_time=(dates or {}).get(name, date_time))
            info.compress_type = zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED
            info.create_system = 3
            info.external_attr = 0o644 << 16
            if extras and name in extras:
                info.extra = extras[name]
            if comments and name in comments:
                info.comment = comments[name]
            zf.writestr(info, data)
        zf.comment = comment
    return buf.getvalue()


def _chunk(kind: bytes, body: bytes) -> bytes:
    return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)


def _zlib_stored(raw: bytes) -> bytes:
    """zlib stream made of stored blocks: identical bytes on every platform."""
    out = [b"\x78\x01"]
    blocks = [raw[i:i + 65535] for i in range(0, len(raw), 65535)] or [b""]
    for i, block in enumerate(blocks):
        out.append(bytes([1 if i == len(blocks) - 1 else 0]))
        out.append(struct.pack("<HH", len(block), len(block) ^ 0xFFFF))
        out.append(block)
    out.append(struct.pack(">I", zlib.adler32(raw) & 0xFFFFFFFF))
    return b"".join(out)


def png_bytes(width: int, height: int, text: dict | None = None, rgb=(176, 190, 197), dpi: int = 96) -> bytes:
    """8-bit RGB PNG.  `text` becomes tEXt chunks (keyword -> value)."""
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    ppm = round(dpi / 0.0254)
    row = b"\x00" + bytes(rgb) * width
    out = [b"\x89PNG\r\n\x1a\n", _chunk(b"IHDR", ihdr), _chunk(b"pHYs", struct.pack(">IIB", ppm, ppm, 1))]
    for key, value in (text or {}).items():
        out.append(_chunk(b"tEXt", key.encode("latin-1") + b"\x00" + value.encode("latin-1")))
    out.append(_chunk(b"IDAT", _zlib_stored(row * height)))
    out.append(_chunk(b"IEND", b""))
    return b"".join(out)


def png_info(data: bytes) -> dict | None:
    if data[:8] != b"\x89PNG\r\n\x1a\n" or data[12:16] != b"IHDR":
        return None
    w, h, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", data[16:29])
    info = {"width": w, "height": h, "bit_depth": depth, "color_type": ctype, "interlace": interlace}
    pos = 8
    while pos + 8 <= len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        kind = data[pos + 4:pos + 8]
        if kind == b"pHYs":
            info["phys"] = struct.unpack(">IIB", data[pos + 8:pos + 17])
        pos += 12 + length
    return info


_JPEG = base64.b64decode(
    "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDABsSFBcUERsXFhceHBsgKEIrKCUlKFE6PTBCYFVlZF9VXVtqeJmBanGQc1tdhbWGkJ6jq62rZ4C8ybqm"
    "x5moq6T/wAALCAAYACABAREA/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEG"
    "E1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJ"
    "ipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/9oACAEBAAA/AL9FFFFFFFFF"
    "FFf/2Q=="
)


def jpeg_bytes(comment: str | None = None) -> bytes:
    """32x24 greyscale JPEG, optionally with a COM segment after SOI."""
    if not comment:
        return _JPEG
    body = comment.encode("latin-1")
    return _JPEG[:2] + b"\xff\xfe" + struct.pack(">H", len(body) + 2) + body + _JPEG[2:]


def jpeg_info(data: bytes) -> dict | None:
    if data[:2] != b"\xff\xd8":
        return None
    pos = 2
    while pos + 4 <= len(data):
        if data[pos] != 0xFF:
            return None
        marker = data[pos + 1]
        (length,) = struct.unpack(">H", data[pos + 2:pos + 4])
        if marker in (0xC0, 0xC1, 0xC2):
            depth, h, w, comps = struct.unpack(">BHHB", data[pos + 4:pos + 10])
            return {"width": w, "height": h, "bit_depth": depth, "components": comps}
        pos += 2 + length
    return None
