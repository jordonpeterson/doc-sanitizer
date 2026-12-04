# Public test corpora (tier T2, not wired in yet)

Researched 2026-12-03. Licence notes are a first pass, not legal advice.

**Decision:** third-party corpus files are not committed. They will be fetched by manifest (URL, sha256, licence) into a local cache and used for robustness runs only.

| Source | Formats | Size | Licence / redistribution | Where |
|---|---|---|---|---|
| docx-corpus (SuperDoc) | .docx | 100K-1M | Common Crawl scrape; index is ODC-BY, individual docs unlicensed | github.com/superdoc-dev/docx-corpus, huggingface.co/datasets/superdoc-dev/docx-corpus |
| Zenodo10K (PPTAgent) | .pptx | 10,448 | Per-file licence column (cc-by-4.0, cc-by-nc-4.0, ...) | huggingface.co/datasets/Forceless/Zenodo10K |
| NapierOne | .docx .xlsx .pptx (+ legacy) | ~5,000 per type | gov.uk documents under Open Government Licence v3 | registry.opendata.aws/napierone |
| Apache POI `test-data/` | all three + legacy | hundreds | In the Apache-2.0 repo; some files are third-party bug attachments | apache/poi |
| SheetJS test_files | .xlsx .xlsb .xls .ods | hundreds | Root files Apache-2.0; pulled-in sets vary | github.com/SheetJS/test_files |
| LibreOffice core QA data | all three | thousands | In the source tree (MPL); many are bug-report attachments | `sw/qa`, `sd/qa`, `sc/qa` |
| web-platform-tests, html5lib-tests | HTML | thousands | BSD / MIT | github.com/web-platform-tests/wpt, github.com/html5lib/html5lib-tests |
| UDHR in Unicode, Kuhn's UTF-8 stress test | txt | hundreds | Free to use | unicode.org/udhr, cl.cam.ac.uk/~mgk25/ucs/examples |

**Shortlist:** Word: docx-corpus. PowerPoint: Zenodo10K. Excel and a second source for all three: NapierOne. Edge cases: POI, SheetJS, LibreOffice QA data.

**Gaps:** native .xlsx at scale is the weakest area. None of these label what is sensitive or where it hides, which is why the canary fixtures are the pass/fail gate and corpora are for robustness: no crash, output opens, structure preserved, no original token survives.

**Before T2 can run:** the token check needs a way to tell structural attribute values from content in documents the generator did not write (see `docs/checks.md`).
