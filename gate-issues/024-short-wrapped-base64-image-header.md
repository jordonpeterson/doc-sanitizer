# 024: base64 text of short or plain runs is read as words, so a sanitized `data:` payload repeats input "words"

**Fixture and check:** L-01 on an HTML page holding a `data:` URL whose base64 body is wrapped into short lines, or whose runs do not mix cases and digits enough to be blanked. No committed fixture has one: `html/H10` writes each body as one long, mixed run, which `gate/leak.py` `_blank_blobs` blanks.

**Observed.** `gate/leak.py` blanks a base64-looking run before tokenizing only when it is 40 characters or longer and at least 15% upper case, 15% lower case and 4% digits (`_BLOB_RUN`, `_blank_blobs`). Any other run is tokenized as text, letters and all. The sanitizer must decode the payload, sanitize it and encode it again in the same form (PLAN.md 3h: alphabet, padding and line wrapping reused). Wherever the sanitized payload has the same bytes as the input at the same offset modulo 3, its base64 text is the same as the input's, so the same "words" stand in input and output:

| Payload | Bytes that stay | Base64 text that repeats | Gate tokens |
|---|---|---|---|
| PNG wrapped at 10 (`iVBORw0KGg` ...), or a small PNG on one line whose run is mostly `A` | signature, IHDR length and type, width, height, depth (C6 requires the same facts) | the first lines | `ivborw kgg oaaaansuhe ugaaaamaaa accaiaaaas` |
| zip, MIME-wrapped at 76 or 64 | local and central headers, constant dates, sizes (CONTRACT 1.8) | lines that are mostly `A` (too few digits and lower case to be blanked) | `aaaaaaa dfblbqyaaaaaaqab admaaaa` |
| HTML, any wrapping | kept markup, `<p>`, `</body></html>` (F4) | a short last line, short runs | `pha wpg cjwvym ket bww` |

None of these tokens carries input content: each is the base64 spelling of bytes the contract requires the output to keep. The scramble cannot avoid them, because no unit of the payload is involved.

**What the sanitizer does.** It agrees with the gate on both sides (reviews M6-4 rounds 1 and 2). Pass 3 blanks only the runs it wrote that `_blank_blobs` would blank too, at the exact place it wrote them. Pass 1 reads the runs of a decoded `data:` body the same way: a run the gate blanks is not read as words, and its decoded layer is what counts. So a photo or screenshot passes: its base64 is long and mixed, so its header words are no input words. A solid or flat image, or a short-wrapped one, does not pass: in the reviewer's 23 image cases, exit 7 falls on exactly the four outputs the gate's L-01 fails (PNG 100×100 and 640×480 solid, JPEG 640×480 solid, PNG wrapped at 10). It reads every other run as words, so such a page ends with exit 7 (a self-leak finding), and nothing is written. Measured in a fuzz of base64 `text/html` payloads (2, 8 and 30 KB; wrapped at 76, 64 and 60; 27 runs): 22 end with exit 7, and the gate flags 21 of those outputs too (a build that does not refuse). Wrapped `text/plain` payloads are rarely affected (3 of 27). Their exit 7 comes from base64 letters that happen to spell an input word, and the gate's narrower input set does not flag them.

**Proposed change** (a `pipeline-change` for `gate/leak.py`):

1. Tokenize the base64 text of a run only when the run is not decoded as a layer. When a run of 24 or more characters decodes, its text is an encoding: what it says is checked in the decoded layer. Its letters are no more words than the bytes of a deflate stream are. A run of 40 or more that is not mixed enough would then no longer be read as words either.
2. Alternatively, join the lines of a `data:` body (whitespace removed, as a browser and RFC 2045 do) before matching `_B64_RUN` and `_BLOB_RUN`. A wrapped body would then be one long run, decoded once and blanked once.

Either change would let a re-encoded `data:` payload with kept bytes pass. Neither lets input content through, since the decoded payload is still read.

**A second, smaller point: kept media-type words.** An exit-0 output keeps the media type and parameter names of each `data:` URL as written: `text`, `plain`, `zip`, `compressed`, `tiff`, `name`, `filename`, a charset label such as `iso`, and the `base` of `;base64`. All of them come from closed lists (`DataUri.TYPES`, `PARAMETERS`, known charset labels). The tool's pass 3 accepts them as kept structure. The gate's `structural.json` `attr`/`text` lists lack some of them, so L-01 fails such a page. Proposal: add the IANA media-type words of the types in CONTRACT 1.2's scope, the RFC 2045/2183 parameter names `charset`, `name` and `filename`, the WHATWG encoding labels, and `base64` to the structural allowlist, since they are protocol words the URL needs in order to work. The alternative is to scramble them, which leaves a URL that no browser can read.

**Related:** gate-issues/019 (kept member extensions) and 020 (kept structural digit runs) are about the same pattern: bytes the contract keeps, read as words.
