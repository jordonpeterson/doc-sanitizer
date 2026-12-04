"""Structural comparison of an original and its sanitized output.

Uses readers the sanitizer does not (Python zipfile, expat, html.parser) and
produces: S-01 part list, S-02 structural counts, S-04 per-node class
equality, S-08 image specs, S-09 zip metadata, V-03 readability and
reference integrity, V-05 encoding / BOM / line endings, L-04 new members.
It also returns aligned (original, output) text pairs for the mapping checks.
"""
from __future__ import annotations

import io
import posixpath
import re
import urllib.parse
import xml.etree.ElementTree as ET
import zipfile
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from html.parser import HTMLParser

from . import canary as cn
from . import policy, uni
from .fixtures.binfmt import jpeg_info, png_info

BOMS = [(b"\xef\xbb\xbf", "utf-8"), (b"\xff\xfe", "utf-16-le"), (b"\xfe\xff", "utf-16-be")]
_NEWLINE = re.compile(r"\r\n|\r|\n")
_CHARSET = re.compile(rb"""charset\s*=\s*["']?\s*([A-Za-z0-9_.:-]+)""", re.I)
_REL_NS = "{http://schemas.openxmlformats.org/package/2006/relationships}"
_CT_NS = "{http://schemas.openxmlformats.org/package/2006/content-types}"


@dataclass
class Result:
    findings: list = field(default_factory=list)   # (check, location, message)
    pairs: list = field(default_factory=list)      # (original text, output text), same mask

    def add(self, check: str, location: str, message: str):
        self.findings.append((check, cn.stable(location), cn.stable(message)))


# ---------------------------------------------------------------------------
# dispatch

def kind_of(name: str, data: bytes) -> str:
    low = name.lower()
    if data[:4] == b"PK\x03\x04" or data[:4] == b"PK\x05\x06":
        return "zip"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "png"
    if data[:2] == b"\xff\xd8":
        return "jpeg"
    if low.endswith((".htm", ".html", ".xhtml")):
        return "html"
    if low.endswith((".xml", ".rels", ".vml")) or data.lstrip()[:5] == b"<?xml":
        return "xml"
    if low.endswith(".txt"):
        return "txt"
    return "other"


def compare(orig: bytes, out: bytes, name: str, res: Result | None = None, *, kind: str | None = None,
            encoding: tuple | None = None, fmt: str = "", where: str = "") -> Result:
    """`where` prefixes locations for nested packages; `encoding` is (codec, bom)."""
    res = res if res is not None else Result()
    kind = kind or kind_of(name, orig)
    here = where + name
    if kind == "zip":
        _package(orig, out, here, res, fmt)
    elif kind == "xml":
        _xml(orig, out, here, res)
    elif kind == "html":
        _html(orig, out, here, res, encoding)
    elif kind == "txt":
        _txt(orig, out, here, res, encoding)
    elif kind in ("png", "jpeg"):
        _image(orig, out, here, res, kind)
    return res


# ---------------------------------------------------------------------------
# text

def detect_encoding(data: bytes, html: bool = False) -> tuple[str, bytes]:
    for bom, codec in BOMS:
        if data.startswith(bom):
            return codec, bom
    if html:
        m = _CHARSET.search(data[:4096])
        if m:
            try:
                name = m.group(1).decode("ascii").lower()
                "".encode(name)
                if not name.startswith("utf-16"):
                    return name, b""
            except (LookupError, UnicodeDecodeError):
                pass
    try:
        data.decode("utf-8")
        return "utf-8", b""
    except UnicodeDecodeError:
        pass
    if len(data) >= 4 and len(data) % 2 == 0:
        even, odd = data[0::2].count(0), data[1::2].count(0)
        if odd * 3 > len(data) // 2 and even * 10 < len(data) // 2:
            return "utf-16-le", b""
        if even * 3 > len(data) // 2 and odd * 10 < len(data) // 2:
            return "utf-16-be", b""
    try:
        data.decode("utf-8", "surrogateescape")
        if sum(b >= 0x80 for b in data) * 4 < len(data):
            return "utf-8", b""       # mostly valid UTF-8 with stray invalid bytes
    except UnicodeDecodeError:
        pass
    return "latin-1", b""


def _decode(data: bytes, codec: str, bom: bytes) -> str | None:
    body = data[len(bom):] if bom and data.startswith(bom) else data
    for errors in ("surrogateescape", "surrogatepass"):
        try:
            return body.decode(codec, errors)
        except (UnicodeDecodeError, LookupError):
            continue
    return None


def _first_mask_diff(a: str, b: str) -> int:
    for i, (x, y) in enumerate(zip(a, b)):
        if x != y and uni.mask_char(x) != uni.mask_char(y):
            return i
    return min(len(a), len(b))


