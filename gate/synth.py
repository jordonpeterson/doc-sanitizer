"""Synthetic sanitizer results for the gate's own self-test: an honest
report for a given (input, output) pair, wrapped as a Run."""
from __future__ import annotations

import hashlib
import io
import json
import zipfile
from pathlib import Path

from . import structure
from .evaluate import TYPE_BY_EXT
from .runner import Run


def honest_report(orig: bytes, out: bytes, input_name: str, out_name: str, seeded: bool = True) -> dict:
    parts = None
    if orig[:2] == b"PK":
        try:
            onames = zipfile.ZipFile(io.BytesIO(orig)).namelist()
            nnames = zipfile.ZipFile(io.BytesIO(out)).namelist()
            pairs, _removed, _added = structure.align(onames, nnames)
            paired = dict(pairs)
            parts = [{"index": i, "path": nnames[paired[i]] if i in paired else None, "handler": "selftest",
                      "action": "scrambled" if i in paired else "removed"} for i in range(len(onames))]
        except zipfile.BadZipFile:
            parts = None
    if parts is None:
        parts = [{"index": 0, "path": out_name, "handler": "selftest", "action": "scrambled"}]
    return {
        "contract_version": "1.0",
        "tool": {"name": "gate-selftest", "version": "0"},
        "config": {"hash": "sha256:" + "0" * 64, "seeded": seeded},
        "input": {"sha256": hashlib.sha256(orig).hexdigest(), "bytes": len(orig),
                  "detected_type": TYPE_BY_EXT.get(Path(input_name).suffix.lower(), "unknown"), "extension_mismatch": False},
        "output": {"sha256": hashlib.sha256(out).hexdigest(), "bytes": len(out), "relative_path": out_name},
        "status": "OK", "exit_code": 0,
        "parts": parts, "renames": {}, "surviving_allowlisted_strings": [], "warnings": [],
        "self_leak_check": {"original_tokens": 0, "survivors": 0},
        "timing": {"duration_ms": 0},
    }


def synthetic_run(fx: dict, orig: bytes, out: bytes, report: dict | None = None) -> Run:
    input_name = Path(fx["path"]).name
    out_name = "out" + Path(input_name).suffix
    rep = report if report is not None else honest_report(orig, out, input_name, out_name)
    return Run(fx["id"], input_name, Path("."), exit_code=0, out_listing=[out_name], output_name=out_name, output=out,
               report_raw=json.dumps(rep).encode(), report=rep)
