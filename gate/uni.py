"""Unicode helpers shared by the tokenizer, the structure checks and the
reference scrambler.  Normative definitions live in contract/CONTRACT.md §1.7.
"""
from __future__ import annotations

import re
import unicodedata
from functools import lru_cache

# Digit runs shorter than this are not checked as tokens (see CONTRACT §1.7:
# short digit runs exhaust their value space on real spreadsheets).
MIN_DIGIT_RUN = 6
MIN_WORD = 3

_PAIR_SCRIPTS = {"CJK", "HIRAGANA", "KATAKANA", "HANGUL", "THAI", "LAO", "KHMER", "MYANMAR"}


@lru_cache(maxsize=None)
def script(ch: str) -> str:
    """First word of the Unicode character name: LATIN, CYRILLIC, CJK, ..."""
    try:
        return unicodedata.name(ch).split(" ", 1)[0]
    except ValueError:
        return "UNKNOWN"


@lru_cache(maxsize=None)
def char_class(ch: str) -> str:
    """L letter, P pair-script letter (CJK, Thai, ...), M mark, D digit, O other."""
    cat = unicodedata.category(ch)
    if cat[0] == "L":
        return "P" if script(ch) in _PAIR_SCRIPTS else "L"
    if cat[0] == "M":
        return "M"
    if cat == "Nd":
        return "D"
    return "O"


@lru_cache(maxsize=None)
def mask_char(ch: str) -> str:
    """What must stay equal at each position of a scrambled string: letters
    keep category and script, digits stay digits of the same block, and
    everything else is unchanged."""
    cat = unicodedata.category(ch)
    if cat[0] == "L":
        return f"<{cat}:{script(ch)}>"
    if cat == "Nd":
        return f"<Nd:{ord(ch) - unicodedata.digit(ch):X}>"
    return ch


def mask(text: str) -> tuple[str, ...]:
    return tuple(mask_char(c) for c in text)


def norm_token(tok: str) -> str:
    return unicodedata.normalize("NFC", tok).lower()


_ASCII_WORD = re.compile(r"[A-Za-z]{%d,}" % MIN_WORD)
_ASCII_DIGITS = re.compile(r"[0-9]{%d,}" % MIN_DIGIT_RUN)


def units(text: str):
    """Yield (start, end, kind) for each scramble unit: maximal runs of letters
    (with their combining marks) and maximal runs of digits."""
    i, n = 0, len(text)
    while i < n:
        c = char_class(text[i])
        if c in "LP":
            j = i + 1
            while j < n and char_class(text[j]) in "LPM":
                j += 1
            yield i, j, "word"
            i = j
        elif c == "D":
            j = i + 1
            while j < n and char_class(text[j]) == "D":
                j += 1
            yield i, j, "digits"
            i = j
        else:
            i += 1


_HEX_LETTERS = frozenset("abcdef")
MIN_HEX_WORD = 6


def _checkable(word: str) -> bool:
    """Words spelled only with a-f are indistinguishable from fragments of
    hex identifiers (rsids, GUIDs, hashes); they count from six letters up."""
    return len(word) >= MIN_HEX_WORD or not _HEX_LETTERS.issuperset(word)


def tokens(text: str) -> set[str]:
    """Checkable tokens of a string (CONTRACT §1.7)."""
    if text.isascii():
        out = {w for w in (m.group(0).lower() for m in _ASCII_WORD.finditer(text)) if _checkable(w)}
        out.update(m.group(0) for m in _ASCII_DIGITS.finditer(text))
        return out
    out: set[str] = set()
    for start, end, kind in units(text):
        run = text[start:end]
        if kind == "digits":
            if len(run) >= MIN_DIGIT_RUN:
                out.add(run)
            continue
        # split the word run into pair-script segments and other segments
        seg_start, seg_pair = 0, None
        segs = []
        for k, ch in enumerate(run):
            cls = char_class(ch)
            if cls == "M":
                continue
            is_pair = cls == "P"
            if seg_pair is None:
                seg_pair = is_pair
            elif is_pair != seg_pair:
                segs.append((run[seg_start:k], seg_pair))
                seg_start, seg_pair = k, is_pair
        segs.append((run[seg_start:], seg_pair))
        for seg, is_pair in segs:
            letters = [c for c in seg if char_class(c) != "M"]
            if is_pair:
                for a, b in zip(letters, letters[1:]):
                    out.add(a + b)
            elif len(letters) >= MIN_WORD and _checkable(norm_token(seg)):
                out.add(norm_token(seg))
    return out
