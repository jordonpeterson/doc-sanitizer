"""The gate tests itself.

A check that cannot fail proves nothing, and a canary that was never planted
gives a false pass.  This module shows, without any sanitizer:

  * every planted canary is findable in its fixture;
  * every check passes on an ideal output (the golden twin);
  * every leak check fails on an unchanged copy (the leaky sanitizer);
  * restoring any single canary site in an ideal output is caught, at that
    location (T4 mutation: "restore one original token");
  * the other T4 operators are caught by the check that owns them.
"""
from __future__ import annotations

import io
import json
import os
import shutil
import tempfile
import time
import zipfile
from pathlib import Path

from . import catalog, gatelogic, leak, render, synth
from .evaluate import Context, evaluate
from .fixtures import build
from .fixtures.binfmt import png_bytes, zip_bytes
from .runner import cleanup, detect_isolation, execute

ROOT = Path(__file__).resolve().parent.parent
FIXTURES = ROOT / "fixtures"


# --- helpers -----------------------------------------------------------------

def _same(a: bytes, b: bytes) -> bool:
    """Byte-equal, or zip archives with equal members and metadata (deflate
    output differs between zlib builds, so compressed bytes are not compared)."""
    if a == b:
        return True
    try:
        za, zb = zipfile.ZipFile(io.BytesIO(a)), zipfile.ZipFile(io.BytesIO(b))
    except zipfile.BadZipFile:
        return False
    ia, ib = za.infolist(), zb.infolist()
    meta = lambda infos: [(i.filename, i.date_time, i.comment, i.extra, i.compress_type) for i in infos]  # noqa: E731
    if meta(ia) != meta(ib) or za.comment != zb.comment:
        return False
    tail = lambda d: d[d.rfind(b"PK\x05\x06") + 22:]  # noqa: E731
    if tail(a) != tail(b):
        return False
    return all(_same(za.read(x), zb.read(y)) for x, y in zip(ia, ib))


def _rezip(data: bytes, drop: set = frozenset(), replace: dict | None = None, add: list | None = None) -> bytes:
    zf = zipfile.ZipFile(io.BytesIO(data))
    members = [(i.filename, (replace or {}).get(i.filename, zf.read(i))) for i in zf.infolist() if i.filename not in drop]
    return zip_bytes(members + (add or []))


def _blocking(findings):
    return [f for f in findings if f.severity in catalog.BLOCKING]


class Report:
    def __init__(self):
        self.failed = 0

    def section(self, title: str, problems: list[str], detail: str = ""):
        if problems:
            self.failed += 1
            print(f"FAIL  {title}: {len(problems)} problem(s)")
            for p in problems[:12]:
                print(f"        {p}")
            if len(problems) > 12:
                print(f"        ... {len(problems) - 12} more")
        else:
            print(f"ok    {title}" + (f" ({detail})" if detail else ""))


# --- committed fixture set -----------------------------------------------------

def build_committed() -> int:
    seed = build.PINNED_SEED
    allow = build.derive_allowlist(seed)
    collisions = build.content_collisions(seed, allow)
    if collisions:
        print("fixture content collides with structural vocabulary; change the wording:")
        for c in collisions[:20]:
            print("  " + c)
        return 1
    for sub in ("t1", "t3"):
        shutil.rmtree(FIXTURES / sub, ignore_errors=True)
    manifest = build.build_set(seed, FIXTURES)
    leak.ALLOWLIST_PATH.parent.mkdir(exist_ok=True)
    leak.ALLOWLIST_PATH.write_text(json.dumps(allow, indent=0, ensure_ascii=False) + "\n", encoding="utf-8")
    n = sum(len(f["canaries"]) for f in manifest["fixtures"])
    print(f"fixtures: {len(manifest['fixtures'])} files, {n} canaries; allowlist: {sum(map(len, allow.values()))} tokens")
    return 0


