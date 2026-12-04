"""V-02: LibreOffice opens each Office output and converts it to PDF."""
from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from pathlib import Path

OFFICE_EXTS = {".docx", ".docm", ".xlsx", ".xlsm", ".pptx"}


def soffice() -> str | None:
    return shutil.which("soffice") or shutil.which("libreoffice")


def _convert(binary: str, files: list[Path], outdir: Path, profile: Path, timeout: float) -> None:
    env = {"PATH": os.environ.get("PATH", ""), "HOME": str(profile)}
    try:
        subprocess.run([binary, "--headless", "--norestore", f"-env:UserInstallation=file://{profile}",
                        "--convert-to", "pdf", "--outdir", str(outdir), *map(str, files)],
                       env=env, capture_output=True, timeout=timeout, stdin=subprocess.DEVNULL)
    except (subprocess.SubprocessError, OSError):
        pass


def opens(documents: dict[str, tuple[str, bytes]], timeout: float = 300.0) -> dict[str, bool] | None:
    """documents: {key: (extension, bytes)}.  Returns {key: converted?}, or
    None when LibreOffice is not installed."""
    binary = soffice()
    if binary is None:
        return None
    if not documents:
        return {}
    with tempfile.TemporaryDirectory(prefix="gate-render-") as tmp:
        root = Path(tmp)
        src, out, profile = root / "in", root / "out", root / "profile"
        for d in (src, out, profile):
            d.mkdir()
        paths = {}
        for i, (key, (ext, data)) in enumerate(documents.items()):
            p = src / f"doc{i:04d}{ext}"
            p.write_bytes(data)
            paths[key] = p
        _convert(binary, list(paths.values()), out, profile, timeout)
        result = {}
        for key, p in paths.items():
            pdf = out / (p.stem + ".pdf")
            if not (pdf.exists() and pdf.stat().st_size > 0):
                _convert(binary, [p], out, profile, 90.0)      # isolate a file that broke the batch
            result[key] = pdf.exists() and pdf.stat().st_size > 0
        return result
