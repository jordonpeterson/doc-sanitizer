# 013: `t3/corrupt-invalid-xml.docx` is a broken zip, so it does not test invalid XML

**Fixture and check:** `t3/corrupt-invalid-xml.docx`, K-05 (expects exit 5).

**Observed.** `gate/fixtures/adversarial.py` `_invalid_xml` builds a stored docx and then replaces `</w:body></w:document>` with `</w:body><w:oops></w:document>` in the finished zip bytes. That inserts 8 bytes into a stored member without updating its sizes, its CRC, or any later offset. `zipinfo -v` reports "8 extra bytes at beginning or within zipfile"; the end record's central-directory offset points 8 bytes before the directory.

A sanitizer that reads the central directory where the end record says it is finds no directory there and refuses with exit 5 before any XML is parsed. The docsan builder's M0-2 detection does exactly that (log `E0504 0`, malformed directory entry 0), so the fixture is green at M0-2, six items before the XML oracle (M3-2) that it is meant to prove exists. A sanitizer that ignored malformed XML entirely would still pass it.

**Why it matters.** No fixture then checks that well-formed-zip, malformed-XML input is refused (CONTRACT 1.2, "invalid XML: reject, no salvage").

**Proposed change.** Build the fixture with the broken XML inside a valid zip: generate `word/document.xml` with the bad markup and zip it, so sizes, CRCs and offsets are right. Optionally keep the current bytes as a second fixture (`corrupt-shifted-directory.docx`, exit 5) since a shifted directory is a fair corrupt-zip case too.
