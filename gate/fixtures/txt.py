"""T1 plain-text fixtures (hiding places T01-T11).

Invisible and combining characters are spelled out with chr() so the source
stays reviewable.
"""
from __future__ import annotations

import base64

from .spec import Spec

NBSP, SHY, ZWSP, ZWJ, BOM = chr(0xA0), chr(0xAD), chr(0x200B), chr(0x200D), chr(0xFEFF)
LRM, RLM, RLO, PDF = chr(0x200E), chr(0x200F), chr(0x202E), chr(0x202C)
ACUTE, DIAERESIS, VS16 = chr(0x301), chr(0x308), chr(0xFE0F)
LDQUO, RDQUO, NDASH, EURO = chr(0x201C), chr(0x201D), chr(0x2013), chr(0x20AC)
IDEOGRAPHIC_STOP = chr(0x3002)
CYR_A, CYR_O, CYR_E = chr(0x430), chr(0x43E), chr(0x435)
FI_LIGATURE = chr(0xFB01)
FULLWIDTH = "".join(chr(0xFF00 + ord(c) - 0x20) for c in "FULLwidth")
ARABIC_MARHABAN = "".join(chr(c) for c in (0x645, 0x64E, 0x631, 0x652, 0x62D, 0x64E, 0x628, 0x64B, 0x627))
EMOJI = (chr(0x1F469) + ZWJ + chr(0x1F52C) + " " + chr(0x1F1E9) + chr(0x1F1EA) + " " + chr(0x2764) + VS16)
SYMBOLS = f"37{chr(0xB0)}C {chr(0xB1)}5 {chr(0xB5)}g {chr(0x2265)} 2{chr(0x2122)}"


def _t01(b):
    host = b.host("T01", "email.host", placeholder=False)
    lines = [
        f"{b.words(5)} {b.canary('T01', 'word')} {b.words(3)}.",
        f"{b.literal('Contact')}: {b.canary('T01', 'email.local')}@{host}",
        f"{b.literal('See https')}://{b.host('T01', 'url.host', placeholder=False)}/{b.canary('T01', 'url.path')}"
        f"?{b.literal('id')}={b.number('T01', 'url.query')}",
        f"{b.literal('Batch')} {b.number('T01', 'number')} {b.literal('released on')} {b.stamp('T01', 'date', date_only=True)}; "
        f"{b.literal('yield')} {b.literal('98.6')} %",
        f"{b.words(9)}",
        f"{b.words(12)}.",
        f"{b.words(12)}.",
        "",
    ]
    return "\n".join(lines).encode("utf-8")


def _t02(encoding: str, bom: bytes):
    def render(b):
        text = (f"{b.words(4)} {b.canary('T02', 'word')}\n"
                f"{b.script('T02', 'cyrillic', 'cyrillic')} {b.words(3)}\n")
        return bom + text.encode(encoding)
    return render


def _t03_cp1252(b):
    accented = b.literal("Müller Résumé naïve façade")
    names = b.literal("Señor Åström")
    text = (f"{accented} {b.canary('T03', 'word')}\r\n"
            f"{LDQUO}{b.words(3)}{RDQUO} {NDASH} {b.literal('prix')} 12{NBSP}{EURO} {names}\r\n")
    return text.encode("cp1252")


def _t03_sjis(b):
    text = (f"{b.script('T03', 'han', 'han', 6)}{b.script('T03', 'hiragana', 'hiragana', 6)}"
            f"{b.script('T03', 'katakana', 'katakana', 6)}{IDEOGRAPHIC_STOP}\r\n"
            f"{b.canary('T03', 'latin')} {b.words(3)}\r\n")
    return text.encode("shift_jis")


