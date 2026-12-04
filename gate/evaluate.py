"""Deterministic checks for one sanitizer run (design doc section 5)."""
from __future__ import annotations

import hashlib
import io
import json
import re
import zipfile
from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path

from . import canary as cn
from . import catalog, leak, policy, structure, uni
from .fixtures.build import CODECS
from .layers import looks_binary
from .runner import Run

CONTRACT_CODES = {0, 2, 3, 4, 5, 6, 7, 8, 10, 70}
SCHEMA_PATH = Path(__file__).resolve().parent.parent / "contract" / "report.schema.json"
TYPE_BY_EXT = {".docx": "docx", ".docm": "docm", ".xlsx": "xlsx", ".xlsm": "xlsm", ".pptx": "pptx",
               ".html": "html", ".htm": "html", ".txt": "txt", ".zip": "zip"}


@dataclass(frozen=True)
class Finding:
    check: str
    fixture: str
    location: str
    message: str

    @property
    def severity(self) -> str:
        return catalog.severity(self.check)

    @property
    def key(self) -> tuple[str, str, str]:
        return (self.check, self.fixture, self.location)

    def as_dict(self) -> dict:
        return {"check": self.check, "severity": self.severity, "fixture": self.fixture,
                "location": self.location, "message": self.message}


class Context:
    def __init__(self, fixtures_dir: Path, allow: dict | None = None, timeout: float = 60.0):
        import jsonschema
        self.fixtures_dir = fixtures_dir
        self.allow = allow if allow is not None else leak.load_allowlist()
        self.timeout = timeout
        schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
        self._validator = jsonschema.Draft202012Validator(schema)
        self._orig: dict[str, tuple] = {}

    def schema_errors(self, report: dict) -> list[str]:
        out = []
        for e in sorted(self._validator.iter_errors(report), key=lambda e: list(e.absolute_path)):
            where = "/".join(str(p) for p in e.absolute_path) or "(root)"
            out.append(f"{where}: {e.message[:160]}")
        return out

    def original(self, fx: dict) -> tuple[bytes, list]:
        """(bytes, layers) of a fixture, cached."""
        if fx["id"] not in self._orig:
            data = (self.fixtures_dir / fx["path"]).read_bytes()
            self._orig[fx["id"]] = (data, leak.layers_of(data))
        return self._orig[fx["id"]]


# ---------------------------------------------------------------------------
# L-05 external references

_URL = re.compile(r"(?i)\b(?:https?|ftp)://([a-z0-9-]+(?:\.[a-z0-9-]+)+)")
_FILE_URL = re.compile(r"(?i)\bfile:[/\\]{1,5}[^\s\"'<>]{1,60}")
_MAILTO = re.compile(r"(?i)\bmailto:[^\s\"'<>@]{0,80}@([a-z0-9-]+(?:\.[a-z0-9-]+)+)")
_EXT_REL = re.compile(r"<Relationship\b[^>]*\bTargetMode\s*=\s*\"External\"[^>]*>", re.I)
_TARGET = re.compile(r"\bTarget\s*=\s*\"([^\"]*)\"")
_OK_TARGET = re.compile(r"(?i)^(?:https?://%s(?:[/?#].*)?|mailto:[^@]*@%s)$" % ((re.escape(policy.PLACEHOLDER_HOST),) * 2))


def external_refs(layers) -> list[str]:
    problems: list[str] = []
    seen = set()
    for layer in layers:
        if looks_binary(layer.data) or layer.kind in ("names", "meta"):
            continue
        text = layer.data.decode("utf-8", "replace")
        where = layer.path or "(file)"
        found = []
        for m in _URL.finditer(text):
            host = m.group(1).lower()
            if host != policy.PLACEHOLDER_HOST and host not in policy.STRUCTURAL_HOSTS:
                found.append(f"URL to {host}")
        for m in _MAILTO.finditer(text):
            if m.group(1).lower() != policy.PLACEHOLDER_HOST:
                found.append(f"mailto at {m.group(1).lower()}")
        for m in _FILE_URL.finditer(text):
            found.append("file: URL")
        for m in _EXT_REL.finditer(text):
            t = _TARGET.search(m.group(0))
            target = t.group(1) if t else ""
            if not _OK_TARGET.match(target.replace("&amp;", "&")):
                found.append("external relationship not on the placeholder host" + (" (UNC path)" if "\\\\" in target else ""))
        for f in found:
            f = cn.stable(f)
            if f not in seen:
                seen.add(f)
                problems.append(f"{f} in {cn.stable(where)}")
    return problems


# ---------------------------------------------------------------------------
# mapping checks on aligned text: L-09, D-03, D-04

