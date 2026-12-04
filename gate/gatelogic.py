"""Gate decision, baseline handling and the scoreboard (design doc section 7)."""
from __future__ import annotations

import json
from pathlib import Path

from . import catalog

BASELINE_VERSION = 1
LEAK_CHECKS = {"L-01", "L-02", "L-03", "L-05", "L-07", "L-08", "S-09"}


# --- baseline ---------------------------------------------------------------

def load_baseline(path: Path) -> list[dict]:
    if not path.exists():
        return []
    text = path.read_text(encoding="utf-8").strip()
    return json.loads(text).get("entries", []) if text else []


def save_baseline(path: Path, entries: list[dict]):
    entries = sorted({(e["check"], e["fixture"], e["location"]) for e in entries}, key=lambda k: (k[1], k[0], k[2]))
    body = {"version": BASELINE_VERSION,
            "comment": "Known failures. May only shrink. '*' covers every check/location of a fixture that has no output yet.",
            "entries": [{"check": c, "fixture": f, "location": loc} for c, f, loc in entries]}
    path.write_text(json.dumps(body, indent=1) + "\n", encoding="utf-8")


def _covers(entry: dict, key: tuple[str, str, str]) -> bool:
    return all(entry[field] in ("*", value) for field, value in zip(("check", "fixture", "location"), key))


def covered(key: tuple[str, str, str], entries: list[dict]) -> bool:
    return any(_covers(e, key) for e in entries)


def initial_baseline(manifest: dict) -> list[dict]:
    return [{"check": "*", "fixture": fx["id"], "location": "*"} for fx in manifest["fixtures"]]


def growth(old: list[dict], new: list[dict]) -> list[dict]:
    """Entries of `new` that `old` does not cover: the baseline grew."""
    return [e for e in new if not covered((e["check"], e["fixture"], e["location"]), old)
            and not any(o == e for o in old)]


def shrink(entries: list[dict], blocking_keys: set, has_output: dict[str, bool], ran: set[str]) -> list[dict]:
    """Baseline after a full run: drop what passes, and replace a fixture's
    wildcard with its specific failures once the fixture produces output."""
    out = []
    for e in entries:
        fx = e["fixture"]
        if fx not in ran:
            out.append(e)
            continue
        if e["check"] == "*" or e["location"] == "*":
            if not has_output.get(fx, False):
                if any(_covers(e, k) for k in blocking_keys):
                    out.append(e)
                continue
            out.extend({"check": c, "fixture": f, "location": loc} for c, f, loc in blocking_keys if _covers(e, (c, f, loc)))
        elif (e["check"], fx, e["location"]) in blocking_keys:
            out.append(e)
    return out


# --- decision ----------------------------------------------------------------

def decide(findings: list, baseline: list[dict], ran: set[str]) -> dict:
    blocking = [f for f in findings if f.severity in catalog.BLOCKING]
    minor = [f for f in findings if f.severity not in catalog.BLOCKING]
    new = [f for f in blocking if not covered(f.key, baseline)]
    known = [f for f in blocking if covered(f.key, baseline)]
    keys = {f.key for f in blocking}
    stale = [e for e in baseline if e["fixture"] in ran and not any(_covers(e, k) for k in keys)]
    return {"result": "FAIL" if new else "PASS", "new": new, "known": known, "warnings": minor, "stale_baseline": stale}


# --- scoreboard ----------------------------------------------------------------

def scoreboard(manifest: dict, has_output: dict[str, bool], findings: list, ran: set[str]) -> dict:
    """{format: {location: status}} with status in clean | LEAK | none | ---- | skip."""
    by_fixture: dict[str, list] = {}
    for f in findings:
        by_fixture.setdefault(f.fixture, []).append(f)
    board = {}
    for fmt, places in catalog.HIDING_PLACES.items():
        row = {}
        for loc in places:
            fixtures = [fx for fx in manifest["fixtures"] if loc in fx.get("locations", [])
                        and (fx["format"] == fmt or (fmt == "html" and loc == "H16"))]
            if not fixtures:
                row[loc] = "----"
                continue
            in_run = [fx for fx in fixtures if fx["id"] in ran]
            if not in_run:
                row[loc] = "skip"
                continue
            states = []
            for fx in in_run:
                if fx["tier"] != "T1":      # adversarial input: "clean" means refused with the right exit code
                    bad = any(f.severity in catalog.BLOCKING for f in by_fixture.get(fx["id"], []))
                    states.append("none" if bad else "clean")
                    continue
                if not has_output.get(fx["id"], False):
                    states.append("none")
                    continue
                fs = by_fixture.get(fx["id"], [])
                dedicated = len([p for p in fx["locations"] if p in places]) == 1
                leaked = any(f.check in ("L-02", "L-03", "S-09", "V-03") and f.location == loc for f in fs) or \
                    (dedicated and any(f.check in LEAK_CHECKS for f in fs))
                states.append("LEAK" if leaked else "clean")
            row[loc] = "LEAK" if "LEAK" in states else ("none" if "none" in states else "clean")
        board[fmt] = row
    return board


def format_scoreboard(board: dict) -> str:
    lines = ["SCOREBOARD   clean = canaries gone (or bad input refused correctly) · LEAK = something survived · "
             "none = not handled yet · ---- = no fixture yet"]
    for fmt, row in board.items():
        cells = [f"{loc} {status}" for loc, status in row.items() if status != "skip"]
        if not any(status not in ("skip", "----") for status in row.values()):
            continue        # nothing of this format was in the run
        counted = [s for s in row.values() if s not in ("----", "skip")]
        clean = sum(1 for s in counted if s == "clean")
        lines.append(f"  {fmt:<5}{clean:>3}/{len(counted)} clean, {sum(1 for s in row.values() if s == '----')} without a fixture")
        for i in range(0, len(cells), 7):
            lines.append("        " + "   ".join(f"{c:<10}" for c in cells[i:i + 7]).rstrip())
    return "\n".join(lines)
