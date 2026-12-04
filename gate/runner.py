"""Harness: run the sanitizer on one input inside a scratch directory.

Isolation here is deliberately modest: a network-less namespace when the
host allows it, a scrubbed environment, a timeout, an output-size cap and
an audit of the scratch directory.  A container with no network is the
stronger option (design doc section 2); see docs/pipeline-backlog.md.
"""
from __future__ import annotations

import hashlib
import json
import os
import shutil
import signal
import stat
import subprocess
import time
from dataclasses import dataclass, field
from pathlib import Path

GATE_SEED = hashlib.sha256(b"doc-sanitizer gate seed 1").digest()
MAX_OUTPUT_BYTES = 2 * 1024 ** 3
LOG_CAP = 256 * 1024


@dataclass
class Run:
    fixture_id: str
    input_name: str
    workdir: Path
    exit_code: int | None = None
    timed_out: bool = False
    launch_error: str | None = None
    duration: float = 0.0
    stdout: bytes = b""
    stderr: bytes = b""
    out_listing: list = field(default_factory=list)
    output_name: str | None = None
    output: bytes | None = None
    report_raw: bytes | None = None
    report: dict | None = None
    report_error: str | None = None
    input_changed: bool = False
    stray: list = field(default_factory=list)
    seeded: bool = True


def detect_isolation(mode: str = "auto") -> tuple[list[str], str]:
    """Return (command prefix, label).  mode: auto | none | netns."""
    if mode == "none":
        return [], "none"
    candidates = []
    if os.geteuid() == 0:
        candidates.append(["unshare", "--net", "--"])
    candidates.append(["unshare", "--user", f"--map-user={os.getuid()}", f"--map-group={os.getgid()}", "--net", "--"])
    for prefix in candidates:
        try:
            if subprocess.run(prefix + ["true"], capture_output=True, timeout=10).returncode == 0:
                return prefix, "netns"
        except (OSError, subprocess.SubprocessError):
            continue
    if mode == "netns":
        raise SystemExit("gate: --isolation netns requested but `unshare --net` is not permitted here")
    return [], "none"


def _limit_prefix() -> list[str]:
    """Cap output size and disable core dumps where util-linux prlimit exists."""
    if shutil.which("prlimit"):
        return ["prlimit", f"--fsize={MAX_OUTPUT_BYTES}", "--core=0", "--"]
    return []


def _listing(root: Path) -> list[str]:
    out = []
    for p in sorted(root.rglob("*")):
        out.append(str(p.relative_to(root)) + ("/" if p.is_dir() else ""))
    return out


def execute(command: list[str], fixture_id: str, source: Path, workdir: Path, *, seed: bytes | None = GATE_SEED,
            timeout: float = 60.0, isolation: list[str] | None = None) -> Run:
    """Run `command --input ... --output-dir ... --report ... [--seed-file ...]`."""
    if workdir.exists():
        _force_rmtree(workdir)
    for sub in ("in", "out", "tmp", "home", "cwd"):
        (workdir / sub).mkdir(parents=True)
    target = workdir / "in" / source.name
    shutil.copyfile(source, target)
    before = hashlib.sha256(target.read_bytes()).hexdigest()
    os.chmod(target, 0o444)
    os.chmod(workdir / "in", 0o555)
    report_path = workdir / "report.json"
    args = [str(Path(command[0]).resolve()) if os.sep in command[0] else command[0], *command[1:],
            "--input", str(target), "--output-dir", str(workdir / "out"), "--report", str(report_path)]
    if seed is not None:
        (workdir / "seed.bin").write_bytes(seed)
        args += ["--seed-file", str(workdir / "seed.bin")]
    env = {"PATH": os.environ.get("PATH", "/usr/bin:/bin"), "HOME": str(workdir / "home"), "TMPDIR": str(workdir / "tmp"),
           "LANG": "C.UTF-8", "LC_ALL": "C.UTF-8", "TZ": "UTC"}
    if os.environ.get("JAVA_HOME"):
        env["JAVA_HOME"] = os.environ["JAVA_HOME"]
    run = Run(fixture_id, source.name, workdir, seeded=seed is not None)
    start = time.monotonic()
    try:
        proc = subprocess.Popen((isolation or []) + _limit_prefix() + args, cwd=workdir / "cwd", env=env,
                                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                start_new_session=True)
        try:
            out, err = proc.communicate(timeout=timeout)
        except subprocess.TimeoutExpired:
            run.timed_out = True
            try:
                os.killpg(proc.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            out, err = proc.communicate()
        run.exit_code = proc.returncode
        run.stdout, run.stderr = out[:LOG_CAP], err[:LOG_CAP]
    except OSError as e:
        run.launch_error = f"{type(e).__name__}: {e}"
    run.duration = time.monotonic() - start

    os.chmod(workdir / "in", 0o755)
    run.input_changed = (_listing(workdir / "in") != [source.name]
                         or hashlib.sha256(target.read_bytes()).hexdigest() != before)
    run.stray = [f"cwd/{p}" for p in _listing(workdir / "cwd")] + [f"home/{p}" for p in _listing(workdir / "home")]
    known = {"in", "out", "tmp", "home", "cwd", "report.json", "seed.bin"}
    run.stray += [p.name for p in workdir.iterdir() if p.name not in known]
    run.out_listing = _listing(workdir / "out")
    files = [p for p in (workdir / "out").iterdir() if p.is_file() and not p.is_symlink()]
    if len(files) == 1 and len(run.out_listing) == 1:
        run.output_name = files[0].name
        run.output = files[0].read_bytes()
    if report_path.is_file():
        run.report_raw = report_path.read_bytes()
        try:
            run.report = json.loads(run.report_raw.decode("utf-8"))
            if not isinstance(run.report, dict):
                run.report, run.report_error = None, "report is not a JSON object"
        except (UnicodeDecodeError, json.JSONDecodeError) as e:
            run.report_error = f"report is not valid UTF-8 JSON: {e}"
    return run


def _force_rmtree(path: Path):
    for root, dirs, _files in os.walk(path):
        for d in dirs:
            try:
                os.chmod(os.path.join(root, d), stat.S_IRWXU)
            except OSError:
                pass
    shutil.rmtree(path, ignore_errors=True)


def cleanup(run: Run):
    _force_rmtree(run.workdir)
