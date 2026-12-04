"""Recursive byte-layer walker.

Ground rule 4: the leak checker works on raw bytes and does not share the
sanitizer's parser.  Nothing here interprets a document; it only peels
containers and encodings: zip members (via the central directory AND via a
raw local-header scan, so entries hidden from the directory are still seen),
deflate/zlib/gzip streams, base64 runs, and tag / entity / percent /
backslash-escape decoding.
"""
from __future__ import annotations

import base64
import codecs
import hashlib
import html
import io
import re
import struct
import urllib.parse
import zipfile
import zlib
from dataclasses import dataclass

MAX_DEPTH = 6
MAX_LAYERS = 4000
MAX_BLOB = 64 * 1024 * 1024
MAX_DERIVE = 8 * 1024 * 1024

_LOCAL_SIG = b"PK\x03\x04"
_B64_RUN = re.compile(rb"[A-Za-z0-9+/_-]{24,}={0,2}")
_TAG = re.compile(rb"<[^<>]*>")
_ZLIB_HDR = re.compile(rb"\x78[\x01\x5e\x9c\xda]")
_BACKSLASH = re.compile(r"\\u([0-9a-fA-F]{4})|\\x([0-9a-fA-F]{2})|\\([0-9a-fA-F]{1,6})[ \t\r\n]?")


@dataclass
class Layer:
    path: str      # human-readable trail, e.g. "!/word/document.xml|notags"
    kind: str      # raw | member | names | meta | derived
    depth: int     # 0 = the file itself, 1 = first-level member, ...
    data: bytes


def _inflate_raw(buf: bytes, limit: int = MAX_BLOB) -> bytes | None:
    try:
        d = zlib.decompressobj(-15)
        out = d.decompress(buf, limit)
        return out
    except zlib.error:
        return None


def _local_entries(data: bytes):
    """Scan for local file headers without trusting the central directory."""
    pos = 0
    while True:
        pos = data.find(_LOCAL_SIG, pos)
        if pos < 0 or pos + 30 > len(data):
            return
        try:
            (_, _, flags, method, _, _, _, csize, _, nlen, xlen) = struct.unpack("<4sHHHHHIIIHH", data[pos:pos + 30])
        except struct.error:
            return
        name = data[pos + 30:pos + 30 + nlen]
        extra = data[pos + 30 + nlen:pos + 30 + nlen + xlen]
        start = pos + 30 + nlen + xlen
        if method == 0:
            body = data[start:start + csize] if csize else b""
        elif method == 8:
            body = _inflate_raw(data[start:start + csize] if csize else data[start:])
        else:
            body = None
        yield pos, name, extra, body
        pos += 4


def walk(data: bytes, path: str = "", depth: int = 0, _state=None):
    """Yield every layer reachable from `data`."""
    state = _state if _state is not None else {"seen": set(), "count": 0}
    digest = hashlib.sha1(data).digest()
    if digest in state["seen"] or state["count"] >= MAX_LAYERS or len(data) > MAX_BLOB:
        return
    state["seen"].add(digest)
    state["count"] += 1
    yield Layer(path, "raw" if depth == 0 else "member", depth, data)
    if depth >= MAX_DEPTH:
        return

    # --- zip container ----------------------------------------------------
    if _LOCAL_SIG in data or b"PK\x05\x06" in data:
        names, meta = [], []
        seen_members = set()
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as zf:
                if zf.comment:
                    meta.append(zf.comment)
                for info in zf.infolist():
                    names.append(info.filename)
                    if info.comment:
                        meta.append(info.comment)
                    if info.extra:
                        meta.append(info.extra)
                    try:
                        body = zf.read(info)
                    except Exception:
                        continue
                    seen_members.add(hashlib.sha1(body).digest())
                    yield from walk(body, f"{path}!/{info.filename}", depth + 1, state)
        except Exception:
            pass
        for off, name, extra, body in _local_entries(data):
            try:
                nm = name.decode("utf-8")
            except UnicodeDecodeError:
                nm = name.decode("cp437", "replace")
            if nm not in names:
                names.append(nm)
            if extra:
                meta.append(extra)
            if body is not None and hashlib.sha1(body).digest() not in seen_members:
                yield from walk(body, f"{path}!local@{off}/{nm}", depth + 1, state)
        if names:
            yield Layer(f"{path}!names", "names", depth, "\n".join(names).encode("utf-8", "replace"))
        if meta:
            yield Layer(f"{path}!meta", "meta", depth, b"\n".join(meta))

    if len(data) > MAX_DERIVE or is_zip_container(data):
        return      # a container's content is its members; its raw bytes are searched as they are

    # --- UTF-16 text: decode first; byte-level transforms would misalign it ---
    wide = None
    if data[:2] == b"\xff\xfe":
        wide = "utf-16-le"
    elif data[:2] == b"\xfe\xff":
        wide = "utf-16-be"
    elif len(data) >= 8 and len(data) % 2 == 0 and data.count(b"\x00") * 3 >= len(data):
        wide = "utf-16-le" if data[1::2].count(0) >= data[0::2].count(0) else "utf-16-be"
    if wide:
        try:
            text = data.decode(wide, "surrogatepass")
            yield from walk(text.encode("utf-8", "surrogatepass"), f"{path}|{wide}", depth + 1, state)
            return
        except UnicodeDecodeError:
            pass


    # --- compressed streams outside zip structure ---------------------------
    tried = 0
    for m in _ZLIB_HDR.finditer(data):
        if tried >= 32:
            break
        tried += 1
        try:
            out = zlib.decompressobj().decompress(data[m.start():], MAX_BLOB)
        except zlib.error:
            continue
        if len(out) >= 8:
            yield from walk(out, f"{path}|zlib@{m.start()}", depth + 1, state)
    if data[:2] == b"\x1f\x8b":
        try:
            out = zlib.decompressobj(31).decompress(data, MAX_BLOB)
            yield from walk(out, f"{path}|gzip", depth + 1, state)
        except zlib.error:
            pass

    # --- text transforms ----------------------------------------------------
    if b"<" in data:
        stripped = _TAG.sub(b"", data)
        if stripped != data:
            yield from walk(stripped, f"{path}|notags", depth + 1, state)
    if b"&" in data:
        text = data.decode("utf-8", "surrogateescape")
        un = html.unescape(text)
        if un != text:
            yield from walk(un.encode("utf-8", "surrogateescape"), f"{path}|unentity", depth + 1, state)
    if b"%" in data:
        un = urllib.parse.unquote_to_bytes(data)
        if un != data:
            yield from walk(un, f"{path}|unpercent", depth + 1, state)
    if b"\\" in data:
        text = data.decode("utf-8", "surrogateescape")

        def _sub(m):
            h = m.group(1) or m.group(2) or m.group(3)
            cp = int(h, 16)
            return chr(cp) if 0 < cp < 0x110000 and not 0xD800 <= cp < 0xE000 else m.group(0)

        un = _BACKSLASH.sub(_sub, text)
        if un != text:
            yield from walk(un.encode("utf-8", "surrogateescape"), f"{path}|unescape", depth + 1, state)
    for m in _B64_RUN.finditer(data):
        run = m.group(0).rstrip(b"=").replace(b"-", b"+").replace(b"_", b"/")
        run = run[: len(run) - (len(run) % 4 == 1)]
        try:
            out = base64.b64decode(run + b"=" * (-len(run) % 4))
        except Exception:
            continue
        yield from walk(out, f"{path}|b64@{m.start()}", depth + 1, state)


