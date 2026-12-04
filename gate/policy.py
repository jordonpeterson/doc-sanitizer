"""Gate policy: what a sanitizer may remove, regenerate, or point at.

These lists are the gate's, not the sanitizer's.  A report that claims a
removal or a host outside them does not make it acceptable.
"""
from __future__ import annotations

from fnmatch import fnmatchcase

PLACEHOLDER_HOST = "example.invalid"

# OPC parts a sanitizer may drop outright (CONTRACT section 1.8).
REMOVABLE_PARTS = [
    "*/vbaProject.bin", "*/vbaProjectSignature.bin", "*/vbaData.xml",
    "*/printerSettings/*", "docProps/thumbnail.*", "xl/calcChain.xml",
    "customXml/*",
]

# Parts whose structure may change because they are rewritten wholesale or
# must follow removals.  Leak checks still apply to them.
REGENERABLE_PARTS = ["docProps/*", "[[]Content_Types].xml", "*.rels"]

# Hosts that are vocabulary, not destinations: XML namespaces and schema IDs.
STRUCTURAL_HOSTS = {
    "schemas.openxmlformats.org", "schemas.microsoft.com", "www.w3.org", "purl.org", "purl.oclc.org",
    "schema.org", "ns.adobe.com", "www.iec.ch",
}

ZIP_EPOCH = (1980, 1, 1, 0, 0, 0)


def removable(part: str) -> bool:
    return any(fnmatchcase(part, pat) for pat in REMOVABLE_PARTS)


def regenerable(part: str) -> bool:
    return any(fnmatchcase(part, pat) for pat in REGENERABLE_PARTS)