def _t04(b):
    head = f"{b.words(3)} {b.canary('T04', 'before')} ".encode("utf-8")
    mid = f" {b.canary('T04', 'between')} {b.words(2)}\n".encode("utf-8")
    tail = f"{b.canary('T04', 'after')}".encode("utf-8")
    # a lone 0xFF, a broken two-byte sequence, and a sequence truncated at EOF
    return head + b"\xff" + mid + b"\xc3\x28" + tail + b" \xe2\x82"


def _t05(newlines: list[str], trailing: bool):
    def render(b):
        rows = [f"{b.words(3)} {b.canary('T05', 'line1')}", f"{b.canary('T05', 'line2')} {b.words(2)}",
                "", f"{b.words(4)}", f"{b.canary('T05', 'last')}"]
        out = []
        for i, row in enumerate(rows):
            out.append(row)
            if i < len(rows) - 1 or trailing:
                out.append(newlines[i % len(newlines)])
        return "".join(out).encode("utf-8")
    return render


def _t06(b):
    text = (f"{b.canary('T06', 'tab')}\t{b.words(2)}\t\t{b.literal('qty')}\n"
            f"{b.words(2)}{NBSP}{b.canary('T06', 'nbsp')}{NBSP}{b.literal('kg')}\n"
            f"{b.words(1)}{ZWSP}{b.canary('T06', 'zwsp')}{ZWJ}{b.words(1)}{BOM}\n"
            f"{b.literal('soft')}{SHY}{b.canary('T06', 'shy')}{SHY}{b.literal('hyphen')}\n"
            f"{RLO}{b.canary('T06', 'bidi')}{PDF} {RLM}{b.words(2)}{LRM}\n"
            f"\x0c{b.words(2)}\x0b{b.canary('T06', 'formfeed')}\n")
    return text.encode("utf-8")


def _t07(b):
    arabic = b.literal(ARABIC_MARHABAN)
    combining = b.literal(f"Re{ACUTE}sume{ACUTE} nai{DIAERESIS}ve")
    text = (f"{b.script('T07', 'cyrillic', 'cyrillic')} {b.script('T07', 'greek', 'greek')}\n"
            f"{b.script('T07', 'han', 'han')}{b.script('T07', 'hiragana', 'hiragana')}"
            f"{b.script('T07', 'katakana', 'katakana')} {b.script('T07', 'hangul', 'hangul')}\n"
            f"{b.script('T07', 'arabic', 'arabic')} {arabic} {b.script('T07', 'hebrew', 'hebrew')}\n"
            f"{combining} {b.canary('T07', 'latin')}\n"
            f"{EMOJI} {b.words(2)} {SYMBOLS}\n")
    return text.encode("utf-8")


def _t08(b):
    c = b.canary("T08", "latin")
    # Cyrillic a / o / e spliced into Latin words
    mixed = b.fixed("T08", "mixed", f"ZQTAI{CYR_A}N{CYR_O}RTH{CYR_E}WIND")
    spliced = b.literal(f"p{CYR_A}ssw{CYR_O}rd V{CYR_O}ssberg")
    wide = b.literal(FULLWIDTH)
    ligature = b.literal(f"{FI_LIGATURE}nance")
    text = f"{c} {mixed} {spliced}\n{wide} {ligature} {b.words(2)}\n"
    return text.encode("utf-8")


def _t09(b):
    def b64(v):
        return base64.b64encode(('{"owner":"' + v + '"}').encode()).decode()

    def b64_u16(v):
        return base64.b64encode(v.encode("utf-16-le")).decode()

    def pct(v):
        return "".join("%%%02X" % x for x in v.encode())

    text = (f"{b.literal('blob')}: {b.wrapped('T09', 'base64', b64)}\n"
            f"{b.literal('hex')}: {b.wrapped('T09', 'hex', lambda v: v.encode().hex())}\n"
            f"{b.literal('wide')}: {b.wrapped('T09', 'base64-utf16', b64_u16)}\n"
            f"{b.literal('pct')}: {b.wrapped('T09', 'percent', pct)}\n"
            f"{b.words(3)}\n")
    return text.encode("utf-8")


