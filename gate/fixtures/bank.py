"""Seeded content bank.

Every content string a fixture contains comes from here, so the generator
can render the same template three ways:

  orig    the fixture, canaries planted and recorded in the manifest
  golden  the ideal sanitized twin: same template, every content string
          scrambled (used to prove the checks can pass)
  mutant  golden with one defect: a named site keeps its original value,
          or is rendered too long (used to prove the checks can fail)
"""
from __future__ import annotations

import hashlib
import hmac

from .. import canary as cn
from ..scramble import Scrambler

PLACEHOLDER_HOST = "example.invalid"

# Invented vocabulary: distinctive, no overlap with OOXML/HTML structural words.
WORDS = """
Northwind Brannigan Vossberg quarterly deviation reactor calibration supplier
Halvorsen granulation chromatography stability Okonkwo retention Tessaly
impurity dissolution Marchetti lyophilized excipient Drummond bioburden
endotoxin Fairweather sterility Quillon assay Pemberton validation protocol
Ashgrove potency titration Lindqvist coating Underhill blister Ravenscroft
humidity Castellan viscosity Thornbury filtration Wexford tablet Ingleby
Greystone shelf Montrose cleanroom Applewhite centrifuge Kettering nozzle
Sandoval incubator Whitlock ampoule Farnsworth sieve Beaumont pallet
Holloway auditor Trevelyan complaint Zielinski recall Abernathy turbidity
""".split()

SCRIPT_POOLS = {
    "cyrillic": [chr(c) for c in range(0x410, 0x430)],
    "greek": [chr(c) for c in list(range(0x391, 0x3A2)) + list(range(0x3A3, 0x3AA))],
    "han": [chr(c) for c in range(0x4E00, 0x4F00)],
    "hiragana": [chr(c) for c in range(0x3042, 0x3094)],
    "katakana": [chr(c) for c in range(0x30A2, 0x30F4)],
    "hangul": [chr(c) for c in range(0xAC00, 0xAD00)],
    "arabic": [chr(c) for c in list(range(0x628, 0x63B)) + list(range(0x641, 0x64B))],
    "hebrew": [chr(c) for c in range(0x5D0, 0x5EB)],
}


def _encodable(ch: str, encoding: str) -> bool:
    try:
        ch.encode(encoding)
        return True
    except UnicodeEncodeError:
        return False


