# Build progress

Kept by the build manager. One entry per work item of `PLAN.md` section 5.

## Run environment

- Started 2026-12-04 from `architect/sanitizer-plan` (`7a47d52`): `sanitizer/PLAN.md` is not on `main` because pull request #2 is unmerged. Milestone branches chain from it: `build/m0-skeleton` → `build/m1-…` → …
- Runs in a Linux cloud workspace (Ubuntu 24.04, OpenJDK 21.0.13, Python 3.12.3 venv for the gate, LibreOffice 24.x, `unshare --net` available), not on macOS as the run instructions assumed. The macOS-specific notes do not apply; network isolation is enforced locally.
- Starting state: `make selftest` passed (44 s); `make gate` `RESULT: PASS 0/132`, sanitizer not built.
- No owner comments on pull request #2 at start: decisions D1–D13 follow the plan's recommendations; D14 builds both modes with the contract's default (`fail`).

## Assumed

- `services.gradle.org` is not reachable from this workspace. The committed wrapper keeps the standard distribution URL (CI can reach it); the local wrapper cache was seeded from the same Gradle 8.14.3 release downloaded from the official `gradle/gradle-distributions` GitHub mirror.

## Items

### M0-1 Build, launcher, arguments, report — `282b63f`

- Fixtures turned green: none (item has none). Baseline expected 132, actual 132.
- Check: K-01/K-02/K-04/L-08 subset `PASS 132/132`; `make verify` passes; 63 unit tests.
- Review findings fixed (3 rounds): a flag taken as `--report`'s value wrote a usage report into the working directory; a symlinked `--report` path, and `link/..` aliasing on `--report`, `--output-dir` or `TMPDIR`, could leave a file in `--output-dir` on failure. All paths are now canonicalized once with `toRealPath()` and the checked paths are the written paths.
- Deferred: a check-to-write race on the report's parent directory needs a concurrent local attacker; not addressed.
- Assumed (beyond D13, builder's readings, for the owner to confirm): `$TMPDIR` inside `--output-dir` is exit 2; a single-dash argument is positional (exit 2); list files capped at 16 MiB; size units B, KiB–TiB, KB–TB; time units ms/s/m/h, bare number = seconds; a usage report is skipped (stderr `E0221`) when no safe path exists; a symlinked `--report` is refused (exit 2); failure reports carry `"output": null` and no `parts`; `config.hash` is SHA-256 over canonical settings (no paths, no key).
- Waiting on owner: nothing.

### M0-2 Detection, run controller, atomic output — `381a80f`

- Fixtures turned green: `t3/legacy.doc`, `t3/unsupported.pdf`, `t3/unsupported.rtf`, `t3/empty.docx`, `t3/extension-mismatch.txt`, and early `t3/corrupt-truncated.docx`, `t3/corrupt-invalid-xml.docx`. Baseline expected 127, actual 125 (two closed early; the invalid-XML one only because the fixture is a broken zip, `gate-issues/013`; real XML refusal is still M3-2's job).
- Check: `PASS 5/5`; `make verify` passes; 105 unit tests.
- Review findings fixed (3 rounds): unbounded memory on a huge zip directory and on a long OLE directory chain (exit 70 instead of a contract code); OLE "encrypted" decided by a byte search (now from the OLE directory: `EncryptionInfo` + `EncryptedPackage` streams); a replacing rename fallback when hard-linking the output failed (removed).
- Deferred: the success report is written just before the output is linked, so a SIGKILL in that window leaves an OK report and no output; in a zip, an XML member with a single attribute or comment over 4 MiB is detected as `txt` (scrambled as text, nothing kept).
- Assumed: refusal reports use `detected_type` `unsupported`/`encrypted`/`corrupt`, `unknown` when a limit stops detection; a missing extension is never a mismatch; any leading `<!doctype` makes the input HTML (CONTRACT 1.2 read literally); detection reads at most 16 MiB of a package part (exit 8 beyond); the output is placed by hard link, so a filesystem without hard links (FAT, some network mounts) can never receive output (exit 70) — goes with D8; output file gets the process's default permissions.
- Waiting on owner: `gate-issues/013` (invalid-XML fixture is a broken zip).

### M1-1 Unicode classes and tokenizer — `031421e`

- Fixtures turned green: none (item has none). Baseline expected 127, actual 125.
- Check: `gradlew test` 131 run, 0 failed (24 vectors); `make verify` passes.
- Review (1 round): no big issue. Exhaustive comparison with the gate's `uni.py` on Python 3.12: every code point plus 500k random and targeted strings, 0 token or unit differences. Only difference: Tangut ideographs' mask (`TANGUT` vs gate `UNKNOWN`, gate-issues/009), harmless as long as M1-2 keeps Tangut in its own pool.
- Note for M1-3/M1-4: Java joins two adjacent lone surrogates into one code point; the gate's `surrogatepass` path keeps two. Needs a test if a decoder can produce such a pair.
- Assumed: lower-casing is per code point with a hand-written final-sigma rule (Unicode 15.0 case-ignorable list), because Java's context-sensitive `toLowerCase` disagrees with Python's `lower()`.
- Waiting on owner: nothing.

### M1-2 Scramble engine — `d78c0d7`

- Fixtures turned green: none (item has none). Baseline expected 127, actual 125.
- Check: `gradlew test` 176 run, 0 failed; `make verify` passes. 1 MB of mixed scripts scrambles in about 1 s.
- Review findings fixed (3 rounds): legacy-charset restriction left letters the charset can't encode unchanged (leak); pair scripts (Thai, kana) could not avoid input pairs; "last draw stands" could accept collisions or self-equality for 4+ letter units (now exit 70); `ident()` not injective in small spaces; sharing allowed for long units; a slow `Set.copyOf` lookup made saturated pair pools take minutes.
- Frozen-interface note: the comment on `restrictTo` (PLAN 2.2) changed to the per-character rule; signature unchanged. PLAN 3b, 3c, 3f and the M1-3 row updated.
- Deferred: one "dead" pair letter (followed in the input by every member of its pool) makes the whole unit count as exhausted → a false exit 7; needs input no natural text produces.
- Assumed: unknown extensions in `memberName()` are scrambled (PLAN "known extension kept", CONTRACT says "extension kept"); `--numbers keep` affects `number()` only, digits in running text are always scrambled; unshiftable dates fall back to a shape-keeping scramble; five letters with no same-shape encodable alternative in a legacy charset (U+02C6 in windows-1252; U+02D0, U+207F, U+2113 in EUC-KR; U+30FE in Big5) get an unencodable replacement, which M1-3's encoder must refuse — EUC-KR text with ℓ will be refused.
- For M1-3: legacy encoders must use `CodingErrorAction.REPORT` and refuse with a defined exit code. `UserLists.load` is not wired in yet (M1-5); list counts are not in the report yet.
- Waiting on owner: nothing.

### M1-3 Encodings — `88a9877` (was stuck after three rounds; fourth round approved by the owner)

- Builds `EncodingDetector`, `TextCodec`, `ByteText`: exact byte round trip in 16 encodings, item splits matching Python's `surrogateescape`/`surrogatepass`, strict legacy encoding (`CodingErrorAction.REPORT`), one shared "charset can hold" predicate with `Pools`. Tests 212/0; `make verify` passes; baseline 125 (no fixture can turn green before M1-5).
- Fixed over four rounds: Shift_JIS sometimes read as damaged UTF-8 (Japanese kept as raw bytes); windows-1251/1253 words carried through as opaque bytes inside UTF-8 text or utf-8-declared HTML; `shift_jis` label refusing about half of hiragana pages; short Cyrillic words (`Від`, `Мёд`) passing via accidental valid UTF-8; round 3's rule refusing ~30% of ordinary windows-1252 prose (now counts letters, not bytes). Round 4 review: 182k random legacy words in 13 contexts, none copied beyond the stated residues; ordinary prose 0% refused in UTF-8, UTF-16, windows-1252, Shift_JIS.
- `gate-issues/014`: the gate's L-01 misses legacy words hidden in UTF-8 text.
- Residues (in PLAN 3f): words whose legacy bytes are valid UTF-8 by accident (e.g. Ukrainian `тієї`, ~0.1% of random words); windows-1251 `Ѓ` and windows-1256 `پ` under Shift_JIS.
- Carried into M1-5 (refusals, not leaks): windows-1252 Spanish `«¿…?»`/`«¡…!»` refused because `« » ¿ ¡` are letters in ISO-8859-2/5 and a lone ASCII letter beside them counts; Shift_JIS half-width katakana beside `：「」（）、。` refused. Accepted cost: UTF-8 with one stray windows-1252 smart quote refuses lines with UTF-8 curly quotes or umlauts.
- Assumed: an unencodable character or a re-decode mismatch is exit 70; declared HTML labels follow WHATWG (`iso-8859-1` → windows-1252); step 8 keeps every high byte opaque; mixed-encoding text (UTF-8 with windows-1252 words) is refused with exit 3 (owner did not answer the question; kept the safe default).

### M1-4 Layer walker and self-check — `85bab6e` (four rounds; the fourth under the owner's M1-3 precedent)

- Fixtures turned green: none (item has none). Baseline expected 127, actual 125.
- Check: `gradlew test` 257/0; `make verify` passes. Against the gate: no token missing on the fixtures, several fresh seeds, ~800 fuzzed files and a 7.5 MB minified CJK JSON; simulated M1-5 runs: 1,805 passes, no false exit 7.
- Review findings fixed: zlib bomb ran pass 1 out of memory (exit 70 → 8); output re-detected in another encoding so the self-check missed what L-01 catches (now read in the input's encoding); tokens across the 1 MiB line cut were lost (now cut at character boundaries with 8192-character overlap); duplicate inflations cost unbounded CPU (every decoded byte now charged); a 16 MiB floor refused HTML with screenshots (now max(48 MiB, 16× file size)).
- `gate-issues/015`: report counts (`original_tokens`, `input.bytes`, `output.bytes`) can equal a 6+ digit number in the input and trip L-08.
- Residue: a single word or digit run over 4096 characters across a cut; a file whose encoding detection disagrees with the gate's declared encoding is read differently from the gate.
- Manager decision: a 16 KB file that inflates to 16 MiB is now read (bounded memory and time) rather than refused, so screenshot-heavy HTML is accepted.
- For M1-5: wire `OriginalTokens.collect` → `engine.restrictTo(orig.legacyCharsets())` → transform → `SelfLeakCheck.check(...).applyTo(report)` with `engine.exhausted()`. A zip found inside a layer is exit 70 until M2-1. `--max-total-bytes`/`--max-ratio` are not wired into the walker yet (M2-1's Budget).

### M1-5 Text handler, end to end — `9b7f1ab`

- Fixtures turned green: all 19 `txt/*`. Baseline expected 108, actual 106 (two closed early in M0-2).
- Check: `gate run --format txt --baseline /dev/null` PASS 19/19, also on fresh seeds; `make verify` passes; 293 unit tests. Document review of six txt fixtures: no leak, encoding/BOM/line endings/invalid bytes kept, CSV/TSV/JSON still parse, deterministic.
- Review findings fixed (3 rounds): text hidden in Tag characters, circled/squared letters or Braille passed verbatim (self-check now reads them; `gate-issues/016`); a 30–40 MB text ran out of memory with exit 70 (now a 16 MiB ceiling, exit 8, OOM → exit 8; `gate-issues/017`); deny-list entries spanning allowlisted words ended in exit 7; `ˆ` in windows-1252 was exit 70 (now kept, per CONTRACT 1.7); a 16 MiB kanji text thrashed for 3 minutes (pair tokens now 64-bit, token set capped, exit 8); England/Scotland/Wales flag emoji refused; carried from M1-3: Spanish `«¿…?»` and half-width katakana beside Japanese brackets refused.
- Engine change: a one-letter unit never maps to itself when another letter is available (signatures unchanged).
- Remaining refusals (not leaks): Japanese with `ーーー` (`gate-issues/018`: letters with no alternative); three or more enclosed letters in a row (`ⒶⒷⒸ`, `①②③④⑤⑥⑦`); `«É»`, `ÄÖÜ` beside guillemets; UTF-8 with one stray windows-1252 quote; 8 MB of random base64 (exit 7, output space exhausted).
- Not done: multi-megabyte CJK text with no spaces can exceed the 60 s budget; `--timeout` and the real budget arrive with M2-1.
- Assumed: plain-text ceiling 16 MiB (`TxtHandler.MAX_BYTES`, exit 8 `E0805`); pass-1 token set capped at ~320 MiB estimated heap (exit 8 `E0807`); only the three standard subdivision flag tag sequences are exempt from the Tag reading; unsupported types no handler will ever take are exit 6 (`E0601`).
- Owner notes from the document review: log timestamps in running text are scrambled as text (`5819-08-03A28:58:87U`), not shifted as valid dates; hex and percent runs stop being valid hex/percent. Both match the gate's reference output.

### M2-1 Zip reader, safety, limits — `9c79478`

- Fixtures turned green: `t3/zip-encrypted-member`, `t3/zip-unsafe-{dotdot,absolute,backslash,drive-letter}`, `t3/zip-duplicate-names`, `t3/zip-case-collision`, `t3/zip-symlink`, `t3/zip-unknown-member`, `t3/zip-bomb-ratio` (and `t3/corrupt-truncated.docx` stays green), plus early `t3/zip-too-deep`. Baseline expected 97, actual 95.
- Check: PASS 11/11; `make verify` passes; 338 unit tests. About 40 hostile zips at -Xmx1g ended with the right exit code and left nothing behind. Pass-1 tokens vs the gate's: 0 missing on committed `zip/*`, D01, D14, `all.*` and 171 fresh-seed fixtures.
- Frozen interface change: `Budget.inflated(delta, producedSoFar, compressedSoFar)` and new `decoded(delta)` (PLAN 2.2, 2.3).
- Review findings fixed (1 round): local header sizes/CRC not compared with the directory (gate read bytes pass 1 never collected); comments/extra fields/Unicode Path name not read the way the gate reads them (missing tokens; the 0x7075 path now also gets path-safety checks); stray local entries walked with fresh bounds each (minutes on a 62 KB zip; now shared, exit 8 in under a second).
- Assumed: a member over 256 MiB is exit 8 (read whole into memory; contract has no such limit, see `gate-issues/017`); the ratio limit applies to zip members only, not to streams the walker inflates; at most 4096 stray local entries and 64 MiB of their bodies per archive (exit 8 beyond); an end record whose per-disk count differs from the total is exit 5.
- For M2-2: encrypted members under `--on-member-failure omit` still end with exit 4 (the reader refuses before the classifier); pass 3 on an archive detects each member's encoding instead of using pass 1's; a zip with bytes in front, found inside another file, is read only via its local headers.
- Owner note: an empty member with an extension other than `.txt` (e.g. an empty `__init__.py` or `.csv`) is exit 5 as corrupt, per PLAN 2.4; ordinary archives contain empty files.

### M2-2 Zip writer and archive handler — `3991cbf`

- Fixtures turned green: `zip/Z02`, `Z03`, `Z04`, `Z05`, `Z08`, `Z13` (`t3/zip-too-deep` already green). Baseline expected 90, actual 89.
- Check: PASS 17/17; `make verify` passes; 358 unit tests. Document review: no leak in names, folders, contents, comments, extras, timestamps or nested archives; outputs pass `unzip -t` and Python `zipfile`; text members keep encoding and size; deterministic across time zones and locales.
- Interface additions (PLAN 2.2/2.7): `HandlerContext.path()/archives()/report()/member()`, `ScrambleEngine.memberNameRedraw(stem, free)`, `LayerWalker.Members.member` returns a treatment, `ReportBuilder.part`.
- Review findings fixed (1 round): omitted/unreadable members were not walked, so their words could reappear (now read leniently, and flat if a finding cuts the walk short); members had no extension-mismatch check and unknown extensions were scrambled against CONTRACT 1.3 (now every extension kept; strict mismatch = member failure — reverses M1-2's reading); name re-draws could run out on a valid archive (now injective per folder).
- `gate-issues/019`: under `--strictness standard` a mismatched member extension is kept by the contract and flagged by L-01.
- **Acceptance item for M3-4 and M6-4:** image and XML members have no extension list yet; give them lists justified by the format specs and the same strict/standard rule, or a content-bearing extension on such a member would survive under the default options.
- Assumed: every member omitted still gives exit 10 and an empty archive (gate-issues/012 point d is only a proposal); an empty input zip gives an empty zip with no parts; a member's own read failure (3/4/5) or handler failure (3–6) can be omitted, limits/leaks/internal errors stay fatal; an archive that would need zip64 is exit 8.
- Not done: a single very long digit run scrambles at about 52 s per MiB (engine; within the 16 MiB text ceiling it can exceed the 60 s budget and end with exit 8 via `--timeout`).

### M3-1 Lossless XML — `7b5571c`

- Fixtures turned green: none (item has none). Baseline expected 90, actual 89.
- Check: `gradlew test` 395/0; `make verify` passes. Review: identity and same-length edits on 755 real XML parts (LibreOffice docx/xlsx/pptx and every Office fixture) leave untouched bytes identical; Python `xml.etree` reads every edited value back exactly; nothing hides from a visitor (CDATA, comments, PIs inside and outside the root, namespace declarations).
- Frozen-interface change (PLAN 2.2): `XmlVisitor` methods declare `SanitizeException`; `comment()` and `pi()` added with no default; `default end()` added.
- Review findings fixed (1 round): a 63 MB single-text-node part ran out of memory (now parts ≤ 32 MiB and values ≤ 8 Mi characters, exit 8; fewer copies held); edits in text nodes containing CDATA could be unwritable (exit 70; now three placements tried).
- Assumed: DOCTYPE anywhere is exit 5 (so an XML member with a DOCTYPE in a plain zip is refused); other encodings and XML 1.1 are exit 3; XML error log lines carry no numbers (L-08); the scanner is stricter than StAX where StAX is lax.
- For M3-2/M3-3: call `XmlOracle.check`, never raw StAX; `TypeDetector.wellFormedXml` still hands member bytes to StAX and the JDK prints a `[Fatal Error]` line to stderr on bad UTF-8 (no input quoted) — route it through the scanner; element/attribute names can't be edited, so unknown-markup policy (D6) must throw on unknown names; large worksheets over 32 MiB per part will be exit 8.

### M3-2 OPC model and package handler — `c8bc07c`

- Fixtures turned green: `t3/corrupt-invalid-xml.docx` was already green (still caught as a broken zip, gate-issues/013); bad XML inside a valid zip is exit 5 in unit tests. Baseline expected 89, actual 89.
- Check: PASS 2/2; `make verify` passes; 430 unit tests. Every Office fixture now ends with exit 6 (main part unclaimed). With a throwaway claim-all handler writing empty parts, all 65 Office fixtures and 12 real packages (Word, PowerPoint, python-docx/pptx, LibreOffice) end with exit 0, L-01 and V-03 clean.
- Interface additions (PLAN 2.2): `PartHandler.removes()/action()/transform(in, ctx, PackagePlan, PartName)` with defaults.
- Review findings fixed (3 rounds): names with spaces or `%XX` broke relationships (now matched and written textually; a draft gate-issue 020 that had the mapping backwards was withdrawn before commit); any part extension, `rId` digits and part ordinals survived (now spec-listed extensions only, ids and ordinals renumbered); relationship and content types accepted by URI prefix (now exact lists, parameters refused); fixed plumbing not recorded as kept (would have made every Office output exit 7); LibreOffice's 1st-edition core-properties type refused; kept link extensions not recorded.
- Assumed: relationship ids are regenerated (`rId1..n`), so part handlers must map `r:id` through `PackagePlan.relationshipId`; an internal target pointing at no part is scrambled as a relative reference; a part with no content type is exit 5; a content type with parameters is exit 6; numbering that would need six digits is exit 8; member XML in a non-UTF encoding detects as txt.
- Gate-side note: L-01 flags conventional part names (fontTable, presProps, webSettings) in real Office packages; the sanitizer keeps them by spec. No fixture has them yet.

### M3-3 Rule engine — `066aa78`

- Fixtures turned green: none (item has none). Baseline expected 89, actual 89.
- Check: `gradlew test` 477/0; `make verify` passes.
- Additions (PLAN 2.2): `RuleSet.knows/attrRule/textRule/instruction/knowsName`, `Rule` record, `PackagePlan.shared`, `ArchivePlan.warn`; warning codes `UNKNOWN_NAME`, `UNKNOWN_TEXT`, `UNKNOWN_POSITION`.
- Review findings fixed (3 rounds): markup-compatibility lists kept arbitrary local names; namespace prefixes (author text) were kept; under standard, unknown names in a known namespace survived; `KEEP_FONT` validated only length; integer/index/measure keeps accepted long digit runs; then a regression refusing Office's and LibreOffice's own extension prefixes (now a prefix table with URIs).
- `gate-issues/020`: kept typed structural values with 6+ digits (EMU coordinates, hex colours, 32-bit indexes, rows) are flagged by L-01 on real documents; owner to decide whether CONTRACT C1's "unless allowlisted" covers them.
- Assumed: an unknown element, attribute or prefix is exit 6 in every strictness (names can't be rewritten; changes PLAN D6 for names); `PATH` treated as not built (exit 70); `KEEP_FONT` keeps letter-word font names only (D9), `@MS Mincho` style vertical fonts are scrambled; machine-form prefixes `ns0`–`ns999` and one lower-case letter + up to 3 digits are accepted; kept values are never listed in the report.
- Unverified from memory (fail closed — a wrong URI refuses a real file): prefixes cx2–cx8, w16sdtfl, x12ac, x16r3, xpdl, p159, p188, a1611, ahyp, dgm14.
- Not done: names differing only in case (Excel references) are not unified (M4).

### M3-4 Images and document properties — `2c886ad`

- Fixtures turned green: none yet (every Office fixture still stops at its unclaimed main part, exit 6). Baseline expected 89, actual 89.
- Check: `gradlew test` 510/0; `make verify` passes. With a catch-all handler, pass 3 passes on the image-bearing fixtures, S-08 image facts match, and LibreOffice opens documents with the placeholders and regenerated properties.
- Interface additions: `Handler.action()` (default `scrambled`; images report `replaced`), `KeptTokens` generated-constant set, `ArchivePlan.placedReading`, `LayerKind.GENERATED`.
- Review findings fixed (3 rounds): placeholders copied raw header integers (EMF bounds, BMP masks, PNG pHYs, …) and marked every placeholder token as kept run-wide (leak hidden from pass 3); a BMP over 1 MiB ended with exit 8 because pass 3 applied `--max-ratio` to the tool's own output; a JPEG over 65500 px ended with exit 70; truncated images (header, no pixel data) were salvaged with exit 0 and could amplify a 1 KB zip into 2 GB; kept JPEG constants blinded pass 3 in other parts.
- Assumed: DPI kept as whole dpi 1–2400 (C6); pass 3 counts only tokens of 6+ characters inside generated placeholders (matches the gate's binary-layer reading); a placeholder larger than 1 MiB + 64× its input member is exit 8; not kept: Exif-only DPI, BMP alpha masks/V4–V5 colour spaces, APNG animation, progressive JPEG; custom properties: `vt:blob` exit 70 (BASE64 not built), `vt:error` exit 6; `--dates keep` does not apply to regenerated core dates; strict-OOXML property namespaces are exit 6.
- Not done: a standalone SVG member in a plain zip is exit 70 (XML member handler, M6-4); a 96 MB incompressible PNG ends with exit 8 (pass-1 token-set cap).
- Gate-side note: L-01 counts bare image extensions (emf, bmp, tif, wmf) as surviving tokens; an allowlist question if such fixtures are added.

### M3-5 Shared DrawingML and VML rules — `30be2c3`

- Fixtures turned green: none yet (main parts still unclaimed). Baseline expected 89, actual 89.
- Check: `gradlew test` 533/0; `make verify` passes. With a throwaway catch-all for other parts, all 65 Office fixtures and the reviewers' LibreOffice docx/xlsx/pptx (images, shapes, text boxes, hyperlinks, xlsx notes, 12 preset shapes) exit 0 with no drawing input token surviving; sanitized slides render pixel-identical in LibreOffice. All 1812 attribute rules cross-checked against the ISO 29500-4 schemas: no kept string-typed attribute without a narrow validator.
- Interface addition: `ValueRewriter.plug(kind, argument, rewriter)`; M4-2's FORMULA plug must use the argument form so it never receives DrawingML guide values (PLAN 2.2).
- Review findings fixed (3 rounds): the VML path grammar kept ordinary words (`letter`, `wall heater`) — now requires parameters; every Office 2013+ theme exited 6 (`thm15:themeFamily`); shape guides exited 70 on most real shapes with no later item to build them — now built (`ShapeGuides`); LibreOffice's VML `ID` attribute exited 6 — now NAME; number lists lost units; `TextHAlign/VAlign` now enumerations; an all-digit guide name exited 70; Word's arc path `nsxe` was rejected.
- Assumed: spreadsheet formulas in drawings (`x:Fmla*`, xdr `textlink`/`macro`) exit 70 until M4-2; `o:FieldCodes` (FIELD) and `o:gfxdata`/`o:ink/@i` (BASE64) exit 70 until built; some vocabularies come from memory, not the XSDs (ppaction verbs, field types, ISO 15924 scripts, graphicData URIs, VML style properties, path commands, formula operators) and fail closed; numbers within ST_Coordinate/xsd:int are kept (see gate-issues/020); an OLE `ProgID` is scrambled.
- Not covered yet: `c:` (charts, M4-5), `dgm:` (SmartArt, M5-3), `lc:` — exit 6.

### M3-6 Word stories — `15f3c24`

- Fixtures turned green: `docx/D01`, `D02`, `D04`, `D05`, `D10`, `D12`, `D18`, `D19`, `D20`, `D23`, and early `D08`, `D11`, `D13`, `D15`, `D17`, `D22`, `D24` (M3-7's). Baseline expected 79, actual 72.
- Check: PASS 10/10 (LibreOffice opened 10/10), also on fresh seeds; `make verify` passes; 555 unit tests. Document review of six fixtures: every planted value replaced, same element trees and text lengths, tracked changes still tracked, numbering renders, deterministic.
- Interface additions: `PackagePlan.PartReader`/`reader()`/`read(Member)` (styles read before their users); `Idents.Shape` gains `int32` and `hex31`.
- Review findings fixed (1 round): custom styles without `customStyle` (every LibreOffice user style) kept their IDs and names verbatim; content-control/div ids regenerated outside signed 32-bit; `w14:paraId`/`textId` outside 1..0x7FFFFFFF.
- **Manager decision (amends D9 and PLAN 3i):** a style ID or name is kept only if no custom style has it and it is on `ooxml/wml/builtin-styles.txt` (Word's 267 built-in names from [MS-OE376] 2.1.236, the IDs Word writes for them — 145 observed, 122 derived by the same rule, unverified — and LibreOffice's export names). Everything else is scrambled consistently.
- Assumed: `math.rules` added (every settings part has `m:mathPr`); `ST_UcharHexNumber`, `ST_Cnf`, `tblLook` kept by listing valid values (a 12-digit `cnfStyle` 0/1 string may be flagged by L-01, see gate-issues/020); `compatSetting` names from memory of [MS-DOCX] (unknown names scrambled); date-picker and form-field formats exit 70 until M3-8; documents with editing restrictions exit 70 (protection hashes are BASE64); remaining `w14/w15/w16*` extensions exit 6; Word 2013+ table-style names and localized style IDs are scrambled.
- Real Word/LibreOffice files still exit 6 until M3-7 claims the font table.

### M3-7 Word annotations, media, links, removals — `dfd6521`

- Fixtures turned green: `docx/D03` (D08, D11, D13, D15, D17, D22, D24 closed in M3-6). Baseline expected 71, actual 71.
- Check: PASS 8/8, also on a fresh seed; M3-6 fixtures 10/10; `make verify` passes; 565 unit tests. Real python-docx and LibreOffice docx files with comments, replies, tracked changes, footnotes, tables and custom fonts exit 0 and open in LibreOffice.
- Interface addition: `PartHandler.accept(PartName, int)` (default accept), called for every claimed part before transforming.
- Reviews (code and document): no leak found. Fixed: mail-merge `w:dataType`/`w:documentType` were scrambled although they are closed lists.
- `gate-issues/021`: signed VBA projects (`vbaProjectSignature*.bin`) and `.docm` keyboard/toolbar parts are not removable, so such documents exit 6.
- Assumed: people `providerId` keeps only `None` and `AD`; a person's name used as a font name survives (D9's documented cost; deny-list is the remedy); comments-extensible attributes from memory (reactions/extension list exit 6); the mail-merge recipient-data part, `.docm` keyboard/toolbar parts and other `w15/w16*` extensions exit 6; LibreOffice writes hyperlinks as `HYPERLINK` fields, so those files exit 70 until M3-8.
- Fidelity notes: PANOSE/signatures random (font substitution only); comment initials don't follow the scrambled author; picture names lose their extension.

### M3-8 Fields and bindings — `290c65a`

- Fixtures turned green: `docx/D06`, `D07`, `D09`. `gate run --format docx`: 21/24 (D14 waits for M4-1; D21 and `all.docx` for M6-1, per D5). Baseline expected 68, actual 68.
- Check: PASS 3/3, also on fresh seeds; M3-6/M3-7 fixtures still pass; `make verify` passes; 576 unit tests. Reviews: ~60 hostile field instructions (every type in the item), 40+ field types in real documents, form fields, w14/w15 content controls and bindings — no original text through except field keywords, switches, valid pictures, built-in names and D9 fonts.
- Rule-file format addition: `KEEP_INT … hex4` (exactly four hex digits) for the w14 check-box symbol codes.
- Small fixes after review: a backslash starts a switch only before an ASCII letter or `* # @ !` (any other character after it had survived); check-box symbol codes kept instead of randomised.
- Decision: HYPERLINK/INCLUDETEXT/INCLUDEPICTURE targets in field instructions are scrambled unit by unit (scheme included), not through UrlRewriter, per CONTRACT 1.8 and so S-04 text lengths hold; L-05 cannot fire.
- Assumed (fail closed): field types beyond ECMA-376 17.16.5, `\*` format keywords, DOCPROPERTY names and w14/w15 content-control types from memory.
- Fidelity notes: bookmark names matched case-sensitively (Word ignores case); content controls bound to built-in document properties end up unbound (properties part is emptied anyway); `\* MERGEFORMATINET`, single-digit `TC \l`/`SEQ \s`/`INDEX \c`, language ids and EMBED ProgIDs are scrambled; `docPartGallery` values scrambled; VML `o:FieldCodes` outside Word parts still exits 70; a character reference inside a field keyword (`&#80;AGE`) ends with exit 7.

### M3 status

M3 is not ticked: `docx/D14` closes with M4-1, `docx/D21` and `docx/all.docx` with M6-1 (decision D5). The milestone's pull request is opened now with 21 of 24 docx fixtures green.

### M4-1 Workbook core — `edfa3fd`

- Fixtures turned green: `xlsx/X01`–`X06`, `X21`, `docx/D14` (docx now 22/24), and early `xlsx/X16`, `X22`, `X23`, `X25`. Baseline expected 60, actual 56.
- Check: PASS 8/8 (LibreOffice 8/8), also on fresh seeds; `make verify` passes; 602 unit tests. Document review: no leak (sheet names, shared strings incl. rich and phonetic text, hidden sheets, numbers, docProps, D14's embedded workbook and preview); same sheets, cell addresses, types, style indexes; dates sensible in both date systems.
- Rule-file additions: `STYLE_ID cell-style|table-style`, `KEEP_MEASURE chars` (column widths 0–255, ≤10 decimals), `KEEP_ENUM … fragment`; new protected `RuleVisitor.rewrite` hook; new `leak/MarkupReading` (pass 3 only).
- Review findings fixed (3 rounds): every openpyxl workbook ended with a false exit 7 (kept font names written as character references) — the self-check now decodes `;`-terminated references only in markup element text and attribute values, keeping the raw reading everywhere else (an intermediate fix had made pass 3 blind in txt, comments, CDATA and PIs; regression tests added); `_xHHHH_` escapes were corrupted; Excel column widths scrambled; embedded objects' ProgIDs scrambled so embeds no longer opened (Office/LibreOffice ProgID list, built-in shapetypes `_x0000_t0`–`t202` kept); an out-of-range shared-string index survived (now exit 5); two styles parts merged.
- Assumed: built-in cell style names kept only when `builtinId` matches; predefined table/pivot style names kept unless redefined; newer Excel error values, built-in style names, `appName` values and the ProgID list from memory (fail closed); `renames.sheets` not in the report.
- Not done: Excel 2010+ extension markup (x14ac, xr*, x15ac, xcalcf) and LibreOffice `loext` still exit 6 (H-1); `x15ac:absPath` needs the PATH kind (not built); custom number formats exit 70 until M4-3; sheet/workbook protection hashes are BASE64 → exit 70, and **no work item builds BASE64** (protected sheets stay refused — needs a decision).

### M4-2 Formulas — `211a017`

- Fixtures turned green: `xlsx/X07`, `X08`, `X09`, `X14`, and early `X11`, `X12`, `X28` (M4-3's). Baseline expected 56, actual 49.
- Check: PASS 4/4 (LibreOffice 4/4), also on fresh seeds; `make verify` passes; 614 unit tests. Reviews: no leak in hostile formulas (literals, every number form, quoted/3D/external references with paths, structured references, array constants, LAMBDA/LET, UDFs, `N("…")`); names consistent across formulas, definitions, hyperlinks, data validation and VML `x:Fmla*`; no new `#NAME?`/`#REF!` on recalculation in the fixtures. The unit tests check S-06 (formula integrity) with an independent reader and re-sanitize the output (O3).
- Interface additions: `ValueRewriter.name(scope, value, acceptable)`; `WorkbookIndex.recase` public; `SmlParts.workbook(plan)`.
- Review finding fixed: R1C1-shaped words (`R1234567`, `R[-987654]C[123]`) and A1 rows with leading zeros were kept unbounded — now scrambled as names.
- Decision: scrambled numbers inside index or position expressions (`INDEX(…,1+1,2)`, `FIND(…,1)`, `DATEDIF` with scrambled years) can error on recalculation; accepted as the cost of PLAN 3e treating numbers as data (recorded in 3e).
- Assumed (fail closed): future-function list, Excel 365 error values, `_xlnm.` names beyond the spec's seven, selector/keyword arguments from memory; selectors kept only as whole-argument literals of ≤3 digits at listed positions; some Excel 4 macro functions missing (scrambled → `#NAME?`).
- For M4-3: table names in formulas are not matched case-insensitively (a table part rewritten before the first formula draws its name without the shape check); `cfvo/@val` numbers scrambled with the same digit count can leave 0–100; a format code inside `TEXT(...)` is scrambled as a literal.

### M4-3 Sheet features — `9c90b1d`

- Fixtures turned green: `xlsx/X10`, `X13`, `X15`, `X26` (X11, X12, X16, X28 closed earlier). xlsx is 22/27; the rest are M4-4's. Baseline expected 48, actual 45.
- Check: PASS 8/8 (LibreOffice 8/8), also on fresh seeds; `make verify` passes; 631 unit tests. Document review of six fixtures plus two hand-made workbooks: no leak; tables, structured references and number formats render the same kind of value.
- Review findings fixed (1 round): number-format words made of date-code letters (`shed`, `Meg`) survived; author-chosen numbers in conditions, literal digit runs and long LCIDs survived; full-width digits made such workbooks exit 7; date validation bounds were scrambled instead of shifted.
- `gate-issues/022`: all-nines and power-of-ten format conditions with 6+ digits are kept (Excel's phone/magnitude formats) and may trip L-01.
- Accepted (PLAN 3e): partial-word criteria (`beginsWith`, wildcard filters) stop matching after per-unit scrambling, the same class as M4-2's `FIND`.
- Assumed: threaded-comments schema and `providerId` (`None`, `AD` only — `Windows Live` gets scrambled) from memory of [MS-XLSX]; `&"font,style"` in headers keeps the font under D9 (a person's name used as a font survives there too); XML-mapped table columns (`xmlColumnPr/@xpath`) exit 70.
- Note for M4-4/M4-5: VML shape ids (`_x0000_s1025`) are scrambled as TEXT; `control/@shapeId` and `oleObject/@shapeId` link to them and must map the same way.

### M4-4 Caches, externals, removals — `d6f40ea`

- Fixtures turned green: `xlsx/X17`, `X19`, `X20`, `X24`, `all.xlsx` (X22, X23, X25 closed in M4-1). xlsx 27/27 with an empty baseline, also on fresh seeds. Baseline expected 40, actual 40.
- Check: `make verify` passes; 643 unit tests. Reviews (code and document): no leak in pivot caches/records/tables, external links, DDE/OLE links, connections, query tables, 20 file-path forms; removals clean; LibreOffice refreshes sanitized pivots to consistent totals.
- Built here: the PATH kind (`url/FilePaths`: absolute paths → `https://example.invalid/…`, relative paths segment-scrambled); `PrinterSettings` (zero-filled, same size, for xlsx/docx/pptx); `KEEP_REF spid` (`rules/VmlShapeIds`); `ValueRewriter.Scope` gains an optional field.
- Review findings fixed: DDE `ddeTopic` paths kept their shape (now PATH); `[1]'Sheet'!A1` lost its book index; calculated cache fields got inverted bounds; VML shape ids scrambled whole so Excel couldn't link controls/objects (now kept within bounds and `o:idmap`); every LibreOffice xlsx exited 6 on `workbookPr/@dateCompatibility`.
- Assumed: connection strings and SQL scrambled whole (no keywords kept); printer settings zero-filled rather than removed (removal would dangle `pageSetup/@r:id`; Excel acceptance unverified, risk R9); four external-link-path relationship types from memory of [MS-XLSX]; `.odc` scrambled in paths.
- Not done: Excel-written pivot tables, external links and query tables carry `xr`/`x14`/`xr16` extension markup → exit 6 (H-1); LibreOffice's `loext` extLst → exit 6 (H-1); under `--dates randomize` a cached ISO date and its serial cell shift by different offsets.

### M4-5 Charts and slicers (no fixture) — `080d635`

- Fixtures: none (X18, X27 show `----`). Baseline expected 40, actual 40.
- Check: `gradlew test` 654/0; xlsx 27/27 and a fresh-seed run of xlsx/docx/txt/zip pass; `make verify` passes. Review on hand-made LibreOffice/openpyxl charts, slicers and timelines: no invented text leaked; 141 cached points match their sanitized cells; `c:f` formulas follow sheet renames in xlsx and in a docx's embedded workbook; LibreOffice opens every output with its charts.
- Interface additions: `Xstrings` (public, moved from SmlVisitor); rule-file form `IDENT guid VOCAB`; `KEEP_MEASURE inches`; `graphic.rules` loaded with every drawing rule set; `slicer` rules in `SmlParts.RULES`.
- Review findings fixed (1 round): author-typed axis bounds, units, crossing points, trendline/error values and histogram bins were kept verbatim (6+ digit values survived, date-axis bounds unshifted); filtered series (`c15:ser/c:order`) exited 6; timeline dates drifted by part of a day; chart data-label field types were scrambled; LibreOffice page margins were scrambled.
- **Manager decision:** extension `@uri` values on a cited list (6 `a:ext`, 6 `c:ext`, 12 `x:ext`, from memory of [MS-ODRAWXML]/[MS-XLSX]) are kept, because they are fixed spec identifiers that Office needs to wire slicers, timelines and chart extensions; unlisted URIs are still regenerated (`cx:ext` has no list yet). Changes the M3-5 behaviour.
- Assumed: extension tables (c14–c16r3, cs, cx, x14/x15 slicer/timeline, slicer style names) from memory and fail closed; page margins kept with up to 17 decimals (a gate-issues/020 kind of kept value).
- Not done: map-chart geography, Excel 365 `xr10:uid` and other x14/x15 elements exit 6; Office-made embedded workbooks carry `x14ac` (H-1); LibreOffice caches dates as formatted text in `c:strCache` (scrambled as text); axis bounds and data are scrambled independently, so a chart may clip; pptx charts wait for M5.

### M5-1 Slides, layouts, masters, notes — `3a25732`

- Fixtures turned green: `pptx/P01`, `P02`, `P03`, `P07`, `P11`, `P15`, and early `P10`, `P12`, `P13`, `P14` (M5-2 rows). pptx 10/14. Baseline expected ≤34, actual 30.
- Check: `gradlew test` 667/0; `make verify` passes. Reviews (leak and structure): no finding. 63 invented words in every claimed place and ~35 kept-vocabulary slots came out scrambled; 22 broken variants exit 6 with no output; same-seed outputs identical; LibreOffice counts unchanged.
- Built here: `pml.rules` (generated from transitional `pml.xsd`, 213 elements, 345 attribute rules); `PmlParts` (16 main/part content types); rule-file form `KEEP_INT MIN..MAX VOCAB` (superset; no frozen signature changed); `pml.progid` kept equal to `ole.progid` by a test.
- Decisions applied: `cSld/@name` and `matchingName` scrambled as text; `cNvPr/@name` is `NAME dml-shape` (consistent across master/layout/slide); `oleObj`/`control` `@spid` `KEEP_REF spid`; `p:ext/@uri` regenerated (no pml keep list).
- Assumed: animation closed lists (`attrName`, `filter`, `strVal`, `rctx`, `evtFilter`) and the `p14:dur` type from memory, fail closed; animation formulas, values, motion paths and media commands scrambled (animations may not replay); built-in table-style GUIDs regenerated (a table can lose its built-in look).
- **Manager decision:** `p14:dur` admitted ahead of H-1, because LibreOffice writes it on every transition and P15 needs both AlternateContent branches.
- Not done: PowerPoint 2010+ and python-pptx decks exit 6 on `p14:creationId`, `defaultImageDpi`, `discardImageEditData` (H-1); `htmlPubSaveAs` relationship unlisted → exit 6; slideshow and macro template/show main types are claimed but detection refuses them (exit 3).

### M5-2 Comments, sections, tags, media, links, objects — `679a212`

- Fixtures turned green: `pptx/P04`, `P08`, `P09`, `all.pptx` (P10, P12, P13, P14 since M5-1). pptx 14/14 with an empty baseline, also on a fresh seed. Baseline expected 26, actual 26.
- Check: `gradlew test` 684/0; `make verify` passes. Reviews: leak review found the slide creation id in modern-comment anchors (`pc:sldMk/@cId`) kept verbatim; fixed in 1 round (now `IDENT uint32`, consistent across parts, sign dropped). Structure review: no finding; 25 refusal probes exit 6 with no output.
- Built here: modern authors/comments parts; `URL ppaction` (`url/PpAction`, keep lists from [MS-OI29500] 2.1.1395, replaces M3-5's `dml.hlink-action` in every format); rule-file forms `URL [ppaction]`, `IDENT SHAPE list`, `IDENT uint32` (`Idents.Shape.UINT32`); `pc`/`ac` namespaces and prefixes. No frozen signature changed.
- Extension markup admitted (ahead of H-1, by the [MS-PPTX] 2024-08-20 schema): p14 section list; p188 authors, comments, replies; pc/ac moniker lists. Two `p:ext/@uri` constants kept (sections, commentRel). Root rules are unanchored and the two `p:ext` children are accepted under any `p:ext` (values still rewritten). Bare `xmlns:pc`/`xmlns:ac` and `mc:Ignorable="ac"` are now accepted in docx/xlsx, with no element or attribute admitted.
- **Manager decision:** `p:custShow/@id` and the `customshow?id=` parameter are kept as structural integers (sequential indexes PowerPoint writes; same class as `sldId`, gate-issues/020), so custom-show links keep working. A planted 9-digit custom-show id survives.
- Assumed: moniker element names partly from memory (schema types them `xsd:any`), fail closed; `providerId` keeps only `None` and `AD`; tags scrambled as text (no spec vocabulary); modern comment part names scrambled.
- Not done: PowerPoint 2013+ legacy comments (`p15:threadingInfo`, `presenceInfo`) and `p14:creationId` exit 6 (H-1; `p14:creationId/@val` must use `IDENT uint32` so anchors keep matching); embedded audio/video refused (D4); LibreOffice does not import modern comments, so they are checked only by unit tests.

### M5-3 Charts, SmartArt, fonts, media (no fixture) — `f9a87cc`

- Fixtures: none (P05, P06, P16 show `----`). pptx 14/14 with an empty baseline. Baseline expected 26, actual 26.
- Check: `gradlew test` 706/0; `make verify` passes. Reviews: no leak of text. Leak review found 9-digit numbers kept in about 40 diagram attributes and a chart date cache with 7+ zeros that tripped the self-check (exit 7, fails closed); both fixed in 1 round. Structure review: no finding (35 refusal probes exit 6, no output, ids stay linked, LibreOffice renders SmartArt and charts).
- Built here: `DiagramParts` (SmartArt data, layout, style, colours, drawing; pptx, docx, xlsx; `diagram.rules` from the diagram schema); `EmbeddedMedia` (audio and video refused, exit 6 E0615, D4); `Idents.Shape.MODEL`; `Keep.integers`, `Keep.shortNumber`; rule forms `KEEP_INT MIN..MAX list`, `KEEP_MEASURE short`, `IDENT model`. No frozen signature changed. Chart caches of whole-day dates shift by whole days.
- **Manager decision:** diagram numbers are kept only within narrow ranges (0..99999; lists of at most 64; measure-like values up to 6 significant digits; angles and custom sizes up to 8 digits). Remaining kept numbers are in gate-issues/023.
- Extension markup admitted: `dsp:dataModelExt` only at `dgm:dataModel/dgm:extLst/a:ext` under the 2008 diagram URI, once.
- Assumed: `dsp:` drawing-part element names from memory of [MS-ODRAWXML] (fail closed); `presId` treated as text.
- Not done: real PowerPoint and LibreOffice SmartArt slides still exit 6 on `p14:modId` on the graphic frame (H-1; would need `p:ext/p14:modId` as `IDENT uint32`); `dgm14:cNvPr` and `dsp:grpSp` exit 6; no rule checks a part's root element (same as M5-2).

### M6-1 HTML tokenizer, text, references, encodings — `1d88176`

- Fixtures turned green: `html/H01`, `H05`, `H14`, `H15` (3 variants), `docx/D21`, `docx/all.docx`, and `zip/Z01`. docx 24/24. Baseline expected 17, actual 17. The html scoreboard shows H01/H05/H14 as "none" only because `all.html` (M6-4) shares them.
- Check: `gradlew test` 772/0; `make verify` passes. Reviews: two leaks found and fixed in 1 round: an XML declaration's `encoding` value kept as typed (now kept only if a known label); a valid UTF-8 page declared as a single-byte encoding was decoded as that encoding and left continuation bytes (now exit 3, E0316). Also fixed: `lang`/`xml:lang` (and Word's 3-digit region), `aria-*` names, 5-digit numbers; text-first pages with a character reference exited 7; quadratic `&` scan (8 MB page 73 s → 2 s).
- Built here: `docsan/html` (`HtmlTokenizer`, `CharRefs`, `HtmlEncoding`, `Conditional`, `AttrPolicy` + `attrs.rules`, `HtmlRewriter`, `HtmlHandler`, `HtmlPart`); `Keep.bcp47` with ISO 639 and region lists; log codes E0316 and E7016. Four test premises changed because HTML is now built (tightenings).
- Behaviour: unknown element/attribute exit 6; tag-like markup inside raw-text elements exit 6; unbuilt kinds (URL, name/class/id, style, `on*`, `srcdoc`, `xmlns`, non-blank script/style bodies) exit 70; encoding conflicts exit 3; output skeleton hash checked before writing.
- Assumed: 16 MiB ceiling for HTML as for text; the `office` element list (admitted only inside conditional comments) and the conditional-comment condition words from Word's documented output, not a spec; the `[MS-OE376]` citation unverified offline; doctype public ids from the W3C/IETF lists.
- Not done: Word's own 4-hex-digit language ids (`cafe`) still survive in docx because ST_Lang allows that form; a stray odd byte in a UTF-16 file is kept; a page declared windows-1252 that holds UTF-8 bytes without multi-byte sequences is read as windows-1252.

### M6-2 Attributes, URLs, names, script — `e415d0f`

- Fixtures turned green: `html/H02`, `H03`, `H04`, `H06`, `H07`, `H12`, `H17`, `H18`. html 14/22 in an html-only run (the rest are M6-3/M6-4). Baseline expected 9, actual 9.
- Check: `gradlew test` 809/0; `make verify` passes. Reviews: leak review found impossible numeric character references (`&#123456789;`) kept with the author's digits in every attribute and text node; the structure review found valid pages with `&amp;` and `%XX` on one line refused with exit 7, and a quadratic scan on repeated `content` attributes. All fixed in 1 round; 110 docx/xlsx/pptx/txt/zip/t3 outputs are byte-identical before and after.
- Built here: `HtmlUrls` (url, urls, srcset, refresh) on the shared `UrlRewriter` (additive `external(target, directory)`); classes URLS, SRCSET, ENUMS, NUMLIST and NAME/SCRIPT/DOCUMENT built; closed event-handler list; `srcdoc` nested pass (depth over 8 is exit 8, E0808). `style`, `xmlns` and `data:` URLs stay exit 70 (E7014 110, 113, 118). No frozen interface changed.
- **Manager decision:** no warning for kept `data-*` or `xmlns:<prefix>` attribute names (contract 1.1: a warning fails `strict`, so it would refuse most real pages); the leak is listed in PLAN instead (CONTRACT F4, R12, gate-issues/010 row 13). `data-customer-acme` as an attribute NAME survives; its value is scrambled.
- Assumed: every scheme but `javascript`, `data`, `mailto` goes to the https placeholder; JSON-LD keeps no `@context`/`@type`; hex colours scrambled; other `meta content` is text; `meta name`, `rel`, colour keyword and event-handler lists from memory of the WHATWG spec (reviewed, no error found); ID-reference `aria-*` are names, not vocabulary.
- Not done: relative links are not mapped to archive members (M6-4); `style` and `data:` (M6-3, M6-4).

### M6-3 CSS, foreign content, Office HTML — `a6d3e6f`

- Fixtures turned green: `html/H08`, `H09`, `H11`, `H13`, `H19`, `H20`. html 20/22 (H10 and all.html wait for M6-4). Baseline expected 3, actual 3.
- Check: `gradlew test` 893/0; `make verify` passes. Reviews: three (leak, structure, then a combined re-review). Round 1 found 12 issues: author text surviving after a missed SVG/MathML exit; CSS escapes written back as raw `< > & ]` creating markup; path data keeping letters of words; broken `url(` swallowing rules; VML BASE64/FORMULA/FIELD mapped to TEXT (stopgap); `@import data:` scrambled; VML names accepted anywhere; Word bullet `\F0B7` exit 70 with a code point in stderr; `[data-x]` exit 7; `@property` exit 6; SVG script CDATA scrambled; three quadratic paths (one predating M6-3, in the shared scrambler). Round 2 found two new problems from the fixes: `data-` names in selectors kept with free text, and a crash on a heading inside an integration point. All fixed; 940 fuzz pages either keep structure (html5lib) or exit 6.
- Built here: `docsan/css` (`CssTokenizer`, `CssRewriter`, `CssVocabulary`, `vocabulary.txt` from MDN data); `html/ForeignTree`; `MsoClasses`; `SvgData`; classes CSSVALUE, PATH, NUMBERS, TRANSFORM; STYLE and NAMESPACE built; E7014 numbers for DATA_URI (121), BASE64 (122), FORMULA (123), FIELD (124). No frozen interface changed.
- **Shared engine change:** the scrambler hashes a long word once and copies state per block (2 MB word 175 s → 2 s). Verified byte-identical for every non-HTML fixture, fresh-seed fixtures and words of 1–100,000 characters in five scripts; injectivity and L-01 hold.
- **Manager decisions:** exit 6 wherever foreign-content namespace would depend on the HTML element stack the tool does not track (tables, `template`, `form`, `select`, formatting elements, end tags reaching an HTML ancestor); `data-*`/`xmlns:*` names in CSS kept only if unescaped, attribute-shaped and present on an element of the same document.
- Assumed: CSS vocabulary from MDN data (generator not committed); `mso-*` properties, Mso classes, Word/Excel island names and Office namespace extras from memory, fail closed; `media` attributes are text; `svg:*` attributes accepted on every SVG element; vocabulary words kept where the author picked a name (`animation: gold`).
- Not done: `data:` URLs, images, `filelist.xml` (M6-4).

### M6-4 Data URIs and companions — `1184347`

- Fixtures turned green: `html/H10`, `html/all.html`, `zip/Z11`. **Baseline empty**; `make verify` passes 132/132.
- Check: `gradlew test` 929/0. Reviews (leak and structure): no planted content survived. Round 1 fixed: words in wrapped base64 bodies never reached the avoid set (L-01 break); wrapped zip payloads exit 5; legacy-charset text payloads always exit 6; pass-3 blanking by value (laxer than the gate) and failing on single lines over 1 MiB (now by exact span, only runs the gate would blank); case-only link differences; nesting counted alike for `data:` payloads and archive members; JSON literals kept. Re-review of round 1 found two new problems, fixed in round 2 (`fe3bac4`): ordinary inline photos and screenshots exited 7 (pass 1 now blanks the same base64 runs as the gate, by position); pass 3 missed `data:` payloads in UTF-16 documents (now decoded; a mutant leaving payloads unscrambled exits 7 on all 30 inputs).
- Built here: `url/DataUri`, `container/XmlMemberHandler` (+`webpage.rules`), `leak/DataUrls`, `container/LevelContext`; base64 line cuts as draw constraints (`ScrambleEngine.cuts`, `LayerSink.cut`); `RenameMap.at/self`, `UrlRewriter.member`. Additions only.
- Still exit 7 (fail closed, the gate fails the same outputs): flat single-colour images and base64 wrapped very short. Also ( the gate fails most of these too, gate-issues/024): small or short-wrapped base64 images and zips (headers the contract keeps encode the same as the input), and wrapped base64 HTML payloads (22 of 27 fuzz runs), where kept markup encodes the same in a short last line.
- Assumed: localized `_files` suffixes not recognized; SVG in a plain zip exit 6; `webpage.rules` from Word/Excel `filelist.xml` (checked against real files).

### M6 status

- M6 complete with M6-4 round 2. **Baseline empty**, `make verify` 132/132. M3 ticked now (D5: D21 and all.docx closed by M6-1).

### H-1a PowerPoint extension markup — `95abe95`, fix `f27f6a2`

- New item (owner priority, 2026-12-09): Office extension markup refused almost every real Office file. Measured on Apache POI's test corpus (578 real files, kept out of the repo, tools in `.local/corpus`): before H-1, docx 86/130, pptx 14/95, xlsx 98/353 sanitized.
- Built: p14, p15 and the revision-information part (p1510), a14/a16 DrawingML extensions, 16 `p:ext` and 3 `a:ext` URIs, each cited to [MS-PPTX] 2024-08-20 or [MS-ODRAWXML]. `p14:creationId`/`modId`, `a16:rowId`/`colId` are `IDENT uint32`; comment anchors still match. New rule form `IDENT uint32 MIN..MAX`.
- Result: **pptx 52/95** (was 14); docx and xlsx tallies and every gate fixture byte-identical. `make verify` passes, baseline empty; 942 unit tests.
- Reviews: leak review on all 52 real outputs found no author text and every regenerated id distinct from its input; structure review found every output opens in LibreOffice and python-pptx with the same slide and shape counts. One fix: legacy comment numbers kept 9-digit values (now bounded to 5 digits, regenerated consistently).
- Remaining pptx refusals: 8 embedded chart workbooks with Excel extensions (H-1c); 13 embedded OLE/PDF/.xls/.wdp parts (E0601, policy decision for the owner); 2 change-information parts, 1 Mac `ma`/`com` markup, `a14:imgProps`; 3 embedded font/media (D4); corrupt files exit 5.

### H-1b Word extension markup — `f319cca`, fixes `5cc0113`

- Built: w14 text effects and OpenType features, w14/w15/w16cid settings, numbering and content-control extensions, `w14:anchorId` on VML shapes, each cited to [MS-DOCX]/[MS-ODRAWXML]. Ids regenerated below 0x80000000 where the spec says so (docId, anchorId, editId).
- Result: **docx 96/130** on the POI corpus (main before H-1: 86). pptx and xlsx corpus outputs byte-identical with main.
- Reviews: no author text on 93 real outputs; 35 default-deny probes exit 6; LibreOffice page counts and python-docx counts unchanged. Round 1 fixed: w14 effect numbers kept up to 14 digits (now schema ranges, 5 significant digits), element parents not checked, long durable ids kept their digit count; `w:uiCompat97To2003` admitted (3 files).
- Interface additions: `KEEP_INT ... sig5`, `ValueRewriter.wideInt32`. gate-issues/026 (hex colours keep words like `FACADE` and 8-digit ARGB, consistent with `a:srgbClr`).
- Remaining docx refusals: embedded objects and `image/jpg` (H-1d), x14 in embedded workbooks (H-1c), duplicate zip names, embedded font; protected documents exit 70 (protection hashes, BASE64 not built: next item).

### H-1c Excel extension markup — `0f808c0`, fixes `e4c0c4f`

- New item (owner priority, 2026-12-09), the xlsx half of H-1, approach as H-1a. Built: rule tables at the end of `sml.rules` from [MS-XLSX] (fetched from learn.microsoft.com; sections cited per rule): x14ac `dyDescent`/`knownFonts`, x15ac `absPath` (`PATH`), `xr:revisionPtr`, the six published revision uids (`attr *`, `IDENT guid`, consistent across parts), x14/x15 `workbookPr`, `xcalcf` features (only the four published names kept), the x14 worksheet twins (conditional formats, validations, sparklines; `SheetVisitor` keeps percent thresholds in range and shifts date bounds as their twins), `x14:table`, `x14:pivotTableDefinition` (attributes only), `xpdl:pivotTableDefinition16`; LibreOffice's `loext:extCalcPr` from the LibreOffice source; [MS-ODRAWXML] `a14:legacySpreadsheetColorIndex`; 11 `x:ext` URIs; `xr9` namespace. PLAN 2.2 "As built (H-1c)".
- Result (POI corpus, same machine, before = main with H-1a): **xlsx 241/353** (was 98; 152 refused files now pass, none regressed), **pptx 60/95** (was 52: the 8 chart decks), docx 87/130 (was 86: 61745.docx; chartex.docx now stops later, on chartex markup). Gate: 132/132 and fresh seed 132/132, baseline empty; 950 unit tests (AvoidSetTest's timing test fails only under machine load, passes alone).
- Remaining xlsx refusals: 31 Office for Mac / Google Sheets workbooks (`mx` namespace, unpublished); 9 XML maps and 7 single-cell XML tables (E0601, not built); 5 OLE/attachment embeddings; 4 customProperty parts; 4 strict-OOXML packages (E0606); 2 activeX; 2 `xr16` (unpublished); Hancom `hs`, chartex `cx1`, `uuid:` datatypes namespace, revision headers, sheet metadata, classification labels, a test content type (1-2 each); 25 corrupt (exit 5, one newly reached: bad shared-string index); 3 exit 70 (`BASE64` not built: SHA-512 protection hashes; 2 newly reached).
- Review H-1c round 1 (`e4c0c4f`; review: no author content on 241 real workbooks): merged main (H-1b). Descent and sparkline line weight `KEEP_MEASURE small` (2.4 digits); x14 colours bounded (`indexed` 0..65, `theme` 0..11, `tint` -1..1 with 5 significant digits; `x:color` unchanged, gate-issues/020); `SmlVisitor` checks the full path of each H-1c extension element (wrong part or parent: exit 6), `x14:cfvo` anchored under its three parents; Excel's `x14:table` URI `{504A1905-...}` kept beside the published `{504A1906-...}`. New rule forms `KEEP_MEASURE small|tint`. 962 unit tests, gate 132/132 twice, baseline empty; xlsx tally unchanged file by file (241/353).

### H-1d Placeholders for embedded objects — `51b859b`, fix `8ef6a1b`

- Owner decision (2026-12-09): embedded objects that are not OOXML get a content-free placeholder of the same kind instead of exit 6 (D4 changed for them; gate-issues/025 asks the owner to confirm the CONTRACT 1.8/C7 reading).
- Built: `EmbeddedObjects` (after `NestedPackageHandler`, so OOXML stays recursive): a CFB behind an oleObject/package relationship becomes a constant 2560-byte CFB with `\1Ole` and `\1CompObj` naming the class only from 10 known CLSIDs (else Package); a PDF becomes a constant blank page; anything else exit 6 `E0617`; an encrypted package embedded as an object exit 4 `E0401`. `image/jpg` accepted as a JPEG label.
- Result on the POI corpus: docx +4, pptx +8, xlsx +1, no regressions; every placeholder byte-identical to the generator; LibreOffice page counts unchanged (one docx +1 page from text reflow).
- Review: no leak (invented content planted in every OLE/PDF layer, previews and markup: nothing survived); one fix (encrypted package as object). The `bug59058.docx` self-leak flake is a pre-existing false positive: a ligature scrambled to U+1ED1 reads as `á»‘` in pass 3's single-byte layer and splits off a token `edu`. Fails closed (exit 7). Scramble-engine ticket.

### H-2 Protected documents — `06e2674`, review fixes not committed yet

- Owner priority; manager decision (2026-12-09): protection stays on and usable for testing. Every regenerated password verifier opens with the fixed password **`sanitized`** (PLAN 2.2 "As built (H-2)" documents it for users); protection is not encryption, exit 4 stays for encrypted packages.
- Built: `docsan.rules.Protection` (called by `RuleVisitor.start` for `w:documentProtection`, `w:writeProtection`, `sheetProtection`, `protectedRange`, `x14:protectedRange`, `fileSharing`, `workbookProtection`, `p:modifyVerifier`): ISO hash with the iterator appended (not agile encryption's prepended order), Word's legacy 32-bit key as pre-processing for both Word elements, the 16-bit Excel verifier; MD5 and SHA-1/256/384/512 computed, anything else (MD2, MD4, RIPEMD, WHIRLPOOL, custom `algIdExt`) random bytes of the same length; fresh salts of the input's length from the run key (`ScrambleEngine.keyedBytes`), re-drawn while they or the hash hold an input token; spin counts above 100000 or malformed written as 100000; hashing ticks the budget. `docsan.scramble.Sddl` (`IDENT sddl`) for range security descriptors: grammar and well-known SIDs kept, domain sub-authorities and GUIDs regenerated, outside the grammar scrambled as text. Rules: `BASE64 verifier` (BASE64 itself stays unbuilt), `w:algorithmName` `KEEP_ENUM`, x14 protected ranges admitted.
- Verification: an independent Python implementation (outside the repository) reproduces corpus verifiers with known passwords (Word 2010 `Example`, Excel 2013 `pwd`) and Excel's `83AF`; it confirms every verifier in the sanitized corpus outputs (6 files: Word legacy SHA-1 x2, SHA-512 sheet, SHA-512 workbook, SHA-512 file sharing, 16-bit sheet and workbook passwords) and finds no input hash or salt in them. LibreOffice (UNO) unprotects the sanitized sheets with `sanitized` and refuses a wrong password. `w:writeProtection`'s pre-processing and `p:modifyVerifier` were not checked against an Office-written file (none in the corpus).
- Result (POI corpus, before = main after H-1, `main-after-h1.txt`): docx 104/130 (was 102: `bug56076.docx`, `protected_sample.docx`), xlsx 244/353 (was 242: both `workbookProtection-*-2013.xlsx`), pptx 68/95 unchanged; no file regressed. No exit 70 left in the three formats. `CVLKRA-KYC_Download_File_Structure_V3.1.xlsx` now stops later, exit 6 `E0611` on WPS Office's unpublished `etc` custom-data namespace. Gate 132/132 and fresh seed 132/132, baseline empty; 995 unit tests.
- Test changes: `SmlExtensionsTest` no longer lists `x14:protectedRanges` as refused (H-2 admits it); `SmlPartsTest`/`PmlPartsTest` accept `BASE64 verifier` beside argument-less BASE64, and `PmlPartsTest` expects the protected presentation to pass instead of exit 70.
- Review H-2 (`.local/reviews/H-2.md`) fixes: (1) no author-chosen number survives: SDDL identifier authorities kept only from [MS-DTYP] 2.4.1.1's list, others regenerated; numeric access masks kept up to five digits, longer ones regenerated (long octal: text); `cryptAlgorithmSid` written by `Protection` (computed ids kept, else the id matching the drawn length); PresentationML `algIdExt`/`cryptProviderTypeExt` `IDENT uint32`; spin counts kept only up to 100000; ids and spin counts normalized also without a hash. Test `ProtectionTest.noAuthorChosenNumberSurvives` plants the review's eight numbers. (2) `w:writeProtection` is hashed directly, not through Word's key: LibreOffice 24.2 accepts `sanitized` on the tool's output and refuses a wrong password (Word itself not available). (3) An unknown algorithm is warning-class: exit 6 `E0618` under strict, report warning `UNKNOWN_HASH_TYPE` under standard (replaces the `E1002` notice). The reviewer's 33 planted inputs: no planted number in any output; the three `*_planted` files exit 6 under strict and pass with one warning under standard.

### H-3a Office for Mac `mx` markup in xlsx

- Manager decision (owner approved 2026-12-10): admit `mx:ArchID` (workbook) and `mx:PLV` (worksheet) from `http://schemas.microsoft.com/office/mac/excel/2008/main`; not in any published specification, evidence is Excel-written files (rule-file comments and PLAN 2.2 say so). Closed: two elements, three ext URIs (the namespace URI, `{7523E5D3-...}` for ArchID, `{64002731-...}` for PLV), attributes `KEEP_INT` 0..9 (`WScale` 0..400); everything else in the namespace exit 6.
- Built: rules at the end of `sml.rules`, namespace in `namespaces.txt` and `prefixes.txt`, `SmlVisitor` checks the full parent path and, new, the enclosing `x:ext/@uri` (private `MX_URIS`, `extUris` by depth). Tests: `MacExcelExtensionsTest` (6 tests); `SmlExtensionsTest` premises changed (see PLAN 2.2 H-3a).
- Result (POI corpus, the 30 xlsx with `mx` markup; before = main after H-2): 28 pass (were 0), 2 still exit 6: `61034.xlsx` (`E0601`, unclaimed `xl/customProperty*.bin` members, unchanged) and `commentTest.xlsx` (now `E0611`: Mac VML namespace `http://macVmlSchemaUri` in its comment drawing; not fixed).

### H-3c Strict OOXML workbooks

- New item (owner priority, 2026-12-10). The 4 Strict xlsx files of the POI corpus exited 6 (`E0606`, an unknown relationship type: the strict name `extendedProperties`; then `E0611`, strict namespaces unknown to the rule tables).
- Built: a closed mapping layer, not a second rule table (PLAN 2.2 "As built (H-3c)"): `strict-namespaces.txt` (12 strict URIs and their transitional pairs), `Namespaces` reads a strict part's names as the transitional namespace while the output keeps the typed URIs and prefixes, mixed classes in one part are refused (`MARKUP_FOREIGN_NAME` 7), `part-names.rules` keywords `transitional`/`strict` for the two relationship types spelled differently, strict extended properties regenerated in strict namespaces. Only SpreadsheetML is wired (strict WordprocessingML/PresentationML URIs stay unmapped: exit 6).
- Assumed (confidence by row): read in real Excel strict files: spreadsheetml/main, relationships, drawingml/main, extendedProperties (no hyphen), docPropsVTypes. `spreadsheetDrawing` matches LibreOffice's strict namespace list (no real file). chart, chartDrawing, diagram, lockedCanvas, picture come from that list and the naming pattern, exercised only by hand-made tests. `customProperties` follows Excel's unhyphenated `extendedProperties`; LibreOffice's list hyphenates both property namespaces, so the hyphenated spelling is refused (a mismatch to revisit if a real strict file with custom properties shows up). Strict value grammars are the transitional tables' (superset).
- Result (POI corpus, same machine): the 4 strict files (`SimpleStrict`, `sample.strict`, `SampleSS.strict`, `57914.xlsx`) exit 6 before, 0 after; `sample.strict` output opens in LibreOffice (csv conversion shows the scrambled sheet).

### H-4a Two self-leak false alarms (exit 7) that fresh seeds hit

- Item 1, html fixture with a fresh seed (`--seed e0b79f9f203f0ccd`, K-05): the survivor was not in the `href="data:text/html,%3Cp%3E..."` the brief named (that URL is clean under every seed tried) but in `<object data="data:application/json;base64,eyJ...NiJ9">`: a 32-character base64 run (not blanked) whose last quad `NiJ9` is the encoding of `6"}`; the scrambled digit kept its value (1 in 10), so the quad, and the word `NiJ` set apart by digits, came back. Reproduced on 3 of 30 random seeds on that page; fixed by `ScrambleEngine.differs` fed from pass 1 (PLAN 2.2 "As built (H-4a)"): every character of a unit inside a readable base64 text payload must change. 
- Item 2, `bug59058.docx` (POI corpus, read only, never referenced by code or tests): failing seed from the H-1d review (`/tmp/rv-h1d/flake/branch/8/seed.bin`; 140 random seeds of mine all passed, so the rate is well below the 1 in 21 the review saw): the unit `wf`+U+1ED1+`edu` in the percent-decoded layer, read as Latin-1/windows-1252 `wfá»‘edu`, leaves the piece `edu` (input token `Edu`). Fixed in `ScrambleEngine.tokenOk` (`singleByteHit`): the single-byte readings of a result beyond ASCII are checked against the avoid set too.
- Tests: `DiffersTest`, `SingleByteViewTest` (fail without the fix), `DataUrlsTest` (2 new), `HtmlDataUriRunTest` (seed loop, fails at seed 6 without the fix). No frozen interface changed.
- Assumed / not done: a token that only a partial change of a byte's bits would reproduce (low two bits) and a group made only of kept bytes still end with exit 7 (fail closed, as gate-issues/024). `make verify` passed twice (fresh seeds `ebc326b939145810`, `09bfb35358524a61`), the html fixture with the failing seed `e0b79f9f203f0ccd` passes, `./gradlew test` 1025 tests, 0 failed.

### H-3b Excel XML maps and XML-mapped tables

- Owner item. 16 POI corpus workbooks were refused on XML-map markup (E0601: the `xl/xmlMaps.xml` part, content type `application/xml`, and the `tableSingleCells` content type, neither claimed). Listed before designing: part `xl/xmlMaps.xml` (`MapInfo`, `Schema` with an embedded `xs:`/`xsd:` schema, `Map`, `DataBinding`), `xl/tables/tableSingleCells*.xml` (`singleXmlCells/singleXmlCell/xmlCellPr/xmlPr`), `table` parts with `tableType="xml"` and `xmlColumnPr`; attributes `mapId`, `xpath`, `xmlDataType`, `uniqueName`, `SelectionNamespaces`. The sml.rules entries for these already existed but `XPATH` and `PREFIX_MAP` were plugged for Word only, so the elements could not be reached.
- Built: `SmlParts` claims the maps part by relationship type + `application/xml`, and `tableSingleCells` by content type; `XmlMapVisitor` (closed part grammar and the parent table of the XSD vocabulary); `XmlMapNames` (XPath, prefix mappings, NCName/QName/QName lists, `uniqueName`, `xmlDataType`, derivation and wildcard word lists; one name scope with Word's data bindings); `DataBinding` made public (+`name`, `prefixName`); `xsd.rules` (XML Schema 1.0 structures); in-place edits of the XML-map block of `sml.rules`; `SmlVisitor`: the map elements only in their part, cell/column elements only under their parents. PLAN 2.2 "As built (H-3b)". No frozen interface changed (additions: `XPATH` first arguments, a rule file, `DataBinding` public).
- Tests: `XmlMapsTest` (13: planted words gone and pass 3 passes, markup unchanged, one name written alike in schema/XPaths/unique names/root/type references/namespaces, long numeric ids regenerated alike and small ones kept, `FileBindingName` as a path, every construct of the vocabulary, unknown element, unknown attribute, `appinfo`, misplaced XSD elements, map elements in a worksheet, relationship-type claim, undeclared prefix, rule file and parent table in step); `SmlPartsTest` load order lists `xsd`, and `XPATH` may take the XML map forms.
- Not done: `connectionId` keeps its earlier unbounded `KEEP_INT`; `xs:appinfo`/`notation`/XSD 1.1 are exit 6; schemas with unconventional prefixes (`tns`) are exit 6.
- Review round 1 (leak: none; structure: one problem): scrambled defaults, enumerations, limits and patterns made the embedded schema invalid XML Schema. Fixed by `XsdValues` (datatype-driven values, a pattern parser that keeps syntax, `.*` for what it cannot read; see PLAN 2.2). Corpus: JDK `SchemaFactory` over the 15 sanitized maps, datatype/regex errors 18 before, 0 after; other results equal the inputs'. `tableColumn/@uniqueName` is `XPATH unique` (prefix agrees with the XPaths). Tests: `XmlMapsTest` 17 (schema validation of the sanitized hand-made schema, 22 patterns, invalid-in-input values).
- Review round 2 (leak: 1 medium, 1 minor, 1 wrong exit; 1 validity): closed list of `\p` category and block names, letter-endpoint ranges replaced by `a-z`/`A-Z` or `.*`, depth cap 64 and length cap 8192 with `StackOverflowError` caught (was exit 70 at 10000 groups), ordered replacement values for clamped limit facets. `XmlMapsTest` 21 (every listed name kept and compiled by the JDK, invented and near-miss names rejected, range, depth and ordered-limit cases validated with `SchemaFactory`).
- H-3b review round 3 (no word leaks; 3 defects): decimal/float/double limit pairs (role-based rounding, `XsdValues.limit`; 3539 generated cases, 0 broken), defaults and fixed values of declared simple types (new `XmlMapTypes` pre-scan, same typed rule as the enumeration; list, union, import and cycle stay text; pattern on a typed base becomes `.*`), digit and single-character ranges become `0-9`. `XmlMapsTest` 25 tests (4 new); `gradlew test` 1026/0; the 15 corpus maps exit 0 and load as before. `make verify` not run (coordinator).
- H-3b review round 4 (no leaks): float/double exponents of six digits or more no longer throw (`ArithmeticException`, E7004) or take minutes, and no longer survive as a token (exit 7): constants instead, no BigDecimal from an unbounded exponent; `XsdValues.typed` falls back to text on any RuntimeException. Known limits, recorded and not fixed: defaults against limits of six or more digits, time/gYear/duration exclusive-pair collisions, QName defaults and chains deeper than 16 can give an output schema that does not load as XML Schema; no author content is kept. `XmlMapsTest` 26 tests.
