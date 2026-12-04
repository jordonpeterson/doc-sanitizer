"""T1 zip fixtures (Z01-Z05, Z08, Z11, Z13) built from the other generators."""
from __future__ import annotations

import struct

from .binfmt import EPOCH, ODD_DATE, png_bytes, zip_bytes
from .docx import minimal_docx
from .pptx import minimal_pptx
from .spec import Spec
from .xlsx import minimal_xlsx


def _txt(b, loc: str, site: str) -> bytes:
    return f"{b.words(4)} {b.canary(loc, site)}\n{b.words(3)}\n".encode("utf-8")


def _html(b, loc: str, site: str, extra: str = "") -> bytes:
    return (f"<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>{b.words(2)}</title></head>\n"
            f"<body><p>{b.canary(loc, site)}</p>{extra}</body></html>\n").encode("utf-8")


def _kept(b, loc: str, site: str) -> bool:
    """True when this site should be present: in the original, or when a
    mutant restores it.  The ideal output drops it entirely."""
    return not b.golden or f"{loc}/{site}" in b.restore


def z01(b):
    top, folder, nested = b.canary("Z01", "top-level-name"), b.canary("Z01", "folder-name"), b.canary("Z01", "nested-name")
    members = [
        (f"{top}.txt", _txt(b, "Z01", "txt-content")),
        (f"{folder}/{nested}.docx", minimal_docx(b, "Z01", "docx-content")),
        (f"{folder}/{b.canary('Z01', 'nested-name-2')}.xlsx", minimal_xlsx(b, "Z01", "xlsx-content")),
        (f"{b.canary('Z01', 'folder-name-2')}/{b.canary('Z01', 'pptx-name')}.pptx", minimal_pptx(b, "Z01", "pptx-content")),
        (f"{b.canary('Z01', 'html-name')}.html", _html(b, "Z01", "html-content")),
    ]
    return zip_bytes(members)


def z02(b):
    members = [("a.txt", _txt(b, "Z02", "content-1")), ("b.txt", _txt(b, "Z02", "content-2"))]
    archive, member = b.canary("Z02", "archive-comment"), b.canary("Z02", "member-comment")
    if b.golden and "Z02/archive-comment" not in b.restore and "Z02/member-comment" not in b.restore:
        return zip_bytes(members)
    return zip_bytes(members,
                     comment=archive.encode() if _kept(b, "Z02", "archive-comment") else b"",
                     comments={"a.txt": member.encode()} if _kept(b, "Z02", "member-comment") else None)


def z03(b):
    members = [("a.txt", _txt(b, "Z03", "content"))]
    value = b.canary("Z03", "extra-field").encode()
    if not _kept(b, "Z03", "extra-field"):
        return zip_bytes(members)
    return zip_bytes(members, extras={"a.txt": struct.pack("<HH", 0x7A51, len(value)) + value})


def z04(b):
    members = [("a.txt", _txt(b, "Z04", "content-1")), ("docs/b.txt", _txt(b, "Z04", "content-2"))]
    return zip_bytes(members, date_time=EPOCH if b.golden else ODD_DATE)


def _drop_central_entry(data: bytes, index: int) -> bytes:
    """Remove one record from the central directory, leaving its local entry
    (and data) in the file: present on disk, invisible to directory readers."""
    eocd = data.rfind(b"PK\x05\x06")
    (_, _, _, n_disk, n_total, cd_size, cd_off, _) = struct.unpack("<4sHHHHIIH", data[eocd:eocd + 22])
    pos, records = cd_off, []
    for _ in range(n_total):
        nlen, xlen, clen = struct.unpack("<HHH", data[pos + 28:pos + 34])
        end = pos + 46 + nlen + xlen + clen
        records.append(data[pos:end])
        pos = end
    del records[index]
    cd = b"".join(records)
    return (data[:cd_off] + cd
            + struct.pack("<4sHHHHIIH", b"PK\x05\x06", 0, 0, n_disk - 1, n_total - 1, len(cd), cd_off, 0))


def z05(b):
    visible = [("a.txt", _txt(b, "Z05", "visible-content"))]
    hidden = (b.canary("Z05", "orphan-entry-name") + ".txt", _txt(b, "Z05", "orphan-entry-content"))
    if b.golden and not ({"Z05/orphan-entry-name", "Z05/orphan-entry-content"} & b.restore):
        return zip_bytes(visible)
    return _drop_central_entry(zip_bytes(visible + [hidden], stored=True), 1)


def z08(b):
    inner = zip_bytes([(f"{b.canary('Z08', 'inner-member-name')}.txt", _txt(b, "Z08", "inner-content"))])
    return zip_bytes([("outer.txt", _txt(b, "Z08", "outer-content")), (f"{b.canary('Z08', 'inner-zip-name')}.zip", inner)])


def z11(b):
    """Synthetic Word 'Web Page' export: page.htm plus page_files/."""
    name = b.canary("Z11", "page-name")
    img = "image001.png"
    filelist = (f'<xml xmlns:o="urn:schemas-microsoft-com:office:office"><o:MainFile HRef="../{name}.htm"/>'
                f'<o:File HRef="{img}"/><o:File HRef="filelist.xml"/></xml>').encode()
    page = _html(b, "Z11", "page-content",
                 f'<img src="{name}_files/{img}" alt="{b.canary("Z11", "img-alt")}">'
                 f'<link rel="File-List" href="{name}_files/filelist.xml">')
    return zip_bytes([(f"{name}.htm", page),
                      (f"{name}_files/{img}", png_bytes(32, 24, {"Author": b.canary("Z11", "png-author")})),
                      (f"{name}_files/filelist.xml", filelist)])


def z13(b):
    body = zip_bytes([("a.txt", _txt(b, "Z13", "content"))])
    tail = b.canary("Z13", "trailing-data")
    return body + (b"\n# " + tail.encode() + b"\n" if _kept(b, "Z13", "trailing-data") else b"")


SPECS = [
    Spec("zip/Z01-member-names.zip", "zip", z01),
    Spec("zip/Z02-comments.zip", "zip", z02),
    Spec("zip/Z03-extra-fields.zip", "zip", z03),
    Spec("zip/Z04-timestamps.zip", "zip", z04, locations=("Z04",)),
    Spec("zip/Z05-orphan-local-entry.zip", "zip", z05, expect_exit=(0, 5, 6),
         note="entry present on disk but absent from the central directory; reject it or drop the entry"),
    Spec("zip/Z08-nested-two-levels.zip", "zip", z08),
    Spec("zip/Z11-web-page-export.zip", "zip", z11, locations=("H16",), note="synthetic; not a real Office export"),
    Spec("zip/Z13-trailing-data.zip", "zip", z13),
]