def _same_mask(a: str, b: str) -> bool:
    return len(a) == len(b) and (a == b or uni.mask(a) == uni.mask(b))


_BLOB = re.compile(r"[A-Za-z0-9+/=\s]{64,}")


def _text_pair(o: str, n: str, where: str, res: Result, what: str) -> bool:
    if _BLOB.fullmatch(o) and _BLOB.fullmatch(n) and " " not in o.strip():
        return True     # encoded container (base64): its length follows its content; leak checks cover it
    if _same_mask(o, n):
        if o:
            res.pairs.append((o, n))
        return True
    if len(o) != len(n):
        res.add("S-04", where, f"{what}: length {len(o)} became {len(n)}")
    else:
        i = _first_mask_diff(o, n)
        res.add("S-04", where, f"{what}: character class changed at offset {i} "
                               f"({uni.mask_char(o[i])} became {uni.mask_char(n[i])})")
    return False


def _bom_and_decode(orig: bytes, out: bytes, where: str, res: Result, encoding, html: bool):
    codec, bom = encoding if encoding and encoding[0] else detect_encoding(orig, html)
    out_bom = next((b for b, _ in BOMS if out.startswith(b)), b"")
    if out_bom != bom and not (bom == b"" and not out):
        res.add("V-05", where, f"BOM changed: {bom.hex() or 'none'} became {out_bom.hex() or 'none'}")
    o, n = _decode(orig, codec, bom), _decode(out, codec, out_bom if out_bom else bom)
    if o is None:
        return None, None
    if n is None:
        res.add("V-05", where, f"output does not decode as {codec}")
        return o, None
    if _NEWLINE.findall(o) != _NEWLINE.findall(n):
        res.add("V-05", where, "line endings changed")
    return o, n


def _txt(orig: bytes, out: bytes, where: str, res: Result, encoding):
    o, n = _bom_and_decode(orig, out, where, res, encoding, html=False)
    if o is None or n is None:
        return
    _text_pair(o, n, where, res, "text")


# ---------------------------------------------------------------------------
# XML

def _xml_profile(data: bytes):
    """Element counts, attribute names per element, text nodes in document
    order, and the tree shape as (depth, attribute count) per element."""
    root = ET.fromstring(data)
    tags, attrs, texts, shape = Counter(), defaultdict(set), [], []

    def walk(el, depth):
        tags[el.tag] += 1
        attrs[el.tag].update(el.attrib)
        shape.append((depth, len(el.attrib)))
        if el.text:
            texts.append(el.text)
        for child in el:
            walk(child, depth + 1)
            if child.tail:
                texts.append(child.tail)

    walk(root, 0)
    return tags, attrs, texts, shape


def _local(tag: str) -> str:
    return tag.rsplit("}", 1)[-1]


def _xml(orig: bytes, out: bytes, where: str, res: Result):
    try:
        ntags, nattrs, ntexts, nshape = _xml_profile(out)
    except ET.ParseError as e:
        res.add("V-03", where, f"output part is not well-formed XML: {e}")
        return
    except RecursionError:
        return
    try:
        otags, oattrs, otexts, oshape = _xml_profile(orig)
    except (ET.ParseError, RecursionError):
        return                                   # original is not XML we can read; nothing to compare
    part = where.rsplit("!/", 1)[-1]
    if policy.regenerable(part):
        return
    if part.startswith("customXml/"):
        # element names here are customer-defined and may be renamed; compare shape
        if oshape != nshape:
            res.add("S-02", where, f"element tree shape changed ({len(oshape)} elements became {len(nshape)})")
            return
    else:
        if otags != ntags:
            diff = [f"{_local(t)} {otags.get(t, 0)}->{ntags.get(t, 0)}" for t in sorted(set(otags) | set(ntags))
                    if otags.get(t, 0) != ntags.get(t, 0)]
            res.add("S-02", where, "element counts changed: " + ", ".join(diff[:6]))
            return
        bad = [f"{_local(t)}: {sorted(_local(a) for a in oattrs[t] ^ nattrs[t])}" for t in otags if oattrs[t] != nattrs[t]]
        if bad:
            res.add("S-02", where, "attribute names changed: " + "; ".join(bad[:4]))
    if len(otexts) != len(ntexts):
        res.add("S-02", where, f"text node count changed: {len(otexts)} became {len(ntexts)}")
        return
    reported = 0
    for i, (o, n) in enumerate(zip(otexts, ntexts)):
        if not _text_pair(o, n, where, res, f"text node {i}"):
            reported += 1
            if reported >= 3:
                break


# ---------------------------------------------------------------------------
# HTML