def _sync_problems() -> list[str]:
    seed = build.PINNED_SEED
    problems = []
    committed = build.load_manifest(FIXTURES)
    if committed.get("seed") != seed or committed.get("generator_version") != build.GENERATOR_VERSION:
        problems.append("manifest seed / generator version differs from the generator")
    by_id = {f["id"]: f for f in committed["fixtures"]}
    specs = build.all_specs()
    if set(by_id) != {s.id for s in specs}:
        problems.append(f"fixture ids differ: {sorted(set(by_id) ^ {s.id for s in specs})[:6]}")
    for spec in specs:
        entry = by_id.get(spec.id)
        if entry is None:
            continue
        data, canaries = build.render(spec, seed)
        path = FIXTURES / entry["path"]
        if not path.exists():
            problems.append(f"{spec.id}: file missing")
            continue
        on_disk = path.read_bytes()
        if not _same(on_disk, data):
            problems.append(f"{spec.id}: committed file differs from the generator output")
        import hashlib
        if hashlib.sha256(on_disk).hexdigest() != entry["sha256"]:
            problems.append(f"{spec.id}: manifest sha256 does not match the file")
        if entry["canaries"] != canaries:
            problems.append(f"{spec.id}: manifest canaries differ from the generator")
    extra = [str(p.relative_to(FIXTURES)) for p in FIXTURES.rglob("*") if p.is_file() and p.name != "manifest.json"
             and str(p.relative_to(FIXTURES)) not in {f["path"] for f in committed["fixtures"]}]
    if extra:
        problems.append(f"files not in the manifest: {extra[:5]}")
    allow = build.derive_allowlist(seed)
    if {k: sorted(v) for k, v in leak.load_allowlist().items()} != allow:
        problems.append("gate/allowlists/structural.json differs from the derived allowlist (run `make fixtures`)")
    return problems


def verify_committed() -> int:
    rep = Report()
    rep.section("committed fixtures match the generator", _sync_problems())
    return 1 if rep.failed else 0


# --- self-test ---------------------------------------------------------------------

def selftest(args) -> int:
    started = time.monotonic()
    rep = Report()
    pinned = not (args.fresh_seed or args.seed)
    seed = build.PINNED_SEED if pinned else (args.seed or os.urandom(8).hex())
    print(f"gate self-test, seed: {'pinned' if pinned else seed}")
    tmp = Path(tempfile.mkdtemp(prefix="gate-selftest-"))
    try:
        if pinned:
            rep.section("committed fixtures match the generator", _sync_problems())
            fixtures_dir, manifest = FIXTURES, build.load_manifest(FIXTURES)
        else:
            fixtures_dir = tmp / "fixtures"
            manifest = build.build_set(seed, fixtures_dir)
            derived = build.derive_allowlist(seed)
            committed = leak.load_allowlist()
            rep.section("structural allowlist does not depend on the seed",
                        [f"{k}: {sorted(set(derived[k]) - committed[k])[:8]}" for k in derived if set(derived[k]) - committed[k]])
        rep.section("fixture prose stays clear of structural vocabulary",
                    build.content_collisions(seed, {k: sorted(v) for k, v in leak.load_allowlist().items()}))
        ctx = Context(fixtures_dir)
        t1 = [fx for fx in manifest["fixtures"] if fx["tier"] == "T1"]
        t3 = [fx for fx in manifest["fixtures"] if fx["tier"] == "T3"]

        # 1. canaries are really there
        missing = []
        for fx in manifest["fixtures"]:
            _data, layers = ctx.original(fx)
            codec = build.CODECS[fx["encoding"]][0]
            hits = leak.Needles(fx["canaries"], (codec,) if codec else ()).scan(layers)
            missing += [f"{fx['id']}: {c['loc']}/{c['site']}" for c in fx["canaries"] if (c["loc"], c["site"]) not in hits]
        rep.section("every planted canary is found in its fixture", missing,
                    f"{sum(len(f['canaries']) for f in manifest['fixtures'])} canaries in {len(manifest['fixtures'])} fixtures")

        # 2. originals open in LibreOffice
        if render.soffice():
            docs = {fx["id"]: (Path(fx["path"]).suffix.lower(), ctx.original(fx)[0]) for fx in t1
                    if Path(fx["path"]).suffix.lower() in render.OFFICE_EXTS}
            opened = render.opens(docs) or {}
            rep.section("Office fixtures open in LibreOffice", [fid for fid, ok in opened.items() if not ok], f"{len(opened)} files")
        else:
            print("skip  Office fixtures open in LibreOffice (soffice not installed)")

        # 3. ideal outputs pass, unchanged copies fail
        golden_problems, leaky_problems, uncovered = [], [], set()
        for fx in t1:
            spec = build.spec_by_id(fx["id"])
            orig, _ = ctx.original(fx)
            gold = build.render_golden(spec, seed)
            for f in _blocking(evaluate(fx, synth.synthetic_run(fx, orig, gold), ctx)):
                golden_problems.append(f"{fx['id']}: {f.check} @ {f.location}: {f.message[:150]}")
            found = evaluate(fx, synth.synthetic_run(fx, orig, orig), ctx)
            hit = {f.location for f in found if f.check in ("L-02", "L-03")}
            want = {c["loc"] for c in fx["canaries"]}
            if want - hit:
                leaky_problems.append(f"{fx['id']}: no canary finding at {sorted(want - hit)}")
            if fx["canaries"] and not any(f.check == "L-01" for f in found):
                leaky_problems.append(f"{fx['id']}: L-01 did not fire")
            uncovered |= {loc for loc in fx["locations"]}
        rep.section("ideal outputs pass every check", golden_problems, f"{len(t1)} golden twins")
        rep.section("unchanged copies fail the leak checks at every canaried location", leaky_problems, f"{len(t1)} fixtures")
        t3_problems = []
        for fx in t3:
            orig, _ = ctx.original(fx)
            if not any(f.check == "K-05" for f in evaluate(fx, synth.synthetic_run(fx, orig, orig), ctx)):
                t3_problems.append(f"{fx['id']}: accepting it did not raise K-05")
        rep.section("accepting an adversarial input is caught (K-05)", t3_problems, f"{len(t3)} T3 fixtures")

        # 4. T4: restore one canary site at a time
        mutant_problems, n_mutants = [], 0
        for fx in t1:
            spec = build.spec_by_id(fx["id"])
            orig, _ = ctx.original(fx)
            sites = fx["canaries"]
            if args.quick or fx["id"].endswith(("/all.docx", "/all.xlsx", "/all.pptx", "/all.html")):
                sites = sites[::7]
            for c in sites:
                key = f"{c['loc']}/{c['site']}"
                mutant = build.render_golden(spec, seed, restore={key})
                found = evaluate(fx, synth.synthetic_run(fx, orig, mutant), ctx)
                locs = {f.location for f in found if f.check in ("L-02", "L-03")}
                n_mutants += 1
                if c["loc"] not in locs:
                    mutant_problems.append(f"{fx['id']}: restoring {key} was not caught")
                elif locs - {c["loc"]}:
                    mutant_problems.append(f"{fx['id']}: restoring {key} also flagged {sorted(locs - {c['loc']})}")
        rep.section("restoring any single canary site is caught at its location", mutant_problems, f"{n_mutants} mutants")

        # 5. T4: the other operators
        rep.section("the other mutation operators are caught", _operator_problems(ctx, manifest, seed))

        # 6. the harness itself, end to end, against the leaky reference
        rep.section("harness runs the leaky reference end to end", _harness_problems(ctx, manifest, fixtures_dir, tmp))

        rep.section("an oracle emitting ideal outputs passes the whole gate through the harness",
                    _oracle_problems(fixtures_dir, None if pinned else seed, tmp), f"{len(manifest['fixtures'])} fixtures")

        # 7. baseline rules, published test vectors
        rep.section("baseline may only shrink", _baseline_problems())
        rep.section("contract/tokenization-vectors.json matches the tokenizer", _vector_problems())
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    print(f"{'SELF-TEST FAILED' if rep.failed else 'SELF-TEST PASSED'} in {time.monotonic() - started:.0f}s")
    return 1 if rep.failed else 0


