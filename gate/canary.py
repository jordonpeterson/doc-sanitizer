"""Canary format and the byte patterns ("needles") searched for each canary.

Format: ZQ + 3-letter location code + 6 base32 characters + check character,
for example ZQXAB7K2MPQX.  The location code is the hiding-place ID with its
two digits written as letters (0=A .. 9=J), so X01 -> XAB and D19 -> DBJ.
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import re
import unicodedata

B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
CANARY_RE = re.compile(r"ZQ[A-Z]{3}[A-Z2-7]{7}")
_DIGIT_LETTERS = "ABCDEFGHIJ"


def loc_code(loc: str) -> str:
    return loc[0] + "".join(_DIGIT_LETTERS[int(d)] for d in loc[1:3])


def code_loc(code: str) -> str:
    return code[0] + "".join(str(_DIGIT_LETTERS.index(c)) for c in code[1:3])


def _digest(seed: bytes, *parts: str) -> bytes:
    return hmac.new(seed, "\x1f".join(parts).encode("utf-8"), hashlib.sha256).digest()


def make(seed: bytes, loc: str, *parts: str) -> str:
    d = _digest(seed, "canary", loc, *parts)
    stem = "ZQ" + loc_code(loc) + "".join(B32[b % 32] for b in d[:6])
    return stem + B32[sum(B32.index(c) for c in stem) % 32]


def make_number(seed: bytes, loc: str, *parts: str, digits: int = 9) -> str:
    d = _digest(seed, "number", loc, *parts)
    body = "".join(str(b % 10) for b in d[: digits - 2])
    return "97" + body


def make_host(seed: bytes, loc: str, *parts: str) -> str:
    d = _digest(seed, "host", loc, *parts)
    return "zqcanary-" + "".join(B32[b % 32] for b in d[:6]).lower() + ".invalid"


def make_hex(seed: bytes, loc: str, *parts: str, length: int = 8) -> str:
    """Hex identifier canary (rsids).  Always starts with 00 like real rsids."""
    d = _digest(seed, "hex", loc, *parts)
    return ("00" + d.hex().upper())[:length]


def stable(text: str) -> str:
    """Mask the seed-dependent part of any canary so keys survive reseeding."""
    return CANARY_RE.sub(lambda m: m.group(0)[:5] + "~", text)


def _b64_windows(raw: bytes) -> list[bytes]:
    """Base64 of `raw` at the three byte alignments, trimmed to the characters
    that depend only on `raw` (so they match whatever surrounds it)."""
    out = []
    for k in range(3):
        enc = base64.b64encode(b"\0" * k + raw)
        start = (8 * k + 5) // 6
        end = (8 * (k + len(raw))) // 6
        if end - start >= 8:
            out.append(enc[start:end])
    return out


def needles(value: str, extra_encodings: tuple[str, ...] = ()) -> list[tuple[str, bytes, bool]]:
    """(variant name, bytes, case_insensitive) patterns for one canary."""
    out: list[tuple[str, bytes, bool]] = []
    forms = {value}
    for nf in ("NFC", "NFD"):
        forms.add(unicodedata.normalize(nf, value))
    for form in sorted(forms):
        u8 = form.encode("utf-8")
        out.append(("utf8", u8, True))
        out.append(("utf16le", form.encode("utf-16-le"), False))
        out.append(("utf16be", form.encode("utf-16-be"), False))
        for i, w in enumerate(_b64_windows(u8)):
            out.append((f"base64/{i}", w, False))
            url = w.replace(b"+", b"-").replace(b"/", b"_")
            if url != w:
                out.append((f"base64url/{i}", url, False))
        for i, w in enumerate(_b64_windows(form.encode("utf-16-le"))):
            out.append((f"base64-utf16le/{i}", w, False))
        out.append(("hex", u8.hex().encode(), True))
        out.append(("percent", "".join(f"%{b:02X}" for b in u8).encode(), True))
        out.append(("entity-dec", "".join(f"&#{ord(c)};" for c in form).encode(), False))
        out.append(("entity-hex", "".join(f"&#x{ord(c):X};" for c in form).encode(), True))
        out.append(("json-u", "".join(f"\\u{ord(c):04x}" for c in form if ord(c) < 0x10000).encode(), True))
        for enc in extra_encodings:
            try:
                b = form.encode(enc)
            except (UnicodeEncodeError, LookupError):
                continue
            if b != u8:
                out.append((enc, b, False))
    seen, uniq = set(), []
    for name, pat, ci in out:
        key = (pat.lower() if ci else pat, ci)
        if pat and key not in seen:
            seen.add(key)
            uniq.append((name, pat, ci))
    return uniq