class Bank:
    def __init__(self, seed: bytes, fixture: str, mode: str = "orig", scrambler: Scrambler | None = None,
                 restore: frozenset = frozenset(), lengthen: frozenset = frozenset(), encoding: str | None = None):
        self.encoding = encoding
        self.seed = seed
        self.fixture = fixture
        self.mode = mode
        self.scrambler = scrambler
        self.restore = restore
        self.lengthen = lengthen
        self.canaries: list[dict] = []
        self.content: list[str] = []
        self._seen: set = set()
        self._n = 0

    @property
    def golden(self) -> bool:
        return self.mode != "orig"

    # -- internals -------------------------------------------------------
    def _register(self, loc: str, site: str, value: str, kind: str):
        key = (loc, site)
        if key in self._seen:
            raise ValueError(f"{self.fixture}: duplicate canary site {loc}/{site}")
        self._seen.add(key)
        self.canaries.append({"loc": loc, "site": site, "value": value, "kind": kind})

    def _out(self, loc: str, site: str, value: str) -> str:
        if self.mode == "orig" or f"{loc}/{site}" in self.restore:
            return value
        out = self.scrambler.text(value)
        if f"{loc}/{site}" in self.lengthen:
            out += "q"
        return out

    def _rand(self, *parts: str) -> bytes:
        return hmac.new(self.seed, "\x1f".join((self.fixture,) + parts).encode(), hashlib.sha256).digest()

    # -- canaries --------------------------------------------------------
    def canary(self, loc: str, site: str) -> str:
        value = cn.make(self.seed, loc, self.fixture, site)
        self._register(loc, site, value, "canary")
        return self._out(loc, site, value)

    def pieces(self, loc: str, site: str, *cuts: int) -> list[str]:
        """A canary cut into consecutive text nodes (split across runs).  The
        ideal output scrambles each node on its own, as a sanitizer would."""
        value = cn.make(self.seed, loc, self.fixture, site)
        self._register(loc, site, value, "canary")
        bounds = [0, *cuts, len(value)]
        parts = [value[a:b] for a, b in zip(bounds, bounds[1:])]
        if self.mode == "orig" or f"{loc}/{site}" in self.restore:
            return parts
        return [self.scrambler.text(p) for p in parts]

    def number(self, loc: str, site: str, digits: int = 9) -> str:
        value = cn.make_number(self.seed, loc, self.fixture, site, digits=digits)
        self._register(loc, site, value, "number")
        return self._out(loc, site, value)

    def hexid(self, loc: str, site: str) -> str:
        """8-hex-digit identifier canary (rsid).  The ideal output is a fresh id."""
        value = cn.make_hex(self.seed, loc, self.fixture, site)
        self._register(loc, site, value, "hex")
        if self.mode == "orig" or f"{loc}/{site}" in self.restore:
            return value
        return ("00" + self._rand("golden-hex", loc, site).hex().upper())[:8]

    def fixed(self, loc: str, site: str, value: str) -> str:
        """Register a caller-supplied string as a canary (dates, mixed scripts)."""
        self._register(loc, site, value, "fixed")
        return self._out(loc, site, value)

    def stamp(self, loc: str, site: str, date_only: bool = False) -> str:
        """Date canary, unique per site: 2031-MM-DD or 2031-MM-DDThh:mm:ssZ."""
        d = self._rand("stamp", loc, site)
        value = f"2031-{d[0] % 12 + 1:02d}-{d[1] % 28 + 1:02d}"
        if not date_only:
            value += f"T{d[2] % 24:02d}:{d[3] % 60:02d}:{d[4] % 60:02d}Z"
        return self.fixed(loc, site, value)

    def wrapped(self, loc: str, site: str, fn) -> str:
        """Canary planted through an encoding (base64, hex, ...).  The ideal
        output scrambles the encoded text itself."""
        value = cn.make(self.seed, loc, self.fixture, site)
        self._register(loc, site, value, "canary")
        enc = fn(value)
        if self.mode == "orig" or f"{loc}/{site}" in self.restore:
            return enc
        return self.scrambler.text(enc)

    def script(self, loc: str, site: str, script: str, length: int = 8) -> str:
        pool = SCRIPT_POOLS[script]
        if self.encoding:
            pool = [c for c in pool if _encodable(c, self.encoding)]
        d = self._rand("script", loc, site, script)
        value = "".join(pool[d[i] % len(pool)] for i in range(length))
        self._register(loc, site, value, "script:" + script)
        return self._out(loc, site, value)

    def host(self, loc: str, site: str, placeholder: bool = True) -> str:
        """Canary host name.  Where the format has URL structure the ideal
        output uses the placeholder host; in plain text it is just scrambled."""
        value = cn.make_host(self.seed, loc, self.fixture, site)
        self._register(loc, site, value, "host")
        if self.mode == "orig" or f"{loc}/{site}" in self.restore:
            return value
        return PLACEHOLDER_HOST if placeholder else self.scrambler.text(value)

    def url(self, loc: str, site: str, suffix: str = "") -> str:
        """https://<canary host>/<canary><suffix>; golden uses the placeholder host."""
        host = self.host(loc, site + ".host")
        return f"https://{host}/{self.canary(loc, site + '.path')}{suffix}"

    def text_url(self, loc: str, site: str) -> str:
        """A URL written inside running text: there it is scrambled like any
        other text, scheme included, so its length is preserved."""
        host = self.host(loc, site + ".host", placeholder=False)
        return f"{self.literal('https')}://{host}/{self.canary(loc, site + '.path')}"

    def unc(self, loc: str, site: str, ext: str = "") -> str:
        r"""\\SERVER\share\file.ext with canary server and file names.  The
        ideal output has no UNC path at all, so golden returns a placeholder URL."""
        server = cn.make(self.seed, loc, self.fixture, site + ".server")
        self._register(loc, site + ".server", server, "canary")
        name = self.canary(loc, site + ".file")
        if self.mode == "orig" or f"{loc}/{site}.server" in self.restore:
            return f"\\\\{server}\\share\\{name}{ext}"
        return f"https://{PLACEHOLDER_HOST}/{name}{ext}"

    # -- non-canary content ------------------------------------------------
    def words(self, n: int = 6) -> str:
        """Prose made of invented vocabulary.  Not canaried; covered by L-01."""
        self._n += 1
        d = self._rand("words", str(self._n))
        value = " ".join(WORDS[d[i % 32] % len(WORDS)] for i in range(n))
        self.content.append(value)
        return value if self.mode == "orig" else self.scrambler.text(value)

    def literal(self, value: str) -> str:
        """Fixed content that is not a canary but must still be scrambled."""
        self.content.append(value)
        return value if self.mode == "orig" else self.scrambler.text(value)
