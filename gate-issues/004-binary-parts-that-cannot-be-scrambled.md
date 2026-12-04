# 004: binary parts that can neither be scrambled nor removed

**Fixture and check:** none yet. Hiding places D16 and P16 (embedded fonts) show `----` on the scoreboard; P10 covers images only. Checks that would apply: L-01, S-01.

**Observed.** Three kinds of part have no sanitized form the contract allows.

| Part | Contract says | Problem |
|---|---|---|
| Embedded fonts (`word/fonts/*.odttf`, `ppt/fonts/*.fntdata`) | Named as hiding places D16, P16. Not on the removable list (1.8: "Nothing else may be removed"). | A font file cannot be scrambled. Its name table holds family, vendor, copyright and URL strings in readable bytes, so keeping it fails L-01 as soon as a fixture exists (`gate/layers.py` extracts printable runs from binary members). |
| Audio and video (`*/media/*.mp4`, `.wav`, ...) | C6: "replaced by blank media or removed". 1.8: nothing but the listed parts may be removed. | The two sentences conflict. The JDK can write a silent WAV; it has no encoder for MP3, MP4 or WMV. |
| OLE objects that are not OOXML (`*/embeddings/oleObject*.bin`), ActiveX | C7: "sanitized recursively or the run fails". | Clear: the run fails. Listed for completeness. |

**Proposed change.**

1. Add `*/fonts/*` to the removable parts in CONTRACT 1.8 and `gate/policy.py`. The document then renders with substitute fonts; the report says so.
2. Resolve C6 against 1.8 for audio and video: either add `*/media/*` with an audio or video content type to the removable list, or define the placeholder (same container format, any duration).

Until then the plan refuses documents with embedded fonts or audio/video with exit 6 and a fixed reason code. Keeping the font bytes is not proposed.