class _HtmlProfile(HTMLParser):
    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.tags, self.attrs, self.texts, self.refs = Counter(), defaultdict(set), [], []
        self.comments = 0
        self._buf: list[str] = []
        self._raw = 0

    def _flush(self):
        if self._buf:
            self.texts.append("".join(self._buf))
            self._buf = []

    def handle_starttag(self, tag, attrs):
        self._flush()
        self.tags[tag] += 1
        self.attrs[tag].update(k for k, _ in attrs)
        if tag in ("script", "style"):
            self._raw += 1
        for k, v in attrs:
            if k in ("src", "href") and v:
                self.refs.append(v)

    def handle_endtag(self, tag):
        self._flush()
        if tag in ("script", "style") and self._raw:
            self._raw -= 1

    def handle_data(self, data):
        if not self._raw:
            self._buf.append(data)

    def handle_comment(self, data):
        self._flush()
        self.comments += 1


def html_profile(text: str) -> _HtmlProfile:
    p = _HtmlProfile()
    p.feed(text)
    p.close()
    p._flush()
    return p


def _html(orig: bytes, out: bytes, where: str, res: Result, encoding):
    o, n = _bom_and_decode(orig, out, where, res, encoding, html=True)
    if o is None or n is None:
        return
    po, pn = html_profile(o), html_profile(n)
    if po.tags != pn.tags:
        diff = [f"{t} {po.tags.get(t, 0)}->{pn.tags.get(t, 0)}" for t in sorted(set(po.tags) | set(pn.tags))
                if po.tags.get(t, 0) != pn.tags.get(t, 0)]
        res.add("S-02", where, "element counts changed: " + ", ".join(diff[:6]))
        return
    bad = [f"{t}: {sorted(po.attrs[t] ^ pn.attrs[t])}" for t in po.tags if po.attrs[t] != pn.attrs[t]]
    if bad:
        res.add("S-02", where, "attribute names changed: " + "; ".join(bad[:4]))
    if po.comments != pn.comments:
        res.add("S-02", where, f"comment count changed: {po.comments} became {pn.comments}")
    if len(po.texts) != len(pn.texts):
        res.add("S-02", where, f"text node count changed: {len(po.texts)} became {len(pn.texts)}")
        return
    reported = 0
    for i, (a, b) in enumerate(zip(po.texts, pn.texts)):
        if not _text_pair(a, b, where, res, f"text node {i}"):
            reported += 1
            if reported >= 3:
                break


# ---------------------------------------------------------------------------
# images

def _image(orig: bytes, out: bytes, where: str, res: Result, kind: str):
    info = png_info if kind == "png" else jpeg_info
    a, b = info(orig), info(out)
    if a is None:
        return
    if b is None:
        res.add("S-08", where, f"placeholder is not a {kind.upper()} image")
    elif a != b:
        diff = {k: (a.get(k), b.get(k)) for k in a if a.get(k) != b.get(k)}
        res.add("S-08", where, f"placeholder specs differ: {diff}")


# ---------------------------------------------------------------------------
# zip packages

def _name_compatible(a: str, b: str) -> bool:
    if a == b:
        return True
    if a.count("/") != b.count("/") or posixpath.splitext(a)[1] != posixpath.splitext(b)[1]:
        return False
    return uni.mask(a) == uni.mask(b)


def align(orig_names: list[str], out_names: list[str]):
    """Pair members by position, treating unmatched originals as removed."""
    pairs, removed, i, j = [], [], 0, 0
    while i < len(orig_names) and j < len(out_names):
        if _name_compatible(orig_names[i], out_names[j]):
            pairs.append((i, j))
            j += 1
        else:
            removed.append(i)
        i += 1
    removed.extend(range(i, len(orig_names)))
    return pairs, removed, list(range(j, len(out_names)))


def _resolves(ref: str, base_dir: str, names: set[str]) -> bool:
    if not ref or ref.startswith(("#", "/", "\\")) or re.match(r"^[A-Za-z][A-Za-z0-9+.-]*:", ref):
        return False
    path = urllib.parse.unquote(ref.split("#", 1)[0].split("?", 1)[0])
    return posixpath.normpath(posixpath.join(base_dir, path)) in names