def _expect(problems: list, label: str, findings, check: str, location: str | None = None):
    if not any(f.check == check and (location is None or f.location == location) for f in findings):
        got = sorted({f"{f.check}@{f.location}" for f in findings})[:8]
        problems.append(f"{label}: expected {check}{'@' + location if location else ''}, got {got}")


def _operator_problems(ctx: Context, manifest: dict, seed: str) -> list[str]:
    P: list[str] = []
    by_id = {f["id"]: f for f in manifest["fixtures"]}

    def run(fid: str, out: bytes | None = None, report=None, **kw):
        fx, spec = by_id[fid], build.spec_by_id(fid)
        orig, _ = ctx.original(fx)
        output = out if out is not None else build.render_golden(spec, seed, **kw)
        rep = report(orig, output) if report else None
        return evaluate(fx, synth.synthetic_run(fx, orig, output, rep), ctx)

    def gold(fid: str) -> bytes:
        return build.render_golden(build.spec_by_id(fid), seed)

    # a string changes length
    for fid, site in [("txt/T01-words-numbers.txt", "T01/word"), ("docx/D01-body.docx", "D01/paragraph"),
                      ("xlsx/X01-shared-strings.xlsx", "X01/shared-string"), ("pptx/P01-slide-text.pptx", "P01/body-text"),
                      ("html/H01-text-nodes.html", "H01/paragraph")]:
        _expect(P, f"length change in {fid}", run(fid, lengthen={site}), "S-04")
    # scramble replaced by a per-character substitution
    for fid in ("txt/T01-words-numbers.txt", "docx/D01-body.docx", "pptx/P01-slide-text.pptx"):
        _expect(P, f"substitution cipher in {fid}", run(fid, substitution=True), "L-09")
    # mapping consistency broken
    for fid in ("txt/T01-words-numbers.txt", "docx/D01-body.docx"):
        _expect(P, f"inconsistent mapping in {fid}", run(fid, inconsistent=True), "D-03")
    # external link left on the original host
    _expect(P, "original host kept in docx hyperlink", run("docx/D11-hyperlinks.docx", restore={"D11/target.host"}), "L-05")
    _expect(P, "UNC path kept in xlsx external link", run("xlsx/X19-external-links.xlsx", restore={"X19/path.server"}), "L-05")
    # the report lies
    d01 = "docx/D01-body.docx"

    def lie(mutate):
        def make(orig, out):
            rep = synth.honest_report(orig, out, "D01-body.docx", "out.docx")
            mutate(rep)
            return rep
        return make

    _expect(P, "report with wrong output hash", run(d01, report=lie(lambda r: r["output"].update(sha256="0" * 64))), "K-03", "output-hash")
    _expect(P, "report omitting a part", run(d01, report=lie(lambda r: r["parts"].pop())), "K-03", "parts")
    _expect(P, "report with survivors but status OK",
            run(d01, report=lie(lambda r: r["self_leak_check"].update(survivors=3))), "K-03", "self-leak-check")
    _expect(P, "report failing its schema", run(d01, report=lie(lambda r: r.pop("tool"))), "K-02")
    _expect(P, "report naming a member the output lacks",
            run(d01, report=lie(lambda r: r["parts"][-1].update(path="word/ghost.xml"))), "L-04", "report-parts")
    # package surgery
    g = gold(d01)
    _expect(P, "part dropped", run(d01, out=_rezip(g, drop={"word/styles.xml"})), "S-01")
    _expect(P, "member added", run(d01, out=_rezip(g, add=[("word/extra.xml", b"<x/>")])), "L-04")
    _expect(P, "part made ill-formed", run(d01, out=_rezip(g, replace={"word/document.xml": b"<w:document"})), "V-03")
    zf = zipfile.ZipFile(io.BytesIO(g))
    doc = zf.read("word/document.xml")
    _expect(P, "paragraph dropped", run(d01, out=_rezip(g, replace={"word/document.xml": doc.replace(b"<w:tbl>", b"<w:p/><w:tbl>")})), "S-02")
    d08 = "docx/D08-alt-text-media.docx"
    g8 = gold(d08)
    media = [n for n in zipfile.ZipFile(io.BytesIO(g8)).namelist() if n.startswith("word/media/")][0]
    _expect(P, "image placeholder with other dimensions", run(d08, out=_rezip(g8, replace={media: png_bytes(10, 10)})), "S-08")
    # zip metadata and trailing bytes
    _expect(P, "zip comment kept", run("zip/Z02-comments.zip", restore={"Z02/archive-comment"}), "S-09", "Z02")
    _expect(P, "zip extra field kept", run("zip/Z03-extra-fields.zip", restore={"Z03/extra-field"}), "S-09", "Z03")
    _expect(P, "zip timestamps kept", run("zip/Z04-timestamps.zip", out=ctx.original(by_id["zip/Z04-timestamps.zip"])[0]), "S-09", "Z04")
    _expect(P, "trailing data copied", run("zip/Z13-trailing-data.zip", restore={"Z13/trailing-data"}), "S-09", "Z13")
    # encoding
    bom = "txt/T02-utf8-bom.txt"
    _expect(P, "BOM dropped", run(bom, out=gold(bom)[3:]), "V-05")
    crlf = "txt/T05-crlf.txt"
    _expect(P, "line endings rewritten", run(crlf, out=gold(crlf).replace(b"\r\n", b"\n")), "V-05")
    bad = "txt/T04-invalid-utf8.txt"
    _expect(P, "invalid bytes repaired", run(bad, out=gold(bad).replace(b"\xff", b"?")), "S-04")
    return P


