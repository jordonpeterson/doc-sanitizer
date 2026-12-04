from __future__ import annotations

from dataclasses import dataclass, field
from typing import Callable


@dataclass
class Spec:
    id: str                       # "txt/T01-words.txt": also the path under fixtures/
    fmt: str                      # txt | html | docx | xlsx | pptx | zip | other
    render: Callable              # render(bank) -> bytes
    tier: str = "T1"
    expect_exit: tuple = (0,)
    encoding: str | None = None   # txt / html: the encoding the bytes are in
    note: str = ""
    locations: tuple = field(default_factory=tuple)  # filled from the canaries planted