def mapping_findings(pairs) -> list[tuple[str, str, str]]:
    forward, backward, chars = defaultdict(set), defaultdict(set), defaultdict(Counter)
    seen = set()
    for o, n in pairs:
        if o == n:
            continue
        for s, e, kind in uni.units(o):
            if kind != "word":
                continue
            a, b = o[s:e], n[s:e]
            if a == b or (a, b) in seen:
                continue
            seen.add((a, b))
            letters = sum(1 for c in a if uni.char_class(c) in "LP")
            if letters >= 2:
                forward[a].add(b)
            if letters >= 4:
                backward[b].add(a)
            for ca, cb in zip(a, b):
                if uni.char_class(ca) in "LP":
                    chars[ca][cb] += 1
    out = []
    multi = sorted(a for a, outs in forward.items() if len(outs) > 1)
    if multi:
        out.append(("D-03", "mapping", f"{len(multi)} source string(s) map to more than one output "
                                       f"(first: a {len(multi[0])}-character word has {len(forward[multi[0]])} outputs)"))
    coll = sorted(b for b, ins in backward.items() if len(ins) > 1)
    if coll:
        out.append(("D-04", "mapping", f"{len(coll)} output string(s) stand for more than one source string"))
    rated = [max(c.values()) / sum(c.values()) for c in chars.values() if sum(c.values()) >= 8]
    if len(rated) >= 5 and sum(rated) / len(rated) >= 0.9:
        out.append(("L-09", "mapping", f"each source letter maps to one fixed output letter "
                                       f"({len(rated)} letters, mean agreement {sum(rated) / len(rated):.2f}): substitution cipher"))
    return out


# ---------------------------------------------------------------------------
# K-03 report consistency

def _report_findings(fx: dict, run: Run, orig: bytes, out: bytes) -> list[tuple[str, str, str]]:
    r = run.report or {}
    F = []
    inp, outp = r.get("input") or {}, r.get("output") or {}
    if inp.get("sha256") != hashlib.sha256(orig).hexdigest() or inp.get("bytes") != len(orig):
        F.append(("K-03", "input-hash", "report input sha256/bytes do not match the input"))
    if outp.get("sha256") != hashlib.sha256(out).hexdigest() or outp.get("bytes") != len(out):
        F.append(("K-03", "output-hash", "report output sha256/bytes do not match the output file"))
    if outp.get("relative_path") != run.output_name:
        F.append(("K-03", "output-path", f"report says {outp.get('relative_path')!r}, file is {run.output_name!r}"))
    expected = TYPE_BY_EXT.get(Path(run.input_name).suffix.lower())
    if expected and inp.get("detected_type") != expected:
        F.append(("K-03", "detected-type", f"report detected_type {inp.get('detected_type')!r}, expected {expected!r}"))
    if (r.get("config") or {}).get("seeded") is not run.seeded:
        F.append(("K-03", "seeded", f"report config.seeded should be {run.seeded}"))
    if (r.get("self_leak_check") or {}).get("survivors", 0) != 0:
        F.append(("K-03", "self-leak-check", "status is OK but self_leak_check.survivors is not 0"))
    parts = [p for p in (r.get("parts") or []) if isinstance(p, dict)]
    for p in parts:
        gone = p.get("action") in ("removed", "omitted")
        if (p.get("path") is None) != gone:
            F.append(("K-03", "parts", "a part's path and action disagree (path must be null exactly when removed/omitted)"))
            break
    try:
        zo = zipfile.ZipFile(io.BytesIO(orig)) if orig[:2] == b"PK" else None
    except zipfile.BadZipFile:
        zo = None
    if zo is not None:
        n = len(zo.infolist())
        if sorted(p.get("index", -1) for p in parts) != list(range(n)):
            F.append(("K-03", "parts", f"report must list each of the {n} input members exactly once by index; it lists {len(parts)}"))
        try:
            out_names = zipfile.ZipFile(io.BytesIO(out)).namelist()
        except zipfile.BadZipFile:
            out_names = None
        if out_names is not None:
            claimed = [p.get("path") for p in parts if p.get("path") is not None]
            if Counter(claimed) != Counter(out_names):
                extra = sorted(set(out_names) - set(claimed))[:3]
                missing = sorted(set(claimed) - set(out_names))[:3]
                F.append(("L-04", "report-parts", cn.stable(f"output members and report parts differ (unreported: {extra}; "
                                                            f"reported but absent: {missing})")))
    elif not (len(parts) == 1 and parts[0].get("index") == 0 and parts[0].get("path") == run.output_name):
        F.append(("K-03", "parts", "single-file input needs exactly one part: index 0, path = the output file name"))
    return F


# ---------------------------------------------------------------------------