def _t10(b):
    q = '"'
    text = (f"{b.literal('ident')},{b.words(1)},{b.literal('qty')},{b.literal('remark')}\r\n"
            f"{b.number('T10', 'csv.id')},{q}{b.canary('T10', 'csv.quoted')}, {b.words(1)}{q},{b.literal('12.50')},"
            f"{q}{b.literal('said')} {q}{q}{b.canary('T10', 'csv.doubled-quote')}{q}{q}{q}\r\n"
            f"{b.literal('7')},{b.canary('T10', 'csv.plain')},,{q}{b.words(2)}\r\n{b.canary('T10', 'csv.embedded-newline')}{q}\r\n"
            f"{b.canary('T10', 'tsv')}\t{b.words(1)}\t{b.number('T10', 'tsv.number')}\r\n"
            f"{{{q}{b.literal('holder')}{q}: {q}{b.canary('T10', 'json.value')}{q}, {q}{b.canary('T10', 'json.key')}{q}: {b.literal('3')}}}\r\n"
            f"{b.stamp('T10', 'log.timestamp')} {b.literal('ERROR operator')}={b.canary('T10', 'log.user')} "
            f"{b.literal('path')}=/{b.literal('srv')}/{b.canary('T10', 'log.path')}/{b.literal('out.trace')}\r\n")
    return text.encode("utf-8")


def _t11_long(b):
    chunk = b.words(12) + " "
    return (chunk * 4000 + b.canary("T11", "end-of-long-line") + "\n").encode("utf-8")


def _t11_empty(b):
    return b""


def _t11_blank(b):
    return b" \t\r\n\n  \n\t"


SPECS = [
    Spec("txt/T01-words-numbers.txt", "txt", _t01, encoding="utf-8"),
    Spec("txt/T02-utf8-bom.txt", "txt", _t02("utf-8", b"\xef\xbb\xbf"), encoding="utf-8-sig"),
    Spec("txt/T02-utf16le-bom.txt", "txt", _t02("utf-16-le", b"\xff\xfe"), encoding="utf-16-le-bom"),
    Spec("txt/T02-utf16be-bom.txt", "txt", _t02("utf-16-be", b"\xfe\xff"), encoding="utf-16-be-bom"),
    Spec("txt/T02-utf16le-nobom.txt", "txt", _t02("utf-16-le", b""), encoding="utf-16-le"),
    Spec("txt/T03-windows-1252.txt", "txt", _t03_cp1252, encoding="cp1252"),
    Spec("txt/T03-shift-jis.txt", "txt", _t03_sjis, encoding="shift_jis"),
    Spec("txt/T04-invalid-utf8.txt", "txt", _t04, encoding="utf-8"),
    Spec("txt/T05-crlf.txt", "txt", _t05(["\r\n"], True), encoding="utf-8"),
    Spec("txt/T05-cr.txt", "txt", _t05(["\r"], True), encoding="utf-8"),
    Spec("txt/T05-mixed-no-trailing-newline.txt", "txt", _t05(["\n", "\r\n", "\r"], False), encoding="utf-8"),
    Spec("txt/T06-whitespace-controls.txt", "txt", _t06, encoding="utf-8"),
    Spec("txt/T07-scripts.txt", "txt", _t07, encoding="utf-8"),
    Spec("txt/T08-lookalikes.txt", "txt", _t08, encoding="utf-8"),
    Spec("txt/T09-encoded-blobs.txt", "txt", _t09, encoding="utf-8"),
    Spec("txt/T10-csv-json-log.txt", "txt", _t10, encoding="utf-8"),
    Spec("txt/T11-long-line.txt", "txt", _t11_long, encoding="utf-8"),
    Spec("txt/T11-empty.txt", "txt", _t11_empty, encoding="utf-8"),
    Spec("txt/T11-whitespace-only.txt", "txt", _t11_blank, encoding="utf-8"),
]