def _harness_problems(ctx: Context, manifest: dict, fixtures_dir: Path, tmp: Path) -> list[str]:
    P: list[str] = []
    by_id = {f["id"]: f for f in manifest["fixtures"]}
    prefix, _label = detect_isolation("auto")
    leaky = [str(ROOT / "reference" / "leaky" / "sanitize")]
    for fid, must, must_not in [
        ("txt/T01-words-numbers.txt", {"L-02", "L-01"}, {"K-01", "K-02", "K-03", "K-04", "K-05"}),
        ("docx/D01-body.docx", {"L-02", "L-01"}, {"K-01", "K-02", "K-03", "K-04", "K-05"}),
        ("zip/Z02-comments.zip", {"L-02", "S-09"}, {"K-01", "K-02", "K-03", "K-04", "K-05"}),
        ("t3/zip-unsafe-dotdot.zip", {"K-05"}, {"K-02", "K-04"}),
    ]:
        fx = by_id[fid]
        run = execute(leaky, fid, fixtures_dir / fx["path"], tmp / "runs" / fid.replace("/", "__"), isolation=prefix)
        found = {f.check for f in evaluate(fx, run, ctx)}
        if run.exit_code != 0:
            P.append(f"{fid}: leaky reference exited {run.exit_code}: {run.stderr[-200:]!r}")
        if must - found:
            P.append(f"{fid}: expected {sorted(must - found)} to fire through the harness")
        if must_not & found:
            P.append(f"{fid}: unexpected {sorted(must_not & found)}")
        cleanup(run)
    return P