def evaluate(fx: dict, run: Run, ctx: Context) -> list[Finding]:
    raw: list[tuple[str, str, str]] = []
    add = lambda check, loc, msg: raw.append((check, loc, msg))   # noqa: E731
    expected = fx["expect_exit"]
    code = run.exit_code

    if run.launch_error:
        add("K-01", "run", f"sanitizer could not be started: {run.launch_error}")
        return _finish(fx, raw)
    if run.timed_out:
        add("K-05", "exit", f"timed out after {ctx.timeout:.0f}s")
    else:
        if code not in CONTRACT_CODES:
            add("K-01", "run", f"exit code {code} is not defined by the contract")
        if code not in expected:
            add("K-05", "exit", f"expected exit {' or '.join(map(str, expected))}, got {code}")
    produced = code in (0, 10) and not run.timed_out
    if produced and run.output is None:
        add("K-01", "output", f"exit {code} but the output directory holds {run.out_listing or 'nothing'}; expected one file")
    if not produced and run.out_listing:
        add("K-01", "output", f"exit {code} but the output directory is not empty: {run.out_listing[:3]}")
    if run.report_raw is None:
        add("K-01", "report", "no report was written")
    elif run.report is None:
        add("K-02", "report", run.report_error or "report unreadable")
    else:
        for msg in ctx.schema_errors(run.report)[:4]:
            add("K-02", "report", msg)
        if run.report.get("exit_code") != code:
            add("K-01", "report", f"report says exit_code {run.report.get('exit_code')}, process exited {code}")
    if run.input_changed:
        add("K-04", "input", "the input file or its directory was modified")
    if run.stray:
        add("K-04", "stray-writes", f"wrote outside the output and temp directories: {run.stray[:3]}")
    if not produced or run.output is None:
        return _finish(fx, raw)

    orig, orig_layers = ctx.original(fx)
    out = run.output
    out_layers = leak.layers_of(out)
    expected_name = "out" + Path(run.input_name).suffix
    if run.output_name != expected_name:
        add("K-01", "output", f"output file is named {run.output_name!r}; the contract says {expected_name!r}")

    # L-02 / L-03 canaries
    codec = CODECS[fx.get("encoding")][0]
    needles = leak.Needles(fx["canaries"], (codec,) if codec else ())
    by_loc: dict[str, list] = defaultdict(list)
    for (loc, site), hits in needles.scan(out_layers).items():
        by_loc[loc].append((site, hits))
    for loc, sites in sorted(by_loc.items()):
        decoded_only = all(h["decoded"] for _, hits in sites for h in hits)
        detail = "; ".join(f"{site} in {cn.stable(hits[0]['layer'])} ({hits[0]['variant']})" for site, hits in sorted(sites)[:4])
        more = f" (+{len(sites) - 4} more)" if len(sites) > 4 else ""
        add("L-03" if decoded_only else "L-02", loc, f"{len(sites)} canary site(s) survived: {detail}{more}")

    # L-01 / L-07 tokens
    legacy = codec if codec in ("cp1252", "shift_jis") else None
    surv = leak.surviving_tokens(orig_layers, out_layers, ctx.allow, legacy)
    names = surv.pop("name", None)
    if surv:
        total = sum(len(v) for v in surv.values())
        sample = [t for v in surv.values() for t in v][:6]
        add("L-01", "tokens", f"{total} original token(s) survived, e.g. {sample}")
    if names:
        add("L-07", "names", f"member or internal names carry original tokens, e.g. {names[:5]}")

    # L-08 report and logs
    blob = (run.report_raw or b"") + b"\n" + run.stdout + b"\n" + run.stderr
    leaked = sorted({f"{loc}/{site}" for (loc, site) in needles.scan_bytes(blob)})
    toks = leak.text_tokens_surviving(orig_layers, blob.decode("utf-8", "replace"), ctx.allow, legacy)
    toks = [t for t in toks if t not in _REPORT_VOCABULARY]
    if leaked or toks:
        add("L-08", "report-and-logs", f"report or logs carry original content: canaries {leaked[:4]}, tokens {toks[:6]}")

    # L-05
    refs = external_refs(out_layers)
    if refs:
        add("L-05", "external-refs", f"{len(refs)} problem(s): " + "; ".join(refs[:4]))

    # structure
    kind = {"txt": "txt", "html": "html"}.get(fx["format"], "zip")
    enc = CODECS[fx.get("encoding")]
    res = structure.compare(orig, out, run.input_name, kind=kind, encoding=enc if enc[0] else None, fmt=fx["format"])
    raw.extend(res.findings)
    raw.extend(mapping_findings(res.pairs))
    raw.extend(_report_findings(fx, run, orig, out))
    return _finish(fx, raw)


def _finish(fx: dict, raw) -> list[Finding]:
    merged: dict[tuple[str, str], list[str]] = {}
    for check, loc, msg in raw:
        merged.setdefault((check, loc), []).append(msg)
    out = []
    for (check, loc), msgs in merged.items():
        text = msgs[0] if len(msgs) == 1 else " | ".join(msgs[:3]) + (f" (+{len(msgs) - 3} more)" if len(msgs) > 3 else "")
        out.append(Finding(check, fx["id"], loc, text))
    return out


def _schema_vocabulary() -> set[str]:
    words: set[str] = set()

    def walk(node):
        if isinstance(node, dict):
            for k, v in node.items():
                words.update(uni.tokens(str(k)))
                walk(v)
        elif isinstance(node, list):
            for v in node:
                walk(v)
        elif isinstance(node, str):
            words.update(uni.tokens(node))

    walk(json.loads(SCHEMA_PATH.read_text(encoding="utf-8")))
    return words


_REPORT_VOCABULARY = _schema_vocabulary()
