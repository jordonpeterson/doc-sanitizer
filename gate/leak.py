"""Raw-byte leak search primitives: canary scan and token survival."""
from __future__ import annotations

import json
import re
from pathlib import Path

from . import canary as cn
from . import uni
from .layers import Layer, extract_strings, is_zip_container, looks_binary, walk

KINDS = ("text", "attr", "name", "raw")
ALLOWLIST_PATH = Path(__file__).parent / "allowlists" / "structural.json"


def layers_of(data: bytes) -> list[Layer]:
    return list(walk(data))


BINARY_MIN_TOKEN = 6
_BLOB_RUN = re.compile(r"[A-Za-z0-9+/=_-]{40,}")


def _blank_blobs(text: str) -> str:
    """Drop base64-looking runs before tokenising.  Encoded bytes spell short
    words by accident on both sides; what they encode is walked as its own
    layer, and canaries are matched against the encoded form directly."""
    def repl(m):
        run = m.group(0)
        n = len(run)
        upper = sum(c.isupper() for c in run)
        lower = sum(c.islower() for c in run)
        digit = sum(c.isdigit() for c in run)
        return " " if upper * 100 >= 15 * n and lower * 100 >= 15 * n and digit * 100 >= 4 * n else run
    return _BLOB_RUN.sub(repl, text) if len(text) >= 40 else text


def _skip_for_tokens(layer: Layer) -> bool:
    # A zip container's raw bytes are compressed noise plus member names; its
    # members and names are separate layers.  Decoded base64 / zlib that is
    # not text carries nothing checkable either.
    if layer.kind in ("raw", "member") and "|" not in layer.path and is_zip_container(layer.data):
        return True
    if "|notags" in layer.path:
        return True     # tag stripping glues neighbouring nodes into words nobody wrote; it serves the canary search only
    if "|b64@" in layer.path or "|zlib@" in layer.path:
        if looks_binary(layer.data):
            return True
        try:
            layer.data.decode("utf-8")
        except UnicodeDecodeError:
            return True                 # decoded noise, not text
    return False


def token_sets(layers: list[Layer], codec: str | None = None) -> dict[str, set[str]]:
    out = {k: set() for k in KINDS}
    for layer in layers:
        if _skip_for_tokens(layer):
            continue
        binary = codec is None and looks_binary(layer.data)
        for kind, text in extract_strings(layer, codec):
            toks = uni.tokens(_blank_blobs(text))
            if binary:      # random bytes spell short words by accident; keep only long ones
                toks = {t for t in toks if len(t) >= BINARY_MIN_TOKEN}
            out[kind] |= toks
    return out


def all_tokens(sets: dict[str, set[str]]) -> set[str]:
    out: set[str] = set()
    for s in sets.values():
        out |= s
    return out


def load_allowlist(path: Path = ALLOWLIST_PATH) -> dict[str, set[str]]:
    if not path.exists():
        return {k: set() for k in KINDS}
    raw = json.loads(path.read_text(encoding="utf-8"))
    return {k: set(raw.get(k, [])) for k in KINDS}


def surviving_tokens(orig_layers, out_layers, allow, codec: str | None = None) -> dict[str, list[str]]:
    """Original tokens found in the output, per kind, minus that kind's allowlist."""
    orig = all_tokens(token_sets(orig_layers, codec))
    out = token_sets(out_layers, codec)
    return {k: sorted((out[k] & orig) - allow.get(k, set())) for k in KINDS if (out[k] & orig) - allow.get(k, set())}


def text_tokens_surviving(orig_layers, text: str, allow, codec: str | None = None) -> list[str]:
    """Original tokens appearing in free text (report, logs)."""
    orig = all_tokens(token_sets(orig_layers, codec))
    permitted = set()
    for s in allow.values():
        permitted |= s
    return sorted((uni.tokens(_blank_blobs(text)) & orig) - permitted)


class Needles:
    """Compiled byte patterns for a fixture's canaries."""

    def __init__(self, canaries: list[dict], extra_encodings: tuple[str, ...] = ()):
        self.items = []
        for c in canaries:
            pats = cn.needles(c["value"], extra_encodings)
            self.items.append((c, [(name, pat.lower() if ci else pat, ci) for name, pat, ci in pats]))

    def scan(self, layers: list[Layer]) -> dict[tuple[str, str], list[dict]]:
        """{(loc, site): [{layer, variant, depth}]} for every canary found."""
        hits: dict[tuple[str, str], list[dict]] = {}
        for layer in layers:
            data = layer.data
            lower = data.lower()
            for c, pats in self.items:
                for name, pat, ci in pats:
                    if pat in (lower if ci else data):
                        hits.setdefault((c["loc"], c["site"]), []).append(
                            {"layer": layer.path or "(file bytes)", "variant": name, "depth": layer.depth,
                             "decoded": "|" in layer.path or layer.depth > 1})
                        break
        return hits

    def scan_bytes(self, data: bytes) -> dict[tuple[str, str], list[dict]]:
        return self.scan([Layer("", "raw", 0, data)])
