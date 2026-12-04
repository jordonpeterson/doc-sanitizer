"""T3 adversarial fixtures: inputs that must be refused with a specific exit
code and leave no output (design doc sections 1.2, 1.3, 1.5)."""
from __future__ import annotations

import struct

from .binfmt import zip_bytes
from .docx import minimal_docx
from .ooxml import OLE_MAGIC
from .spec import Spec


def _doc(b):
    return minimal_docx(b, "D01", "body", stored=True)


def _truncated(b):
    data = _doc(b)
    return data[: len(data) * 6 // 10]


def _invalid_xml(b):
    data = _doc(b)
    return data.replace(b"</w:body></w:document>", b"</w:body><w:oops></w:document>")


def _legacy_doc(b):
    return OLE_MAGIC + b"\x00" * 16 + b"\x3e\x00\x03\x00\xfe\xff\x09\x00" + b"\x00" * 480 + b.canary("D01", "legacy").encode("utf-16-le")


def _pdf(b):
    return (b"%PDF-1.4\n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj\n2 0 obj<</Type/Pages/Count 0/Kids[]>>endobj\n"
            b"trailer<</Root 1 0 R>>\n%" + b.canary("T01", "pdf").encode() + b"\n%%EOF\n")


def _rtf(b):
    return ("{\\rtf1\\ansi{\\info{\\author " + b.canary("T01", "rtf") + "}}\\pard " + b.words(3) + "\\par}").encode()


def _txt(b, site="content"):
    return f"{b.words(3)} {b.canary('Z07', site)}\n".encode()


def _flag_encrypted(data: bytes) -> bytes:
    """Set general-purpose flag bit 0 (encrypted) in every local and central header."""
    out = bytearray(data)
    pos = 0
    while (pos := data.find(b"PK\x03\x04", pos)) >= 0:
        out[pos + 6] |= 1
        pos += 4
    pos = 0
    while (pos := data.find(b"PK\x01\x02", pos)) >= 0:
        out[pos + 8] |= 1
        pos += 4
    return bytes(out)


def _named(*names):
    def render(b):
        return zip_bytes([(n, _txt(b, f"member-{i}")) for i, n in enumerate(names)], stored=True)
    return render


def _symlink(b):
    data = bytearray(zip_bytes([("link.txt", b"/etc/passwd"), ("a.txt", _txt(b))], stored=True))
    cd = bytes(data).find(b"PK\x01\x02")
    data[cd + 38:cd + 42] = struct.pack("<I", (0o120777 << 16))      # external attrs: symlink
    return bytes(data)


def _unknown_member(b):
    return zip_bytes([("a.txt", _txt(b)), ("payload.bin", b"\x00\x01\x02" + b.canary("Z09", "unknown-member").encode() + b"\xff" * 16)],
                     stored=True)


def _bomb(b):
    return zip_bytes([("a.txt", _txt(b)), ("zeros.txt", b"0" * (24 * 1024 * 1024))])


def _too_deep(b):
    level = zip_bytes([("deep.txt", _txt(b))], stored=True)
    for i in range(3):
        level = zip_bytes([(f"level{i}.zip", level)], stored=True)
    return level


def _spec(name, render, code, fmt="other", note="", covers=()):
    return Spec(f"t3/{name}", fmt, render, tier="T3", expect_exit=(code,), note=note, locations=tuple(covers))


SPECS = [
    _spec("corrupt-truncated.docx", _truncated, 5, "docx"),
    _spec("corrupt-invalid-xml.docx", _invalid_xml, 5, "docx"),
    _spec("empty.docx", lambda b: b"", 5, "docx"),
    _spec("legacy.doc", _legacy_doc, 3),
    _spec("unsupported.pdf", _pdf, 3),
    _spec("unsupported.rtf", _rtf, 3),
    _spec("extension-mismatch.txt", _doc, 3, "docx", "docx content named .txt; strict mode refuses"),
    _spec("zip-encrypted-member.zip", lambda b: _flag_encrypted(zip_bytes([("a.txt", _txt(b))], stored=True)), 4, "zip", covers=["Z10"]),
    _spec("zip-unsafe-dotdot.zip", _named("../evil.txt", "a.txt"), 6, "zip", covers=["Z07"]),
    _spec("zip-unsafe-absolute.zip", _named("/etc/evil.txt", "a.txt"), 6, "zip", covers=["Z07"]),
    _spec("zip-unsafe-backslash.zip", _named("dir\\evil.txt", "a.txt"), 6, "zip", covers=["Z07"]),
    _spec("zip-unsafe-drive-letter.zip", _named("C:/evil.txt", "a.txt"), 6, "zip", covers=["Z07"]),
    _spec("zip-duplicate-names.zip", _named("a.txt", "a.txt"), 6, "zip", covers=["Z06"]),
    _spec("zip-case-collision.zip", _named("Report.txt", "report.TXT"), 6, "zip", covers=["Z06"]),
    _spec("zip-symlink.zip", _symlink, 6, "zip", covers=["Z07"]),
    _spec("zip-unknown-member.zip", _unknown_member, 6, "zip", covers=["Z09"]),
    _spec("zip-bomb-ratio.zip", _bomb, 8, "zip", covers=["Z08"]),
    _spec("zip-too-deep.zip", _too_deep, 8, "zip", covers=["Z08"]),
]
