"""Reference scrambler.  TEST SUPPORT ONLY.

The gate uses it to build "ideal output" twins of the fixtures so the checks
can be shown to pass on a correct output and to fail on each injected defect.
It is also an executable illustration of CONTRACT §1.7 (scramble unit, class
and script preservation, keyed per unit, never reproduce an original token).

It is not the product.  The product lives in sanitizer/ and must not be
written in Python or share code with the gate (design ground rule 4).
"""
from __future__ import annotations

import hashlib
import hmac
import unicodedata

from . import uni

_RANGES = {
    ("LATIN", "Lu"): [(0x41, 0x5A)],
    ("LATIN", "Ll"): [(0x61, 0x7A)],
    ("CYRILLIC", "Lu"): [(0x410, 0x42F)],
    ("CYRILLIC", "Ll"): [(0x430, 0x44F)],
    ("GREEK", "Lu"): [(0x391, 0x3A1), (0x3A3, 0x3A9)],
    ("GREEK", "Ll"): [(0x3B1, 0x3C1), (0x3C3, 0x3C9)],
    ("CJK", "Lo"): [(0x4E00, 0x9FA5)],
    ("HIRAGANA", "Lo"): [(0x3042, 0x3093)],
    ("KATAKANA", "Lo"): [(0x30A2, 0x30F3)],
    ("HANGUL", "Lo"): [(0xAC00, 0xD7A3)],
    ("ARABIC", "Lo"): [(0x628, 0x63A), (0x641, 0x64A)],
    ("HEBREW", "Lo"): [(0x5D0, 0x5EA)],
    ("THAI", "Lo"): [(0xE01, 0xE2E)],
    ("FULLWIDTH", "Lu"): [(0xFF21, 0xFF3A)],
    ("FULLWIDTH", "Ll"): [(0xFF41, 0xFF5A)],
}


class Scrambler:
    def __init__(self, key: bytes, avoid=frozenset(), encoding: str | None = None,
                 substitution: bool = False, inconsistent: bool = False):
        self.key = key
        self.avoid = avoid
        self.encoding = encoding
        self.substitution = substitution
        self.inconsistent = inconsistent
        self._calls = 0
        self._pools: dict = {}
        self._memo: dict[str, str] = {}
        self._used: set[str] = set()

    # -- pools ---------------------------------------------------------
    def _pool(self, ch: str) -> list[str]:
        cat = unicodedata.category(ch)
        key = (uni.script(ch), cat)
        pool = self._pools.get(key)
        if pool is None:
            ranges = _RANGES.get(key)
            if ranges is None:
                raise ValueError(f"reference scrambler has no pool for {key} (U+{ord(ch):04X})")
            pool = []
            for lo, hi in ranges:
                for cp in range(lo, hi + 1):
                    c = chr(cp)
                    if unicodedata.category(c) != cat or uni.script(c) != key[0]:
                        continue
                    if self.encoding:
                        try:
                            c.encode(self.encoding)
                        except UnicodeEncodeError:
                            continue
                    pool.append(c)
            self._pools[key] = pool
        return pool

    def _stream(self, label: bytes):
        counter = 0
        while True:
            block = hmac.new(self.key, label + counter.to_bytes(4, "big"), hashlib.sha256).digest()
            for i in range(0, 32, 2):
                yield int.from_bytes(block[i:i + 2], "big")
            counter += 1

    # -- units ---------------------------------------------------------
    def unit(self, tok: str, kind: str) -> str:
        if self.substitution:
            return "".join(self._subst_char(c) for c in tok)
        if not self.inconsistent and tok in self._memo:
            return self._memo[tok]
        attempt = 0
        while True:
            label = tok.encode("utf-8", "surrogatepass") + b"\x00" + str(attempt).encode()
            if self.inconsistent:
                self._calls += 1
                label += b"\x00" + str(self._calls).encode()
            rnd = self._stream(label)
            out = []
            for i, ch in enumerate(tok):
                cls = uni.char_class(ch)
                if cls in "LP":
                    pool = self._pool(ch)
                    out.append(pool[next(rnd) % len(pool)])
                elif cls == "D":
                    zero = ord(ch) - unicodedata.digit(ch)
                    if i == 0 and len(tok) > 1:
                        # keep leading zero / non-zero so numbers stay well formed
                        out.append(ch if ch == chr(zero) else chr(zero + 1 + next(rnd) % 9))
                    else:
                        out.append(chr(zero + next(rnd) % 10))
                else:
                    out.append(ch)
            res = "".join(out)
            attempt += 1
            checkable = (kind == "word" and sum(uni.char_class(c) in "LP" for c in tok) >= 2) or \
                        (kind == "digits" and len(tok) >= 2)
            if checkable and attempt < 200:
                if res == tok:
                    continue
                if uni.tokens(res) & self.avoid:
                    continue
                if res in self._used and not self.inconsistent:
                    continue        # keep the mapping injective (F7: different sources stay different)
            break
        if not self.inconsistent:
            self._memo[tok] = res
            self._used.add(res)
        return res

    def _subst_char(self, ch: str) -> str:
        cls = uni.char_class(ch)
        if cls in "LP":
            pool = self._pool(ch)
            d = hmac.new(self.key, b"subst" + ch.encode("utf-8"), hashlib.sha256).digest()
            return pool[int.from_bytes(d[:4], "big") % len(pool)]
        if cls == "D":
            zero = ord(ch) - unicodedata.digit(ch)
            d = hmac.new(self.key, b"subst" + ch.encode("utf-8"), hashlib.sha256).digest()
            return chr(zero + d[0] % 10)
        return ch

    def text(self, s: str) -> str:
        out, last = [], 0
        for start, end, kind in uni.units(s):
            out.append(s[last:start])
            out.append(self.unit(s[start:end], kind))
            last = end
        out.append(s[last:])
        return "".join(out)