def _opc_integrity(zf: zipfile.ZipFile, names: list[str], where: str, res: Result):
    nameset = set(names)
    try:
        types = ET.fromstring(zf.read("[Content_Types].xml"))
    except Exception as e:
        res.add("V-03", where + "!/[Content_Types].xml", f"content types unreadable: {e}")
        return
    defaults = {el.get("Extension", "").lower() for el in types.iter(_CT_NS + "Default")}
    overrides = {el.get("PartName", "") for el in types.iter(_CT_NS + "Override")}
    for part in overrides:
        if part.lstrip("/") not in nameset:
            res.add("V-03", where + "!/[Content_Types].xml", f"override for missing part {part}")
    for n in names:
        if n == "[Content_Types].xml" or n.endswith("/"):
            continue
        base = posixpath.basename(n)
        ext = base.rsplit(".", 1)[-1].lower() if "." in base else ""
        if "/" + n not in overrides and ext not in defaults:
            res.add("V-03", where + "!/" + n, "part has no content type")
    for n in names:
        if not n.endswith(".rels"):
            continue
        try:
            rels = ET.fromstring(zf.read(n))
        except Exception:
            continue                                    # reported by the XML check
        d, base = posixpath.split(n)
        source_dir = posixpath.dirname(d)               # strip the _rels folder
        for rel in rels.iter(_REL_NS + "Relationship"):
            if rel.get("TargetMode") == "External":
                continue
            target = rel.get("Target", "")
            path = target.lstrip("/") if target.startswith("/") else posixpath.normpath(posixpath.join(source_dir, target))
            if path not in nameset:
                res.add("V-03", where + "!/" + n, f"relationship {rel.get('Id')} points at missing part {target}")


def _package(orig: bytes, out: bytes, where: str, res: Result, fmt: str):
    try:
        zo = zipfile.ZipFile(io.BytesIO(orig))
    except Exception:
        return
    try:
        zn = zipfile.ZipFile(io.BytesIO(out))
        broken = zn.testzip()
    except Exception as e:
        res.add("V-03", where, f"output is not a readable zip: {e}")
        return
    if broken:
        res.add("V-03", where, f"output zip member fails CRC: {broken}")
        return
    oi, ni = zo.infolist(), zn.infolist()
    onames, nnames = [i.filename for i in oi], [i.filename for i in ni]
    if len(set(nnames)) != len(nnames):
        res.add("V-03", where, "output zip has duplicate member names")
    is_opc = "[Content_Types].xml" in onames
    is_zip_fixture = fmt == "zip" and not where.count("!/")

    # S-09 zip metadata
    meta = {"comment": "Z02" if is_zip_fixture else "zip-metadata", "extra": "Z03" if is_zip_fixture else "zip-metadata",
            "time": "Z04" if is_zip_fixture else "zip-metadata"}
    if zn.comment or any(i.comment for i in ni):
        res.add("S-09", meta["comment"], f"{where}: archive or member comment present")
    if any(i.extra for i in ni):
        res.add("S-09", meta["extra"], f"{where}: extra field present on {sum(1 for i in ni if i.extra)} member(s)")
    odd = [i.filename for i in ni if tuple(i.date_time) != policy.ZIP_EPOCH]
    if odd:
        res.add("S-09", meta["time"], f"{where}: {len(odd)} member timestamp(s) are not 1980-01-01 00:00:00")
    trailer = out.rfind(b"PK\x05\x06")
    if trailer >= 0:
        (clen,) = (int.from_bytes(out[trailer + 20:trailer + 22], "little"),)
        if len(out) > trailer + 22 + clen:
            res.add("S-09", "Z13" if is_zip_fixture else "zip-metadata", f"{where}: data after the end of the archive")

    pairs, removed, added = align(onames, nnames)
    for j in added:
        res.add("L-04", where + "!/" + nnames[j], "member has no counterpart in the input")
    for i in removed:
        if not (is_opc and policy.removable(onames[i])):
            res.add("S-01", where + "!/" + onames[i], "part removed (not on the removable list)")
    if is_opc and "[Content_Types].xml" in nnames:
        _opc_integrity(zn, nnames, where, res)
    for i, j in pairs:
        try:
            a, b = zo.read(oi[i]), zn.read(ni[j])
        except Exception as e:
            res.add("V-03", where + "!/" + nnames[j], f"member unreadable: {e}")
            continue
        compare(a, b, onames[i], res, fmt=fmt, where=where + "!/")
    if not is_opc:
        oset, nset = set(onames), set(nnames)
        for i, j in pairs:
            if kind_of(onames[i], b"") != "html":
                continue
            ro = html_profile(zo.read(oi[i]).decode("utf-8", "replace")).refs
            rn = html_profile(zn.read(ni[j]).decode("utf-8", "replace")).refs
            od, nd = posixpath.dirname(onames[i]), posixpath.dirname(nnames[j])
            for k, ref in enumerate(ro):
                if _resolves(ref, od, oset) and (k >= len(rn) or not _resolves(rn[k], nd, nset)):
                    res.add("V-03", "H16", f"{where}!/{onames[i]}: companion reference {k} no longer resolves")
