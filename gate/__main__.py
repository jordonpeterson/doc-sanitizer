"""Command line: python3 -m gate <command>."""
from __future__ import annotations

import argparse
import sys
from pathlib import Path

from . import gatelogic

ROOT = Path(__file__).resolve().parent.parent


def _run_parser(sub):
    p = sub.add_parser("run", help="run the sanitizer over the fixtures and apply the gate")
    p.add_argument("--sanitizer", nargs="+", metavar="CMD", help="command to test instead of gate.toml's")
    p.add_argument("--fixture", action="append", help="fixture id or prefix, e.g. docx/D05 (repeatable)")
    p.add_argument("--format", action="append", help="txt | html | docx | xlsx | pptx | zip | t3 (repeatable)")
    p.add_argument("--tier", action="append", choices=["T1", "T3"])
    p.add_argument("--check", action="append", help="only report this check id, e.g. L-02 (repeatable)")
    p.add_argument("--fresh-seed", action="store_true", help="regenerate fixtures with a random seed (anti-overfitting)")
    p.add_argument("--seed", help="regenerate fixtures with this seed")
    p.add_argument("--baseline", help="baseline file (default baseline.json)")
    p.add_argument("--shrink-baseline", action="store_true", help="after a clean full run, drop baseline entries that now pass")
    p.add_argument("--isolation", choices=["auto", "none", "netns"], default="auto")
    p.add_argument("--require-tools", action="store_true", help="fail unless network isolation and LibreOffice are available")
    p.add_argument("--no-render", action="store_true", help="skip V-02 (LibreOffice)")
    p.add_argument("--no-determinism", action="store_true", help="skip D-01 / D-02 (halves the run time)")
    p.add_argument("--timeout", type=float, help="seconds per document")
    p.add_argument("--jobs", type=int)
    p.add_argument("--keep", action="store_true", help="keep run directories under .gate/runs/")
    p.add_argument("--json", help="write the machine-readable summary here (default .gate/last-run.json)")
    p.add_argument("--max-failures", type=int, default=40)
    p.add_argument("-v", "--verbose", action="store_true", help="also list failures covered by the baseline")


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="python3 -m gate", description="doc-sanitizer development-mode test pipeline")
    sub = ap.add_subparsers(dest="cmd", required=True)
    _run_parser(sub)
    st = sub.add_parser("selftest", help="prove the checks pass on ideal outputs and fail on every injected defect")
    st.add_argument("--fresh-seed", action="store_true")
    st.add_argument("--seed")
    st.add_argument("--quick", action="store_true", help="sample the mutants instead of running all of them")
    fx = sub.add_parser("fixtures", help="build or verify the committed fixture set")
    fx.add_argument("action", choices=["build", "verify"])
    bl = sub.add_parser("baseline", help="baseline maintenance")
    bl.add_argument("action", choices=["init", "check"])
    bl.add_argument("--old", help="check: previous baseline file")
    bl.add_argument("--new", help="check: proposed baseline file (default baseline.json)")
    sub.add_parser("catalog", help="print hiding places and checks")
    args = ap.parse_args(argv)

    if args.cmd == "run":
        from .rungate import run_gate
        return run_gate(args)
    if args.cmd == "selftest":
        from .selftest import selftest
        return selftest(args)
    if args.cmd == "fixtures":
        from .selftest import build_committed, verify_committed
        return build_committed() if args.action == "build" else verify_committed()
    if args.cmd == "baseline":
        from .fixtures import build
        path = ROOT / "baseline.json"
        if args.action == "init":
            entries = gatelogic.initial_baseline(build.load_manifest(ROOT / "fixtures"))
            gatelogic.save_baseline(path, entries)
            print(f"baseline.json: {len(entries)} wildcard entries (every fixture pending)")
            return 0
        if not args.old:
            ap.error("baseline check needs --old")
        old = gatelogic.load_baseline(Path(args.old))
        new = gatelogic.load_baseline(Path(args.new) if args.new else path)
        grown = gatelogic.growth(old, new)
        if grown:
            print(f"baseline grew by {len(grown)} entr(ies); it may only shrink:")
            for e in grown[:20]:
                print(f"  + {e['check']}  {e['fixture']}  @ {e['location']}")
            return 1
        print(f"baseline ok: {len(old)} -> {len(new)} entries, nothing added")
        return 0
    if args.cmd == "catalog":
        from . import catalog
        for fmt, places in catalog.HIDING_PLACES.items():
            print(fmt)
            for loc, title in places.items():
                print(f"  {loc}  {title}")
        print("checks")
        for cid, (sev, title) in catalog.CHECKS.items():
            print(f"  {cid} [{sev}]  {title}")
        return 0
    return 2


if __name__ == "__main__":
    sys.exit(main())
