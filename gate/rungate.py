"""Run the sanitizer over the fixtures and apply the gate."""
from __future__ import annotations

import concurrent.futures
import json
import os
import secrets
import shutil
import sys
import time
import tomllib
from pathlib import Path

from . import catalog, gatelogic, render
from .evaluate import Context, Finding, evaluate
from .fixtures import build
from .runner import Run, cleanup, detect_isolation, execute

ROOT = Path(__file__).resolve().parent.parent
STATE = ROOT / ".gate"


def load_config() -> dict:
    with open(ROOT / "gate.toml", "rb") as fh:
        cfg = tomllib.load(fh)["sanitizer"]
    return {"command": cfg["command"], "build": cfg.get("build"), "timeout": float(cfg.get("timeout_seconds", 60))}


def _strip_timing(report: dict | None):
    if not isinstance(report, dict):
        return report
    return {k: v for k, v in report.items() if k != "timing"}


def _slug(fixture_id: str) -> str:
    return fixture_id.replace("/", "__")


def run_gate(opts) -> int:
    cfg = load_config()
    command = opts.sanitizer or cfg["command"]
    command = [str((ROOT / command[0]).resolve()) if not os.path.isabs(command[0]) and "/" in command[0] else command[0],
               *command[1:]]
    state = Path(opts.json).parent if getattr(opts, "fixtures_dir", None) and opts.json else STATE
    timeout = opts.timeout or cfg["timeout"]

    # --- fixtures ------------------------------------------------------------
    if getattr(opts, "fixtures_dir", None):
        fixtures_dir = Path(opts.fixtures_dir)
        manifest = build.load_manifest(fixtures_dir)
        seed_note = f"fixtures from {fixtures_dir}"
    elif opts.fresh_seed or opts.seed:
        seed = opts.seed or secrets.token_hex(8)
        fixtures_dir = STATE / "fresh" / seed
        if fixtures_dir.exists():
            shutil.rmtree(fixtures_dir)
        manifest = build.build_set(seed, fixtures_dir)
        seed_note = f"fresh seed {seed} (reproduce with --seed {seed})"
    else:
        fixtures_dir = ROOT / "fixtures"
        manifest = build.load_manifest(fixtures_dir)
        seed_note = "pinned seed (committed fixtures)"
    def wanted(fx: dict) -> bool:
        by_id = any(fx["id"] == f or fx["id"].startswith(f) for f in opts.fixture or [])
        by_format = fx["id"].split("/")[0] in (opts.format or []) or (fx["tier"] == "T1" and fx["format"] in (opts.format or []))
        return (by_id or by_format or not (opts.fixture or opts.format)) and (not opts.tier or fx["tier"] in opts.tier)

    selected = [fx for fx in manifest["fixtures"] if wanted(fx)]
    if not selected:
        print("gate: no fixture matches the filters", file=sys.stderr)
        return 2
    partial = bool(opts.fixture or opts.format or opts.tier or opts.check)

    # --- environment -----------------------------------------------------------
    prefix, isolation = detect_isolation(opts.isolation)
    have_soffice = render.soffice() is not None
    if opts.require_tools and (isolation != "netns" or not have_soffice):
        print(f"gate: --require-tools: network isolation is '{isolation}', LibreOffice {'found' if have_soffice else 'missing'}",
              file=sys.stderr)
        return 2
    exists = shutil.which(command[0]) is not None or Path(command[0]).is_file()
    ctx = Context(fixtures_dir, timeout=timeout)
    runs_dir = state / "runs"
    if runs_dir.exists():
        shutil.rmtree(runs_dir, ignore_errors=True)

    # --- run + per-document checks ----------------------------------------------
    def one(fx: dict):
        source = fixtures_dir / fx["path"]
        work = runs_dir / _slug(fx["id"])
        if not exists:
            run = Run(fx["id"], source.name, work, launch_error=f"{command[0]} does not exist (sanitizer not built yet)")
            return fx, run, evaluate(fx, run, ctx)
        run = execute(command, fx["id"], source, work / "a", timeout=timeout, isolation=prefix)
        findings = evaluate(fx, run, ctx)
        if fx["tier"] == "T1" and run.output is not None and not opts.no_determinism:
            again = execute(command, fx["id"], source, work / "b", timeout=timeout, isolation=prefix)
            if again.output != run.output:
                findings.append(Finding("D-01", fx["id"], "output", "two runs with the same seed gave different output bytes"))
            elif _strip_timing(again.report) != _strip_timing(run.report):
                findings.append(Finding("D-01", fx["id"], "report", "two runs with the same seed gave different reports (timing excluded)"))
            if not opts.keep:
                cleanup(again)
        if not opts.keep:
            cleanup(run)
        return fx, run, findings

    started = time.monotonic()
    with concurrent.futures.ThreadPoolExecutor(max_workers=opts.jobs or min(8, (os.cpu_count() or 2))) as pool:
        results = list(pool.map(one, selected))
    findings: list[Finding] = [f for _, _, fs in results for f in fs]
    runs = {fx["id"]: run for fx, run, _ in results}
    has_output = {fid: run.output is not None for fid, run in runs.items()}

    # --- D-02: unseeded runs differ (one representative document per format) -----
    if exists and not opts.no_determinism:
        seen_formats = set()
        for fx, run, _ in results:
            if fx["tier"] != "T1" or fx["format"] in seen_formats or run.output is None or len(fx["canaries"]) < 2:
                continue
            seen_formats.add(fx["format"])
            source = fixtures_dir / fx["path"]
            a = execute(command, fx["id"], source, runs_dir / _slug(fx["id"]) / "u1", seed=None, timeout=timeout, isolation=prefix)
            b = execute(command, fx["id"], source, runs_dir / _slug(fx["id"]) / "u2", seed=None, timeout=timeout, isolation=prefix)
            if a.output is None or b.output is None:
                findings.append(Finding("D-02", fx["id"], "unseeded", f"unseeded run failed (exit {a.exit_code} / {b.exit_code})"))
            elif a.output == b.output:
                findings.append(Finding("D-02", fx["id"], "unseeded", "two runs without a seed gave identical output: the key is not fresh"))
            if not opts.keep:
                cleanup(a), cleanup(b)

    # --- V-02: LibreOffice opens the outputs --------------------------------------
    render_note = "LibreOffice not installed: V-02 skipped"
    if have_soffice and not opts.no_render:
        docs = {fid: (Path(run.input_name).suffix.lower(), run.output) for fid, run in runs.items()
                if run.output is not None and Path(run.input_name).suffix.lower() in render.OFFICE_EXTS}
        opened = render.opens(docs) or {}
        for fid, ok in opened.items():
            if not ok:
                findings.append(Finding("V-02", fid, "render", "LibreOffice could not open the output and convert it to PDF"))
        render_note = f"LibreOffice opened {sum(opened.values())}/{len(opened)} Office outputs"
    elif opts.no_render:
        render_note = "V-02 skipped (--no-render)"

    if opts.check:
        findings = [f for f in findings if f.check in opts.check]

    # --- gate ------------------------------------------------------------------------
    ran = {fx["id"] for fx in selected}
    baseline_path = Path(opts.baseline) if opts.baseline else ROOT / "baseline.json"
    baseline = gatelogic.load_baseline(baseline_path)
    decision = gatelogic.decide(findings, baseline, ran)
    board = gatelogic.scoreboard(manifest, has_output, findings, ran)
    elapsed = time.monotonic() - started

    if opts.shrink_baseline:
        if partial or opts.fresh_seed or opts.seed:
            print("gate: the baseline can only be updated from a full run on the committed fixtures", file=sys.stderr)
            return 2
        if decision["new"]:
            print(f"gate: {len(decision['new'])} failure(s) are outside the baseline; fix them first. Baseline unchanged.", file=sys.stderr)
        else:
            keys = {f.key for f in findings if f.severity in catalog.BLOCKING}
            new_entries = gatelogic.shrink(baseline, keys, has_output, ran)
            gatelogic.save_baseline(baseline_path, new_entries)
            print(f"baseline: {len(baseline)} -> {len(new_entries)} entries")
            baseline = new_entries
            decision = gatelogic.decide(findings, baseline, ran)

    # --- output ------------------------------------------------------------------------
    t1 = sum(1 for fx in selected if fx["tier"] == "T1")
    produced = sum(1 for v in has_output.values() if v)
    passing = sorted(fid for fid in ran if not any(f.fixture == fid and f.severity in catalog.BLOCKING for f in findings))
    out = [
        "doc-sanitizer gate",
        f"  sanitizer  {' '.join(command)}" + ("" if exists else "   (NOT BUILT: nothing was exercised)"),
        f"  fixtures   {len(selected)} ({t1} T1 canary, {len(selected) - t1} T3 adversarial), {seed_note}",
        f"  isolation  {'no network (unshare)' if isolation == 'netns' else 'NONE: network isolation unavailable on this host'}",
        f"  render     {render_note}",
        f"  time       {elapsed:.0f}s" + ("   PARTIAL RUN (filters active)" if partial else ""),
        "",
        f"RESULT: {decision['result']}   {len(passing)}/{len(selected)} fixtures fully passing, "
        f"{produced} produced output, {len(decision['new'])} new failure(s), {len(decision['known'])} known (baseline)",
    ]
    if decision["new"]:
        out += ["", "NEW FAILURES (not in baseline.json; these fail the gate)"]
        limit = opts.max_failures
        for f in sorted(decision["new"], key=lambda f: (f.fixture, f.check, f.location))[:limit]:
            out.append(f"  [{f.severity}] {f.check}  {f.fixture}  @ {f.location}")
            out.append(f"        {f.message[:400]}")
            out.append(f"        {catalog.CHECKS[f.check][1]}")
            out.append(f"        repro: python3 -m gate run --fixture {f.fixture} --keep")
        if len(decision["new"]) > limit:
            out.append(f"  ... {len(decision['new']) - limit} more (see .gate/last-run.json or raise --max-failures)")
    if decision["warnings"]:
        out += ["", f"WARNINGS (minor checks, do not fail the gate): {len(decision['warnings'])}"]
    if decision["stale_baseline"] and not partial:
        fixtures_ready = sorted({e["fixture"] for e in decision["stale_baseline"]})
        out += ["", f"BASELINE: {len(decision['stale_baseline'])} entr(ies) in {len(fixtures_ready)} fixture(s) now pass. "
                    "Lock them in with `make baseline-shrink`.",
                "  " + ", ".join(fixtures_ready[:12]) + (" ..." if len(fixtures_ready) > 12 else "")]
    if opts.verbose and decision["known"]:
        out += ["", "KNOWN FAILURES (covered by the baseline)"]
        for f in sorted(decision["known"], key=lambda f: (f.fixture, f.check, f.location)):
            out.append(f"  [{f.severity}] {f.check}  {f.fixture}  @ {f.location}: {f.message[:200]}")
    out += ["", gatelogic.format_scoreboard(board)]
    print("\n".join(out))

    STATE.mkdir(exist_ok=True)
    summary = {
        "result": decision["result"], "partial": partial, "sanitizer_built": exists, "isolation": isolation,
        "fixtures": len(selected), "passing": passing,
        "new_failures": [f.as_dict() for f in decision["new"]],
        "known_failures": [f.as_dict() for f in decision["known"]],
        "warnings": [f.as_dict() for f in decision["warnings"]],
        "baseline_entries_now_passing": decision["stale_baseline"],
        "scoreboard": board,
        "runs": {fid: {"exit_code": r.exit_code, "timed_out": r.timed_out, "produced_output": r.output is not None,
                       "duration_s": round(r.duration, 2), "launch_error": r.launch_error,
                       "stderr_tail": r.stderr[-600:].decode("utf-8", "replace")} for fid, r in runs.items()},
    }
    target = Path(opts.json) if opts.json else STATE / "last-run.json"
    target.write_text(json.dumps(summary, indent=1) + "\n", encoding="utf-8")
    return 0 if decision["result"] == "PASS" else 1