# ---------------------------------------------------------------------------
# Content-string extraction for token checks.  A hand-rolled scanner, not an
# XML or HTML parser: it only needs to tell names from values.

_MARKUP = re.compile(
    r"<!--(?P<comment>.*?)-->"
    r"|<!\[CDATA\[(?P<cdata>.*?)\]\]>"
    r"|<\?(?P<pi>.*?)\?>"
    r"|<(?P<tag>[/!]?[A-Za-z_:][^\s<>/]*)(?P<attrs>[^<>]*)>",
    re.S,
)
_ATTR = re.compile(r"""=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'<>=]+))""")


def decode_text(data: bytes) -> str:
    if data[:3] == b"\xef\xbb\xbf":
        return data[3:].decode("utf-8", "replace")
    if data[:2] == b"\xff\xfe":
        return data[2:].decode("utf-16-le", "replace")
    if data[:2] == b"\xfe\xff":
        return data[2:].decode("utf-16-be", "replace")
    try:
        return data.decode("utf-8")
    except UnicodeDecodeError:
        return data.decode("latin-1")


def is_zip_container(data: bytes) -> bool:
    return data[:4] in (b"PK\x03\x04", b"PK\x05\x06") or (b"PK\x03\x04" in data and b"PK\x05\x06" in data[-65600:])


_BINARY_MAGIC = (b"\x89PNG", b"\xff\xd8\xff", b"GIF8", b"%PDF", b"\xd0\xcf\x11\xe0", b"\x1f\x8b", b"BM", b"II*\x00", b"MM\x00*")


def looks_binary(data: bytes) -> bool:
    """True for data that is not text in UTF-8, UTF-16-with-BOM or a mostly
    ASCII single-byte encoding."""
    sample = data[:4096]
    if not sample:
        return False
    if sample[:2] in (b"\xff\xfe", b"\xfe\xff"):
        return False
    if sample.startswith(_BINARY_MAGIC):
        return True
    ctrl = sum(1 for b in sample if b < 9 or 13 < b < 32)
    if ctrl * 20 > len(sample):
        return True
    if sum(1 for b in sample if b >= 0x80) * 3 > len(sample):
        try:
            codecs.getincrementaldecoder("utf-8")().decode(sample)
        except UnicodeDecodeError:
            return True
    return False


_ASCII_RUN = re.compile(rb"[\x20-\x7e]{6,}")
_U16_RUN = re.compile(rb"(?:[\x20-\x7e]\x00){6,}")


def extract_strings(layer: Layer, codec: str | None = None):
    """Yield (kind, text) with kind in text | attr | name | raw.  `codec`
    names the encoding of a legacy-encoded text or HTML file."""
    data = layer.data
    naming = layer.kind in ("names", "meta")
    if codec is None and looks_binary(data):
        kind = "name" if naming else "raw"
        for m in _ASCII_RUN.finditer(data):
            yield kind, m.group(0).decode("ascii")
        for m in _U16_RUN.finditer(data):
            yield kind, m.group(0).decode("utf-16-le")
        return
    if naming:
        yield "name", data.decode("utf-8", "replace")
        return
    text = data.decode(codec, "replace") if codec and "|b64@" not in layer.path else decode_text(data)
    if "<" not in text or not _MARKUP.search(text):
        yield "raw", text
        return
    last = 0
    for m in _MARKUP.finditer(text):
        if m.start() > last:
            yield "text", html.unescape(text[last:m.start()])
        last = m.end()
        if m.group("comment") is not None:
            yield "text", m.group("comment")
        elif m.group("cdata") is not None:
            yield "text", m.group("cdata")
        elif m.group("pi") is not None:
            yield "text", m.group("pi")
        else:
            for a in _ATTR.finditer(m.group("attrs") or ""):
                yield "attr", html.unescape(a.group(1) or a.group(2) or a.group(3) or "")
    if last < len(text):
        yield "text", html.unescape(text[last:])
