"""Build the fixture set: originals, golden twins, mutants, manifest, allowlist."""
from __future__ import annotations

import hashlib
import hmac
import json
import warnings
from functools import lru_cache
from pathlib import Path

from .. import leak, uni
from ..scramble import Scrambler
from . import adversarial, docx, html, pptx, txt, xlsx, zips
from .bank import Bank
from .spec import Spec

PINNED_SEED = "doc-sanitizer-fixtures-v1"
GENERATOR_VERSION = 1

# spec.encoding -> (python codec, BOM bytes)
CODECS = {
    None: (None, b""),
    "utf-8": ("utf-8", b""),
    "utf-8-sig": ("utf-8", b"\xef\xbb\xbf"),
    "utf-16-le-bom": ("utf-16-le", b"\xff\xfe"),
    "utf-16-be-bom": ("utf-16-be", b"\xfe\xff"),
    "utf-16-le": ("utf-16-le", b""),
    "cp1252": ("cp1252", b""),
    "shift_jis": ("shift_jis", b""),
}
_LEGACY = {"cp1252", "shift_jis"}


def all_specs() -> list[Spec]:
    return txt.SPECS + html.SPECS + docx.SPECS + xlsx.SPECS + pptx.SPECS + zips.SPECS + adversarial.SPECS


def spec_by_id(fid: str) -> Spec:
    for s in all_specs():
        if s.id == fid:
            return s
    raise KeyError(fid)


def _pool_codec(spec: Spec):
    codec = CODECS[spec.encoding][0]
    return codec if codec in _LEGACY else None


@lru_cache(maxsize=None)
def _orig(fid: str, seed: str):
    spec = spec_by_id(fid)
    bank = Bank(seed.encode(), spec.id, encoding=_pool_codec(spec))
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        data = spec.render(bank)
    return data, bank.canaries, bank.content


@lru_cache(maxsize=None)
def _avoid(fid: str, seed: str) -> frozenset:
    data, _, _ = _orig(fid, seed)
    return frozenset(leak.all_tokens(leak.token_sets(leak.layers_of(data), _pool_codec(spec_by_id(fid)))))


def render(spec: Spec, seed: str) -> tuple[bytes, list[dict]]:
    data, canaries, _ = _orig(spec.id, seed)
    return data, canaries


def render_golden(spec: Spec, seed: str, *, restore=frozenset(), lengthen=frozenset(),
                  substitution: bool = False, inconsistent: bool = False, salt: str = "") -> bytes:
    """The ideal sanitized twin, optionally with one injected defect.  `salt`
    stands in for a fresh run key."""
    key = hmac.new(seed.encode(), b"golden\x1f" + spec.id.encode() + salt.encode(), hashlib.sha256).digest()
    scr = Scrambler(key, avoid=_avoid(spec.id, seed), encoding=_pool_codec(spec),
                    substitution=substitution, inconsistent=inconsistent)
    bank = Bank(seed.encode(), spec.id, mode="golden", scrambler=scr, restore=frozenset(restore),
                lengthen=frozenset(lengthen), encoding=_pool_codec(spec))
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        return spec.render(bank)


def fixture_path(spec: Spec) -> str:
    return spec.id if spec.tier != "T1" else "t1/" + spec.id


def manifest_entry(spec: Spec, data: bytes, canaries: list[dict]) -> dict:
    return {
        "id": spec.id,
        "path": fixture_path(spec),
        "tier": spec.tier,
        "format": spec.fmt,
        "sha256": hashlib.sha256(data).hexdigest(),
        "bytes": len(data),
        "expect_exit": list(spec.expect_exit),
        "encoding": spec.encoding,
        "note": spec.note,
        "locations": sorted({c["loc"] for c in canaries} | set(spec.locations)) if spec.tier == "T1" else sorted(spec.locations),
        "canaries": canaries,
    }


def derive_allowlist(seed: str) -> dict[str, list[str]]:
    """Structural tokens: those present in both a fixture and its golden twin.
    Templates are identical and all content is scrambled away from every
    original token, so the intersection is the template's own vocabulary."""
    allow = {k: set() for k in leak.KINDS}
    for spec in all_specs():
        if spec.tier != "T1":
            continue
        data, _ = render(spec, seed)
        codec = _pool_codec(spec)
        orig = leak.token_sets(leak.layers_of(data), codec)
        gold = leak.token_sets(leak.layers_of(render_golden(spec, seed)), codec)
        for k in leak.KINDS:
            allow[k] |= orig[k] & gold[k]
    return {k: sorted(v) for k, v in allow.items()}


def content_collisions(seed: str, allow: dict[str, list[str]]) -> list[str]:
    """Planted content whose tokens are allowlisted would go unchecked."""
    permitted = set()
    for v in allow.values():
        permitted |= set(v)
    problems = []
    for spec in all_specs():
        if spec.tier != "T1":
            continue
        _, canaries, content = _orig(spec.id, seed)
        for value in content:      # canaries are found by byte search; prose is found only as tokens
            hit = (uni.tokens(value) & permitted) - {"https", "http"}
            if hit:
                problems.append(f"{spec.id}: {sorted(hit)} from {value[:40]!r}")
    return problems


def build_set(seed: str, out_dir: Path) -> dict:
    """Write every fixture under out_dir and return the manifest."""
    entries = []
    for spec in all_specs():
        data, canaries = render(spec, seed)
        path = out_dir / fixture_path(spec)
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        entries.append(manifest_entry(spec, data, canaries))
    manifest = {"generator_version": GENERATOR_VERSION, "seed": seed, "fixtures": entries}
    (out_dir / "manifest.json").write_text(json.dumps(manifest, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    return manifest


def load_manifest(fixtures_dir: Path) -> dict:
    return json.loads((fixtures_dir / "manifest.json").read_text(encoding="utf-8"))
