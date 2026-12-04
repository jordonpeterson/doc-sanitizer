"""OPC package assembly shared by the docx / xlsx / pptx fixture builders."""
from __future__ import annotations

import posixpath
from xml.sax.saxutils import escape

from .binfmt import jpeg_bytes, zip_bytes

XML = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
R_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships/"
OLE_MAGIC = b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1"


def x(s) -> str:
    """Escape for XML text and double-quoted attribute values."""
    return escape(str(s), {'"': "&quot;"})


def ext_target(value: str) -> str:
    """UNC paths need the file:/// prefix inside relationship targets; the
    golden twin's placeholder URL does not."""
    return "file:///" + value if value.startswith("\\\\") else value


class Package:
    def __init__(self):
        self.parts: dict[str, bytes] = {}
        self.defaults = {"rels": "application/vnd.openxmlformats-package.relationships+xml", "xml": "application/xml"}
        self.overrides: dict[str, str] = {}
        self.rels: dict[str, list] = {}

    def add(self, name: str, data, content_type: str | None = None, default_ext: tuple | None = None):
        if isinstance(data, str):
            data = data.encode("utf-8")
        self.parts[name] = data
        if content_type:
            self.overrides[name] = content_type
        if default_ext:
            self.defaults[default_ext[0]] = default_ext[1]

    def rel(self, source: str, rtype: str, target: str, external: bool = False) -> str:
        """Add a relationship from `source` ('' = package root).  Internal
        targets are given as full part names and written relative to source."""
        rels = self.rels.setdefault(source, [])
        rid = f"rId{len(rels) + 1}"
        if not external:
            target = posixpath.relpath(target, posixpath.dirname(source)) if source else target
        rels.append((rid, rtype, target, external))
        return rid

    def _rels_name(self, source: str) -> str:
        d, base = posixpath.split(source)
        return posixpath.join(d, "_rels", base + ".rels")

    def _rels_xml(self, rels) -> bytes:
        rows = "".join(
            f'<Relationship Id="{rid}" Type="{x(t)}" Target="{x(target)}"' + (' TargetMode="External"' if ext else "") + "/>"
            for rid, t, target, ext in rels)
        return (XML + f'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">{rows}</Relationships>').encode()

    def build(self, stored: bool = False) -> bytes:
        ct = "".join(f'<Default Extension="{e}" ContentType="{t}"/>' for e, t in self.defaults.items())
        ct += "".join(f'<Override PartName="/{x(n)}" ContentType="{t}"/>' for n, t in self.overrides.items())
        members = [("[Content_Types].xml",
                    (XML + f'<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">{ct}</Types>').encode())]
        if "" in self.rels:
            members.append(("_rels/.rels", self._rels_xml(self.rels[""])))
        for name, data in self.parts.items():
            members.append((name, data))
            if name in self.rels:
                members.append((self._rels_name(name), self._rels_xml(self.rels[name])))
        return zip_bytes(members, stored=stored)


def add_docprops(pkg: Package, b, app_name: str, loc: str | None = None, extra_app: str = ""):
    """docProps/core.xml and app.xml.  With `loc`, every field is a canary and
    custom properties plus a thumbnail are added (X23 / D13 / P14)."""
    if loc:
        creator, last, title = b.canary(loc, "core.creator"), b.canary(loc, "core.lastModifiedBy"), b.canary(loc, "core.title")
        subject, keywords = b.canary(loc, "core.subject"), b.canary(loc, "core.keywords")
        descr, category = b.canary(loc, "core.description"), b.canary(loc, "core.category")
        created = b.stamp(loc, "core.created")
        company, manager = b.canary(loc, "app.company"), b.canary(loc, "app.manager")
        template = b.canary(loc, "app.template") + ".dotm"
        base = b.url(loc, "app.hyperlinkBase")
    else:
        creator = last = title = subject = keywords = descr = category = company = manager = ""
        created, template, base = "2000-01-01T00:00:00Z", "", ""
    core = (XML + '<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" '
            'xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" '
            'xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">'
            f"<dc:title>{x(title)}</dc:title><dc:subject>{x(subject)}</dc:subject><dc:creator>{x(creator)}</dc:creator>"
            f"<cp:keywords>{x(keywords)}</cp:keywords><dc:description>{x(descr)}</dc:description>"
            f"<cp:lastModifiedBy>{x(last)}</cp:lastModifiedBy><cp:revision>1</cp:revision>"
            f'<dcterms:created xsi:type="dcterms:W3CDTF">{x(created)}</dcterms:created>'
            f'<dcterms:modified xsi:type="dcterms:W3CDTF">{x(created)}</dcterms:modified>'
            f"<cp:category>{x(category)}</cp:category></cp:coreProperties>")
    app = (XML + '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties" '
           'xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">'
           f"<Template>{x(template)}</Template><Application>{app_name}</Application><DocSecurity>0</DocSecurity>{extra_app}"
           f"<Manager>{x(manager)}</Manager><Company>{x(company)}</Company><HyperlinkBase>{x(base)}</HyperlinkBase>"
           "<AppVersion>16.0000</AppVersion></Properties>")
    pkg.add("docProps/core.xml", core, "application/vnd.openxmlformats-package.core-properties+xml")
    pkg.rel("", PKG_REL + "metadata/core-properties", "docProps/core.xml")
    pkg.add("docProps/app.xml", app, "application/vnd.openxmlformats-officedocument.extended-properties+xml")
    pkg.rel("", REL + "extended-properties", "docProps/app.xml")
    if loc:
        custom = (XML + '<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties" '
                  'xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">'
                  f'<property fmtid="{{D5CDD505-2E9C-101B-9397-08002B2CF9AE}}" pid="2" name="{x(b.canary(loc, "custom.name"))}">'
                  f'<vt:lpwstr>{x(b.canary(loc, "custom.value"))}</vt:lpwstr></property>'
                  f'<property fmtid="{{D5CDD505-2E9C-101B-9397-08002B2CF9AE}}" pid="3" name="DocumentNumber">'
                  f'<vt:lpwstr>{x(b.number(loc, "custom.number"))}</vt:lpwstr></property></Properties>')
        pkg.add("docProps/custom.xml", custom, "application/vnd.openxmlformats-officedocument.custom-properties+xml")
        pkg.rel("", REL + "custom-properties", "docProps/custom.xml")
        pkg.add("docProps/thumbnail.jpeg", jpeg_bytes(b.canary(loc, "thumbnail.comment")), default_ext=("jpeg", "image/jpeg"))
        pkg.rel("", PKG_REL + "metadata/thumbnail", "docProps/thumbnail.jpeg")


def vba_blob(b, loc: str) -> bytes:
    """Stand-in for vbaProject.bin: OLE magic, then the canary as ASCII and
    UTF-16LE.  Not a real compound file; the contract removes the part whole."""
    ascii_c, wide_c = b.canary(loc, "vba.ascii"), b.canary(loc, "vba.utf16")
    return (OLE_MAGIC + b"\x00" * 504 + b"Attribute VB_Name = \"" + ascii_c.encode() + b"\"\r\n" + b"\x00" * 32
            + wide_c.encode("utf-16-le") + b"\x00" * 64)