def _baseline_problems() -> list[str]:
    P = []
    old = [{"check": "*", "fixture": "a", "location": "*"}, {"check": "L-02", "fixture": "b", "location": "D01"}]
    if gatelogic.growth(old, [{"check": "L-02", "fixture": "a", "location": "D05"}]):
        P.append("narrowing a wildcard was treated as growth")
    if not gatelogic.growth(old, [{"check": "L-02", "fixture": "b", "location": "D02"}]):
        P.append("a new specific entry was not treated as growth")
    if not gatelogic.growth(old, [{"check": "*", "fixture": "b", "location": "*"}]):
        P.append("widening to a wildcard was not treated as growth")
    keys = {("L-02", "a", "D05"), ("L-02", "b", "D01")}
    if len(gatelogic.shrink(old, keys, {"a": False, "b": True}, {"a", "b"})) != 2:
        P.append("a fixture without output lost its wildcard")
    narrowed = gatelogic.shrink(old, keys, {"a": True, "b": True}, {"a", "b"})
    if {(e["check"], e["fixture"], e["location"]) for e in narrowed} != keys:
        P.append("a fixture with output was not narrowed to its failures")
    if gatelogic.shrink(old, set(), {"a": True, "b": True}, {"a", "b"}):
        P.append("passing fixtures kept baseline entries")
    return P


def _vector_problems() -> list[str]:
    from . import uni
    data = json.loads((ROOT / "contract" / "tokenization-vectors.json").read_text(encoding="utf-8"))
    P = []
    if (data["min_word"], data["min_digit_run"], data["min_hex_word"]) != (uni.MIN_WORD, uni.MIN_DIGIT_RUN, uni.MIN_HEX_WORD):
        P.append("thresholds differ")
    for v in data["vectors"]:
        t = v["text"]
        if sorted(uni.tokens(t)) != v["tokens"]:
            P.append(f"tokens differ for {t!r}")
        if [[t[s:e], k] for s, e, k in uni.units(t)] != v["units"]:
            P.append(f"units differ for {t!r}")
        if list(uni.mask(t)) != v["mask"]:
            P.append(f"mask differs for {t!r}")
    return P


def _oracle_problems(fixtures_dir: Path, seed: str | None, tmp: Path) -> list[str]:
    """Full gate run (harness, D-01, D-02, V-02, gate decision) against the oracle, with an empty baseline."""
    import argparse
    import contextlib
    import sys

    from .rungate import run_gate
    empty = tmp / "empty-baseline.json"
    empty.write_text('{"version": 1, "entries": []}', encoding="utf-8")
    summary = tmp / "oracle-run.json"
    opts = argparse.Namespace(
        sanitizer=[sys.executable, str(ROOT / "gate" / "oracle.py"), "--fixtures", str(fixtures_dir)],
        fixture=None, format=None, tier=None, check=None, fresh_seed=False, seed=None, fixtures_dir=fixtures_dir,
        baseline=str(empty), shrink_baseline=False, isolation="auto", require_tools=False, no_render=False,
        no_determinism=False, timeout=None, jobs=None, keep=False, json=str(summary), max_failures=40, verbose=False)
    buf = io.StringIO()
    with contextlib.redirect_stdout(buf):
        code = run_gate(opts)
    data = json.loads(summary.read_text(encoding="utf-8"))
    P = [f"{f['check']} {f['fixture']} @ {f['location']}: {f['message'][:160]}" for f in data["new_failures"]]
    if code != 0 and not P:
        P.append(f"gate exited {code}")
    if len(data["passing"]) != data["fixtures"]:
        P.append(f"only {len(data['passing'])} of {data['fixtures']} fixtures pass")
    dirty = [f"{fmt} {loc} is {status}" for fmt, row in data["scoreboard"].items() for loc, status in row.items()
             if status not in ("clean", "----")]
    return P + dirty[:10]
