"""Test double: an "oracle sanitizer" for the gate's self-test.

Given one of the gate's own fixtures, it emits that fixture's ideal output
(the golden twin) and an honest report, or the expected refusal.  Run through
the real harness, it shows that a fully passing gate is reachable and that
D-01, D-02 and V-02 behave on good output.

It recognises fixtures by hash, which is exactly what a real sanitizer must
never do.  It is not a sanitizer and cannot process any other file.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
from pathlib import Path

STATUS = {0: "OK", 3: "UNSUPPORTED_TYPE", 4: "ENCRYPTED_OR_PROTECTED", 5: "CORRUPT_INPUT", 6: "POLICY_VIOLATION",
          8: "RESOURCE_LIMIT"}


def main() -> int:
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
    from gate import synth
    from gate.fixtures import build

    ap = argparse.ArgumentParser()
    ap.add_argument("--fixtures", required=True)
    ap.add_argument("--input", required=True)
    ap.add_argument("--output-dir", required=True)
    ap.add_argument("--report", required=True)
    ap.add_argument("--seed-file")
    args = ap.parse_args()

    manifest = build.load_manifest(Path(args.fixtures))
    src = Path(args.input)
    data = src.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    entry = next((f for f in manifest["fixtures"] if f["sha256"] == digest and Path(f["path"]).name == src.name), None)
    code = entry["expect_exit"][0] if entry else 3
    if code != 0:
        report = {"contract_version": "1.0", "tool": {"name": "gate-oracle", "version": "0"}, "status": STATUS[code],
                  "exit_code": code, "output": None,
                  "input": {"sha256": digest, "bytes": len(data), "detected_type": "unknown", "extension_mismatch": False}}
        Path(args.report).write_text(json.dumps(report), encoding="utf-8")
        return code
    salt = "" if args.seed_file else os.urandom(8).hex()        # no seed: a fresh key every run
    out = build.render_golden(build.spec_by_id(entry["id"]), manifest["seed"], salt=salt)
    name = "out" + src.suffix
    tmp = Path(os.environ.get("TMPDIR", args.output_dir)) / (name + ".part")
    tmp.write_bytes(out)
    os.replace(tmp, Path(args.output_dir) / name)
    report = synth.honest_report(data, out, src.name, name, seeded=bool(args.seed_file))
    Path(args.report).write_text(json.dumps(report), encoding="utf-8")
    return 0


if __name__ == "__main__":
    sys.exit(main())
