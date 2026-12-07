# Sanitizer plan

Plan for the tool in `sanitizer/`. Written from `main` at `80589e5` (the bootstrap pull request is merged; `AGENTS.md` is present). No production code exists yet.

A fresh agent needs `AGENTS.md`, `next-step.md` and this file. Pick a work item in section 5, read the parts of sections 2 and 3 it names, build it, check it with the command given.

**What was run to write this** (2026-12-03, Python 3.13.18, OpenJDK 21.0.13, LibreOffice present, `unshare --net` permitted):

| Command | Result |
|---|---|
| `make selftest` | `SELF-TEST PASSED in 48s`; 942 canaries in 132 fixtures, 578 single-site mutants caught |
| `make gate` | `RESULT: PASS   0/132 fixtures fully passing`, sanitizer `NOT BUILT`, 132 known |
| `make leaky` | `RESULT: FAIL   2/132 fixtures fully passing, 132 produced output, 432 new failure(s)` |
| `python3 -m gate catalog` | 112 hiding places (xlsx 28, pptx 16, docx 24, html 20, txt 11, zip 13), 25 checks |

Statements about the gate cite the file they were read from. Statements marked **[spike N]** were measured with throwaway code outside the repository; the results are in the appendix.

Conventions: `Dnn`, `Xnn`, ... are hiding-place IDs; `K-01`, `L-01`, ... are check IDs (`docs/checks.md`); "golden" is the gate's ideal output for a fixture (`python3 -m gate inspect <fixture> --ideal <path>`).

---

## 1. Decisions for the owner

Each row is something the plan cannot settle on its own. Every row has a recommendation the work items assume, so no item is blocked; an answer that differs changes the items named in section 5. Items before M2 touch only D7, D8, D12 and D13.

| # | Question | Options | Recommendation | Cost of the recommendation | Write-up |
|---|---|---|---|---|---|
| D1 | `customXml/*`: remove, or sanitize in place? CONTRACT 1.8 allows removal. | (a) Remove the parts and their relationships. (b) Keep and scramble: element names, namespaces, text, XPath data bindings, Power Query (base64 of a framed zip holding M code). | (a) for v1. | Content controls lose their data source (Word keeps the cached text). Power Query definitions and SharePoint/DMS property parts are gone. Saves about three work items, and a tokenizer for the M language. | none (contract permits both) |
| D2 | How does `--max-nesting 2` count? CONTRACT 1.3 does not say whether the input itself is a level. Fixtures do not distinguish the readings. | (a) The input is depth 0; up to 2 containers inside it. (b) The input is level 1; one container inside it. | (a). | Under (b) a zip holding a pptx with an embedded chart workbook fails with exit 8 by default. | `gate-issues/002` |
| D3 | Which member types may a plain zip hold? The contract names six formats, but `zip/Z11` needs a PNG and an XML member handled, and `t3/zip-unknown-member` needs a `.bin` refused. | (a) The six formats only. (b) Also images and well-formed XML. (c) Also anything text-like. | (b). Images get placeholders; XML gets a generic handler that scrambles every text node and attribute value. | Real Word web-page exports also carry `themedata.thmx` and `editdata.mso`. Neither is claimable; under D14 they are skipped and listed. | `gate-issues/003` |
| D4 | Parts that cannot be scrambled and are not on the removable list: embedded fonts (D16, P16), audio and video (C6 says "or removed", 1.8 says nothing else may be removed), OLE objects that are not OOXML. | (a) Refuse with exit 6. (b) Add fonts and audio/video to the removable list. (c) Keep font bytes. | (a) now, (b) as a contract change. Never (c): font files carry names and vendor strings in readable bytes. | Until the contract changes, documents with embedded fonts or media fail. Needs a `pipeline-change` pull request for `gate/policy.py` and CONTRACT 1.8. | `gate-issues/004` |
| D5 | M3 cannot finish before M4 and M6 start: `docx/D14` embeds a workbook, `docx/D21` and `docx/all.docx` embed an HTML part. | (a) Keep the order; tick M3 when the last three docx fixtures close during M4 and M6. (b) Reorder milestones. | (a). | M3's box stays unticked across three pull requests. Section 5 lists where each of the three closes. | `gate-issues/005` |
| D6 | What is a "warning-class event" under `--strictness strict`? Only the extension mismatch is defined. Open cases: markup the sanitizer has no rule for inside a part it claims; which extensions match `txt` (`.csv`, `.log`, `.md`); extensions the report schema cannot express. | (a) Unknown markup is a warning: strict refuses (exit 6), standard scrambles the value as text and reports it. (b) Unknown markup is always scrambled silently. (c) Unknown markup is kept. | (a). `txt` matches `.txt .csv .tsv .log .md .json`. As built (M3-3, review M3-3-a): only *values* are warnings; a name the rules do not know, or an unconventional prefix, cannot be scrambled and is exit 6 in every strictness. | Real documents will be refused in strict mode until the rule tables cover the Office extension namespaces (post-M8 item H-1). That is the honest state: the alternative is output Word may reject, which the gate cannot see (V-01 is not built). | `gate-issues/006` |
| D7 | Format and matching rules of `--allowlist` and `--deny-list` files. The contract gives none. | See the write-up. | UTF-8, one entry per line, `#` comments. Allowlist entries are single units, matched after NFC and case folding. Deny-list entries are substrings; a kept value containing one is scrambled, and the self-check searches for them. As built (review M1-5-a): a deny-list match in a text revokes the allowlist, for the whole run, for every allowlisted unit it overlaps (`Henrietta Blackwood`, `Corp.`), so the same unit maps the same everywhere (F7). An entry made only of units that may keep their value (a lone `0`, `7-7`) can still end with exit 7, and so can a unit kept earlier in the run, in another part, before a later part revealed the match. | None; needed to finish M1-2. | `gate-issues/007` |
| D8 | Output must appear atomically and temp files may live only under `$TMPDIR`. Both cannot hold when `$TMPDIR` and `--output-dir` are on different filesystems. | (a) Refuse up front with exit 2. (b) Stage a hidden file in the output directory. (c) Copy without atomicity. | (a). | Users whose `/tmp` is a tmpfs must set `TMPDIR`. The gate is unaffected (`gate/runner.py` puts both under one run directory). | `gate-issues/008` |
| D9 | Decision 8 of `docs/decisions.md` keeps style IDs and theme names; the same file flags style IDs for a second look. | (a) As written. (b) Scramble the ID of every style marked `customStyle="1"`, consistently in all references; scramble theme and scheme names; keep font names. | (b). **Amended by the manager in review M3-6-a:** "not `customStyle`" is necessary, not sufficient (LibreOffice writes user styles without the flag). A style ID or name is kept only if no style marked `customStyle` has it AND it is on a fixed table of application built-in styles carried in `docsan/ooxml/wml/builtin-styles.txt` with a source per entry (Word's primary style names from [MS-OE376] 2.1.236, the IDs Word writes for them, LibreOffice's DOCX export names), matched exactly as written; latent-style names on the table are kept too. | None at the gate (the golden keeps them, scrambling passes). A corporate font name still survives; the deny-list is the remedy. A built-in style missing from the table (Word 2013+ table styles, localized IDs) is scrambled: fidelity only. | none |
| D10 | `AGENTS.md` says "rewrite XML with StAX so untouched bytes stay as they are". The JDK's StAX reader reports no attribute positions and normalizes values **[spike 3]**, so it cannot do that. | (a) A lossless scanner written here does the rewriting; StAX parses every part first as the well-formedness oracle and again on the output. (b) StAX reader plus a custom serializer; bytes change everywhere. | (a). | About 400 lines of scanner. Untouched bytes really do stay as they are, which (b) cannot offer. | none |
| D11 | Third-party data files in the repository. | (i) WHATWG named-character-reference table (CC BY 4.0), needed for HTML. (ii) ECMA-376 schema files as test resources and as the source for generated rule tables. | (i) yes, with attribution. (ii) yes if the owner is comfortable with Ecma's copyright notice in an MIT repository; otherwise commit only the generated tables. | (i) one resource file and a NOTICE entry. (ii) gives schema validation below the gate (covers V-01) and makes H-1 a generation job. Without it both are hand work. | none |
| D12 | Unit-test framework. JUnit is EPL-2.0, outside the licences `AGENTS.md` allows. | (a) A small runner in the repository, JDK only. (b) TestNG (Apache-2.0). (c) Allow JUnit for tests. | (a). | About 150 lines. The build then needs no repository access at all. | none |
| D13 | Smaller readings adopted where the contract is silent (ratio floor, timeout exit code, macro-enabled templates, an existing output file, and others). | Accept or correct each. | Accept. | None. | `gate-issues/010` |
| D14 | **Decided by the owner on 2026-12-04:** a file in an archive that no handler can take is skipped and the caller is told; nothing unsanitized reaches the output. The contract's default is the opposite (`--unknown-members fail`, exit 6). | (a) Make `omit` the default. (b) Keep `fail`. | (a), as decided. Whole files in an archive only, never parts inside an Office package. The list is the report's `parts[]` entries with action `omitted`, identified by position, not by name (2.7). | Needs a `pipeline-change` first: CONTRACT 1.1 and 1.3, the expected exit of `t3/zip-unknown-member` (6 becomes 10), and S-01, which today flags any member missing from a plain zip (`gate/structure.py` `_package`). Until that lands the builder ships the contract's default; the default is one constant. | `gate-issues/012` |

Three notes that need no decision but concern the pipeline: the zip hint in `next-step.md` line 146 is wrong on JDK 21 (`gate-issues/001`); the gate's Unicode data should match the sanitizer's (`gate-issues/009`; CI already does); and the `guard` workflow failed to start on this plan's pull request, its first run ever (`gate-issues/011`).

---

## 2. Architecture

Java 21, Gradle with the wrapper committed, no runtime or test dependency outside the JDK. Tool name `docsan`.

### 2.1 Layout

```
sanitizer/
  build.sh                 ./gradlew --no-daemon -q jar   (no repositories declared; nothing to resolve)
  bin/sanitize             sh launcher: java -Djava.io.tmpdir="$TMPDIR" -Djava.awt.headless=true -Xmx1g -cp build/libs/docsan.jar docsan.cli.Main "$@"
  settings.gradle, build.gradle, gradlew, gradle/wrapper/
  src/main/java/docsan/...
  src/main/resources/docsan/   rule tables, vocabularies, entity table
  src/test/java/docsan/...     tests + testkit (D12)
  src/test/resources/          hand-made inputs, invented content only
```

`bin/sanitize` resolves its own directory, uses `$JAVA_HOME/bin/java` when set, and never calls Gradle (`next-step.md`, "How your tool is run"). Tests run with `./gradlew test`, a `JavaExec` task over the testkit; `build.sh` does not run them.

| Package | Holds | Frozen after |
|---|---|---|
| `docsan.cli` | `Main`, `Args`, `RunController` | M0-1 |
| `docsan.core` | `Options`, `Limits`, `Budget`, `ExitCode`, `SanitizeException`, `Blob`, `RunContext` | M0-2 |
| `docsan.report` | `ReportBuilder`, `PartRecord`, `JsonWriter`, `ReportVocabulary` | M0-1 |
| `docsan.log` | `Log`, `LogCode` | M0-1 |
| `docsan.detect` | `TypeDetector`, `DetectedType` | M0-2 |
| `docsan.text` | `Uni` (classes), `Units` (tokenizer), `EncodingDetector`, `TextCodec`, `ByteText` | M1-1, M1-3 |
| `docsan.scramble` | `ScrambleEngine`, `RunKey`, `Pools`, `AvoidSet`, `Numbers`, `DateShift`, `Idents`, `UserLists` | M1-2 |
| `docsan.leak` | `LayerWalker`, `OriginalTokens`, `SelfLeakCheck` | M1-4 |
| `docsan.txt` | `TxtHandler` | |
| `docsan.zip` | `ZipReader`, `ZipMember`, `ZipWriter` | M2-1, M2-2 |
| `docsan.container` | `Handler`, `HandlerRegistry`, `ArchiveHandler`, `RenameMap`, `MemberNames` | M2-2 |
| `docsan.xml` | `XmlScanner`, `XmlToken`, `XmlRewriter`, `XmlOracle` (StAX), `Namespaces` | M3-1 |
| `docsan.opc` | `OpcPackage`, `PartName`, `ContentTypes`, `Relationships`, `PartRegistry`, `PartNames`, `OpcHandler` | M3-2 |
| `docsan.rules` | `RuleSet`, `Kind`, `RuleLoader`, `ValueRewriter` | M3-3 |
| `docsan.url` | `UrlRewriter`, `DataUri` | M3-2 (targets), M6-2 |
| `docsan.image` | `ImageProbe`, `Placeholders` | M3-4 |
| `docsan.ooxml.common` | docProps, DrawingML, VML, charts, diagrams | |
| `docsan.ooxml.wml` / `.sml` / `.pml` | Word, Excel (with `formula`, `numfmt`, `headerfooter`), PowerPoint | |
| `docsan.html`, `docsan.css` | `HtmlTokenizer`, `CharRefs`, `HtmlHandler`, `AttrPolicy`; `CssTokenizer`, `CssRewriter` | M6-1 |

### 2.2 Main interfaces

```java
// core
public enum ExitCode { OK(0), USAGE_ERROR(2), UNSUPPORTED_TYPE(3), ENCRYPTED_OR_PROTECTED(4), CORRUPT_INPUT(5),
                       POLICY_VIOLATION(6), SELF_LEAK_CHECK_FAILED(7), RESOURCE_LIMIT(8), OK_WITH_OMISSIONS(10), INTERNAL_ERROR(70) }
public final class SanitizeException extends Exception {          // the only way a handler ends a run
    public SanitizeException(ExitCode code, LogCode reason, long... numbers);   // no String parameter, on purpose
}
public interface Blob { long length(); InputStream open() throws IOException; byte[] bytes() throws IOException; }
        // bytes in memory up to 32 MiB, otherwise a file under $TMPDIR owned by RunContext

public interface Budget {                                         // one per run, shared by every level (frozen at M2-1)
    void member() throws SanitizeException;                       // --max-members, per directory entry
    void inflated(long delta, long producedSoFar, long compressedSoFar) throws SanitizeException;
                                                                  // a member's data: --max-total-bytes, its --max-ratio
    void decoded(long delta) throws SanitizeException;            // other bytes (a single file, a walker stream): total only
    void enter() throws SanitizeException; void leave();          // --max-nesting; the input itself is never entered
    void tick() throws SanitizeException;                         // --timeout
}       // M2-1 changed inflated (the member's own totals, so the ratio needs no hidden state) and added decoded

// container
public interface Handler {
    String id();                                                  // ReportVocabulary words only
    Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException;
}
public interface HandlerContext {
    ScrambleEngine engine(); Budget budget(); Options options();
    PartRecord record();                                          // this member's report entry
    RenameMap siblings();                                         // names of members in the enclosing archive; empty at top level
    Handler handlerFor(DetectedType type) throws SanitizeException;   // recursion into nested content
    HandlerContext child(PartRecord r, RenameMap siblings);
    KeptTokens kept();                                            // every value a rule kept, for the self-check and the report
    BlobSink sink();                                              // added in M1-5: where a handler writes its result (memory up to 32 MiB, then $TMPDIR)
    // added in M2-2 (frozen from here):
    MemberPath path();                                            // the part's path in the input: central-directory indexes from the input down; ROOT for the input
    ArchivePlan archives();                                       // pass 1's per-member decisions and readings; pass 2's placements, for pass 3
    void report(PartRecord member);                               // a member's entry: a top-level part for an archive input (record() is null there), else a child of record()
    HandlerContext member(int index, PartRecord r, RenameMap siblings);   // context for member `index`: path plus the index
}

// scramble
public final class ScrambleEngine {
    public String text(CharSequence s);                           // unit by unit; everything else copied
    public String unit(String unit, Units.Kind kind);             // memoised, injective, never an input token
    public String number(String lexeme);                          // sign, digit count, separators, exponent kept
    public String memberName(String component);                   // stem scrambled, known extension kept
    public String memberNameRedraw(String stem, Predicate<String> free);  // added in M2-2: a value of the stem's shape that `free` accepts; walks the whole shape before exit 70
    public String ident(Idents.Shape shape, String original);     // rsid, GUID, hex id: regenerated in the same shape
    public String dateTime(String isoOrSerial, DateShift.Form f); // shifted by the run offset
    public String constant(String preferred);                     // text the tool introduces; re-drawn if it is an input token
    public void restrictTo(Set<Charset> legacy);                  // a character's pool limited to what every listed charset that can encode the character can encode; unfiltered if that leaves fewer than 2 (comment changed in M1-2 review; signature unchanged)
}

// leak
public final class LayerWalker { public void walk(Blob b, LayerSink sink, Budget budget) throws SanitizeException, IOException; }
public interface LayerSink { void text(CharSequence decoded, LayerKind kind, int partIndex, long offset); void legacy(Charset cs); }

// xml
public final class XmlScanner { public static List<XmlToken> scan(byte[] part) throws SanitizeException; }
public sealed interface XmlToken permits XmlToken.Start, XmlToken.End, XmlToken.Text, XmlToken.CData, XmlToken.Comment, XmlToken.Pi, XmlToken.Decl {
    int start(); int end();                                       // character span in the decoded part
}
public interface XmlVisitor {                                      // what a part handler implements (frozen after M3-1)
    void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException; // e.attributes(): QName, raw span, decoded value
    void text(XmlToken.Text t, ElementPath path, XmlEdit edit) throws SanitizeException;   // one text node: character data + CDATA between other markup
    void comment(XmlToken.Comment c, ElementPath path, XmlEdit edit) throws SanitizeException; // added in M3-1, no default (default-deny)
    void pi(XmlToken.Pi p, ElementPath path, XmlEdit edit) throws SanitizeException;           // added in M3-1, no default
    default void end(XmlToken.End e, ElementPath path) throws SanitizeException {}            // added in M3-1
}
public interface XmlEdit { void replaceAttr(int attrIndex, String decodedValue); void replaceText(String decodedValue); }
// added in M3-1: XmlScanner.decode(byte[]) -> Source, check(Source, Budget) -> Counts, cursor(Source, Budget);
//                XmlOracle.check(byte[] part, Budget) -> Counts; XmlRewriter.rewrite(byte[] part, XmlVisitor, Budget) -> Result

// rules
public enum Kind { TEXT, NAME, NUMBER_DATA, DATE, IDENT, URL, PATH, FORMULA, FIELD, NUMFMT, HEADER_FOOTER, BASE64, XPATH, PREFIX_MAP,
                   STYLE_ID, VML_STYLE, KEEP_ENUM, KEEP_BOOL, KEEP_INT, KEEP_MEASURE, KEEP_COLOR, KEEP_LANG, KEEP_FONT, KEEP_REF, KEEP_NS }
public final class RuleSet { public Kind attr(QName element, QName attr); public Kind text(QName element); public boolean knows(QName element); }

// opc
public interface PartHandler extends Handler { boolean claims(String contentType, String relationshipType, PartName name); }
// added in M3-2 (frozen from here), all with defaults: boolean removes() (false); PartRecord.Action action() (SCRAMBLED);
//   Blob transform(Blob in, HandlerContext ctx, PackagePlan plan, PartName part) (calls transform(in, ctx)): what the
//   package handler calls, so a part handler sees renames, removals and PackagePlan.relationshipId(source, id)
//   (relationship ids are renumbered rId1..n: every r:id must be mapped through it)
```

Rules that come with these interfaces:

- **A kind that is not implemented yet fails the run with exit 70.** It is never mapped to `TEXT` as a stopgap. The gate cannot see a formula scrambled as text (S-06 is not built), so a stopgap would make fixtures green that are not done. This keeps `baseline.json` truthful.
- **`TEXT` is the default.** An attribute or text node with no rule is content. Whether that is also a warning is D6.
- **Nothing takes a `String` for logging or errors.** See 2.9.

**As built (M3-1), `docsan.xml` (D10).** `XmlScanner.decode` picks UTF-8 or UTF-16 LE/BE from the byte-order mark or first bytes (XML 1.0 Appendix F), checks the declared encoding before decoding strictly (another encoding, UTF-32 or EBCDIC: exit 3; a label that contradicts the bytes, bad bytes, a character XML 1.0 forbids: exit 5) and refuses a version other than 1.0 (exit 3). The scanner checks XML 1.0 and Namespaces well-formedness (no DTD, so only the five predefined entities; undeclared prefixes, duplicate expanded attribute names, `xml`/`xmlns` binding rules), refuses `<!DOCTYPE` with exit 5 before StAX ever sees it, and bounds every part (exit 8): 32 MiB, one value (a text node with its CDATA sections, an attribute value, a comment, an instruction's data, or a value a visitor asks for) of 8 Mi characters, depth 2048, 4096 attributes per element (declarations included), names of 1024 characters; every search is linear. Values are decoded as a parser reports them (CR LF and CR become LF; in attributes literal whitespace becomes a space, references do not). `XmlOracle.check` runs the scanner, then the JDK's StAX (DTD and external entities off, its own limits set to the same values, messages never read) on the same bytes, and requires equal counts of elements, attributes and namespace declarations (the fixed `xmlns:xml` binding is not a declaration to StAX); a disagreement is exit 5. `XmlRewriter.rewrite` checks the part that way, scans it again while the visitor asks for edits, copies every character outside an edited span, re-encodes in the input's encoding behind its own BOM, and requires StAX's counts on the output to equal the input's (exit 70 otherwise). Inside an edited value a character equal to the input's at the same position is written as the input wrote it; a changed character where the input had a numeric reference stays a reference in the same radix; other changed characters are escaped (`& < >` and CR in text, also `"`, the quote, tab and LF in attributes); the result is decoded again and must equal the value asked for, else the value is escaped whole, else exit 70 (`]]>` in a CDATA section, `--` in a comment, a CR in a literal section, a character XML forbids). A text node is the run of character data and CDATA sections between other markup. Its new value is placed by the first of these that writes it exactly (review M3-1-a): each piece keeps its share when the length is unchanged; in a node of sections only, the first section takes it; otherwise the first character data takes it (in a node of sections only, new character data right after the last section) and the other pieces are emptied, so the markup stays. Character data can hold any XML character, so a well-formed value never ends in exit 70. Comments and processing instructions are offered everywhere, also outside the root; whitespace outside the root is not. Memory (review M3-1-a): the output is one buffer that edits are written and checked in, and the bytes are encoded from it into an array of the exact size; the heap holds the part's bytes, its text and the output text (two bytes per character once one is outside Latin-1), the output bytes and a few copies of the one value being edited. Parts at both bounds (values of 8 Mi characters, or 1 million small elements, all non-Latin-1) rewrite in 256 MiB and are tested at 320 MiB in a child JVM (`XmlMemoryTest`), leaving the rest of the launcher's 1 GiB to detection, pass 1, the engine and pass 3; pass 1 over a zip holding such a part took 1.8 s at `-Xmx1g`. Rewriting a 63 MB part with 2.8 million elements took 6.5 s before the bound was lowered. `Namespaces.known` reads `docsan/xml/namespaces.txt` (W3C, Dublin Core, ECMA-376 Parts 1–4, the main Microsoft extension namespaces), for M3-3's `KEEP_NS`.

**As built (M3-3), `docsan.rules`.** `Kind` is the frozen list; `Kind.built()` is false for `PATH` (not named as built by M3-3), `FORMULA`, `FIELD`, `NUMFMT`, `HEADER_FOOTER`, `BASE64`, `XPATH`, `PREFIX_MAP`, `STYLE_ID`, `VML_STYLE`: a value of one ends the run with exit 70 (`E7014`, number: the kind's ordinal) unless the item that builds it calls `ValueRewriter.plug(kind, rewriter)`. `RuleSet` keeps the three frozen methods (TEXT where no rule exists) and adds `knows(parent, element)`, `attrRule(parent, element, attr)`, `textRule(parent, element)` and `instruction(target)`, which answer null for "no rule" (D6 needs the difference); a `Rule` carries the kind and its parameters (vocabulary, range, shape, form, scope, reference or namespace form, raw args). The rule-file format (version 1, frozen) is documented in `RuleLoader`: `format 1`, `ns`, `vocab`, `element ELEMENT [KIND ARGS]` (the text kind), `attr ELEMENT|* ATTRIBUTE KIND ARGS`, `pi TARGET KIND ARGS`; names are expanded names, `PARENT/CHILD` qualifies by the direct parent; duplicates, unknown kinds or arguments and undeclared prefixes or vocabularies are errors. Every set starts with `xml.rules` (`xml:space`, `xml:lang`, `xml:base`, `xml:id`) and `mc.rules` (ECMA-376 Part 3: `AlternateContent`, `Choice`, `Fallback`; `Requires`, `Ignorable`, `MustUnderstand` as `KEEP_NS prefixes`; `ProcessContent`, `PreserveElements`, `PreserveAttributes` as `KEEP_NS qnames`). `ValueRewriter` (one per package: `ValueRewriter.of(ctx, plan)`, held in the new `PackagePlan.shared(key, make)`) implements `TEXT`; `NAME [scope]` (the text scramble, re-drawn in shape with `memberNameRedraw` when another name of the scope, compared after NFC and case folding, already took the output); `NUMBER_DATA` (XSD decimal/double, else text); `DATE [iso|serial1900|serial1904]`; `IDENT hex|guid|decimal|alnum` (a value outside the shape is scrambled as text); `URL` (`UrlRewriter.external` when absolute, else `relative`); every `KEEP_*` with a validator (`Keep`, each shape citing its specification), a failing or deny-listed value scrambled as text, never kept; `KEEP_REF rel` mapped through `PackagePlan.relationshipId` (an id the plan does not know is scrambled). `RuleVisitor` is the generic `XmlVisitor` (`rewritePart(in, ctx, plan, part, rules)` for part handlers; protected lookups to refine): namespace declarations are `KEEP_NS uri`; comments are `TEXT`. Review M3-3-a: names, prefixes and targets are never rewritten, so an element or attribute name the rule set does not know (`RuleSet.knowsName`, any namespace; also any name in a namespace not in `namespaces.txt`), an instruction target with no rule, or a namespace prefix that is neither in `docsan/rules/prefixes.txt` (the conventional prefixes per namespace, with sources: ECMA-376, the MS extension specs, python-docx's Mac template, LibreOffice) nor a machine form (`ns` plus 1-3 digits, or one lower-case letter plus up to 3 digits) is exit 6 `E0611` in every strictness (declarations, names and markup-compatibility lists alike). Review M3-3-a2: a declaration is checked before anything else on its element, and a listed prefix is accepted only when bound to a URI it is listed with, used or not (Office declares dozens of extension prefixes on every root; their URIs are in `namespaces.txt`); a listed prefix bound elsewhere is refused. A known name where no rule expects it, a non-whitespace text node where no rule expects text, or a markup-compatibility list entry with an undeclared prefix or an unknown name (`ProcessContent`/`Preserve*` keep only `p:*` and names the rule set knows) is exit 6 `E0610` under `strict`; under `standard` the value is scrambled as `TEXT` (a list entry is removed) with a warning `UNKNOWN_POSITION`/`UNKNOWN_TEXT`/`UNKNOWN_NAME`, once per code and top-level part (`ArchivePlan.warn`, emitted by the pipeline). Validators after review M3-3-a: `KEEP_INT` needs `MIN..MAX` in the rule file and a canonical integer; `KEEP_REF index` is a canonical 32-bit integer; `KEEP_MEASURE` bounds digits per unit (unitless/emu: integer within `ST_Coordinate`, else 5.4 digits; `%` 4.4; `f`/`fd` signed 32-bit); `KEEP_COLOR` scheme index at most 4 digits; `KEEP_FONT` keeps words of letters (any script), at most two 1-2-digit words, spaces, hyphens, a trailing period, or a DrawingML theme-font reference, and nothing with `@ / \ : ; %` or a digit run of three. Kept values with a 6+ digit run remain possible only where the type needs one: unitless EMU coordinates, 6/8-hex-digit colours, 32-bit indexes, cell rows up to 1048576. `KeptTokens.keep(value, kind)` records with the kind (counts for tests and logs; kept values never go to the report, C10); the visitor records every markup name it leaves, the declaration words, `CDATA` and the predefined entity names, so pass 3 sees exactly what was kept.

**As built (M3-5), the shared DrawingML and VML tables (frozen from here).** `docsan/rules/dml.rules` (`a:`, `pic:`, `wp:`, `xdr:`; `wps:`, `wpg:` from [MS-ODRAWXML]; the extensions Office writes on nearly every drawing and theme: `thm15:themeFamily` (name `TEXT`, ids `IDENT guid`), `a14:useLocalDpi`, `a14:hiddenFill`/`hiddenLine`, `a16:creationId`/`predDERef`, `adec:decorative`, `wp14:anchorId`/`editId`, `wp14:sizeRelH`/`sizeRelV` and their percentages) and `docsan/rules/vml.rules` (`v:`, `o:`, `x:`, `w10:`, `pvml:`, the VML drawing part's no-namespace root `xml`, and the no-namespace `div font b i u br` Excel writes inside `v:textbox` for legacy notes, which `CT_Textbox`'s `##local` wildcard admits; the no-namespace `ID` LibreOffice writes on VML shapes, holding the shape name, as `NAME dml-shape`; `x:TextHAlign`/`x:TextVAlign` as `KEEP_ENUM` over the values Part 4 lists). Every element of those namespaces in the ISO/IEC 29500-4:2016 transitional schema files and every attribute of its type has a rule, generated from the schemas (outside the repository; only the tables are committed, D11) and reviewed; each rule's comment names its schema type, and a test fails on a rule without one. Type to kind: enumerations `KEEP_ENUM` over exactly their values (a value of several words, VML `ST_FillMethod`, as a list; `ST_PitchFamily` also without the leading zero, as Office writes it); bounded integers `KEEP_INT` over the type's range; coordinates, percentages, `xsd:long`, decimals and floats `KEEP_MEASURE`; `ST_HexColorRGB`, `ST_ColorType` `KEEP_COLOR`; `ST_Lang` `KEEP_LANG`; `ST_TextTypeface` `KEEP_FONT`; `ST_RelationshipId` `KEEP_REF rel`; `ST_DrawingElementId`, `ST_StyleMatrixColumnIndex` `KEEP_REF index`; `ST_Guid` `IDENT guid`; `ST_Panose` `IDENT hex`; strings `TEXT`, except where the specification's text gives the value a meaning: shape names `NAME dml-shape`; hyperlink `action` (parameterless `ppaction://` verbs), `fld/@type`, `font/@script` (ISO 15924), `graphicData/@uri` `KEEP_ENUM` over listed values; `ext/@uri` `IDENT guid` (amended in review M4-5-a by the manager's decision: an extension URI is a fixed constant by which Office wires an extension in, so a URI on the sourced list `dml.ext-uri` (likewise `chart.ext-uri` for `c:ext`, `sml.ext-uri` for `x:ext`), listed only where the extension's content is itself handled by rules, is kept; any other URI is still regenerated; rule-file form `IDENT guid VOCAB`, compared without case); `invalidUrl`, VML `href`/`src` `URL`; `xdr` `textlink`/`macro` and `x:Fmla*` `FORMULA`; `o:FieldCodes` `FIELD`; `o:gfxdata`, `o:ink/@i` `BASE64`. VML ids and every reference to them (`type="#id"`, `o:spid`, `ShapeID`, `idref`, `mso-next-textbox`) are `TEXT`, so they still match. Elements are declared by name with the union of their types' attributes; `wp:align` (two types) is declared under each parent. **Shape guides** (review M3-5-a finding 3): `gd/@name`, `gd/@fmla`, `ST_AdjCoordinate`, `ST_AdjAngle` are `FORMULA dml-guide name|formula|coordinate|angle`, built in `docsan.ooxml.common.ShapeGuides` (one per document) and plugged for the argument `dml-guide` only: the 17 operators of Part 1, 20.1.9.11 with their argument counts, the built-in guide names, the preset adjust names (`adj`, `adj1`-`adj8`, `hf`, `vf`) and numbers within `ST_Coordinate` (formula arguments, coordinates) or `xsd:int` (angles) are kept; any other guide name is scrambled, the same name to the same output in the document and every reference to it, re-drawn when it would hit a kept name or another name's output; an unparsable formula is scrambled whole; a guide name of digits only (it cannot be referenced) has its digits scrambled, with no re-draw. **For M4-2:** `ValueRewriter.plug(kind, rewriter)` now receives only rules of that kind *without arguments*; a rule with arguments reaches only `plug(kind, firstArgument, rewriter)`. So M4-2's spreadsheet `FORMULA` plug never receives a shape guide, and must not dispatch on `dml-guide`. **`VML_STYLE`** is built in `docsan.ooxml.common.VmlStyle` and plugged in by `DrawingRules.values`/`rewritePart` (per part, carrying its policy, once per syntax argument); `Kind.VML_STYLE.built()` stays false, so a rule set used without the plug still exits 70. Its argument names the syntax: `style` (known property names of the VML `style` attribute with checked values kept; a known property with another value keeps its name and its value is scrambled; an unknown property is D6 markup with no rule: exit 6 `E0610` under `strict`, scrambled with `UNKNOWN_TEXT` under `standard`), `numbers` (number lists: `coordsize`, `adj`, `x:Anchor`, ...), `path` (path commands), `formula` (`v:f/@eqn`); `path` and `formula` are kept whole when every item passes, else scrambled whole; a path follows Part 4's parameter rule (a command that takes parameters is followed by a number, sign, reference or comma; a run of parameterless commands is `(nf|ns)? x? e?`, so Word's arc `nsxe` passes and `ee ex xx` do not; signed 32-bit integers), so words of command letters are not paths (review M3-5-a finding 1); `numbers` is checked item by item, a failing item scrambled with its VML unit kept (finding 5). `docsan.ooxml.common.DrawingParts` claims the theme and theme-override, VML drawing and worksheet drawing content types (handler `file.text`) and is in `PartRegistry.standard()`. Interface notes: `docsan.rules.Keep` and six of its validators are public (no signature change); `ValueRewriter.plug(kind, argument, rewriter)` added and `plug(kind, rewriter)` narrowed to rules without arguments (above); the `Kind` comments of `FORMULA` and `VML_STYLE` and the rule-file format's list of arguments in `RuleLoader` say which arguments are in use. Not covered: chart, diagram and locked-canvas namespaces (`c:`, `dgm:`, `lc:`) and other DrawingML extensions (exit 6 until their tables exist); the VML `ProgID` is scrambled like any string.

**As built (M3-6), the Word stories.** `docsan/rules/wml.rules` (the WordprocessingML main namespace) and `docsan/rules/math.rules` (Office Math, `m:`: equations, and the `m:mathPr` every Word settings part holds), generated from the ISO/IEC 29500-4:2016 transitional `wml.xsd` and `shared-math.xsd` as M3-5 did (613 and 124 element names; every rule names its schema type, a test fails on one without). Type to kind, beyond M3-5's: `w:ST_DecimalNumber` `KEEP_INT` over the signed 32-bit range (the schema type is unbounded), except annotation, revision and note ids and numbering ids (`KEEP_REF index`) and the ids Word draws (`div/@w:id`, `divId`, the content-control `w:id`: `IDENT int32`, regenerated within the signed 32-bit range); twips, half-points, eighths, pixels, `ST_TextScale`, `ST_MeasurementOrPercent`, `ST_DecimalNumberOrPercent` `KEEP_MEASURE`; `ST_HexColor` `KEEP_COLOR`; `ST_LongHexNumber`, `ST_ShortHexNumber` `IDENT hex` (rsids everywhere, `nsid`, `tmpl`, `tplc`, symbol characters), except `tblLook/@w:val` (`KEEP_ENUM` over the 64 combinations of its six flags); `ST_UcharHexNumber` and `ST_Cnf` `KEEP_ENUM` over their whole value spaces (256 bytes; 4096 twelve-digit 0/1 strings); `ST_DateTime` `DATE`. Strings `TEXT`, except: every `@w:author` `NAME author`; bookmark names, hyperlink anchors and form-field names `NAME bookmark`; move names `NAME move`; `docVar/@w:name` `NAME docvar`; building-block names and placeholder references `NAME docpart`, categories `NAME docpart-category`; fonts `KEEP_FONT`; `hyperlink/@w:tgtFrame` and `compatSetting` name, uri, val `KEEP_ENUM` over listed values (the compat names are from memory and fail closed); `storeItemID` `IDENT guid`; `fldSimple/@w:instr`, `instrText`, `delInstrText`, `objectEmbed`/`objectLink` `@w:fieldCodes` `FIELD`, and `dateFormat`, text form-field `format` `FIELD picture` (all exit 70 until M3-8); `dataBinding` `XPATH`/`PREFIX_MAP` (M3-8); `fldData` and the protection hashes `BASE64` (exit 70). `w:name` and `w:style` are declared under each parent (a style's name is not a building block's). Word extensions every Word 2010+ document carries: `w14:paraId`/`textId` on `w:p` and `w:tr` (`IDENT hex31`: 1..0x7FFFFFFF, [MS-DOCX] 2.6.2.3-4), `w14:docId`, `w15:docId`, `w14:defaultImageDpi`, `w15:chartTrackingRefBased`; the rest of `w14`/`w15`/`w16*` is not covered (exit 6, H-1). **Handlers** (`docsan.ooxml.wml.WmlParts`, handler id `file.text`, in `PartRegistry.standard()`): claims the main document in its four content types, glossary, header, footer, footnotes, endnotes, styles, styles-with-effects, numbering, settings and web settings; rules `xml mc dml vml math wml`; node by node through `RuleVisitor`, so hidden, white or tiny text is scrambled like any text and a word split across runs is scrambled piece by piece. Comments, people, the font table and the annotation parts are M3-7's and stay unclaimed. **`STYLE_ID id|name`** (D9, `docsan.ooxml.wml.StyleIds`, one per package; review M3-6-a): every styles part (including the glossary's and styles-with-effects) is read before any part is rewritten; a style ID or name is kept only when it is on the built-in table `docsan/ooxml/wml/builtin-styles.txt` (267 [MS-OE376] names, the IDs Word writes for them, observed or by the rule the observed ones follow, and LibreOffice's export names; exact match), no style marked `customStyle` true in any styles part has it, and it holds no deny-list entry; anything else (custom and unflagged user styles, references to styles off the table) is scrambled with `ValueRewriter.name` (scopes `style-id`, `style-name`), so a custom ID maps alike in its definition and in every `pStyle`, `rStyle`, `tblStyle`, `basedOn`, `next`, `link`, `numStyleLink`, `styleLink`, numbering level and settings reference, in every part. A latent style's name follows the `name` rule: kept when on the table. **`NUMFMT wml-level`** (`docsan.ooxml.wml.LevelText`): `%1`-`%9` in `lvlText` kept, every other piece scrambled as text. Both plugged per argument; `Kind.STYLE_ID.built()` and `Kind.NUMFMT.built()` stay false. **Interface additions:** `Idents.Shape.HEX31` and `INT32` (review M3-6-a; rule-file arguments `IDENT hex31|int32`; `Idents.form`; the engine re-draws until the result is within the shape's bounds, still injective per shape); `PackagePlan.PartReader`, `PackagePlan.reader(PartReader)` and `PackagePlan.read(Member)` (null without a reader), with `OpcHandler` setting the reader before execution, so a part handler can read another part's input bytes before its turn (re-read, not counted again); `Kind` comments of `FIELD`, `NUMFMT`, `STYLE_ID` and the rule-file argument list in `RuleLoader` updated. Three tests that used the main part as "the unclaimed part" (`OpcHandlerTest`, two in `OpcRunTest`) now add a part of an invented content type (the property they test is unchanged), and a new `OpcRunTest` case keeps the old input (a main part in a foreign namespace: exit 6 `E0611`); `DetectionRunTest`'s minimal docx is now a WordprocessingML document, and its two cases that expected the unclaimed main part now expect it sanitized (exit 0).

**As built (M3-7), Word annotations, links and removals.** `WmlParts` also claims the comments part, the people part and the comment extension parts (extended comments, comment ids, extensible comments; [MS-DOCX] 2.5.3, 2.8.3) and the font table, all through the same rule set. `wml.rules` gains `w15:people`/`person`/`presenceInfo` (`w15:author` and `w15:userId` `NAME author`, so a person, a comment author and a revision author map alike, and a `None`-provider user id still equals its author; `providerId` `KEEP_ENUM` over `None AD`, the one-word values [MS-DOCX] 2.5.3.6 lists, so `Windows Live` is scrambled as text), `w15:commentsEx`/`commentEx` (`paraId`, `paraIdParent` `IDENT hex31`, `done` `KEEP_BOOL`), `w16cid:commentsIds`/`commentId` (`paraId`, `durableId` `IDENT hex31`; [MS-DOCX] 2.8.3.1 bounds `durableId` below 0x7FFFFFFF), `w16cex:commentsExtensible`/`commentExtensible` (`durableId` `IDENT hex31`, `dateUtc` `DATE`, `intelligentPlaceholder` `KEEP_BOOL`; its `extLst` is not covered, exit 6) and `w16du:dateUtc` `DATE` on every element. Links between those parts hold because the engine memoizes `IDENT hex31` per original. The font table keeps font and alternative names (`KEEP_FONT`, D9) and regenerates PANOSE numbers and font signatures in shape (`IDENT hex`; a value that is not hex is scrambled as text) and embedding keys (`IDENT guid`). **Embedded fonts (D4)**: `docsan.ooxml.common.EmbeddedFonts` claims the font content types (`obfuscatedFont`, `x-fontdata`, `x-font-ttf`) and any part a font relationship (transitional or strict) points at, and refuses it with exit 6 `E0614` (`LogCode.EMBEDDED_FONT`) while the package is planned. Hyperlinks, the attached template, mail-merge settings and data sources, custom XML and VBA removal (`.docm` keeps its macro-enabled main content type) needed nothing beyond M3-2 to M3-6. **Interface addition:** `PartHandler.accept(PartName, int index)` (default accepts), called by `PackagePlan.make` for every claimed part before anything is transformed or removed. Not covered: the mail-merge recipient data part (its `w:uniqueTag` is `BASE64`; the part is unclaimed, exit 6), Word's key-map customizations and toolbar parts of `.docm` files (unclaimed, exit 6).

**As built (M3-8), fields and bindings.** All in `docsan.ooxml.wml`, plugged by `WmlParts.values` per kind and argument (`FIELD` without argument and `FIELD picture`; `XPATH`, `PREFIX_MAP` without argument); `Kind.FIELD/XPATH/PREFIX_MAP.built()` stay false, so a rule set used without the plugs still exits 70 (and VML `o:FieldCodes` outside Word parts). **`FieldCodes`** tokenizes an instruction (ECMA-376 Part 1, 17.16.1: words, quoted arguments with `\"` and `\\`, switches `\x`) and keeps the field type when it is one of 17.16.5's (plus `EMBED SHAPE CONTROL ADDIN PRIVATE DDE DDEAUTO IMPORT GLOSSARY DISPLAYBARCODE MERGEBARCODE`; any case), every switch, `\*` general-format keywords (17.16.4.3), valid date and numeric pictures (`FieldPictures`, 17.16.4.1-2: codes kept, quoted literal text scrambled, anything else scrambled whole), built-in property names after `DOCPROPERTY`/`INFO`, formula-field functions and `ABOVE BELOW LEFT RIGHT`, `TOC \o \l \n` level ranges, `HYPERLINK \t` reserved frames, `SYMBOL \f` fonts (`Keep.font`), built-in style names (`StyleIds`); every other argument is scrambled with its length and classes, names through the scopes of their definitions (`bookmark` for `REF PAGEREF NOTEREF GOTOBUTTON SET ASK`, `INCLUDETEXT`'s second argument, `HYPERLINK \l`, `TOC \b`, `INDEX \b`, `XE \r`, and a field type that is none, which Word reads as a bookmark; `docvar`; `custom-property`; style names). **URLs and paths in instructions (`HYPERLINK`, `INCLUDETEXT`, `INCLUDEPICTURE`, `LINK`) are text, scrambled unit by unit with the scheme, not sent through `UrlRewriter`:** CONTRACT 1.8 says so for field instructions, and a `w:instrText` is a text node whose length S-04 checks. **`FieldText`** reads a part before rewriting it (only when its bytes name `instrText`, or it is UTF-16): it follows `w:fldChar` begin/separate/end, joins each field's `w:instrText`/`w:delInstrText` pieces with `\u0001` where a nested field stands, rewrites the whole and cuts it back; a piece outside any field's instruction is an instruction of its own. `FieldText.Visitor` (a `RuleVisitor`) writes the pieces in the same order. A kept unit the pieces cut (`PAGE`|`REF`) is recorded piece by piece, so pass 3 sees the words the raw layer has. **`DataBinding`**: prefix mappings keep known namespace URIs and acceptable prefixes (`Prefixes.acceptable(prefix)`, so `ns0`), scramble others (prefixes as names of scope `xml-prefix`, shared with the XPath); the XPath (XPath 1.0, 3.7) keeps its syntax, axis names, node types, core functions, operator names and positional predicates `[n]`, and scrambles every name (scope `xpath-name`), literal and other number; anything unreadable is scrambled whole. Every result keeps its length. **Rules:** comments of `wml.rules`, `vml.rules`, `Kind` and `RuleLoader` updated; `wml.rules` gains the content-control extensions `w14:checkbox`/`checked`/`checkedState`/`uncheckedState`, `w15:color`, `appearance`, `dataBinding` (as `w:dataBinding`), `repeatingSection`, `sectionTitle`, `doNotAllowInsertDeleteSection`, `repeatingSectionItem`, `webExtensionLinked`, `webExtensionCreated` ([MS-DOCX], from memory, fail closed). No frozen interface changed.

**As built (M4-1), the workbook core.** `docsan/rules/sml.rules` (the SpreadsheetML main namespace), generated from the ISO/IEC 29500-4:2016 transitional `sml.xsd` as M3-5 and M3-6 did (389 element names, 1606 attribute rules; every rule names its schema type, a test fails on one without). Type to kind, beyond M3-6's: `xsd:unsignedInt` and its index restrictions (`ST_NumFmtId`, `ST_FontId`, `ST_DxfId`, ...) `KEEP_INT` over the type's range; `xsd:double` `KEEP_MEASURE`, except data (pivot-cache numbers, grouping bounds, filter values, query parameters: `NUMBER_DATA`; the cache's refresh date `DATE serial1900`); `ST_Ref`, `ST_CellRef`, `ST_RefA` `KEEP_REF cell`, `ST_Sqref` and `ST_CellSpans` `KEEP_REF cells`; `ST_UnsignedIntHex` `KEEP_COLOR`; `ST_UnsignedShortHex` (legacy password hashes) `IDENT hex`; `ST_Formula` `FORMULA` (no argument); `ST_CellType`'s vocabulary also lists `d` (Part 1, 18.18.11). Strings `TEXT`, except: sheet names wherever a sheet is named (`sheet/@name`, pivot and consolidation sources, external sheet names, sheet renames in revisions) `NAME sheet`; defined names `NAME defined-name` (M4-2 must keep the `_xlnm.` names); table names `NAME table`; user and comment-author names `NAME author`; fonts `KEEP_FONT`; cell-style and table-style names `STYLE_ID cell-style|table-style`; formulas held as strings (`hyperlink/@location`, `cfvo/@val`, `calculatedItem/@formula`, `cacheField/@formula`, `parameter/@cell`, external `definedName/@refersTo`, `oleObject/@link`) `FORMULA`; `numFmt/@formatCode`, `serverFormat/@format` `NUMFMT`; header and footer text `HEADER_FOOTER`; file paths `PATH`; web URLs `URL`; XML-map XPaths and prefixes `XPATH`, `PREFIX_MAP` (exit 70 in workbooks: plugged for Word parts only); hash algorithm names and `fileVersion/@appName` `KEEP_ENUM`. The Excel 2010+ extension namespaces (x14, x14ac, x15, x15ac, xr*, xcalcf, LibreOffice's loext) are not covered: exit 6 (H-1). **Handlers** (`docsan.ooxml.sml.SmlParts`, handler id `file.text`, in `PartRegistry.standard()`): claims the workbook in its four content types, worksheets, shared strings, styles and the calculation chain; rules `xml mc dml vml sml`. **`WorkbookIndex`** (one per package, `PackagePlan.shared`; read from the input bytes of the workbook and styles parts through `PackagePlan.read` before any SpreadsheetML part is rewritten): sheets in workbook order with state, sheet id and relationship id; the date system (`workbookPr/@date1904`); for each `cellXfs/xf` whether its number format is a date (`NumberFormats`: built-in ids 14-22, 27-36, 45-47, 50-58, or a code with `y m d h s` outside quotes, brackets, escapes and the character after `_` or `*`); cell styles and custom table styles; defined names with `localSheetId` (for M4-2). Each sheet's name is drawn there, in workbook order, through `ValueRewriter.name("sheet", ...)`, so the draw does not depend on part order; `sheetName(asWritten)` gives a reference that differs from a defined sheet only in case the definition's output in the reference's case (letter by letter, when every class holds; otherwise a name of its own), which is what M4-2's formulas need. **`SheetVisitor`** (a `RuleVisitor` for worksheets) decides `row/c/v` by the cell's `t`: `s` `KEEP_REF index`; `n` or absent `NUMBER_DATA`, or `DATE serial1900|serial1904` when the cell's `s` names a date format; `d` `DATE iso`; `b` kept when `0` or `1`; `e` kept when one of the formula grammar's seven error constants, `#GETTING_DATA` or the Excel 365 errors (`#SPILL!` ...; from memory, fail closed); `str`, `inlineStr` and anything else `TEXT`. Visibility is never consulted. **`STYLE_ID cell-style|table-style`** (`StyleNames`): a cell-style name is kept only when a `cellStyle` of the workbook has it with a `builtinId` whose Part 1, 18.8.7 name it is (`RowLevel_n`/`ColLevel_n` with `iLevel`); a table-style name only when it is a predefined `TableStyle*`/`PivotStyle*` name no `tableStyle` of the workbook redefines; anything else `ValueRewriter.name` (scopes `cell-style`, `table-style`), the same in definition and references. **Interface additions:** rule-file arguments `STYLE_ID cell-style|table-style` (comments of `Kind` and `RuleLoader` updated). No frozen interface changed. `OpcHandlerTest.nestedPackagesGoToTheirOwnHandlerOneLevelDown` used the inner workbook part as "the unclaimed part"; it now adds a part of an invented content type at that index (the property it tests is unchanged). **Review M4-1-a/b fixes:** (1) pass 3 (`SelfLeakCheck`, `MarkupReading`; as amended in review M4-1-a2) reads a raw markup line with each well-formed reference ending in `;` decoded in place where the gate decodes (element text and attribute values), so the spelling of a reference copied with a kept value (`&#xFF2D;` spells `xff`, `&#80;AGE` spells `age`) is no survivor; plain text, comments, CDATA, instructions, references without `;` and anything before a line's first tag stay raw, as the gate reads them; pass 1 still collects every raw spelling. Old and new pass 3 find the same tokens on all 58 fixture outputs (every openpyxl workbook, whose theme writes its East Asian fonts as references, ended with exit 7; the M3-8 note on `&#80;AGE` is resolved). (2) `SmlVisitor` (every SpreadsheetML part) decodes `s:ST_Xstring`'s `_xHHHH_` escapes (Part 1, 22.9.2.19) of a `TEXT` or `NAME` value before rewriting and writes each escaped position back as an escape in its hex case, so `_x000D_` stays a carriage return and escaped letters are scrambled by class; `RuleVisitor.rewrite(Rule, String, Scope)` added as a protected hook. Residue: a scrambled literal `_x` followed by four hex-looking characters can read as an escape. (3) Column widths are `KEEP_MEASURE chars` (`Keep.columnWidth`: 0 to 255, up to ten decimals; Excel writes 1/256 steps). (4) OLE ProgIDs (`o:OLEObject/@ProgID`, `w:objectEmbed`/`objectLink/@w:progId`, `x:oleObject`/`oleLink/@progId`) are `KEEP_ENUM` over the ProgIDs Office and LibreOffice write (`ole.progid` in vml.rules, the same list as `wml.progid`, `sml.progid`; from memory, fail closed); the built-in VML shape types `_x0000_t0`-`_x0000_t202` are kept in `v:shapetype/@id` and `v:shape/@type` (`KEEP_ENUM ... fragment`, a rule-file argument added: `#` followed by a vocabulary value). (5) A shared-string index is kept only when it is a canonical integer below the count of `sst/si` (`WorkbookIndex.sharedString`); otherwise exit 5 `E0526` (`SML_SHARED_STRING_INDEX`; CONTRACT 1.2, no salvage). (6) `WorkbookIndex` reads only the styles and shared-strings parts the workbook part's relationships name.

**As built (M4-2), formulas.** `docsan.ooxml.sml.formula`: `FormulaRewriter` (one per package, `PackagePlan.shared`, made after `WorkbookIndex` with every defined name drawn in workbook order) is plugged by `SmlParts.values` as `FORMULA` without arguments only (shape guides keep `FORMULA dml-guide`); a lossless scanner over Part 1, 18.17 and [MS-XLSX] 2.2.2 that keeps every value's length and character classes. Kept: operators, whitespace, `@`, spill `#`, A1 references (bounds `XFD`/1048576, canonical rows only), column and row ranges, error literals, booleans, book indexes `[n]`, structured-reference item specifiers, function names of `docsan/sml/functions.txt` (18.17.7 and the `_xlfn.`/`_xlws.` future functions, case ignored, prefixes optional), the 14 built-in `_xlnm.` names, prefixes `_xlfn. _xlws. _xludf. _xlpm.`, and (from the table) a whole-argument integer of at most three digits where the function's argument selects by it (`VLOOKUP` 3, `INDEX` 2-4, `SUBTOTAL` 1, ...) and a string keyword where the argument takes one (`DATEDIF` 3, `CELL` 1, `INFO` 1), so LibreOffice recalculates without new errors. Scrambled: sheet names (`WorkbookIndex.sheetName`, quoted with `''`, 3D, after `[n]`; a path before `[Book]` as text), defined names and unknown function names (`definedName`: case-insensitive to the definition, recased), table names (`NAME table`) and column names (text, as the table's own rules write them), `_xlpm.` parameters (scope `formula-parameter`), string literals (text), numbers (`engine.number`). An R1C1-shaped word is a name (stored formulas are A1; review M4-2-a finding 1) and scrambled. Every name is drawn under `Shapes.keeps`: it never takes the shape of a cell, R1C1 reference, column, boolean or function its original did not have. An unreadable formula is scrambled whole as text. `SmlVisitor` routes every `NAME defined-name` value through `definedName` and decodes `_xHHHH_` escapes for `FORMULA` too; `DrawingParts` plugs `SmlParts.values` in a workbook, so `x:Fmla*` and `xdr` `macro`/`textlink` are rewritten whatever part comes first (outside a workbook they still exit 70). Cached results follow the cell's type (M4-1). **Interface additions:** `ValueRewriter.name(scope, value, Predicate acceptable)` (the condition applies to a name's first draw); `WorkbookIndex.recase` public; sheet names drawn under `Shapes.keeps`; `SmlVisitor`/`SheetVisitor` constructors take the `FormulaRewriter` (package-private); `SmlParts.workbook(plan)`. No frozen interface changed.

**As built (M4-3), sheet features.** `SmlParts` also claims comments, tables, threaded comments and persons (`application/vnd.ms-excel.threadedcomments+xml`, `application/vnd.ms-excel.person+xml`) and loads `docsan/rules/smltc.rules` after `sml.rules` (the [MS-XLSX] threaded-comments namespace, added to `namespaces.txt`; from memory of that schema, fail closed: person names and user ids `NAME author`, the GUIDs that tie comments, replies, mentions and persons `IDENT guid`, `dT` `DATE`, text `TEXT`, `providerId` `KEEP_ENUM None AD`). A legacy comment's author `tc={GUID}` (Excel's link from the note to its thread) keeps `tc=` and gets the GUID's regenerated form (`SmlVisitor`). **`NUMFMT`** (no argument; `FormatCodes`, plugged by `SmlParts.values`; Word's `NUMFMT wml-level` keeps its own plug): a lossless scanner over Part 1, 18.8.31 that keeps `General`, `AM/PM`, `A/P`, `B1`/`B2`, code words (review M4-3-a: runs of `d` 1-4, `m` 1-5, `y` 2/4, `h`/`s` 1-2, `e` 1-2, `g` 1-3, `b` 2/4, `aaa(a)`, as one run, or all runs of two or more, or `ge`/`ggge`), runs of ASCII zeros and fraction denominators (a run after `/`), colours (`[Red]`, `[Color1]`-`[Color56]`), elapsed time, `[$-x-sysdate]`/`[$-x-systime]`, `[DBNum1-4]`/`[NatNum..]`, condition operators, condition constants that are 0, all nines or a power of ten, and locale ids of up to four hex digits; scrambles as text quoted literals, runs of backslash escapes (as one text), the character after `*` and `_`, currency text, unknown bracket contents, any other digit run (of any digit block) and non-ASCII words; other condition numbers with `engine.number`; longer locale ids as hex of the same shape; any other ASCII word is replaced letter for letter by code letters the engine draws (so `shed` or a name never survives and the format stays valid). Kept all-nines conditions may hold six or more digits (`[<=9999999]`; gate-issues/022). The format argument of `TEXT(...)` (a whole-argument literal, `""` unescaped and re-escaped) goes through the same scanner (`FormulaRewriter`). **`HEADER_FOOTER`** (no argument; `HeaderFooterCodes`): `&&`, `&L &C &R &P &N &D &T &F &A &Z &G &B &I &U &E &S &X &Y &O &H` (either case, one letter each), `&nn` (1-3 digits), `&K` with `RRGGBB` or `TTSNN`, `&"font,style"` (font kept when `Keep.font` accepts it or `-`; style kept when `Regular Bold Italic`, `Bold Italic` or `-`) are kept; everything else is text. `SmlVisitor` decodes `_xHHHH_` escapes for both kinds too. **Tables:** `WorkbookIndex` reads every table part (package order) before any part is rewritten and draws table names after the sheets (`tableName`: `NAME table` under `Shapes.keeps`, case-insensitive to the definition, recased); `FormulaRewriter` maps table names before `[`, and a table's name standing alone, through it, and column specifiers through `WorkbookIndex.columnName` (text, case-insensitive to the referenced table's column, `'` escapes kept in place); the table part's own `name`/`displayName` go through it too, so header cells, `tableColumn/@name` and formulas agree. **Conditional formats:** a `cfvo/@val` of type `percent` or `percentile` that is a number 0-100 is scrambled as a number when the result stays within 0-100, otherwise kept (only `100` and its decimal forms); any other value is `FORMULA` (`SheetVisitor`). **Filters:** a `dateGroupItem`'s fields are read as one date, shifted by the run's offset and written back field by field (`SmlVisitor`). **Date validations** (review M4-3-b F2): a constant serial in `formula1`/`formula2` of a `date` or `time` `dataValidation` is a `DATE` in the workbook's serial form, shifted as the date cells are; any other bound is a formula (`SheetVisitor`). Data validation, `cfRule/@text`, filter values, sort lists and hyperlinks needed nothing beyond M4-1/M4-2's rules. **Interface additions:** `WorkbookIndex.Table`, `tables()`, `tableName`, `columnName`, `isTable`; `FormulaRewriter.tableName`; `FormatCodes`, `HeaderFooterCodes` (public, `KindRewriter`); `SmlParts.RULES` gains `smltc`. No frozen interface changed. Not covered: Excel's extension markup on tables, comments and filters (`xr:uid`, `x14`, `x15`; exit 6, H-1), LibreOffice's `loext` (exit 6), XML-mapped table columns (`xmlColumnPr/@xpath`, `XPATH`: exit 70).

**As built (M4-4), caches, externals, removals.** `SmlParts` also claims pivot cache definitions and records, pivot tables, external links, connections and query tables (ECMA-376 Part 1, 12.3; content types compared in lower case as `ContentTypes.mediaType` gives them). **`CacheVisitor`** (a `SmlVisitor` for the definitions, records and external links): every copy goes through the same engine as its source, so cache field names equal the header cells, string items the data cells, number items the number cells; a number item of a field whose `cacheField/@numFmtId` is a date format (`WorkbookIndex.dateFormat`) is a serial date (in the records part a field is the item's position in `r`, its format read from the definition whose relationship points at the records part); an ISO date at midnight (`d/@v`, `minDate`, `maxDate`, `rangePr` dates: how Excel caches a whole-day serial) moves by whole days, as the serial cell does, so the cache keeps its cells' dates; a non-date field's `minValue`/`maxValue` are the least and greatest of its number items as written (shared items and records read first; the scramble keeps digit counts, not order), a date field's are shifted; error items and external error cells are kept when a cell would keep them (`SheetVisitor.ERRORS`); an external cell's `v` follows its `t` (number, boolean, error, ISO date, else text; no format, so serials are numbers). LibreOffice refreshes a sanitized pivot table to exactly its cached output (two LibreOffice-made workbooks, one with a date column field). **`SmlVisitor`** routes every `NAME sheet` value (sheet definitions, `worksheetSource/@sheet`, consolidation sources, external `sheetName/@val`) through `WorkbookIndex.sheetName`, as formulas do, so `'[1]Ext Sheet'!A1` and the link's sheet name agree whatever part comes first. **Rules** (`sml.rules`): `worksheetSource/@name`, `rangeSet/@name`, `dataRef/@name` `FORMULA` (a defined name or table, mapped as a formula naming it); `queryTable/@name` `NAME defined-name` (Excel names the query table's defined name after it); `pivotTableDefinition/@name` `NAME pivot-table` (unique, for M4-5's slicers); external `definedName/@refersTo` `FORMULA` and `@sheetId` `KEEP_INT` (`CT_ExternalDefinedName`; missing before); (review M4-4-a, c) Office's generated VML shape ids are kept as structure: `KEEP_REF spid` (rule-file argument added; `Keep.vmlShapeId`: `_x0000_` + `s`/`t`/`i` + a canonical number of at most six digits; `docsan.rules.VmlShapeIds`: where the part has `o:idmap`, only when its 1024-block is listed there, read before the part is rewritten and passed in the new `ValueRewriter.Scope.shapeIds`, addition with a 3-argument constructor kept; any other id scrambled whole as text); `control/@shapeId`, `oleObject/@shapeId`, `comment/@shapeId` are `TEXT`, kept by `SmlVisitor` only when a VML part of the sheet keeps that number (`VmlShapeIds.keptNumbers`), otherwise scrambled as the id's digit unit is on VML shapes' `id` and `o:spid`, `o:OLEObject/@ShapeID`, Word's `w:control/@w:shapeid` and `w:objectEmbed`/`objectLink/@w:shapeId`, and `mso-next-textbox:#id` (VmlStyle); any other id is still scrambled as text, so a control, object or text-box chain still names its shape and idmap blocks hold (M5 must use the same kind for `p:oleObj/@spid`). Review M4-4-b: `ddeLink/@ddeTopic` `PATH`; `workbookPr/@dateCompatibility` `KEEP_BOOL` (ISO/IEC 29500-1 transitional, LibreOffice writes it); a book index before a quoted sheet (`[1]'Sheet'!A1`) is kept; a calculated cache field's bounds (no items, `databaseField="0"`) are scrambled and put in order, and record item positions skip non-database fields. Connection strings, commands, descriptions are `TEXT` whole (no keyword kept: the connection cannot work once servers and databases are scrambled, so keeping `Provider=`/`SELECT` buys nothing). **`PATH`** (no argument; `docsan.url.FilePaths`, plugged by `SmlParts.values`; `Kind.PATH.built()` stays false): an absolute path (drive, UNC, `file:` or other URL, `//`) goes to the placeholder host through `UrlRewriter.external` (C3: no UNC path or drive remains); a relative path keeps its `/` and `\` separators, `.` and `..`, each segment scrambled as a member name (known extension kept). **`PrinterSettings`** (`docsan.ooxml.common`, in `PartRegistry.standard()` after images): claims the three printer-settings content types and writes as many zero bytes as the part had (handler `file`, action `replaced`), so `pageSetup/@r:id` still resolves (2.6). `part-names.rules` gains the four [MS-XLSX] external link path types (`xlExternalLinkPath/xlPathMissing`, `xlStartup`, `xlAlternateStartup`, `xlLibrary`; from memory, fail closed). VBA (`.xlsm` keeps its macro-enabled main type) and `customXml/*` (D1: Power Query's DataMashup leaves with it) needed nothing new. **Interface additions:** `WorkbookIndex.dateFormat(numFmtId)`; `SmlVisitor` and `SheetVisitor` constructors take the `WorkbookIndex` (package-private); `docsan.url.FilePaths`; `docsan.ooxml.common.PrinterSettings`. No frozen interface changed. `SmlPartsTest.theStandardRegistryClaimsTheCoreParts` asserted that pivot caches, external links and query tables were not claimed yet; it now asserts they are (and printer settings), and that chartsheets and slicer caches are not (M4-5). Not covered: Excel's extension markup on pivot caches and tables, external links and query tables (`x14`, `xr`, `xr16` `uid`s, `x15` data-model connections; exit 6, H-1), so Excel-written pivot tables are still refused; a form control's DrawingML twin (`xdr:cNvPr/@id` kept as an index while its VML id is scrambled; its `a14:compatExt` link is exit 6 anyway); grouping labels (`groupItems/s`) are text while their numeric bounds are numbers; `--dates randomize` shifts a cached ISO date and its serial cell by different offsets.

**As built (M4-5), charts, slicers, timelines.** **`dml.chart`** (`docsan.ooxml.common.ChartParts`, handler id `file.text`, in `PartRegistry.standard()` after the drawing parts) claims the chart, chart drawing (user shapes), chart style, chart colour style and chartex content types whatever relationship points at them, in any package. Rules `docsan/rules/chart.rules`: `c:` and `cdr:` generated from the ISO/IEC 29500-4:2016 `dml-chart.xsd` and `dml-chartDrawing.xsd` as M3-5 did (250 element names; percentage-or-number unions `KEEP_MEASURE`; axis ids, indexes, counts `KEEP_INT`; `c:f` `FORMULA`, `c:formatCode` and every `formatCode` `NUMFMT`, header and footer text `HEADER_FOOTER`, `ext/@uri` `IDENT guid chart.ext-uri` (listed URIs kept, review M4-5-a), the numbers on the data's scale the author types (axis `max`/`min`/`crossesAt`/units, display units, trendline intercept and forecasts, error amounts, split positions, picture stack units; chartex value bounds, bins, bin sizes) `NUMBER_DATA` (review M4-5-a finding 1: on a date axis, which `ChartVisitor.dateAxes` reads before the part is rewritten from `c:dateAx`, an axis `c:numFmt` that is a date, or a group's category or value caches in a date format, the bounds and crossing point are serial dates shifted as the cached dates, and chartex bins over a date dimension likewise), page margins `KEEP_MEASURE inches`, `c15:ser/c:order` `KEEP_INT`, `cdr:cNvPr/@name` `NAME dml-shape`, `cdr` `macro`/`textlink` `FORMULA`); the extension sections `c14:` (style, pivot options, sketch options, inverted fills), `c15:` (leader lines, label field tables and ranges with their caches, filtered series, full/level/formula references, category filter exceptions), `c16:` (`uniqueId` `IDENT guid`), `c16r3:` (`dispNaAsBlank`), `cs:` (chart style and colour style parts) and `cx:` (chartex) written from [MS-ODRAWXML] from memory, fail closed, with the attributes of the DrawingML types they reuse generated from `dml-main.xsd`; `c16r2:` has no element. Each rule names its type; a test fails on one without. **`ChartVisitor`**: a cached point under `c:numCache`/`c:numLit` (and `cx:numDim`) is `NUMBER_DATA`, or a serial date when the point's or the cache's format code is a date (`NumberFormats.dateCode`), shifted in the workbook's date system in a workbook, else in the chart's `c:date1904`; an error value a cell keeps is kept; every other point is text, so a cached copy maps as its cell (strings by the engine's memo, numbers digit run by digit run, dates by the run's offset). `c:pivotSource/c:name` (`[file]sheet!pivot`): file as a member name (known extension kept and recorded), sheet through `WorkbookIndex.sheetName`, pivot table as `NAME pivot-table`. `auto` is kept where [MS-ODRAWXML] allows it or a number (`cs:styleClr/@val`, `cx:catScaling`, `cx:valScaling`, `cx:binning` bounds). Strings are read with their `_xHHHH_` escapes (`docsan.ooxml.sml.Xstrings`, taken out of `SmlVisitor` without change). `FORMULA`, `NUMFMT`, `HEADER_FOOTER` without arguments go to the visitor's own rewriters, never plugged into a document's shared rewriter: in a workbook the workbook's (`SmlParts.values`, `FormulaRewriter.of`, `FormatCodes`, `HeaderFooterCodes`); in a document or presentation a `FormulaRewriter` over the package's empty `WorkbookIndex`, so sheet and defined names are scrambled as names of their scope (the same output as the embedded workbook's own names unless a collision there re-drew one). `c:externalData/@r:id` and `c:userShapes/@r:id` are `KEEP_REF rel`; the embedded workbook is `NestedPackageHandler`'s (a package of its own). **`graphic.rules`** (added to `DrawingRules.FILES`, so every drawing-capable rule set has it): `a:graphicData/c:chart` and `a:graphicData/cx:chart` (`KEEP_REF rel`), `a:graphicData/sle:slicer/@name` `NAME slicer`, `a:graphicData/tsle:timeslicer/@name` `NAME timeline`; `dml.rules`' `dml.graphic-uri` gains the timeslicer URI; `namespaces.txt`/`prefixes.txt` gain `sle` (2010/slicer), `sle15` (2012/slicer), `tsle` (2012/timeslicer). **Slicers and timelines** (`SmlParts` claims chartsheets, slicers, slicer caches, timelines, timeline caches; `docsan/rules/slicer.rules`, [MS-XLSX] from memory, fail closed, loaded after `smltc`): slicer and timeline names `NAME slicer`/`timeline` (the same as their drawing frames); cache names, and the `cache` a slicer or timeline names, `NAME defined-name` through `FormulaRewriter.definedName` (Excel defines a name per cache); the filtered pivot tables `NAME pivot-table`; `sourceName`, captions, OLAP member names and captions `TEXT` (so they map as the cache field names and items); tabular items `x14:i/@x` kept (indexes into the pivot cache's shared items); styles `STYLE_ID table-style`, with `StyleNames.PREDEFINED_TABLE_STYLES` gaining `SlicerStyleLight1-6`, `SlicerStyleOther1-2`, `SlicerStyleDark1-6`, `TimeSlicerStyleLight1-6`, `TimeSlicerStyleDark1-6` (from memory); timeline dates `DATE`, a date at midnight moved by whole days (`SmlVisitor`, review M4-5-a finding 3, as `CacheVisitor` moves cached dates); extension URIs of slicers and timelines kept (`sml.ext-uri`); the workbook's `x14:slicerCaches`, `x15:slicerCaches`, `x15:timelineCacheRefs`, the worksheet's `x14:slicerList`, `x15:timelineRefs`, the styles part's `x14:slicerStyles`, `x14:dxfs`, `x15:timelineStyles` and the pivot cache's `x14:pivotCacheDefinition` declared. Chartsheets need nothing beyond `sml.rules`. Review M4-5-a also: `dml.field-type` gains the chart field types (`CELLRANGE`, `SERIESNAME`, ...); SpreadsheetML, chart and chartex page margins are `KEEP_MEASURE inches` (`Keep.inches`: below 100, up to 17 decimals, as LibreOffice writes them). **Interface additions:** `docsan.ooxml.sml.Xstrings` (public); rule-file forms `IDENT SHAPE VOCAB` and `KEEP_MEASURE inches` (`Keep.inches`, `ValueRewriter` reads both); `DrawingRules.FILES` gains `graphic`; `SmlParts.RULES` gains `slicer`; `docsan.ooxml.common.ChartParts`. No frozen interface changed. Tests that asserted the old load orders (`DrawingRulesTest`, `WmlPartsTest`, `SmlPartsTest`), that charts, chartsheets and slicer caches are not claimed (`DrawingRulesTest`, `SmlPartsTest`), and `DrawingRulesTest.everyRuleCitesItsSource`'s size bound (900 statements, now per file: 6 for `graphic`) were updated to the new state. Not covered: any other x14/x15 element (exit 6), map charts' geography (`cx:geography`, `cx:valueColors`: exit 6), Excel 365's `xr10:uid` on slicers (exit 6), LibreOffice's `loext` extension list on its workbooks (exit 6, H-1; with it removed, LibreOffice-made charts in xlsx and docx go through); a cached date or date-time LibreOffice writes as formatted text in a `c:strCache` is scrambled as text, not shifted.

**As built (M5-1), slides, layouts, masters, notes.** `docsan/rules/pml.rules` (the PresentationML main namespace), generated from the ISO/IEC 29500-4:2016 transitional `pml.xsd` as M3-5, M3-6 and M4-1 did (213 element names, 345 attribute rules; every rule names its schema type, a test fails on one without; the table loads alone, so its vocabularies are its own copies: `pml.progid` equals `ole.progid`, a test keeps them equal). Type to kind, beyond M4-1's: `p:ST_TLTime` and `p:ST_TLTimeAnimateValueTime` (an integer or `indefinite`) `KEEP_INT` over the integer range with the vocabulary `pml.tl-indefinite`. Strings `TEXT`, except: `p:cNvPr/@name` `NAME dml-shape` (the scope of `a:cNvPr`'s, so a placeholder's name maps alike on master, layout and slide); `cSld/@name` and `sldLayout/@matchingName` `TEXT` (content, D9 keeps no layout name; equal names map alike); `cmAuthor/@name` `NAME author`, `custShow/@name` `NAME custom-show` (for M5-2); `oleObj/@progId` `KEEP_ENUM pml.progid`; `oleObj/@spid`, `control/@spid` `KEEP_REF spid` (as `o:spid`); `inkTgt/@spid`, `subSp/@spid` (`a:ST_ShapeID` naming a shape id) `KEEP_REF index`; `p:ext/@uri` `IDENT guid` (no PowerPoint extension is listed: none's content is covered); `htmlPubPr/@target` `PATH`; `kinsoku/@lang` `KEEP_LANG`; `modifyVerifier/@algorithmName` `KEEP_ENUM`; animation words with a closed list in ECMA-376 Part 1, 19.5 (`attrName`, `animEffect/@filter`, `strVal/@val` for visibility, `cBhvr/@rctx`, `cTn/@evtFilter`) `KEEP_ENUM` over lists written from memory (fail closed); animation formulas and values (`tav/@fmla`, `anim`/`cBhvr` `by`/`from`/`to`), motion paths, point types, time filters, effect property lists and media commands `TEXT` (fidelity: such animations may not play as before). One extension attribute: `p14:dur` on `p:transition` (`KEEP_INT`, [MS-PPTX], from memory), which LibreOffice writes on every slide inside the Choice branch of an `mc:AlternateContent` (P15's "both branches"); the rest of p14/p15/p159/p188 is not covered (exit 6, H-1), so PowerPoint 2010+ files (`p14:creationId` on every slide, layout and master; `p14:defaultImageDpi` in presentation properties) are still refused. **Handler** (`docsan.ooxml.pml.PmlParts`, handler id `file.text`, in `PartRegistry.standard()` after `SmlParts`): claims the presentation in its six main content types (presentation, template, slide show; each also macro-enabled, [MS-PPTX]), slides, slide layouts, slide masters, notes slides, the notes master, the handout master, presentation properties, view properties, table styles and slide synchronization data; rules `xml mc dml vml graphic pml`; node by node through `RuleVisitor` (`DrawingRules.values` plus `PATH` plugged with `FilePaths`), so hidden slides (`show="0"`), hidden shapes, white or tiny text, table cells, grouped shapes, fields and both branches of a compatibility block are rewritten like any text. Themes stay `DrawingParts.Theme`'s. Comment authors, comments, tags, sections and the other M5-2 parts stay unclaimed (exit 6). **Rule-file format addition:** `KEEP_INT MIN..MAX [hex4|VOCAB]`: with a vocabulary, a value that is exactly one of its words is kept too (`Rule.vocabulary` now also set for `KEEP_INT`; comments of `RuleLoader` and `Rule` updated). No frozen interface changed.

**As built (M5-2), comments, sections, tags, media, links, objects.** `PmlParts` also claims legacy comment authors, comments and tags (ECMA-376 Part 1, 13.3) and the modern Authors and Comments parts (`application/vnd.ms-powerpoint.authors+xml`, `…comments+xml`, [MS-PPTX] 2.1), all through `pml.rules`. Legacy: `cmAuthor/@name` `NAME author`, initials and `p:text` `TEXT`, `p:cm/@dt` `DATE`. Tags: `p:tag/@name` and `@val` `TEXT` (customer data; neither ECMA-376 nor [MS-PPTX] fixes a vocabulary). Custom shows: `NAME custom-show` (M5-1). **Extension markup admitted (H-1 stays open for the rest).** Each child element is declared under its schema parent; the rule language has no root anchor, so (review M5-2-b) the part roots `p188:authorLst` and `p188:cmLst` are plain declarations accepted at any depth and as the root of either modern part, and `p14:sectionLst` and `p188:commentRel` are accepted under any `p:ext` (slide or presentation), every value still rewritten by its rule: `p:ext/p14:sectionLst`, `p14:section` (`name` `TEXT`, `id` `IDENT guid`), `p14:sldIdLst`, `p14:sldId` (`p:ST_SlideId`), `p14:section/p14:extLst` ([MS-PPTX] 2.2.5, 2.3.3.24-27); `p:ext/p188:commentRel` (`r:id`), `p188:authorLst`/`author` (`id` `IDENT guid`, `name` and `userId` `NAME author`, `initials` `TEXT`, `providerId` `KEEP_ENUM None AD`), `p188:cmLst`/`cm`/`replyLst`/`reply`/`txBody`/`pos`/`unknownAnchor`/`extLst` (ids and author ids `IDENT guid`, `assignedTo` `IDENT guid list`, `status` enumeration, dates `DATE`, `complete` `KEEP_MEASURE`, `title` `TEXT`), and the anchors `pc:sldMkLst`, `ac:deMkLst`, `ac:txMkLst` with `pc:docMk`, `pc:sldMk` (`sldId` kept; `cId`, the slide's random `p14:creationId` value, `IDENT uint32`, review M5-2-a), `ac:spMk`/`grpSpMk`/`graphicFrameMk`/`cxnSpMk`/`picMk`/`inkMk` (`id` `KEEP_REF index`, `creationId` `IDENT guid`, so it follows `a16:creationId`), `ac:txMk` (`cp`, `len` kept), `ac:context` (`len` kept, `hash` `IDENT uint32`: a hash of the original text, regenerated). No p15 name is admitted (legacy comment threading `p15:threadingInfo` and `p15:presenceInfo` still exit 6). `p:ext/@uri` `IDENT guid pml.ext-uri`: the two URIs whose content is covered (`{521415D9-…}` sections, `{6950BFC3-…}` comment relationship) are kept, any other regenerated. Namespaces `pc` (`…/powerpoint/2013/main/command`) and `ac` (`…/drawing/2013/main/command`) added to `namespaces.txt` and `prefixes.txt`; as a side effect a bare `xmlns:pc`/`xmlns:ac` declaration and `mc:Ignorable="ac"` (or `ProcessContent="ac:*"`) with no `ac` markup are now accepted in docx and xlsx too (they exited 6 before); no `pc` or `ac` element or attribute is admitted there. The element names inside the moniker lists (typed `xsd:any`) are written from the productions and list names, partly from memory; they fail closed. **Hyperlink actions** (`a:hlinkClick`/`hlinkHover`/`hlinkMouseOver` `@action`, all formats): `URL ppaction` (`docsan.url.PpAction`), replacing M3-5's whole-value list `dml.hlink-action`: `ppaction://` and a verb of [MS-OI29500] 2.1.1395 (a) (`customshow hlinkfile hlinkpres hlinkshowjump hlinksldjump macro program noaction media ole`) and the parameter names it gives that verb are kept, with the constant values it writes out (`jump=` its six words, `return=true`), and `customshow`'s `id` on the terms `p:custShow/@id` is kept (ASCII digits, at most 4294967295; review M5-2-a), so the link still finds its show; every other parameter value (slide number, macro name, OLE verb, a malformed show id), any unlisted parameter, and the whole value with any other verb are scrambled as text. **Rule-file format additions:** `URL [ppaction]`; `IDENT SHAPE list` (each whitespace-separated item an `IDENT` of the shape, whitespace kept; `Rule.list` now also for `IDENT`); `IDENT uint32`. **Interface addition:** `Idents.Shape.UINT32` (review M5-2-a: an `xsd:unsignedInt` random id, 1-10 ASCII digits, digit count kept, result within 0..4294967295; `ValueRewriter` drops a leading `+` first so `+N` maps as N), the shape a later `p14:creationId/@val` rule (H-1) must use so comment anchors keep naming their slides. No frozen signature changed. Media, OLE objects and embedded workbooks, relationship targets, properties and the thumbnail needed nothing beyond earlier items (P10, P12, P13, P14 passed since M5-1).

**As built (M5-3), charts, SmartArt, fonts, media.** **Charts in presentations** needed no new handler: `ChartParts` already claims chart parts in any package, and a slide's embedded workbook is `NestedPackageHandler`'s, so a slide chart's `c:f` references name the embedded workbook's sanitized sheet and its caches equal the sanitized cells, as in a Word document. One fix in `ChartVisitor`: a whole-day serial date cached with a fraction of zeros (`45352.0`, as python-pptx caches a date cell's `45352`) moves by whole days and is written back as `.0` whatever run of zeros it had (review M5-3-a F2: seven zeros are a number token the leak check would refuse), so it still equals its cell (before, the zero fraction took the seconds offset). **`dml.diagram`** (`docsan.ooxml.common.DiagramParts`, handler id `file.text`, in `PartRegistry.standard()` after `ChartParts`) claims the diagram data, layout, style, colours and drawing content types in any package. Rules `docsan/rules/diagram.rules`: every `dgm:` element of the ISO/IEC 29500-4:2016 transitional `dml-diagram.xsd` and every attribute of its types, generated from the schema (outside the repository) and reviewed, each rule naming its type, vocabularies its own copies (the table loads alone); enumerations `KEEP_ENUM` (lists `list`), numbers narrowed to what a real diagram holds (review M5-3-a F1): ordinals, indices, counts, steps, priorities, revisions, resIds, `dgm:ST_FunctionValue` (with its words) and the items of the list types `KEEP_INT` within -99999..99999 (0..99999 where the type is unsigned, 1..99999 for `dgm:ST_Index1`), a list at most 64 items; angles (`custAng`, `dsp:txXfrm/@rot`) within +-21600000 and `custSzX/Y` within +-99999999; layout numbers of unbounded types (constraint and rule values and factors, rotations, adjust values, `dgm:ST_PrSetCustVal`, `dgm:ST_ParameterVal` plus every word of its member enumerations and booleans, the `dgm:sp3d` coordinates) `KEEP_MEASURE short` (`Keep.shortNumber`: at most 6 integer, 6 fraction and 6 significant digits; `NaN INF -INF` kept as words); a value outside its range is scrambled digit by digit, never refused and never kept; `minVer` `KEEP_NS uri`, `lang` `KEEP_LANG`, `r:blip` `KEEP_REF rel`; every `xsd:string` and `xsd:anyURI` is `TEXT`: titles, descriptions, `uniqueId` and the ids naming it (`loTypeId`, `qsTypeId`, `csTypeId`, `defStyle`, `presId`), category names (`cat/@type`, `*CatId`), layout-node, iterator, choice and style-label names and every reference to them (`presName`, `forName`, `refForName`, `ref`, `moveWith`, `styleLbl`, `presStyleLbl`), `phldrT`; so a name and its references map alike. Model ids (`dgm:ST_ModelId`: `modelId`, `cxnId`, `srcId`, `destId`, `parTransId`, `sibTransId`, `presAssocID`, `dsp:sp/@modelId`) are `IDENT model`. `presId` is `xsd:string` in the schema and holds the layout's `uniqueId`, so it is `TEXT`, not a model id. The drawing part's `dsp:` elements ([MS-ODRAWXML], from memory, fail closed; no `dsp:grpSp`) carry the DrawingML attributes of their types. **Extension markup admitted:** `dgm:extLst/a:ext` with `uri` `IDENT guid diagram.ext-uri` (the 2008 diagram namespace URI kept) and `a:ext/dsp:dataModelExt` (`relId`, `minVer`; [MS-ODRAWXML], the data model's link to its drawing part, written in every data part PowerPoint saves). The rule language names one parent only, so `DiagramParts.Visitor` enforces the place (review M5-3-b note 1): `dsp:dataModelExt` is accepted exactly at `dgm:dataModel/dgm:extLst/a:ext` of a part, once, when that `a:ext` has the 2008 diagram URI; anywhere else (a layout, style or colours part, another URI, a second one, another depth) it is exit 6 `E0611` (`RuleVisitor.misplaced()`, added); `relId` is a relationship id of the part holding the diagram, so `DiagramParts.Visitor` maps it through the relationships of the part(s) whose diagramData relationship points at the data part (`holders`), and scrambles it when they disagree or none does. `graphic.rules` gains `a:graphicData/dgm:relIds` (`r:dm`, `r:lo`, `r:qs`, `r:cs` `KEEP_REF rel`). **D4:** embedded fonts were already refused (M3-7, `E0614`); `docsan.ooxml.common.EmbeddedMedia` (after `EmbeddedFonts`) refuses every `audio/` or `video/` part and any part an audio, video (transitional or strict) or [MS-PPTX] media relationship points at, while planning, exit 6 `E0615` (`LogCode.EMBEDDED_MEDIA`); linked media stays a placeholder-host link. `pml.rules`: `p:font/@typeface` (only in an embedded-font entry) is `TEXT` (was `KEEP_FONT`), so a font entry left without its font part does not keep the name. **Rule-file format additions:** `KEEP_INT MIN..MAX list` (`Keep.integers`, at most 64 items), `KEEP_MEASURE [short] [VOCAB]` (`Keep.shortNumber`), `IDENT model`. **Interface additions:** `Idents.Shape.MODEL` and `Idents.drawn(shape, value)` (a GUID drawn as `GUID`, an int as `INT32`; `ValueRewriter` dispatches, the engine never draws `MODEL`); `Keep.integers`, `Keep.shortNumber`; `RuleVisitor.misplaced()` (protected); `LogCode.EMBEDDED_MEDIA`. No frozen signature changed. `PmlPartsTest` asserted `KEEP_FONT` for `p:font/@typeface`; updated to `TEXT`. **Still kept, and a reader could call it a number an author chose** (gate-issues/023): up to six significant digits in a `KEEP_MEASURE short` slot (the kind of value a six-digit run of the leak check's tokenizer sees), up to eight digits in an angle (`custAng`, `dsp:txXfrm/@rot`) or a customised size (`custSzX`, `custSzY`), and the shape id `dsp:cNvPr/@id` (`KEEP_REF index`, as every `cNvPr/@id`, gate-issues/020). Not covered: `p14:modId` on a SmartArt or table graphic frame (PowerPoint and LibreOffice write it on the slide; exit 6, H-1), the Office 2010 diagram extensions (`dgm14:cNvPr` alt text, exit 6), `dsp:grpSp`.

**As built (M6-1), HTML text, references, encodings (`docsan.html`).** `HtmlTokenizer` follows the WHATWG tokenizer far enough to report value spans (text, RCDATA bodies, attribute values, comment and bogus-comment bodies, doctype, raw bodies) and leaves every markup byte alone, so any parser sees the same structure in the output; `HtmlRewriter` decodes the page (`HtmlEncoding`: the declared encoding drives decoding; a conflict between a BOM and a declaration, between an XML declaration and the bytes, or valid UTF-8 bytes with a multi-byte sequence declared as another non-UTF-16 encoding is exit 3 `E0316`; the charset declaration is kept only as a label the tool reads, the XML declaration's `encoding` likewise, and the output is written in the input's encoding), scrambles values through the run's one engine, copies unchanged characters as their original bytes and re-encodes changed ones strictly. References follow `html.unescape`/WHATWG (`CharRefs`, table `entities.json`), are decoded, scrambled and written back as numeric references in the same radix only where a character changed; a reference that the self-check or the gate reads raw (no `;`, an unquoted value, a comment, text or a continuation line with no `<` before it on its line) is respelled so its name is not an input word; a literal `&` is written `&amp;` where scrambled neighbours would form a new reference. Conditional comments with a condition from a closed word list are parsed as HTML (depth 8); other comment bodies are text; unknown doctypes are scrambled (known W3C/IETF forms kept). `AttrPolicy` (`attrs.rules`, format 1) classifies each attribute; built classes are `TEXT ENUM BOOL INT MEASURE LANG CHARSET META_CONTENT` (`lang`: BCP 47 of ISO 639 and ISO 3166-1/M.49 codes from `docsan/lang/`; `aria-*`: the WAI-ARIA 1.2 names only; numbers at most 4 digits); URL, name, style, script, document and namespace classes are not built and are never mapped to `TEXT`. Exit codes: 6 for an element or attribute name the tables do not know (`E0611`, names cannot be rewritten) and for tag-like markup inside a title, textarea, xmp, iframe, noembed, noframes or plaintext body (`E0610`); 70 `E7014` for a value of a class not built, number 100 + the `AttrPolicy.Cls` ordinal (`109` = NAME), also for a non-blank script or style body; 3 for encoding conflicts; 70 `E7016` when the output does not decode to what was written or its markup skeleton hash (tags with attribute values masked, other event kinds) differs from the input's. The `office` element list in `attrs.rules` (`o:DocumentProperties` and its children, from MS-OHTML/Word's output, from memory) is admitted only inside conditional comments, never in the page body. `HtmlHandler` (id `text`) serves a single file and `HtmlPart` (id `file.text`) claims `text/html` parts that an `aFChunk` relationship points at, and nothing else; both share the 16 MiB text ceiling. Not built, left to M6-2 to M6-4: URL, name, style and script attributes and bodies, `value`, other `meta content`, Office HTML (`mso-*`), SVG, MathML, forms.

### 2.3 One run, from arguments to the move

1. **Parse arguments** (`Args`). Misuse is exit 2 with a minimal report (`contract/report.schema.json` requires only `contract_version`, `tool`, `status`, `exit_code`). Check: input exists and is a regular file; output directory exists; `out<ext>` does not exist; the report path is not inside the output directory; `$TMPDIR` and the output directory share a file store (D8). `<ext>` is what Python's `Path(name).suffix` returns, because `gate/evaluate.py` computes the expected name that way: the text from the last dot of the file name, empty when that dot is first or last.
2. **Key.** With `--seed-file`: `HMAC-SHA-256("docsan key 1", file bytes)`. Without: 32 bytes from `SecureRandom`. The key never leaves `RunKey`; the report gets `config.seeded` only.
3. **Hash the input** (SHA-256, size) while reading it into a `Blob`. The input file is opened read-only once.
4. **Detect the type** by content (2.4). Unsupported is exit 3, encrypted exit 4, empty non-text exit 5. An extension mismatch is exit 3 under `strict`.
5. **Pass 1, collect** (`LayerWalker` over the whole input, 3a). First (review M1-5-a): the handler is looked up (a type not built is exit 70 here), the input's own bytes count against `--max-total-bytes`, and a plain text above 16 MiB (`TxtHandler.MAX_BYTES`, 3f) is exit 8, both before any work. An `OutOfMemoryError` anywhere in the run is exit 8 (log `E0806`) with the usual cleanup and report, never 70 (gate-issues/017). Produces `OriginalTokens` (the avoid set), the set of legacy charsets present, and enforces every limit, so bombs and unsafe archives stop here with exit 8, 6, 5 or 4 before anything is transformed.
6. **Pass 2, transform.** `HandlerRegistry` picks the top-level handler; containers recurse through `HandlerContext.handlerFor`. Every handler writes its result to a `Blob`; the top-level result is a file under `$TMPDIR`.
7. **Pass 3, self-check** (`SelfLeakCheck`, 2.8). `LayerWalker` over the output. Survivors mean exit 7.
8. **Report.** Hash the finished temp file, build the report, write it to `--report`.
9. **Move.** `Files.move(tmp, outputDir/out<ext>, ATOMIC_MOVE)`. If the move fails the report is rewritten as `INTERNAL_ERROR`.
10. **Always:** delete the run's directory under `$TMPDIR` in a `finally` block and from a shutdown hook. On every failure path the output directory is untouched, because the only write to it is step 9.

A watchdog thread enforces `--timeout`: it sets a flag that `Budget.tick()` turns into exit 8; handlers call `tick()` per member and per 64 KiB of text.

**As built (M2-1).** `RunBudget` is the only implementation and counts every limit; it is created at the start of the run, so `--timeout` counts from there. `tick()` compares a monotonic clock with the deadline itself (no flag). The `Watchdog` thread is the backstop for code that does not tick: a grace period after the deadline (a tenth of the timeout, 1 to 10 s) it writes the exit-8 report from what the report holds, deletes the run's temporary directory and halts the process with 8. The controller claims the end of the run before it writes the report or places the output, and the watchdog kills only an unclaimed run, so a run is never both killed and delivered. Pass 3 counts with `forOutput()`: fresh counters, the same deadline. Step 5 for an archive input: the archive is walked before the handler is looked up, so its refusals are pass 1's; a single file's own bytes are `decoded()` (an archive's count as its members inflate). Unknown members (2.7) are classified during that walk by `MemberClassifier`.

### 2.4 Type detection

By content, in this order. The same function serves zip members.

| Test | Result |
|---|---|
| Zero bytes | `txt` if the extension is `.txt` or absent; otherwise exit 5 (CONTRACT 1.2; `t3/empty.docx`) |
| `D0 CF 11 E0` | exit 4 if the bytes contain the UTF-16LE stream name `EncryptedPackage`, otherwise exit 3 (`t3/legacy.doc`) |
| `%PDF-`, `{\rtf`, a MIME multipart header | exit 3 (`t3/unsupported.pdf`, `t3/unsupported.rtf`) |
| `PK` signature | zip container. Unreadable central directory is exit 5 (`t3/corrupt-truncated.docx`). With `[Content_Types].xml`: OPC; follow `/_rels/.rels` to the main part and map its content type to one of `docx docm dotx xlsx xlsm xltx pptx pptm potx`; any other main type is exit 3. With a first member `mimetype` starting `application/vnd.oasis.opendocument`: exit 3. Otherwise `zip`. |
| Image signature (PNG, JPEG, GIF, BMP, TIFF, EMF, WMF) | top level: exit 3. As a zip or package member: image (D3). |
| Decodable text (3f) | `html` if the extension is `.htm`, `.html` or `.xhtml`, or the text after BOM and whitespace starts with `<!doctype`, `<html` or an Office preamble, case-insensitively. As a zip member, well-formed XML is `xml` (D3). Otherwise `txt`. |
| Anything else | exit 3 at top level, unknown member (exit 6 or omitted) inside an archive (`t3/zip-unknown-member`) |

`detected_type` in the report must equal the type the extension implies, or K-03 fails (`gate/evaluate.py`, `TYPE_BY_EXT`). That holds whenever there is no mismatch, and a mismatch does not produce output in strict mode.

### 2.5 Zip reader and writer

Both are written here on top of `java.util.zip.Inflater`, `Deflater` and `CRC32`. `ZipFile` and `ZipInputStream` hide what the contract needs checked (comments, extra fields, flags, external attributes, duplicates, bytes outside the structure) and `ZipOutputStream` cannot produce what S-09 requires (3j).

**Reader.** Driven by the central directory only. Find the end record by scanning backwards; accept zip64 on input. For each entry read name, flags, method, sizes, CRC, external attributes, local header offset; then verify the local header agrees.

| Finding | Exit | Fixture |
|---|---|---|
| No end record, directory outside the file, CRC or size mismatch, local header disagreeing with the directory | 5 | `t3/corrupt-truncated.docx` |
| Compression method other than stored or deflate | 3 (D13) | none |
| Flag bit 0 or bit 6, or an AES extra field | 4 | `t3/zip-encrypted-member.zip` |
| Name absolute, containing `..`, a backslash, a drive letter, a NUL; duplicate or case-colliding names (compared after NFC and case folding); Unix mode with file type symlink | 6 | `t3/zip-unsafe-*`, `t3/zip-duplicate-names`, `t3/zip-case-collision`, `t3/zip-symlink` |
| Member count, total inflated bytes, per-member ratio, nesting | 8 | `t3/zip-bomb-ratio`, `t3/zip-too-deep` |
| Overlapping member data | 8 | none |

Limits are enforced inside the inflate loop (`Budget.inflated`), not from the sizes the directory claims. The ratio test applies once a member has inflated past 1 MiB (D13).

Entries on disk that the directory does not list are never read, so they are dropped (`zip/Z05`, expected exit 0, 5 or 6 per `gate/fixtures/zips.py`). Bytes before the first entry and after the end record are never read either (Z12, `zip/Z13`).

**As built (M2-1).** `ZipDirectory` (end record, directory streaming) and `ZipData` (local header check, metered inflation, size and CRC) are shared with detection's `ZipPeek`, which keeps its own memory bound and byte count. `ZipReader.open` refuses everything in the table that the directory shows (names after decoding: UTF-8 under flag bit 11, where invalid UTF-8 is exit 5, else code page 437; a `..` segment, not a `..` substring; duplicates compared after NFC and lower-casing with a trailing `/` ignored; any Unix file type other than regular file or folder is exit 6, not only links; a folder entry with data is exit 5) and keeps a fixed record and a 128-bit name hash per entry, never the names. Overlap is checked twice: by directory sizes at open (two entries at one offset, or header plus name plus data reaching the next header), and with the real local header when a member is read. Encryption, the method and the local header are checked when the member is read (exit 4, 3, 5), so they are per-member findings that `--on-member-failure omit` can act on in M2-2; today an encrypted member fails the run in the reader, before `MemberClassifier` sees it. `strays` scans every byte outside listed headers and data for local headers and reads them leniently (at most 4096, bodies at most 64 MiB, charged as decoded bytes) for pass 1 only. Review M2-1-a: the local header's CRC and sizes must equal the directory's (zip64 through the local zip64 field), or with flag bit 3 be zero or equal and be followed by a data descriptor that agrees (with or without signature, 4- or 8-byte sizes, ending before the next header); otherwise exit 5. A Unicode Path field (0x7075, version 1) is a name too: it gets the path checks and the duplicate check, and one too short or not UTF-8 is exit 5.

**Writer.** See 3j.

### 2.6 OPC package model

`OpcPackage` is built from the reader's member list before any part is transformed:

- `ContentTypes`: defaults and overrides from `[Content_Types].xml`.
- `Relationships`: one per `.rels` part: id, type, target, mode, resolved `PartName`.
- For every part: its content type, the relationship types that point at it, its source parts.

**Claiming.** `PartRegistry` maps (content type, relationship type) to a `PartHandler`. A part with no handler is exit 6 (C2). `.rels` parts and `[Content_Types].xml` are claimed by the package itself. There is no fallback handler and no passthrough.

**Plan, then execute.** Before transforming, the package handler builds a plan:

1. **Removals** (1.8): VBA parts, `customXml/*` (D1), and nothing else by default. `calcChain.xml` is kept (it holds cell references only). Printer settings and thumbnails are replaced, not removed (below).
2. **Renames** (C5). `PartNames` keeps a path segment only when it matches the conventional name for the part's relationship type: a fixed word plus an optional ordinal (`document.xml`, `header2.xml`, `sheet3.xml`, `image7.png`, `slideLayout12.xml`). Any other stem is scrambled with `ScrambleEngine.memberName`; the extension is kept. The table lives in `docsan/opc/part-names.rules`.
3. **Order.** Output members keep input order with removed members dropped (`gate/structure.py` `align` pairs members by position).

Then, in input order, each part goes to its handler with the plan visible, so a handler rewriting `r:id`-bearing markup never needs to know names. Finally:

- Every `.rels` part is regenerated from the model: removed targets dropped, renamed targets rewritten, external targets passed through `UrlRewriter` (3i), ids unchanged. A `.rels` part whose source part was removed is removed.
- `[Content_Types].xml` is regenerated: overrides follow renames, entries for removed parts dropped, defaults kept when still used.
- A `.rels` part is named after its source part, so it follows a rename.

**Why replace instead of remove where possible.** S-02 requires the same attribute names per element (`gate/structure.py` `_xml`), so an `r:id` attribute that points at a removed part cannot be deleted and would dangle. VBA and customXml are referenced only from `.rels`, so removing them leaves nothing dangling. `printerSettings` is referenced from `pageSetup/@r:id` (`xlsx/X24`), so the part stays and its bytes become zeros of the same length (C4: "removed or zeroed"), reported as `replaced`. Thumbnails go through the image handler. The gate accepts each of these, and the regenerated property parts **[spike 6]**.

**Nested packages** (`docx/D14`, `pptx/P13`): a part whose bytes are a zip is handed to `handlerFor(detect(bytes))` with `budget.enter()`. No handler for the nested type is exit 6 (C7).

**As built (M3-2, after review M3-2-a).** `OpcHandler` (all nine Office types; the pipeline treats a package input like an archive input: one report part per member, its bytes counted as members inflate) re-reads the package with `container.Rereading`, then: `OpcPackage.read` checks member names as part names (no empty or dot-ended segment, no part that is another's folder: exit 5), parses `[Content_Types].xml` (exit 5 for a wrong root, missing attributes, a relative override, a duplicate extension or part), types every part (exit 5 when untyped), runs every XML part (content type `application/xml`, `text/xml`, `+xml`) and every `.rels` part through `XmlOracle.check` in input order (exit 5), parses each `.rels` (content type not exactly the relationships type, missing `Id`/`Type`/`Target`, duplicate id, a `TargetMode` other than Internal/External, a source that does not exist or is itself a `.rels`: exit 5; `_rels/.rels` required). **Names are matched as text**, as readers do (System.IO.Packaging and LibreOffice map a part name to its zip item by dropping the slash only): a member `red%20dot.png` is the part `/red%20dot.png`; targets and override part names are compared with member names textually, and percent-decoded only as a fallback when nothing matches; every target and override is written with exactly the output member name's characters. `PackagePlan.make` then claims every part through `PartRegistry` (first claimer wins; unclaimed is exit 6 `E0601 <index>`), removes what `RemovalHandler` claims (CONTRACT 1.8 patterns matched exactly as written, case counts: `*/vbaProject.bin`, `*/vbaProjectSignature.bin`, `*/vbaData.xml`, `customXml/*`) and the `.rels` of removed parts, refuses a relationship type not listed exactly in `docsan/opc/part-names.rules` (exit 6 `E0606`) and a written part whose content type is not listed exactly, without parameters, in `docsan/opc/content-types.rules` (exit 6 `E0609`); both files cite their sources (ECMA-376 Parts 1 and 2, [MS-OI29500], the MS extension specs, IANA). `PartNames`: conventional folders kept; a conventional stem keeps its word and its ordinal is renumbered 1, 2, ... per folder and word; any other segment scrambled with percent escapes kept in place (`url.Escapes`: decoded, scrambled, re-escaped at the same positions); an extension is kept only when listed for the part's content type, otherwise the type's conventional extension is written; names unique after decoding, NFC and lower-casing; a `.rels` follows its source. Relationships: targets of removed parts dropped, internal targets made relative to the source's new folder (absolute stays absolute); an internal target that resolves to no part is scrambled as a relative reference (or sent to the placeholder if it looks absolute); external targets through `UrlRewriter.external`. Ids are renumbered `rId1..n` per `.rels` among the relationships that stay; part handlers must map `r:id` through `PackagePlan.relationshipId`. A renumbered id or ordinal above 99999 is exit 8 (`E0818`), so no six-digit run is ever written. Content types are regenerated from the written parts: a part with an input override keeps one; otherwise the input default for its output extension when it gives the same type, else a new default, else an override. Everything the package layer writes itself is recorded in `KeptTokens` (declaration, both namespaces, element and attribute names, `External`, `rId`, the listed content and relationship types, kept name words and extensions), and nothing else is. Execution writes in input order: content types and `.rels` regenerated (only `Id`, `Type`, `Target`, `TargetMode`), removed members reported `removed` with reason `policy`, parts transformed by their handler with `ctx.member(index, record, renames)`. Report ids are schema words: `archive` (package, nested package), `archive.type`, `archive.path`, `policy`, `directory`. `NestedPackageHandler` claims parts of an Office package content type behind an embedded-package relationship, detects the bytes and hands an Office type to `handlerFor` (the nested `OpcHandler` enters the nesting level); anything else is its refusal code or exit 6 `E0607`. Built in M3-2: no part handler beyond removal and nesting, so every real document ends with exit 6 until M3-4 onwards. `TypeDetector`'s XML probe and `OpcProbe` now use `XmlOracle`/`XmlScanner` (nothing printed on stderr; XML in other encodings is no longer XML at member level).

### 2.7 Handler registry and default-deny

Three levels, each refusing what it does not know:

| Level | Unknown thing | Result |
|---|---|---|
| Archive member | no handler for its type | skipped and listed, exit 10 (D14); exit 6 while the contract's default is still `fail`. Never copied through. |
| Package part | no `PartHandler` for its content and relationship type | exit 6 |
| Markup inside a claimed part | element or attribute with no rule | value treated as `TEXT`; warning per D6 |
| Value under a keep rule | value does not have the shape the rule allows (an enum value outside the vocabulary, a "number" with letters) | treated as `TEXT` |

The last row is what keeps the structural allowlist from becoming a hole: a keep rule keeps a value only if the value is what the specification says belongs there.

**As built (M2-1).** `MemberClassifier` runs in pass 1 on every member of every plain archive, at any depth, before the member is walked: `TypeDetector` at member level; `unsupported` is an unknown member (exit 6, log `E0605` with its index, under `--unknown-members fail`); `encrypted` or `corrupt` detections are exit 4 or 5 under `--on-member-failure fail`. Under `omit` the member is let through for now (the run still ends with exit 70 until M2-2 records and leaves out omissions). Parts of an OPC package are not classified here (2.6).

**As built (M2-2).** `MemberClassifier` records each decision in the run's `ArchivePlan` by `MemberPath` (input indexes from the input down), and `LayerWalker.recordingTo` records how each member was read (HTML, encoding). A member whose data cannot be read (exit 3, 4, 5 from the reader) goes to `Members.unreadable`, so `--on-member-failure omit` now leaves an encrypted member out instead of ending with exit 4. An omitted member is still walked for tokens; exit 3–6 inside it do not end the run. `ArchiveHandler` carries the decisions out (a member pass 1 did not decide is decided by the same rule), re-reads the archive without counting members or bytes twice, names members with `MemberNames`, and under `omit` also leaves out a member whose handler fails with exit 3–6. Pass 3 reads each output member in the encoding pass 1 found for the input member it came from (`ArchivePlan.placed`, `LayerWalker.pinningMembers`). Reasons: `policy:unknown_member`, `failure:unsupported|encrypted|corrupt|policy`; log `E1001 <index> <exit>`. Every member omitted still gives exit 10 with an empty archive (gate-issues/012 point d is a proposal, not the contract). Folder entries are parts with handler `directory`; `renames.members` counts renamed members at every level. Every member's extension is kept and recorded in `KeptTokens` (3b). Review M2-2-a: (1) a member the reader refuses (bad CRC or sizes, encryption, an unknown method) and left out under `omit` is still read for pass 1, leniently as a leak checker reads a damaged entry (local entry inflated as far as it goes, stored bytes by size, raw data as a layer); an omitted member whose walk a 3–6 finding stops is read again flat (no archive opened, local entries read leniently), so its words reach the avoid set. (2) CONTRACT 1.2's extension rule applies per member (D6, gate-issues/006 point 4, 010 row 9): under `strict` a mismatch is that member's failure (exit 3, or left out as `failure:unsupported` under `--on-member-failure omit`); under `standard` a warning with the top-level `part_index`. Member-only types (image, XML) have no extension rule.

**What the caller is told about skipped files (D14).**

- **When.** Pass 1 classifies every member before anything is transformed, so the set of members that will be skipped is fixed at that point.
- **How.** Each skipped member is a `parts[]` entry with action `omitted`, `path` null and its `index` in the input's central directory. The run ends with exit 10 and status `OK_WITH_OMISSIONS`. The report schema and K-03 already allow this (`contract/report.schema.json`; `gate/evaluate.py` treats exit 10 as producing output).
- **No names.** The entry does not carry the member's name. C10 forbids original strings in the report, and a file name is content. The caller maps the index to a name with its own copy of the input.
- **Nothing of it in the output.** A skipped member contributes no bytes, no name and no placeholder.
- **Scope.** Whole files in an archive. A part inside an Office package with no handler still fails that document (2.6): a package with a part missing is a broken document. With `--on-member-failure omit` the document as a whole is then skipped and listed.
- **Not a warning.** An omission is reported through exit 10, not as a warning-class event, so `strict` does not turn it into a failure.
- **Single file.** An input with no handler is exit 3 at step 4 of 2.3, before any work. There is nothing to output.

### 2.8 Self-leak check

After the output is complete and before it is moved:

1. Walk the output with `LayerWalker`, tokenizing as in pass 1. Both passes also tokenize each piece's symbol reading (`SymbolReading`, review M1-5-a): Tag characters as ASCII, a symbol whose NFKC form is one letter or digit as that character, Braille letter cells as letters. CONTRACT 1.7 copies those symbols, so text spelled in them ends with exit 7 (gate-issues/016).
2. `survivors = (output tokens ∩ OriginalTokens) − KeptTokens`, where `KeptTokens` are the tokens of values a keep rule kept during this run, recorded with the rule's kind. Deny-list entries are searched as substrings in every layer.
3. Any survivor is exit 7. The report lists each as part index, offset and `token_id` (first 16 hex digits of `HMAC(run key, token)`), never the token.

The same data fills `self_leak_check.original_tokens` and `surviving_allowlisted_strings` (kept tokens with counts).

What it catches: content that reached the output without passing through the engine or a keep rule, in any layer the walker decodes (a missed part, a base64 blob copied through, a name). What it cannot catch: a wrong keep rule. Section 6 covers that with tests.

**As built (M1-4).** `KeptTokens` is not built yet (M3-3): `SelfLeakCheck` takes the kept tokens as a predicate (`OriginalTokens.tokensOf` gives the tokens of kept values, such as the allowlist entries the engine used). The engine's `exhausted()` count is passed in, and a non-zero count fails the run even when the walk locates nothing. A survivor is listed once, at its first location (at most 64 listed; `survivors` counts all, or the engine's count when that is larger); the offset is the byte offset of the line in the part when the text was read straight from the part's bytes, otherwise where the decoded layer's source starts. Token ids are `HMAC(run key, "docsan token id" ‖ 0x00 ‖ attempt ‖ token)`, first 16 hex digits, re-drawn while the id itself holds an original token (C10). Pass 3 reads the output in the encoding pass 1 found for the input (`LayerWalker.pinnedTo`), never one detected on the output: scrambled windows-1252 can pass for Shift_JIS (review M1-4-a). Bounds (after review rounds 1 and 2): distinct decoded layers at most max(48 MiB, 16 × the part); all decoding work, duplicates included, at most 4 × that; streams inflate only into what is left (at most 64 MiB, as the gate) in 1 MiB blocks, so bombs and repeated or near-repeated streams end with exit 8 without holding them; a 150 KB page with three 1080p screenshots is read. A 16 KB file inflating to 16 MiB is within the bound and is read (1.4 s, under 400 MB heap). Pieces at most 1 MiB; a line without a break is cut at a whole decoded character (review round 3: never inside one, in any encoding), and consecutive pieces overlap by 8192 characters, so any token shorter than 4096 characters that crosses a cut (a pair, a Latin word or digit run inside pair-script text) is whole in one piece; the residue is a single word or digit run longer than 4096 characters. Tokens are sets, so the overlap counts nothing twice. `--max-total-bytes`/`--max-ratio` stay M2-1's member budget. Report counts that can equal an input number and trip L-08: `gate-issues/015`.

### 2.9 Report and logging

**Report.** `ReportBuilder` is the only writer of the report. Every string field is filled from an enum or from the output:

- `parts[].path` is an output path; `parts[].handler` and `reason` come from `ReportVocabulary`; `warnings[].message` is a fixed sentence per `code`.
- For an archive input there is one part per central-directory entry, by index, `path` null exactly for `removed` and `omitted` (K-03, L-04 in `gate/evaluate.py`). Nested packages go in `children`.
- For a single file: one part, index 0, path `out<ext>`.
- Written on every path, including exit 70, from a `finally` block; if building it fails, a minimal report is written.
- `timing` is the only field that differs between two seeded runs (D-01 strips it, `gate/rungate.py` `_strip_timing`).

L-08 tokenizes the report and fails on any token that also occurs in the input, unless the gate allowlists it or the schema itself contains it (`gate/evaluate.py`, `_REPORT_VOCABULARY`). So `ReportVocabulary` is a closed list, and a unit test asserts that every word of three or more letters in any handler id, reason or message is in it.

**Logging.** `Log.event(LogCode code, long... numbers)` is the entire API. No overload accepts a `String`, `Object` or `Throwable`. Caught exceptions are mapped to a `LogCode`; their messages are never printed, because the JDK's XML parser quotes input in its messages **[spike 3]**. The uncaught-exception handler prints the exception class name and stack frames, not the message. Nothing is written to stdout.

---

## 3. The hard problems

### 3a. Never reproducing an input token

**Chosen.** Three passes; the first is format-agnostic.

- **Pass 1** walks the input as layers, the way a leak checker would, and tokenizes everything it can decode: each member's bytes as text (markup included), the member names, zip comments and extra fields, printable runs in binary members, and text after decoding character references, percent escapes, backslash escapes, UTF-16 and base64 runs. Containers are entered recursively: zip members, nested zips, embedded packages, base64 that decodes to a zip. The result is `OriginalTokens`, a hash set of normalized tokens (NFC, lower case), plus every digit run of 6 or more.
- **Pass 2** transforms. Every string the engine produces is tokenized and checked against the set; a hit is re-drawn (3b). This covers scrambled text, renamed members, regenerated identifiers and constants the tool introduces (`ScrambleEngine.constant`), as CONTRACT 1.7 requires.
- **Pass 3** is the self-check (2.8).

Handlers therefore have one mode. They do not collect.

**Why a generic walk and not a collect mode in each handler.** The gate builds its original token set from every layer of the file, not from the places a handler considers content (`gate/leak.py` `token_sets`, `gate/layers.py` `walk`). A handler-driven collection would miss exactly the tokens the handler does not know about, and those are the ones a scramble could land on. Tokenizing whole members, tag names included, is a superset and costs one linear scan.

**Held in memory.** The token set (bounded by the number of distinct words in the input); the input as a `Blob`; one member at a time inflated, in memory up to 32 MiB and in a `$TMPDIR` file beyond that; the engine's memo (one entry per distinct unit). A nested container must be seekable, so it is inflated to a `Blob` before its directory is read. Depth is bounded by `--max-nesting`, total size by `--max-total-bytes`.

**Zip-in-zip and embedded workbooks.** `LayerWalker` recurses with the same `Budget`, so limits count across levels in pass 1, before any output exists. The avoid set is global: a word in an embedded workbook's shared strings blocks that scramble in the host document too.

**Rejected.** Scrambling first and repairing collisions afterwards (needs a second rewrite and breaks the one-mapping property). A Bloom filter instead of a set (false positives only cost a re-draw, but the set is small enough).

**Readings, as built (M1-4).** "At least what the gate sees" needs more than one reading per layer, because the gate's L-01 reads a layer in its fixture's declared encoding if that is legacy, otherwise as UTF-8 or, failing that, Latin-1 (`gate/layers.py` `decode_text`), and blanks base64-looking runs before tokenizing (which cuts the words beside them short). `LayerWalker` gives the sink: the detected reading; strict UTF-8 when the detection says otherwise; the part's own legacy charset (its "codec") for every layer decoded from it except through base64; Latin-1, and windows-1252 when a byte is in 0x80-0x9F, for a non-UTF-8 layer without byte-order mark when the part has no codec; each piece also with references decoded in that reading and with blob runs blanked; printable runs (tokens of 6+) for binary-looking layers. Base64 and zlib layers are read only when strict UTF-8 and not binary, as the gate does. Measured with a throwaway harness (outside the repository) against `gate/leak.py`'s token sets: the committed fixtures and 18 fresh-seed sets (41 txt and html fixtures each) and 6,000 fuzzed texts (entities, escapes, base64, UTF-16 with lone surrogates, zlib, gzip, damaged UTF-8, windows-1252, Shift_JIS): no gate token missing wherever the walker's detection agrees with the encoding the gate is given. Residue: when the detection reads a part in another encoding than the gate's declared one (damaged UTF-8 read as Shift_JIS or windows-1252, windows-1252 read as Shift_JIS, a pure-ASCII file declared legacy), the gate's reading is not reproduced. Not reading Latin-1 for a part with a codec is deliberate: on Shift_JIS text the Latin-1 and windows-1252 readings found accidental words in kept bytes and failed about 1 run in 100 on a correct scramble. A correct scramble (decode, engine, encode) passed the self-check on all txt fixtures of 19 seeds × 5 keys.

**Archives, as built (M2-1).** `LayerWalker.walk` sends an archive input, and any layer that starts with a local header or end record (a member, a decoded base64 run), to `ZipReader`: each member is a part of its own (nested members keep their outer member's index), read whole (at most 256 MiB, exit 8 beyond); member names are given as UTF-8 and as code page 437 (`LayerKind.NAME`); the archive comment, member comments and central and local extra fields are read as layers (`LayerKind.META`: text readings, printable runs when binary); stray local entries are read as the gate's local scan reads them; local headers inside a layer that is not an archive are read leniently too. The archive's own bytes are not tokenized (the gate skips them). Review M2-1-a: comments and extra fields are also read as one joined layer in the gate's order (archive comment, each entry's comment and extra, every local header's extra in file order; up to 16 MiB, beyond which only the per-field readings stand), and each field gets every text reading even when it looks binary; the Unicode Path name is read as a name. Leniently read local entries (strays, headers inside other data) share one walk's bounds per archive and count per walk: more than 4096 of them, or more than 64 MiB of their bodies, or a body cut by a bound, is exit 8 (a 164 KB archive of 4000 overlapping headers now ends in 0.3 s). Each archive below the input is `Budget.enter()`. A `LayerWalker.Members` listener sees each member before it is read; the pipeline's is `MemberClassifier` (2.7). Measured with a throwaway harness against `gate/leak.py` token sets: every committed `zip/*` fixture, `docx/D01`, `D14`, all three `all.*` Office files, and 171 fresh-seed fixtures of every T1 format (3 seeds): no gate token missing.

**Proved by.** L-01 on every T1 fixture; across members `zip/Z01`; nested `docx/D14`, `pptx/P13`, `zip/Z08`; encoded `html/H10`; volume `txt/T11-long-line`.

### 3b. One mapping

**Chosen.** `out = F(key, unit)`, memoised for the run in one `ScrambleEngine` shared by every handler at every nesting level.

- **Draw.** A byte stream `HMAC-SHA-256(key, UTF-8(unit) ‖ 0x00 ‖ attempt ‖ counter)`. Each letter takes two bytes modulo its pool size (3c); each digit likewise within its digit block. Marks and everything else are copied.
- **Re-draw** (increment `attempt`) when the result: equals the unit (units of 2 or more characters); contains a token in `OriginalTokens`; is already the output of another unit, compared after NFC and case folding; or is one of `http https ftp file mailto` (L-05 searches every text layer for `scheme://host`, `gate/evaluate.py` `_URL`). After 200 attempts (changed in the M1-2 review): for units of 4 or more letters, self-equality and collision with another unit's output are never accepted — the output space is walked in keyed order and, if nothing is free, the run ends with exit 70; a remaining input-token or deny-list hit keeps the best draw and is counted, so the self-check (2.8) ends the run with exit 7. Pair-script letters are re-drawn one position at a time. A unit of one letter (added in M1-5) never maps to itself when its pool has another letter: a hard rule, walked like the injective one, so it always holds; `TextCodec.hiddenLegacyWord` relies on it (3f). The counter is internal; the report schema has no field for it.
- **Injective.** The used-output set makes different units map to different outputs wherever the pool allows (D-04 checks units of four or more letters). Because the comparison is case-folded, scrambled member names almost never collide, even on a case-insensitive file system; `MemberNames` still checks the complete set of output names and re-draws a colliding name among the names still free in its folder (`memberNameRedraw`, which walks the shape's whole space, so it fails only when the folder holds every name of that shape; review M2-2-a), and links follow through `RenameMap` (3i).
- **Member extensions (changed in review M2-2-a).** An archive member's extension (Python's `Path.suffix` of its file name) is kept as written, whatever it is, and recorded in `KeptTokens` (CONTRACT 1.3 "Extension ... kept"). This reverses M1-2's reading, under which only the extensions in `MemberExtensions` were kept and any other was scrambled with the stem; that reading broke the gate's positional pairing of members (`gate/structure.py` `_name_compatible`). `ScrambleEngine.memberName` itself is unchanged (URL path segments, M3/M6). Cost: an unusual extension that is a word (`memo.secretext`) survives as a kept token, which the gate's L-01 reports; under `strict` such a member already fails as an extension mismatch (2.7). Folder components have no extension and are scrambled whole.
- **Deterministic.** With a seed the key is fixed and traversal is single-threaded in input order, so memo and used-set evolve identically (D-01). Without a seed the key is fresh (D-02).
- **Not a substitution.** The stream is seeded by the whole unit, so a letter maps differently in different units (L-09).
- **Numbers.** A digit run keeps its length; a leading zero stays zero and a leading non-zero digit stays non-zero (CONTRACT 1.7); a single `0` stays `0` (D13). `number(lexeme)` scrambles the mantissa's digit runs and keeps sign, separators and the whole exponent.
- **Encodings.** After pass 1 the engine is restricted by the legacy charsets seen in the run: a character's pool keeps only characters encodable in every one of those charsets that can encode the character itself (a charset that cannot encode it cannot hold it, so it does not restrict it). The same unit then maps to the same output in a Shift_JIS member and a UTF-8 member (F7). If the filtered pool is too small (fewer than 2), the character has no encodable same-class alternative and stays as it is (CONTRACT 1.7; changed in review M1-5-a, before which the unfiltered pool was used and the encoder refused the draw with exit 70). Measured: one letter under windows-1252 (U+02C6), three under EUC-KR (U+02D0, U+207F, U+2113), one under Big5 (U+30FE). Such a letter inside a longer unit does not keep the unit; its other letters are drawn as usual, so a 3+ letter token holding it still changes. A unit made only of such letters stays and, if it is a token, fails the self-check (exit 7).

**Rejected.** A mapping per part (breaks D-03). Format-preserving encryption (reversible with the key; `docs/format-notes.md` rules it out). Deriving the output without a memo (re-draws would then depend on call order).

**Limit to state plainly.** A document inside a zip and the same document alone can differ for the same seed when a re-draw is triggered by another member's tokens. The design document's X-02 (not built, not in the contract) cannot hold exactly together with C1.

**Proved by.** D-03, D-04, L-09 on every T1 fixture; same string in two places `xlsx/X01`; table column and header cell `xlsx/X15`; across members `zip/Z01`; D-01 and D-02.

### 3c. Character class and script, exactly as the gate sees them

The gate's mask per character (`gate/uni.py` `mask_char`): for a letter, general category plus the first word of its Unicode name; for a decimal digit, the code point of its block's zero; anything else, the character itself.

**Java equivalents** **[spike 1]**:

| Gate (Python) | Java |
|---|---|
| `unicodedata.category(c)` | `Character.getType(cp)` |
| `unicodedata.name(c).split(" ", 1)[0]` | `Character.getName(cp)`, up to the first space |
| `ord(c) - unicodedata.digit(c)` | `cp - Character.digit(cp, 10)` |
| `normalize("NFC", s).lower()` | `Normalizer.normalize(s, NFC).toLowerCase(Locale.ROOT)` |

Always iterate by code point, never by `char`. `Character.UnicodeScript` is the wrong API: it calls fullwidth letters `LATIN` and ideographs `HAN`, where the name's first word is `FULLWIDTH` and `CJK`.

**Where Java and Python disagree** (all code points compared, Java 21.0.13 against three Python versions):

| Gate's Python | Unicode | Difference |
|---|---|---|
| 3.12 (CI, `.github/workflows/gate.yml`) | 15.0 | None in category, digit base or lower-casing. First word differs for 6,145 Tangut ideographs only (U+17000–187F7, U+18D00–18D08): Java `TANGUT`, Python `UNKNOWN`. |
| 3.11 | 14.0 | Also 4,410 code points Java classifies and Python does not. |
| 3.13 | 15.1 | Also 622 ideographs (U+2EBF0–2EE5D) Python classifies and Java does not. |

**Pools.** The replacement for a letter is drawn from letters with the same general category, the same first name word and **the same Unicode block**, enumerated once per (category, word, block) and cached. The block restriction:

- makes the Tangut difference harmless (ideographs and components are in different blocks);
- keeps the UTF-8 length of every character, so a scrambled text file has the same byte length and offsets;
- keeps accented letters accented (`é` becomes another Latin-1 letter), which keeps font coverage and legacy encodability.

If a block pool has fewer than 8 members the pool widens to the whole script word; fewer than 2 and the character stays (CONTRACT 1.7, the `µ` case). The count is taken after the legacy-charset filter (3b): a letter with alternatives, none of them encodable in a charset of the run, stays too (U+02C6 under windows-1252; review M1-5-a). Pools are filtered for legacy runs by `TextCodec.Strict.canHold` (strict encode, then decode back to the same character; `CharsetEncoder.canEncode` until the M1-3 review), per character as in 3b.

**Tokens.** `Units` reproduces `gate/uni.py` `units` and `tokens`: letter runs with following marks, digit runs, pair tokens for the eight pair scripts, words from 3 letters, digits from 6, hex-letter words from 6. `contract/tokenization-vectors.json` (24 vectors) is the test.

**Proved by.** S-04 on `txt/T07-scripts`, `txt/T08-lookalikes`, `txt/T03-shift-jis`, `xlsx/X04`; the vectors.

### 3d. HTML with the JDK only

No dependency is requested. The JDK has no HTML5 parser, and a tree is not needed: S-02 for HTML counts tags, attribute names, comments and text nodes with Python's `html.parser` (`gate/structure.py` `_HtmlProfile`), and the surest way to leave those unchanged under any parser is to leave every markup byte unchanged.

**Principle.** A lossless tokenizer splits the document into spans. The handler replaces only value spans (text, attribute values, comment bodies, raw-text bodies). Inside text, a replacement swaps letters for same-class letters and digits for digits in place. Markup, whitespace, quoting and line endings are re-emitted from the input. Any parser then sees the same structure in input and output.

**Tokenizer** (`HtmlTokenizer`), the WHATWG tokenizer states reduced to what span-finding needs:

| Construct | Handling |
|---|---|
| Tags | Name, attributes (double-quoted, single-quoted, unquoted, valueless), self-closing flag. Spans for each name and value. |
| RCDATA: `title`, `textarea` | Text with character references, ended by the matching end tag. |
| Raw text: `style`, `xmp`, `iframe`, `noembed`, `noframes` | One body span, no references. `style` goes to the CSS rewriter. |
| `script` | Body found with the script-data escaped and double-escaped states, so `</script>` inside `<!--` is handled as browsers do. |
| `plaintext` | Rest of the file is text. |
| Comments | All end forms (`-->`, `--!>`, `<!-->`). Body is content, scrambled as text. |
| Conditional comments | A comment whose body starts with `[if` and ends with `<![endif]`: the condition and the closing marker are kept, and the inside is tokenized recursively as HTML (`html/H05`, `html/H13` hold XML islands and VML there). |
| `<![CDATA[`, `<?…>`, `<!DOCTYPE…>` | One span each. CDATA body is text. Processing instructions: the XML declaration and `mso-application` are kept; others have their body scrambled. DOCTYPE is kept when it is one of the known forms, otherwise its quoted strings are scrambled. |
| Foreign content | A depth counter for `svg` and `math`, so `style`, `script`, `title` and `textarea` inside them are ordinary elements. |

**Character references** (`CharRefs`). In text, a reference is recognized exactly as Python's `html.unescape` does, because S-04 compares decoded text nodes: named references with the WHATWG table (D11), the legacy names without a semicolon by longest prefix, numeric references with the Windows-1252 remapping of 0x80–0x9F. Only a reference that decodes to letters or digits is touched: it joins the surrounding unit, and its replacement is written as a numeric reference of the same radix. Every other reference stays byte for byte, including invalid ones, so no parser can disagree about it. In attribute values the WHATWG attribute rule applies (a legacy name followed by `=` or an alphanumeric is literal text).

**Attributes** (`AttrPolicy`, a table keyed by element and attribute; `docsan/html/attrs.rules`):

| Class | Examples | Action |
|---|---|---|
| Enumerated, boolean, numeric by the HTML specification | `type`, `rel`, `dir`, `colspan`, `charset`, `http-equiv` | kept when the value is in the attribute's vocabulary, otherwise text |
| Text | `alt`, `title`, `placeholder`, `value`, `label`, `content`, `aria-*`, `data-*`, anything unknown | scrambled |
| Names | `id`, `class`, `name`, `for`, `list`, `headers`, `usemap`, fragment-only `href` | scrambled by the engine; the same unit maps the same way in CSS selectors and script strings, so references keep resolving without a symbol table (`html/H20`) |
| URLs | `href`, `src`, `action`, `formaction`, `poster`, `cite`, `background`, `data`, `srcset`, `xlink:href`, `meta refresh` | `UrlRewriter` (3i) |
| Script | `on*`, `javascript:` URLs | scrambled as text; the `javascript:` prefix is kept |
| Style | `style` | CSS rewriter in declaration-list mode |
| Documents | `srcdoc` | decoded, sanitized as HTML, re-encoded (`html/H18`) |

**Script.** The whole body is scrambled as text, keywords included. C7 allows "scrambled or removed", and the design document says script behaviour is not preserved. This avoids a JavaScript tokenizer. JSON-LD gets the same treatment (`html/H07`). After scrambling, the body is checked not to contain `</script`.

**Style** (`CssTokenizer` per CSS Syntax Level 3, lossless). Styling must survive or the output is useless for rendering tests, so CSS is rewritten by context:

| Token | Action |
|---|---|
| Comments | scrambled |
| Strings | scrambled, except font family names and `@charset` |
| `url(…)`, `@import` | `UrlRewriter` |
| `.class`, `#id` selectors, custom properties, unknown identifiers in values | scrambled by the engine |
| Property names, at-rule names, known functions, value keywords, numbers, dimensions, colours | kept when in `docsan/css/vocabulary.txt`, otherwise scrambled |
| Escapes (`\5A `) | decoded before classification, re-escaped on output (`html/H08`) |
| `<!--` and `-->` inside a style element | kept (`html/H13`) |

**`data:` URIs.** 3h.

**Bytes, encoding, line endings.** 3f. The tokenizer works on decoded characters with invalid bytes carried as opaque items; nothing is normalized, so BOM, line endings and undecodable bytes come back unchanged (V-05).

**Limit to state plainly.** F4 fixes tag names and attribute names, so author-chosen names survive: custom elements, `data-*` attribute names, element names in XML islands. In strict mode an element name outside the HTML, SVG, MathML and Office vocabularies is a warning (D6).

**Rejected.** A tree builder (not needed for any check, and re-serializing would change bytes). A dependency such as a parser library (the tokenizer is about 600 lines; a library would still need span tracking added). Regular expressions (cannot find the end of a script).

**Proved by.** S-02, S-04, V-05 on every `html/*`; conditional comments `html/H05`, `html/H13`; references `html/H14`; names `html/H20`.

### 3e. xlsx

**Pre-pass inside the package handler** builds `WorkbookIndex` before any sheet is transformed: sheet names and states from `workbook.xml`; for each cell style index whether its number format is a date; table names and columns; defined names.

**Cells** (`sml.sheet`), by the `t` attribute:

| `t` | `<v>` is | Action |
|---|---|---|
| `s` | shared-string index | **kept**. Shared strings are scrambled in place in `sharedStrings.xml`, every `<si>` whether referenced or not (`xlsx/X01`, `X02`), so indexes stay valid. |
| `inlineStr` | (text in `<is>`) | text nodes scrambled (`X05`) |
| `str` | cached string result | scrambled as text (`X08`) |
| absent or `n` | number | date if the cell's style says so, then shifted; otherwise `engine.number` (`X06`) |
| `d` | ISO date | shifted |
| `b`, `e` | boolean, error | kept |

**Dates and numbers.** A style is a date when its `numFmtId` is one of the built-in date formats (14–22, 27–36, 45–47, 50–58) or its custom format code contains a date or time placeholder outside quotes, brackets and escapes. The run's offset is whole days plus seconds; a value without a fraction moves by whole days and keeps its digit count.

**Formulas** (`sml.formula`, a lossless tokenizer over the text of `<f>`, `definedName`, `formula1`, `cfRule/formula`, `refersTo`):

| Token | Action |
|---|---|
| String literal | scrambled (`X07`, `X11`, `X12`) |
| Sheet reference: `Name!`, `'Quoted name'!`, `First:Last!`, `[1]Sheet!` | name scrambled by the engine (`X09`) |
| Cell and range references, `$`, operators, error literals, `TRUE`/`FALSE` | kept. A token is a cell reference when it has the shape of a column up to `XFD` and a row up to 1048576; Excel does not allow a defined name of that shape. |
| Function name | kept when in `docsan/sml/functions.txt` (the function list of ECMA-376 Part 1, 18.17.7, plus the `_xlfn.` names), otherwise scrambled as a name |
| Defined name, table name | scrambled as a name (`X14`, `X15`) |
| Structured reference `Table[Column]`, `[@Column]` | item specifiers (`#All`, `#Data`, `#Headers`, `#Totals`, `#This Row`) kept; column text scrambled |
| Numeric literal | `engine.number` unless `--numbers keep` |

Partial-word criteria (review M4-3-b F1, accepted): a `beginsWith`/`containsText`/`endsWith` rule's `text` and its formula literal, and a wildcard `customFilter/@val` (`*Raven*`), are scrambled unit by unit on their own, so they stay consistent with each other but no longer select the cells whose words they were part of; whole-value criteria (list items, `filter/@val`, `cellIs`, custom sort lists) map as the cells do. The same class as `FIND("li", ...)` below.

Numbers in formulas are data (decision after review M4-2-b): a scrambled literal inside an index or position expression (`INDEX(r,1+1,2)`, `FIND(x,y,1)`, `DATE` years under `DATEDIF`) can give `#REF!`, `#VALUE!` or `#NUM!` on recalculation; that is accepted. Only a whole-argument integer of at most three digits where the function's argument selects by it, and a listed keyword string, are kept (`docsan/sml/functions.txt`); this list is not widened.

**Renames need no symbol table.** A sheet name is scrambled unit by unit by the same engine wherever it appears: `sheet/@name`, formulas, defined names, `worksheetSource/@sheet`, hyperlink locations. The same units give the same output, and the result has the same length and classes, so S-04 holds for `<f>` text. The same holds for defined names, table names and column names against their header cells. `docProps/app.xml` is regenerated without titles.

**Caches.** Every copy of a value inside the file is scrambled by the same engine, so copies stay equal to their source: pivot cache items and records (`X17`), external-link caches (`X19`), validation lists (`X11`), filter values (`X16`), chart caches (X18). A cached formula result is scrambled like any value; it is not recalculated.

**Other tokenizers.** Number format codes (`sml.numfmt`): quoted literals, escaped characters and currency strings scrambled, placeholders and colour names kept (`X26`). Header and footer text (`sml.headerfooter`): the `&` codes kept, text scrambled (`X13`).

**Rejected.** Renumbering shared strings (breaks indexes for no gain). A symbol table for renames (the engine's consistency already gives it). Evaluating formulas (out of scope; caches are data).

**Proved by.** `xlsx/X01`–`X17`, `X19`–`X26`, `X28`, `all.xlsx` for leaks and S-04. The gate does not check that formulas parse (S-06) or that types survive (S-07); section 6 does.

### 3f. Text encodings without a detection library

`ByteText` is the decoded form every text handler works on: a sequence of items, each either a code point with the bytes it came from, or an **opaque item** holding bytes that did not decode. Opaque items are class "other": never scrambled, written back unchanged. Encoding always uses the original bytes for unchanged items, so a file with nothing to scramble round-trips exactly.

**Detection** (`EncodingDetector`), first match wins. The order matters; each step was checked against the text fixtures **[spike 7]**.

1. BOM: `EF BB BF`, `FF FE`, `FE FF`. The BOM is kept as bytes.
2. HTML only: a `charset` declaration in the first 4096 bytes, mapped to a JDK charset. A declared UTF-16 without a BOM is ignored.
3. UTF-16 without a BOM: even length, and NUL bytes concentrated at odd offsets (little-endian) or even offsets (big-endian). This must come before UTF-8: `txt/T02-utf16le-nobom` is also valid UTF-8, because every byte is below 0x80.
4. Strict UTF-8 decode succeeds.
5. Shift_JIS: the strict `Shift_JIS` decoder accepts the whole file and at least one two-byte character is present. Before it (added after the M1-3 review's third round): when every high byte is windows-1252 typographic punctuation (defined there and a letter in none of the candidate code pages below: curly quotes and apostrophes, dashes, ellipsis, no-break space), the file is windows-1252. English with curly apostrophes only (`’s` is `92 73`, a kanji) was read as Shift_JIS. A line with one accented letter beside such punctuation can still pair up (`Qu’à` is `92 E0`): read as Shift_JIS, scrambled, nothing kept, but its windows-1252 reading changes.
6. Damaged UTF-8: bytes inside valid multi-byte sequences outnumber the other bytes of 0x80 and above. The others become opaque items.

Steps 5 and 6 were swapped in the M1-3 review. Shift_JIS pairs often form valid UTF-8 by accident (a half-width katakana byte before a lead byte, a level-2 kanji before a lead byte), and a run of hiragana such as `なにぬねの` is valid UTF-8 almost throughout. Read as damaged UTF-8, the rest of the Japanese was kept as opaque bytes (`txt/T03-shift-jis` under about 1 seed in 2000; 1-9% of random Japanese strings). No ratio between valid and other bytes separates the two safely. The cost of the new order is fidelity, not a leak: damaged UTF-8 that also decodes strictly as Shift_JIS (measured: about 7% of 20-word French texts with one stray byte between A1 and DF; none with 0xFF or a lone 0x80/0xA0) is read and scrambled as Shift_JIS, so its UTF-8 reading changes class.
7. windows-1252, when at least one high byte that is a letter in windows-1252 touches another letter, that is, sits inside a word (`txt/T03-windows-1252`: 8 such bytes). The five bytes windows-1252 leaves undefined decode as unmappable **[spike 4]** and become opaque items.
8. Otherwise ASCII with stray bytes: read as UTF-8, every byte of 0x80 and above an opaque item (`txt/T04`: 4 high bytes, none inside a word, none in a valid sequence).

Steps 7 and 8 separate two files that look alike to any validity test: both are ASCII with a few high bytes and no valid UTF-8 sequence. In `txt/T03-windows-1252` the bytes are letters and must be scrambled (L-01); in `txt/T04` they are damage and must be kept (S-04, F10). "Inside a word" is the only signal available, and it is a heuristic: a truncated UTF-8 sequence at the end of a word would be read as windows-1252 and its lead byte scrambled. That errs toward scrambling, never toward keeping.

Other legacy encodings (GB18030, EUC-KR, ISO-8859-x, other Windows code pages) are in the JDK **[spike 4]** but are not told apart from windows-1252 by this procedure. Section 7 covers the consequence.

**Words hidden in kept bytes** (M1-3 review, final form after four rounds). Bytes a reading does not scramble are copied: opaque bytes under UTF-8 (F10), non-letters (and letters that may draw themselves) under a guessed legacy reading. A word of another single-byte code page pasted into the text, or a page that declares UTF-8 and is not, could then come out byte for byte. `TextCodec.decode` refuses such a text with exit 3 (risk R4's fallback, log `E0313`).

Words are counted in **letters**. A byte counts only if it is a letter in at least one candidate code page: windows-1250 to 1258, KOI8-R, KOI8-U, ISO-8859-2, ISO-8859-5, ISO-8859-7 (`EncodingDetector.CANDIDATE_CODE_PAGES`, `LEGACY_LETTER`). Typographic punctuation (0x82, 0x84, 0x85, 0x91-0x97, 0xA0 and others) is a letter in none of them, never counts, and breaks a word. A word needs 3 letters.

- **UTF-8 forms** (steps 1, 2 with a UTF-8 declaration, 6, 8), only when the text has at least one opaque byte (a strict UTF-8 text is UTF-8 and is not judged). Refused when (1) an opaque candidate letter touches a letter; or (2) three consecutive candidate-letter high bytes, in any items, include an opaque one. Letter pairs form valid UTF-8 by accident, often a non-letter the scrambler keeps (windows-1251 `Від` is `C2 B3 ED`: `³` and an opaque byte). Every letter of these code pages is a high byte, so a word of 3 letters or more with an invalid byte trips (1) or (2). Or (3) the text mixes encodings (an opaque byte is typographic punctuation) and a kept stretch, counted as for windows-1252 below, reaches 3. A sequence begun inside a word can end in a punctuation byte beside it (`DD A0`): the word then holds no invalid byte, and its last character can be a letter glued to the next word, which may draw itself.
- **Guessed windows-1252** (step 7, and the typographic-only file of step 5): refused when 3 consecutive counted bytes sit in kept items. Kept: every non-ASCII item (`ª` and `µ` have no alternative; a letter in a longer unit may draw itself), and a digit forming a unit alone (it may map to itself). An ASCII letter is never kept (M1-5): in a longer unit the unit changes, and alone the engine never maps it to itself (3b), so `mąż` in windows-1250 (`m¹¿` read as windows-1252) cannot come out byte for byte. Counted: a candidate-letter high byte or an ASCII letter in a kept item. `Größe` counts 2 (`ö`, `ß`); `n’a`, `« À` and `«¿Y tú?»` count at most 2, because punctuation, spaces and ASCII letters break.
- **Guessed Shift_JIS** (step 5): the same, with kept limited to non-letter non-digit items and lone non-ASCII letters and lone digits, and only when the stretch holds a one-byte character. The ASCII trail byte of a two-byte punctuation character (`：「」（）、。` are `81 46`, `81 75`, ...) is not counted (M1-5): its lead 0x81 is a letter only in windows-1251 and windows-1256, whose words hold no ASCII letters, and counting it refused `（ｱ）` and `資料：ｱ`. Stretches made only of two-byte characters pass, because Japanese punctuation pairs (`。」`) are such stretches. Residue: a word made only of two-byte Shift_JIS symbols, which needs letters at 0x81 (windows-1251 `Ѓ`, windows-1256 `پ`) and a whole file that decodes strictly as Shift_JIS. Seen once in 560,000 fuzzed words (windows-1256).

Not caught: a word whose bytes are themselves valid UTF-8 is UTF-8 text (about 0.1% of fuzzed words; real examples: windows-1251 `вії`, `тієї`). Not refused: genuine damage (a stray byte beside space or punctuation, a sequence cut to two bytes, UTF-8 French with `«` and a stray byte elsewhere), and ordinary windows-1252 typography. In the review's realistic samples (30 lines and 15 short letters in French, German, Spanish, Portuguese and English with curly quotes, `«»` with no-break spaces, ellipses, dashes, elision such as `n’a`), round 3 counted bytes and refused 9 of 30 lines and 5 of 15 letters; this rule refuses none, and `TextCodecTest.ordinaryTypographyIsAcceptedAndScrambled` keeps invented equivalents accepted. Cost that remains: a UTF-8 file with a pasted Latin-1 word is mostly refused, and so is windows-1252 text with three candidate letters in a row in kept items (three adjacent accented letters such as `ÄÖÜ`, or `«É»`, where `« »` are letters in ISO-8859-2). A UTF-8 file with one stray windows-1252 punctuation byte (a pasted `’`) is mixed, and then every line with UTF-8 curly quotes or umlauts is refused (M1-3 review round 4, finding 3). Under windows-1252 a lone `ˆ` (U+02C6, the one letter of its class the charset holds) stays as it is (3b). **Size** (review M1-5-a): text is held whole, about 12 bytes of heap per input byte after M1-5's cuts (`ByteText` sized once, the re-decode check streamed, no copied avoid set), plus a token, memo and used entry per distinct word. A plain text above 16 MiB is exit 8 before pass 1. Pass 1's token set stores pair-script pairs as 64-bit keys (`TokenSet`) and is bounded at an estimated 320 MiB (`OriginalTokens.MAX_TOKEN_BYTES`, exit 8 at once, log `E0807`; review M1-5-a2). Measured at `-Xmx1g`, 16 MiB each, all exit 0: repeated vocabulary 3 s, distinct 8-letter words 9 s, distinct 5-letter words 15 s, UUID CSV 7 s, UTF-8 CJK lines 6 s, UTF-16 CJK 9 s, Shift_JIS kanji (8M distinct pairs; 188 s and out of memory with string tokens) 11 s. 24 MiB of distinct words ran out of memory before the ceiling existed. Streaming is not built (gate-issues/017). Not bounded yet: a single pair-script unit of megabytes (no spaces at all) takes minutes; `--timeout` is M2-1's. Dense random base64 text of megabytes ends with exit 7: every 3-letter output is an input token. M1-5 fuzz (84,000 words of the candidate code pages, half with ASCII letters mixed in, in UTF-8, windows-1252 and Shift_JIS prose, eleven contexts): nothing copied but valid-UTF-8 words and one residue that predates M1-5, two ASCII letters glued by a Shift_JIS pair (`73 62 9D` before `81 76`) whose unit drew the same first letters.

Measured: 14 code pages × 3- to 6-letter random words × UTF-8 or windows-1252 prose × 7 contexts (spaces, CSV, parentheses, curly quotes, no-break spaces, apostrophes), 560,000 words. None copied apart from the valid-UTF-8 words and the one Shift_JIS residue. `TextCodecTest.legacyWordsInUtf8ProseAreNeverCopied` is a bounded version. History: round 1 counted opaque windows-1252 letters touching letters (`Від` passed); round 2 counted bytes (refused ordinary typography); round 3 counts letters. The gate misses the Cyrillic case (`gate-issues/014`).

**Unpaired surrogates** in UTF-16 are opaque items. **Line endings** are never interpreted. **Legacy output**: a replacement must be encodable (3b). Every legacy encoder (here and in M6 HTML) encodes with `CodingErrorAction.REPORT`, never the JDK's `?` substitution, and a character the target charset cannot encode fails the run with exit 70 and no output (only a defect can produce one since review M1-5-a: pools never leave the charset, 3b). "Can encode" has one definition, shared by the encoder and the pools (`TextCodec.Strict.canHold`): encodes strictly and decodes back to the same character. `CharsetEncoder.canEncode` alone accepts one-way mappings (U+3094 in windows-31j reads back as U+30F4), which refused about half of all hiragana pages declaring `shift_jis` (M1-3 review).

**Proved by.** V-05 and S-04 on `txt/T02-*` (four files), `txt/T03-*` (two), `txt/T04`, `txt/T05-*` (three), `html/H15-*` (three).

### 3g. Image placeholders

`ImageProbe` reads only the header facts: format, width, height, bit depth, colour type, interlace, resolution, frame count. `Placeholders` writes a blank image with those facts through `javax.imageio` and nothing else: no text chunks, no EXIF, no comments, no profile.

**PNG** **[spike 5]**. `ImageIO` writes every combination needed, with only `IHDR`, optional `PLTE`, optional `pHYs`, `IDAT`, `IEND`:

| Original | `BufferedImage` to write |
|---|---|
| Grey 1, 2, 4 bit | `TYPE_BYTE_BINARY` with a grey ramp palette |
| Grey 8, 16 bit | `TYPE_BYTE_GRAY`, `TYPE_USHORT_GRAY` |
| Palette 1, 2, 4, 8 bit | `TYPE_BYTE_BINARY` or `TYPE_BYTE_INDEXED` with a non-grey palette (a grey ramp would be written as grey) |
| Grey + alpha, RGB 16, RGBA 16 | `ComponentColorModel` with 2, 3 or 4 bands |
| RGB 8, RGBA 8 | `TYPE_3BYTE_BGR`, `TYPE_4BYTE_ABGR` |
| Interlaced | `ImageWriteParam.setProgressiveMode(MODE_DEFAULT)` |
| Resolution | a `pHYs` node merged into the writer's metadata with the original's three values, only when the original has the chunk |

S-08 compares width, height, depth, colour type, interlace and the `pHYs` triple, and fails on an extra key (`gate/structure.py` `_image`, `gate/fixtures/binfmt.py` `png_info`).

**JPEG** **[spike 5]**. Grey (`TYPE_BYTE_GRAY`, one component) and colour (three components), 8 bit, with the original's JFIF density set through the image metadata. Two writes give identical bytes. Four-component and 12-bit JPEGs cannot be written; those are exit 6.

**Other formats.** GIF, BMP, TIFF through `ImageIO`. EMF and WMF as a header-only file of the same bounds, written by hand. SVG as an empty `<svg>` with the original's `width`, `height` and `viewBox`. Anything else is exit 6.

**Names.** The part is renamed by the package plan (2.6).

**Rejected.** Editing the original to strip metadata (pixels are content). A hand-written PNG encoder (works, but `ImageIO` covers every case and is the stated constraint).

**Proved by.** S-08 and L-02 on `docx/D08`, `docx/D13` (JPEG thumbnail), `docx/D14`, `xlsx/X23`, `xlsx/X25`, `pptx/P10`, `pptx/P13`, `pptx/P14`, `zip/Z11`, `html/H10`.

**As built (M3-4, after reviews M3-4-a and a2).** `docsan.image`: `ImageFormat` (signatures, shared with detection; per-format extension lists from the media-type registrations), `ImageProbe`, `Placeholders`, `Blank`, `ImageHandler` (plain-zip image members, D3). The probe reads header facts only, bounds-checked, no JDK decoder on input bytes, and requires the data the header promises (review a2: BMP rows or RLE records to end of bitmap, JPEG scans to EOI, PNG chunk CRCs and IDAT inflating to exactly the scanlines, GIF frame data, TIFF strips/tiles inside the file, EMF records to EMR_EOF, WMF to META_EOF; truncated or inconsistent: exit 5 `E0525`, never salvaged; no writer: exit 6 `E0612` — 12-bit or CMYK or lossless/arithmetic JPEG, a JPEG side above 65500, BMP with embedded JPEG/PNG, TIFF in CMYK/Lab/float, an unknown format). **Facts are canonical** (finding 1): pixel size, format, depth and colour type, interlace, frames, resolution as whole dpi 1..2400 (`ImageInfo.Dpi`, written back per format's unit), BMP masks as the standard 555/565/888, EMF size in whole mm (bounds, frame, constant 1024 x 768 px / 320 x 240 mm device computed from it), WMF size in 0.1 mm or the window extent, scaled to at most 8191; no header field is copied, so no run of input bytes can reach a placeholder. Writers: PNG and GIF by hand (`Blank`: PNG data as one dynamic-Huffman deflate block whose 258-byte match is two zero bits, zlib CMF 0x68; GIF LZW as the constant one-colour run until the table is full, then code 3963 repeated with a deferred clear), JPEG (mid-grey, quality 0.835 so no table byte is a letter or digit) and TIFF (PackBits) through `javax.imageio` on a `ZeroBuffer` raster, BMP/EMF/WMF by hand (an RLE bitmap's placeholder is RLE: the end-of-bitmap code alone); palettes from `Placeholders.SAFE` (no byte is a letter or digit in ASCII, Latin-1 or windows-1252). SVG: `XmlOracle` first, then only the root's validated `width`, `height`, `viewBox` on an empty `svg`. Limits: 1024 frames or pages, 2^28 pixels, 256 MiB (exit 8 `E0819`). The placeholder is probed again and must have the same facts (else exit 70 `E7015`), and may be at most 1 MiB + 64 x the input member (exit 8 `E0819`). **Kept** (finding 1b, a2 finding 2): only tokens of six or more in `Placeholders.constants` — the bytes the tool writes as constants (signatures, chunk and segment names, the JDK's Huffman tables and scan header, the constant palettes, the GIF run), walked as pass 3 reads that member — in a separate set (`KeptTokens.keepGenerated`/`testGenerated`) consulted only inside `GENERATED` members, never elsewhere; SVG keeps its markup. The placeholder's digest is registered (`KeptTokens.generated`), and pass 3 reads exactly those bytes as the gate reads any binary layer (`LayerKind.GENERATED`: tokens of six or more); every other token of a placeholder must pass pass 3. **Pass 3 applies no `--max-ratio`** (finding 2, `RunBudget.forOutput`): the ratio guards input bombs, and a blank BMP deflates far past it; members, total bytes, nesting and the timeout still bound it. `docsan.ooxml.common`: `ImagePart` claims the eight image content types whatever relationship points at the part (thumbnails included; `image/vnd.ms-photo` and `image/x-icon` stay unclaimed, exit 6); `DocumentProperties.Core` and `.App` regenerate constant parts (empty strings, created and modified `1980-01-01T00:00:00Z`; statistics and titles of parts dropped), after checking the root (exit 6 `E0613`); `.Custom` rewrites through `docsan/rules/props.rules` (names `NAME custom-property`, strings `TEXT`, numbers `NUMBER_DATA`, dates `DATE`, `clsid` `IDENT guid`, the user-defined `fmtid` and small `pid` kept; binary variants are `BASE64`, so exit 70 until that kind is built; `vt:error` is undeclared, so exit 6). Report: handler ids `file` (images, action `replaced`, width and height when both have at most 5 digits) and `file.text` (properties, `regenerated` or `scrambled`). Interface additions: `Handler.action()` (default `scrambled`; the archive handler reports it), `KeptTokens.keepGenerated`/`testGenerated`/`generated`/`isGenerated`, `LayerWalker.withGenerated`, `LayerKind.GENERATED`, `ArchivePlan.placedReading`. Strict OOXML property namespaces are not known (exit 6), as in every rule table so far.

### 3h. Encoded containers

**Where decoding happens.**

| Site | Rule |
|---|---|
| `data:` URI in a URL attribute or CSS `url()` | Always decoded (base64 or percent), sanitized by media type, re-encoded in the same form. `text/html` → HTML handler; `text/*`, JSON, XML → text or XML handler with the declared charset; images → placeholder; a zip → container handler; anything else is exit 6 (C7). |
| An XML text node or attribute whose whole value is base64 and decodes to a recognized container (zip, image) | Decoded, sanitized, re-encoded. Length may change; the gate exempts base64 text nodes of 64 characters or more from the length check (`gate/structure.py` `_BLOB`). |
| Base64, hex or percent runs inside running text (a text file, a paragraph) | **Not decoded.** Scrambled as text, length kept. The golden does the same (`gate/fixtures/txt.py` `_t09`), and S-04 checks the length of a text file as a whole. |

Each decoded container is a nesting level for `Budget`. The base64 alphabet, padding and line wrapping of the original are reused on output.

With D1 as recommended, the Power Query blob in `xlsx/X20` leaves with its `customXml` part. If D1 goes the other way, the DataMashup framing (version, length, zip, permissions, metadata) needs its own codec and the M code its own tokenizer.

**Proved by.** `html/H10` (five URIs: text, percent-encoded HTML, PNG, JSON, UTF-16); `html/H18` for `srcdoc`.

### 3i. The structural allowlist

Nothing here is taken from `gate/allowlists/structural.json`. Each class is a rule kind with a validator; a value that fails its validator is content (2.7).

| Class | Kept | Specification reason |
|---|---|---|
| Package plumbing | `[Content_Types].xml`, `_rels/*.rels` names; content-type strings; relationship-type URIs; relationship ids | ECMA-376 Part 2 (OPC): these names and the relationship model are normative |
| Namespace URIs | Those in `docsan/xml/namespaces.txt` | Each is defined by ECMA-376 Parts 1–4, the Microsoft Open Specifications for the extension namespaces, or W3C. An unknown namespace URI is scrambled as text. |
| Element and attribute names | All (F4 fixes them) | Contract F4; the vocabulary is the schema's |
| Markup compatibility attributes | `mc:Ignorable`, `Requires`, `ProcessContent` values that are declared prefixes | ECMA-376 Part 3 |
| Enumerations, booleans | Values in the rule's vocabulary | The simple type of that attribute in the ECMA-376 schemas |
| Measures, counts, indexes, colours | Numbers and hex colours on geometry, formatting and index attributes | Same; these are formatting, not data. Data numbers have their own kind and are scrambled. |
| Internal references | Cell references, shared-string indexes, style indexes, shape ids, footnote and comment ids | Needed for the part to stay valid; sequential, assigned by the application |
| Language tags | BCP 47 tags | ECMA-376 Part 1, 22.9 (the language simple type) |
| Font names | `w:rFonts`, `a:latin`, `font-family` | Decision 8; a font name selects a resource by name |
| Built-in style names | Word: a style ID or name on the built-in table (`docsan/ooxml/wml/builtin-styles.txt`, a source per entry) that no `customStyle` style has (D9 as amended in review M3-6-a; the flag alone is not enough); a cell style with `builtinId`; table styles named `TableStyle…`/`PivotStyle…` that no custom style defines | Defined by the application, not the author (ECMA-376 Part 1, 17.7 and 18.8; [MS-OE376] 2.1.236) |
| Field codes and switches | Field type keyword and `\x` switches in `instrText` and `fldSimple/@instr`; arguments scrambled | ECMA-376 Part 1, 17.16.5 |
| Formula vocabulary | Function names, error literals, operators, references | ECMA-376 Part 1, 18.17 |
| Format codes | Number-format placeholders; header and footer `&` codes | ECMA-376 Part 1, 18.8.30 and 18.3.1 |
| Conventional part names | Fixed word plus ordinal, per relationship type | The part-naming examples for each part type in ECMA-376 Part 1, clauses 11–15; no author text |
| HTML and CSS vocabulary | Element and attribute names; enumerated attribute values; CSS properties, keywords, functions; conditional-comment syntax | HTML Living Standard; CSS specifications; Office HTML reference |
| File extensions | An extension in the table for the detected type | The type decides the handler |

**Never kept:** custom style names and IDs (D9), theme names (D9), bookmark names, defined names, sheet names (default ones too), shape names, alt text, authors, dates, random identifiers (rsids, GUIDs, `paraId`: regenerated in shape), URLs (below), anything under a `TEXT` rule.

**URLs** (C3, 1.8), one implementation (`UrlRewriter`) for relationship targets, HTML and CSS:

| Input | Output |
|---|---|
| Absolute URL, UNC path, `file:` URL, drive path, protocol-relative URL | `https://example.invalid/<path>`, each path segment scrambled as a member name, query and fragment scrambled |
| `mailto:` | `mailto:<scrambled>@example.invalid` |
| Any external relationship target | one of the two forms above, nothing else (`gate/evaluate.py` `_OK_TARGET`) |
| Relative URL | stays relative. If it resolves to a member of the enclosing archive, it is rewritten to that member's new name (`RenameMap`; `zip/Z11`, V-03 location H16). Otherwise each segment is scrambled as a member name, which is the same function. |
| Fragment only | the name scrambled |
| URL written in running text | text: scrambled unit by unit, scheme included (1.8) |

Percent escapes are decoded before scrambling and re-applied after.

**Proved by.** L-01 on every fixture for what is not kept; L-05 on `docx/D11`, `D17`, `D24`, `xlsx/X19`, `X28`, `pptx/P12`, `html/H04`, `H17`. What *is* kept is tested in section 6.

### 3j. Zip output

**Finding.** `ZipOutputStream` cannot produce a conforming archive directly **[spike 2]**:

| Call | Result |
|---|---|
| `setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0))` | date correct, but a 9-byte extended-timestamp extra field on every entry |
| `setLastModifiedTime(...)` | same extra field |
| `setTime(millis)` | no extra field, but the stored time depends on the JVM's time zone |
| any deflated entry | flag bit 3 and a data descriptor after the data |

The first row contradicts the hint in `next-step.md` line 146 (`gate-issues/001`).

**Chosen.** `ZipWriter`, written here:

- Per member, in input order: local header, data, then the central directory and one end record. No data descriptor (sizes and CRC are known because each member is finished before it is written), no zip64, no extra fields, no comments, nothing after the end record.
- DOS time `0x0000`, DOS date `0x0021` (1980-01-01 00:00:00), as constants, independent of time zone.
- Method as in the input member (stored stays stored). Deflate through `Deflater(DEFAULT_COMPRESSION, nowrap)`.
- Flag bit 11 exactly when the name is not ASCII. Version needed 20, made-by 20 (FAT), external attributes 0.
- The same writer produces plain zips, Office packages and nested packages (S-09 applies to every zip layer, `gate/structure.py` `_package`).

**Rejected.** `ZipOutputStream` plus stripping extras afterwards (a second parser for our own output). `setTime` with a computed local midnight (depends on JDK internals).

**Proved by.** S-09 on `zip/Z02`, `Z03`, `Z04`, `Z13` and, at location `zip-metadata`, every Office fixture; V-03 (Python's `zipfile` reads the result and `testzip` passes).

---

## 4. Traceability

Every ID printed by `python3 -m gate catalog`. "Item" is the work item in section 5 that delivers the handling; where a second item is named, the first builds the mechanism and the second turns the fixture green. Locations were read from `gate/fixtures/*.py` and the fixture files. XPaths use the usual prefixes (`w`, `a`, `p`, `r`, `wp`, `pic`, `xdr`, `v`, `c`; no prefix for SpreadsheetML).

### xlsx

| ID | Fixture | Where it lives | Handler | Item |
|---|---|---|---|---|
| X01 | `X01` | `xl/sharedStrings.xml` `//si/t` | `sml.strings` | M4-1 |
| X02 | `X02` | same part, `//si` no cell refers to | `sml.strings` (every `si`, referenced or not) | M4-1 |
| X03 | `X03` | `//si/r/t` | `sml.strings` | M4-1 |
| X04 | `X04` | `//si/rPh/t`, `//si/t` | `sml.strings` | M4-1 |
| X05 | `X05` | `xl/worksheets/sheet*.xml` `//c[@t='inlineStr']/is//t` | `sml.sheet` | M4-1 |
| X06 | `X06` | `//c[not(@t) or @t='n']/v`; date when `@s` resolves to a date format | `sml.sheet` + `WorkbookIndex` | M4-1 |
| X07 | `X07` | string literals in `//c/f` | `sml.formula` | M4-2 |
| X08 | `X08` | `//c[f]/v` | `sml.sheet` | M4-2 |
| X09 | `X09` | `xl/workbook.xml` `//sheet/@name`; `'name'!` in `//f` and `//definedName`; `docProps/app.xml` `TitlesOfParts` | `sml.workbook`, `sml.formula`, `props.app` | M4-1, M4-2 |
| X10 | `X10` | `xl/comments*.xml` `//author`, `//comment/text//t`; `xl/threadedComments/*.xml` `//threadedComment/text`, `@dT`, `@personId`, `@id`; `xl/persons/person.xml` `//person/@displayName`, `@userId`, `@id`; `xl/drawings/vmlDrawing*.vml` text boxes | `sml.comments`, `sml.threads`, `sml.persons`, `vml` | M4-3 |
| X11 | `X11` | `//dataValidation/@promptTitle`, `@prompt`, `@errorTitle`, `@error`; `formula1`, `formula2` | `sml.sheet`, `sml.formula` | M4-3 |
| X12 | `X12` | `//cfRule/@text`, `//cfRule/formula` | `sml.sheet`, `sml.formula` | M4-3 |
| X13 | `X13` | `//headerFooter/*` text | `sml.headerfooter` | M4-3 |
| X14 | `X14` | `//definedName/@name`, `@comment`, text; uses in `//f` | `sml.workbook`, `sml.formula` | M4-2 |
| X15 | `X15` | `xl/tables/table*.xml` `/table/@name`, `@displayName`, `//tableColumn/@name`; structured references in `//f`; header cells | `sml.table`, `sml.formula` | M4-3 |
| X16 | `X16` | `//filter/@val`, `//customFilter/@val`, `//sortCondition/@customList` | `sml.sheet` | M4-3 |
| X17 | `X17` | `xl/pivotCache/pivotCacheDefinition*.xml` `/@refreshedBy`, `@refreshedDate`, `//cacheField/@name`, `//sharedItems/*/@v`, `//worksheetSource/@sheet`; `pivotCacheRecords*.xml` `//r/*/@v`; pivot tables (no fixture part) | `sml.pivot` | M4-4 |
| X18 | none | `xl/charts/chart*.xml` `//c:strCache//c:v`, `//c:numCache//c:v`, `//c:tx//a:t`, `//c:f` | `dml.chart` | M4-5 |
| X19 | `X19` | `xl/externalLinks/externalLink*.xml` `//sheetName/@val`, `//definedName/@name`, `@refersTo`, `//cell/v`; its `.rels` external target | `sml.extlink`, package relationships | M4-4 |
| X20 | `X20` | `xl/connections.xml` `//connection/@name`, `@description`, `//dbPr/@connection`, `@command`, `//webPr/@url`; `customXml/item*.xml` (base64 DataMashup); query tables (no fixture part) | `sml.connections`; removal (D1) | M4-4 |
| X21 | `X21` | `//sheet[@state]/@name`; cells in hidden sheets, rows, columns | same handlers as visible content; visibility is never consulted | M4-1 |
| X22 | `X22` (.xlsm) | `xl/vbaProject.bin`, whole part | removal | M4-4 |
| X23 | `X23` | `docProps/core.xml`, `app.xml`, `custom.xml`; `docProps/thumbnail.jpeg` (comment segment); `customXml/item*.xml` | `props.*`, `image`, removal | M3-4, M4-4 |
| X24 | `X24` | `xl/printerSettings/printerSettings*.bin`: device name as UTF-16LE from byte 0, driver name as ASCII | zeroed in place | M4-4 |
| X25 | `X25` | `xl/media/<name>.png`: member name and text chunks; `xl/drawings/drawing*.xml` `//xdr:cNvPr/@name`, `@descr` | `image`, package rename, `dml` | M3-4, M4-4 |
| X26 | `X26` | `xl/styles.xml` `//numFmt/@formatCode` literals, `//cellStyle/@name` | `sml.styles`, `sml.numfmt` | M4-3 |
| X27 | none | `xl/slicers/slicer*.xml` `//slicer/@caption`, `@name`; `xl/slicerCaches/*.xml` names and items; `xl/timelines/*.xml` | `sml.slicer` | M4-5 |
| X28 | `X28` | `//hyperlink/@display`, `@tooltip`, `@location`; sheet `.rels` external target | `sml.sheet`, package relationships | M4-3 |

### pptx

| ID | Fixture | Where it lives | Handler | Item |
|---|---|---|---|---|
| P01 | `P01` | `ppt/slides/slide*.xml` `//a:t`, including `//a:fld/a:t` | `pml.slide` (`dml` text) | M5-1 |
| P02 | `P02` | `ppt/slideLayouts/*.xml` `//a:t`, `/p:sldLayout/p:cSld/@name`; `ppt/slideMasters/*.xml` `//a:t` | `pml.slide` | M5-1 |
| P03 | `P03` | `ppt/notesSlides/*.xml`, `ppt/notesMasters/*.xml` `//a:t`; `ppt/handoutMasters/*.xml` (no fixture part) | `pml.slide` | M5-1 |
| P04 | `P04` | `ppt/commentAuthors.xml` `//p:cmAuthor/@name`, `@initials`; `ppt/comments/comment*.xml` `//p:cm/@dt`, `//p:text`; modern comments and authors (no fixture part) | `pml.comments` | M5-2 |
| P05 | none | `ppt/charts/chart*.xml` caches; `ppt/embeddings/*.xlsx` | `dml.chart`, nested package | M5-3 |
| P06 | none | `ppt/diagrams/data*.xml` `//a:t`; `ppt/diagrams/drawing*.xml` `//a:t` | `dml.diagram` | M5-3 |
| P07 | `P07` | `//p:cNvPr/@name`, `@descr`, `@title` | `dml` | M5-1 |
| P08 | `P08` | `ppt/presentation.xml` `//p:custShow/@name`; `//p14:section/@name`, `@id` | `pml.presentation` | M5-2 |
| P09 | `P09` | `ppt/tags/tag*.xml` `//p:tag/@name`, `@val` | `pml.tags` | M5-2 |
| P10 | `P10` | `ppt/media/<name>.png`: member name and text chunks; `//p:pic//p:cNvPr/@name`, `@descr`; poster frames are image parts of a video (no fixture part) | `image`, package rename | M5-2 |
| P11 | `P11` | slides with `/p:sld/@show='0'` | same as P01 | M5-1 |
| P12 | `P12` | slide `.rels` external targets; `//a:hlinkClick/@tooltip`, `@action` | package relationships, `pml.slide` | M5-2 |
| P13 | `P13` | `ppt/embeddings/<name>.xlsx` (nested package and its name); `//p:oleObj/@name`, `@progId` | nested package, package rename | M5-2 |
| P14 | `P14` | `docProps/*`, thumbnail | `props.*`, `image` | M5-2 |
| P15 | `P15` | `//a:tbl//a:t`; `//p:grpSp//a:t`; both branches of `mc:AlternateContent` | `pml.slide` | M5-1 |
| P16 | none | `ppt/presentation.xml` `//p:embeddedFont/p:font/@typeface`; `ppt/fonts/*.fntdata` | refused (D4) | M5-3 |

### docx

| ID | Fixture | Where it lives | Handler | Item |
|---|---|---|---|---|
| D01 | `D01` | `word/document.xml` `//w:body//w:t` | `wml.story` | M3-6 |
| D02 | `D02` | `word/header*.xml`, `footer*.xml`, `footnotes.xml`, `endnotes.xml` `//w:t` | `wml.story` | M3-6 |
| D03 | `D03` | `word/comments.xml` `//w:comment/@w:author`, `@w:date`, `@w:initials`, `//w:t`; `word/people.xml` `//w15:person/@w15:author`, `//w15:presenceInfo/@w15:userId`; `commentsExtended`, `commentsIds` (no fixture part) | `wml.story`, `wml.people` | M3-7 |
| D04 | `D04` | `//w:txbxContent//w:t` under `wps:txbx` (choice), `v:textbox` (fallback) and legacy `w:pict` | `wml.story`; every branch is walked | M3-6 |
| D05 | `D05` | `//w:delText`; `@w:author`, `@w:date` on `w:ins`, `w:del`, `w:rPrChange` | `wml.story` | M3-6 |
| D06 | `D06` | `//w:fldSimple/@w:instr`, `//w:instrText`; cached results in `w:t` | `wml.field` | M3-8 |
| D07 | `D07` | `//w:sdtPr/w:alias/@w:val`, `w:tag/@w:val`, `//w:listItem/@w:displayText`, `@w:value`, `//w:dataBinding/@w:prefixMappings`, `@w:xpath`, `@w:storeItemID`; `//w:sdtContent//w:t` | `wml.story` (kinds `XPATH`, `PREFIX_MAP`) | M3-8 |
| D08 | `D08` | `//wp:docPr/@name`, `@descr`, `@title`; `//pic:cNvPr/@name`, `@descr`; `word/media/<name>.png`: member name and text chunks | `dml`, `image`, package rename | M3-7 |
| D09 | `D09` | `//w:bookmarkStart/@w:name`; `//w:hyperlink/@w:anchor`; `REF` field instruction | `wml.story`, `wml.field` | M3-8 |
| D10 | `D10` | `word/glossary/document.xml` `//w:docPartPr/w:name/@w:val`, `//w:category/w:name/@w:val`, `//w:docPartBody//w:t` | `wml.story` | M3-6 |
| D11 | `D11` | `word/_rels/document.xml.rels` external targets; `//w:hyperlink/@w:tooltip` | package relationships, `wml.story` | M3-7 |
| D12 | `D12` | every `@w:rsid*`; `word/settings.xml` `//w:rsids/*/@w:val` | `wml.story`, `wml.settings` (kind `IDENT`) | M3-6 |
| D13 | `D13` | `docProps/core.xml` (all), `app.xml` (`Template`, `Manager`, `Company`, `HyperlinkBase`), `custom.xml` (`//property/@name`, values), `thumbnail.jpeg` | `props.*`, `image` | M3-4, M3-7 |
| D14 | `D14` | `word/embeddings/<name>.xlsx` (nested package and its name) | nested package | M3-2, M4-1 |
| D15 | `D15` | `customXml/item*.xml` (element names, text, namespace URIs); `itemProps*.xml` `@ds:itemID`, `//ds:schemaRef/@ds:uri` | removal (D1) | M3-7 |
| D16 | none | `word/fontTable.xml` `//w:font/@w:name` and embed keys; `word/fonts/*.odttf` | refused (D4) | M3-7 |
| D17 | `D17` | `word/_rels/settings.xml.rels` attached-template target | package relationships | M3-7 |
| D18 | `D18` | `//w:t` in runs with `w:vanish`, `w:webHidden`, white colour, tiny size | same as D01; formatting is never consulted | M3-6 |
| D19 | `D19` | one word across adjacent `w:r/w:t`, also split by `w:proofErr` | `wml.story`, node by node | M3-6 |
| D20 | `D20` | `word/numbering.xml` `//w:lvlText/@w:val`; `word/styles.xml` custom `//w:style/w:name/@w:val` and `@w:styleId` (D9) | `wml.numbering`, `wml.styles` | M3-6 |
| D21 | `D21` | `word/afchunk*.html` | HTML handler through the package registry | M3-2, M6-1 |
| D22 | `D22` (.docm) | `word/vbaProject.bin` | removal | M3-7 |
| D23 | `D23` | `word/settings.xml` `//w:docVar/@w:name`, `@w:val` | `wml.settings` | M3-6 |
| D24 | `D24` | `//w:mailMerge/w:connectString/@w:val`, `w:query/@w:val`; mail-merge source target in `.rels` | `wml.settings`, package relationships | M3-7 |

### html

| ID | Fixture | Where it lives | Handler | Item |
|---|---|---|---|---|
| H01 | `H01` | text between tags | `html.text` | M6-1 |
| H02 | `H02` | `title`; `meta/@content`; URL inside `meta[http-equiv=refresh]/@content` | `html.attrs`, `url` | M6-2 |
| H03 | `H03` | `@alt`, `@title`, `@placeholder`, `@value`, `@aria-*`, `@data-*`; `label` text | `html.attrs` | M6-2 |
| H04 | `H04` | `@href`, `@src`, `@srcset`, `@action`, `@formaction`, `@poster`, `@cite`, `@background` | `url` | M6-2 |
| H05 | `H05` | comment bodies; conditional comments holding markup | `html.text` | M6-1 |
| H06 | `H06` | `script` bodies; `@on*`; `javascript:` URLs | `html.script` | M6-2 |
| H07 | `H07` | `script[type="application/ld+json"]` body | `html.script` | M6-2 |
| H08 | `H08` | `style` bodies and `@style`: strings, `url()`, `@import`, escapes, comments | `css` | M6-3 |
| H09 | `H09` | text of `svg` `text`, `title`, `desc`, `metadata`; `@xlink:href` | `html.text`, `url` | M6-3 |
| H10 | `H10` | `data:` URIs in URL attributes | `url.data` | M6-4 |
| H11 | `H11` | content under `@hidden`, `display:none`, `template`, `noscript`, `details` | same as H01; visibility is never consulted | M6-3 |
| H12 | `H12` | `input/@value`, `option/@value` and text, `textarea`, `datalist`, `output` | `html.attrs`, `html.text` | M6-2 |
| H13 | `H13` (.htm) | conditional comments with XML islands; `mso-*` declarations; VML text box; `o:p` | `html.text`, `css` | M6-3 |
| H14 | `H14` | character references in text and attribute values | `html.charref` | M6-1 |
| H15 | `H15` (3 files) | BOM; `meta charset`; the bytes | `text.codec` | M6-1 |
| H16 | `zip/Z11` | members under `<name>_files/`; links to them; `filelist.xml` `@HRef` | archive rename, `url`, `xml.generic` | M6-4 |
| H17 | `H17` | `base/@href`, `link/@href` | `url` | M6-2 |
| H18 | `H18` | `iframe/@srcdoc` (a document inside an attribute), `iframe/@src` | `html.attrs`, `url` | M6-2 |
| H19 | `H19` | CDATA sections; `<?…?>` | `html.text` | M6-3 |
| H20 | `H20` | `@id`, `@class`, `@name`, `@for`, `href="#…"`; CSS selectors; script strings | `html.attrs`, `css` | M6-3 |

### txt

| ID | Fixture | Where it lives | Handler | Item |
|---|---|---|---|---|
| T01 | `T01` | every unit of the file | `txt` | M1-5 |
| T02 | `T02` (4 files) | bytes 0–2 (BOM); UTF-16 without one | `text.codec` | M1-3, M1-5 |
| T03 | `T03` (2 files) | windows-1252 and Shift_JIS bytes | `text.codec`; pools limited to the charset | M1-3, M1-5 |
| T04 | `T04` | invalid sequences at any offset, also at end of file | `text.codec` (opaque items) | M1-3, M1-5 |
| T05 | `T05` (3 files) | line terminators, final line without one | never touched (not units) | M1-5 |
| T06 | `T06` | NBSP, zero-width, soft hyphen, BiDi controls, form feed between words | never touched; they bound units | M1-1, M1-5 |
| T07 | `T07` | Cyrillic, Greek, CJK, Hangul, Arabic with marks, Hebrew, emoji | `scramble` pools | M1-2, M1-5 |
| T08 | `T08` | Cyrillic letters inside Latin words; fullwidth; ligature | `scramble` (per-character class) | M1-2, M1-5 |
| T09 | `T09` | base64, hex, percent runs in text | `txt` (scrambled as text, 3h) | M1-5 |
| T10 | `T10` | CSV, TSV, JSON, log lines | `txt` | M1-5 |
| T11 | `T11` (3 files) | 400 kB line; empty file; whitespace only | `txt` | M1-5 |

### zip

| ID | Fixture | Where it lives | Handler | Item |
|---|---|---|---|---|
| Z01 | `Z01` | central-directory file names at every level | `archive` (`MemberNames`) | M2-2, M7-1 |
| Z02 | `Z02` | end-record comment; per-entry comment | `ZipWriter` writes none | M2-2 |
| Z03 | `Z03` | extra fields, local and central | `ZipWriter` writes none | M2-2 |
| Z04 | `Z04` | DOS date and time | `ZipWriter` constant | M2-2 |
| Z05 | `Z05` | local entries the directory does not list | `ZipReader` never reads them | M2-1, M2-2 |
| Z06 | `t3/zip-duplicate-names`, `t3/zip-case-collision` | directory names | `ZipReader`, exit 6 | M2-1 |
| Z07 | `t3/zip-unsafe-*` (4), `t3/zip-symlink` | directory names, external attributes | `ZipReader`, exit 6 | M2-1 |
| Z08 | `Z08`, `t3/zip-bomb-ratio`, `t3/zip-too-deep` | nested containers; inflated size | `Budget`, exit 8 | M2-1, M2-2 |
| Z09 | `t3/zip-unknown-member` | member content | `HandlerRegistry`, exit 6 | M2-1 |
| Z10 | `t3/zip-encrypted-member` | flag bit 0 | `ZipReader`, exit 4 | M2-1 |
| Z11 | `Z11` | see H16 | | M6-4 |
| Z12 | none | bytes before the first local header | `ZipReader` never reads them; offsets come from the directory | M2-1 |
| Z13 | `Z13` | bytes after the end record | never read, never written | M2-2 |

---

## 5. Work breakdown

31 items: M0 2, M1 5, M2 2, M3 8, M4 5, M5 3, M6 4, M7 1, M8 1.

**How to read an item.** "Green" lists the fixtures the item turns fully passing. "Check" is the command; the expected output is `RESULT: PASS` with every listed fixture fully passing. `--baseline /dev/null` makes any failure count, so a pass there is real. "Baseline" is the number of entries in `baseline.json` after `make baseline-shrink`, if the items are done in the order listed and the fixtures are fully green. A fixture that produces output but still fails contributes one entry per failure instead of one (`gate/gatelogic.py` `shrink`), so a larger number means something is unfinished, not that the baseline grew.

**Every item also:** adds unit tests for what it builds (section 6); keeps `./gradlew test` green; ends with `make verify`; adds no word to `ReportVocabulary` without the vocabulary test passing.

**Branches.** One branch and one pull request per milestone (`AGENTS.md`); an item is a commit on it. Parallel tracks use separate branches; after rebasing, `baseline.json` is regenerated with `make baseline-shrink`, never merged by hand.

### Order and parallelism

```
M0-1 → M0-2 → M1-1 → ┬ M1-2 ┐
                     ├ M1-3 ┼→ M1-5 → ┬ M2-1 → M2-2 → M3-2 ┐
                     └ M1-4 ┘         ├ M3-1 → M3-3 ────────┼→ M3-4 → M3-5 → ┬ M3-6 → M3-7 → M3-8      (docx)
                                      │                                       ├ M4-1 → M4-2 → M4-3 → M4-4, M4-5   (xlsx)
                                      │                                       └ M5-1 → M5-2, M5-3      (pptx)
                                      └ M6-1 → M6-2 → M6-3 → M6-4 (needs M2-2 and M3-4)                (html)
all of the above → M7-1 → M8-1
```

- **Can run in parallel:** M1-2, M1-3, M1-4. Then M2-1, M3-1 and M6-1. After M3-5: the docx, xlsx and pptx tracks, and the html track beside them.
- **Must be frozen first:** the interfaces in 2.2, by the item named in the "Frozen after" column of 2.1. In practice: `ScrambleEngine`, `Handler`, `HandlerContext`, `ReportBuilder` and `Budget` before any track splits (end of M1); `XmlVisitor`, `RuleSet` and the rule-file format, `PartHandler` and the shared DrawingML table before the three Office tracks split (end of M3-5). A change to a frozen interface is its own commit touching every user.

### M0. Skeleton

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M0-1** Build, launcher, arguments, report | Gradle project and wrapper, `build.sh`, `bin/sanitize`; `Args` for every option of CONTRACT 1.1 (exit 2 on misuse); `ExitCode`; `ReportBuilder` and `JsonWriter` producing a schema-valid report on every path; `Log`; the testkit with `MiniJson` and `SchemaCheck` (D12). Every run ends with exit 70 and a report. | `build.sh`, `bin/`, `*.gradle`, `gradle/`, `docsan/cli`, `core`, `report`, `log`, test `testkit` | none | 132 | none |
| **M0-2** Detection, run controller, atomic output | `TypeDetector` (2.4); `RunController` steps 1–4 and 8–10 of 2.3; `Blob`, `RunContext` temp handling; exit 3, 4, 5 paths; supported types still exit 70. | `docsan/detect`, `core`, `cli` | `t3/legacy.doc`, `t3/unsupported.pdf`, `t3/unsupported.rtf`, `t3/empty.docx`, `t3/extension-mismatch.txt` | 127 | M0-1 |

- Check M0-1: `make build && python3 -m gate run --check K-01 --check K-02 --check K-04 --check L-08 -v` shows no finding for those four checks (every run exits 70 with a valid report and no stray writes).
- Check M0-2: `python3 -m gate run --fixture t3/legacy --fixture t3/unsupported --fixture t3/empty --fixture t3/extension --baseline /dev/null`

### M1. Scramble engine and plain text

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M1-1** Unicode classes and tokenizer | `Uni` (category, name word, block, digit base, mask), `Units` (units, tokens) per 3c. `VectorsTest` passes on all 24 vectors. | `docsan/text` | none | 127 | M0-1 |
| **M1-2** Scramble engine | `RunKey`, `Pools`, `ScrambleEngine` per 3b and 3c: draw, re-draw rules, memo, used set, numbers, identifiers, constants, charset restriction; `UserLists` (D7); `DateShift`. | `docsan/scramble` | none | 127 | M1-1 |
| **M1-3** Encodings | `EncodingDetector`, `TextCodec`, `ByteText` per 3f, with exact round trip. Legacy encoding uses `CodingErrorAction.REPORT`; an unencodable character is refused (defined exit code, no output), with a test. | `docsan/text` | none | 127 | M1-1 |
| **M1-4** Layer walker and self-check | `LayerWalker` for a single file (text, UTF-16, references, percent, backslash, base64, printable runs in binary); `OriginalTokens`; `SelfLeakCheck`; exit 7 path and its report block. | `docsan/leak` | none | 127 | M1-1, M1-3 interface |
| **M1-5** Text handler, end to end | `TxtHandler`; `HandlerRegistry`; `RunController` steps 5–7; report part for a single file. | `docsan/txt`, `container`, `cli` | all 19 `txt/*` | 108 | M1-2, M1-3, M1-4 |

- Check M1-1 to M1-4: `sanitizer/gradlew -p sanitizer test`
- Check M1-5: `python3 -m gate run --format txt --baseline /dev/null`

### M2. Zip container

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M2-1** Zip reader, safety, limits | `ZipReader` per 2.5 with every refusal; `Budget` with all four limits and the timeout; `LayerWalker` extended to zip members, names, comments and extra fields, recursively; unknown member is exit 6. Valid archives still exit 70. | `docsan/zip`, `core`, `leak` | `t3/zip-encrypted-member`, `t3/zip-unsafe-dotdot`, `-absolute`, `-backslash`, `-drive-letter`, `t3/zip-duplicate-names`, `t3/zip-case-collision`, `t3/zip-symlink`, `t3/zip-unknown-member`, `t3/zip-bomb-ratio`, `t3/corrupt-truncated.docx` | 97 | M1-5 |
| **M2-2** Zip writer and archive handler | `ZipWriter` per 3j; `ArchiveHandler`: member dispatch, recursion with nesting limit (D2), `MemberNames` and `RenameMap`, one report part per member, `--unknown-members` and `--on-member-failure` (exit 10), with the default of `--unknown-members` in one constant (D14). | `docsan/zip`, `container` | `zip/Z02`, `Z03`, `Z04`, `Z05`, `Z08`, `Z13`, `t3/zip-too-deep` | 90 | M2-1 |

- Check M2-1: `python3 -m gate run --fixture t3/zip-e --fixture t3/zip-unsafe --fixture t3/zip-duplicate --fixture t3/zip-case --fixture t3/zip-symlink --fixture t3/zip-unknown --fixture t3/zip-bomb --fixture t3/corrupt-truncated --baseline /dev/null`
- Check M2-2: `python3 -m gate run --fixture t3/zip --fixture zip/Z02 --fixture zip/Z03 --fixture zip/Z04 --fixture zip/Z05 --fixture zip/Z08 --fixture zip/Z13 --baseline /dev/null`

`t3/corrupt-truncated.docx` is listed under M3 in `MILESTONES.md`; it closes here because a truncated zip is the reader's finding.

### M3. OPC package walker and docx

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M3-1** Lossless XML | `XmlScanner`, `XmlRewriter`, `XmlOracle`, `Namespaces` (D10): UTF-8 and UTF-16 parts, references, CDATA, comments, PIs; DOCTYPE refused; output re-parsed by StAX and compared for element and attribute counts. | `docsan/xml` | none | 90 | M1-5 |
| **M3-2** OPC model and package handler | `OpcPackage`, `ContentTypes`, `Relationships`, `PartRegistry`, `PartNames`, plan and execute per 2.6; regeneration of `.rels` and content types; external targets through `UrlRewriter`; removal handler; nested-package dispatch; every XML part parsed by the oracle up front (exit 5). Parts without a handler are exit 6, so no docx produces output yet. | `docsan/opc`, `url` | `t3/corrupt-invalid-xml.docx` | 89 | M2-2, M3-1 |
| **M3-3** Rule engine | `RuleSet`, `RuleLoader`, the rule-file format, `ValueRewriter` for the generic kinds (`TEXT`, `NAME`, `NUMBER_DATA`, `DATE`, `IDENT`, `URL`, all `KEEP_*` with validators); markup-compatibility rules; the unknown-markup policy (D6); `KeptTokens`. | `docsan/rules`, resources `rules/` | none | 89 | M3-1 |
| **M3-4** Images and document properties | `ImageProbe`, `Placeholders` per 3g (PNG, JPEG, GIF, BMP, TIFF; EMF, WMF, SVG); image part handler; `props.core` and `props.app` regenerated with empty values and a constant date; `props.custom` by rules; thumbnail. | `docsan/image`, `ooxml/common` | none | 89 | M3-2, M3-3 |
| **M3-5** Shared DrawingML and VML rules | Rule tables for `a:`, `pic:`, `wp:`, `xdr:`, `wps:`, `v:`, `o:`, `x:` (VML client data): text bodies, non-visual properties, blips, hyperlinks, `VML_STYLE`. | resources `rules/dml.rules`, `vml.rules`; `ooxml/common` | none | 89 | M3-3 |
| **M3-6** Word stories | Rule table for the main WordprocessingML namespace and handlers for document, headers, footers, footnotes, endnotes, glossary, styles (D9), numbering, settings: text, tracked changes, rsids, hidden text, text boxes, document variables. `FIELD`, `XPATH`, `PREFIX_MAP` still fail (2.2). | `docsan/ooxml/wml`, `rules/wml.rules` | `docx/D01`, `D02`, `D04`, `D05`, `D10`, `D12`, `D18`, `D19`, `D20`, `D23` | 79 | M3-4, M3-5 |
| **M3-7** Word annotations, media, links, removals | Comments and people; drawing alt text and media; hyperlink, template and mail-merge relationships and settings; custom XML and VBA removal with `.docm`; font table (D4: refuse embedded fonts). | `docsan/ooxml/wml` | `docx/D03`, `D08`, `D11`, `D13`, `D15`, `D17`, `D22`, `D24` | 71 | M3-6 |
| **M3-8** Fields and bindings | Field-instruction tokenizer (field keyword and switches kept, arguments scrambled; date and number pictures); bookmark and anchor names; content-control properties; `XPATH` and `PREFIX_MAP`. | `docsan/ooxml/wml` | `docx/D06`, `D07`, `D09` | 68 | M3-6 |

- Check M3-1, M3-3, M3-4, M3-5: `sanitizer/gradlew -p sanitizer test`
- Check M3-2: `python3 -m gate run --fixture t3/corrupt --baseline /dev/null`
- Check M3-6: `python3 -m gate run --fixture docx/D01 --fixture docx/D02 --fixture docx/D04 --fixture docx/D05 --fixture docx/D10 --fixture docx/D12 --fixture docx/D18 --fixture docx/D19 --fixture docx/D20 --fixture docx/D23 --baseline /dev/null`
- Check M3-7: the same with `docx/D03 D08 D11 D13 D15 D17 D22 D24`
- Check M3-8: the same with `docx/D06 D07 D09`; then `python3 -m gate run --format docx` shows 21 of 24 passing.

`docx/D14` closes with M4-1, `docx/D21` and `docx/all.docx` with M6-1 (D5). Until then they exit 6 and keep their wildcard entries.

### M4. xlsx

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M4-1** Workbook core | `WorkbookIndex`; rule table for the SpreadsheetML namespace; `sml.workbook`, `sml.strings`, `sml.sheet` (cell types, numbers, dates), `sml.styles` read side; hidden sheets. `FORMULA`, `NUMFMT`, `HEADER_FOOTER` still fail. | `docsan/ooxml/sml`, `rules/sml.rules` | `xlsx/X01`–`X06`, `X21`; `docx/D14` | 60 | M3-5; M3-7 for `docx/D14` |
| **M4-2** Formulas | `sml.formula` tokenizer and rewriter per 3e; defined names; cached results; `docsan/sml/functions.txt`. | `docsan/ooxml/sml/formula` | `xlsx/X07`, `X08`, `X09`, `X14` | 56 | M4-1 |
| **M4-3** Sheet features | Comments, threaded comments, persons, VML notes; data validation; conditional formats; header and footer codes; tables and structured references; filters and sort lists; number-format codes and cell-style names; hyperlinks. | `docsan/ooxml/sml` | `xlsx/X10`, `X11`, `X12`, `X13`, `X15`, `X16`, `X26`, `X28` | 48 | M4-2 |
| **M4-4** Caches, externals, removals | Pivot cache definitions and records, pivot tables; external links; connections and query tables; VBA; custom XML; printer settings zeroed; drawings and media. | `docsan/ooxml/sml` | `xlsx/X17`, `X19`, `X20`, `X22`, `X23`, `X24`, `X25`, `all.xlsx` | 40 | M4-3 |
| **M4-5** Charts and slicers (no fixture) | `dml.chart` (caches, titles, formulas, external data, embedded workbook); slicers, slicer caches, timelines. Hand-made inputs only. | `docsan/ooxml/common`, `sml` | none (X18, X27 show `----`) | 40 | M4-2 |

- Check M4-1: `python3 -m gate run --fixture xlsx/X01 --fixture xlsx/X02 --fixture xlsx/X03 --fixture xlsx/X04 --fixture xlsx/X05 --fixture xlsx/X06 --fixture xlsx/X21 --fixture docx/D14 --baseline /dev/null`
- Check M4-2, M4-3: the same form with the item's fixtures.
- Check M4-4: `python3 -m gate run --format xlsx --baseline /dev/null`
- Check M4-5: `sanitizer/gradlew -p sanitizer test`

### M5. pptx

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M5-1** Slides, layouts, masters, notes | Rule table for the PresentationML namespace; handlers for presentation, slides, layouts, masters, notes slides and masters, handout master, theme (D9); tables, groups, fields, alt text. | `docsan/ooxml/pml`, `rules/pml.rules` | `pptx/P01`, `P02`, `P03`, `P07`, `P11`, `P15` | 34 | M3-5 |
| **M5-2** Comments, sections, tags, media, links, objects | Legacy and modern comments and authors; custom shows and sections; tags; media; hyperlink and action targets (`ppaction` verbs kept, parameters scrambled); embedded workbooks; properties. | `docsan/ooxml/pml` | `pptx/P04`, `P08`, `P09`, `P10`, `P12`, `P13`, `P14`, `all.pptx` | 26 | M5-1, M4-1 |
| **M5-3** Charts, SmartArt, fonts, media (no fixture) | Chart parts in presentations (reuses M4-5); `dml.diagram` for data, drawing, layout, colours, style parts; embedded fonts and audio/video per D4. | `docsan/ooxml/common`, `pml` | none (P05, P06, P16 show `----`) | 26 | M5-1, M4-5 |

- Check M5-1: `python3 -m gate run --fixture pptx/P01 --fixture pptx/P02 --fixture pptx/P03 --fixture pptx/P07 --fixture pptx/P11 --fixture pptx/P15 --baseline /dev/null`
- Check M5-2: `python3 -m gate run --format pptx --baseline /dev/null`
- Check M5-3: `sanitizer/gradlew -p sanitizer test`

### M6. HTML

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M6-1** Tokenizer, text, references, encodings | `HtmlTokenizer`, `CharRefs` with the entity table (D11), HTML encoding detection, `HtmlHandler` for text, comments, conditional comments; `AttrPolicy` framework with the kept classes and `TEXT`; the HTML part handler for packages. URL, name, style and script attributes still fail. | `docsan/html`, resources `html/` | `html/H01`, `H05`, `H14`, `H15` (3); `docx/D21`, `docx/all.docx` | 18 | M1-5; M3-8 and M4-1 for the two docx |
| **M6-2** Attributes, URLs, names, script | `AttrPolicy` table; `UrlRewriter` for HTML (all URL attributes, `srcset`, refresh, `base`); name attributes; script bodies, `on*`, `javascript:`; `srcdoc`. | `docsan/html`, `url` | `html/H02`, `H03`, `H04`, `H06`, `H07`, `H12`, `H17`, `H18` | 10 | M6-1 |
| **M6-3** CSS, foreign content, Office HTML | `CssTokenizer`, `CssRewriter` and the vocabulary; `style` elements and attributes; SVG and MathML attribute tables; CDATA and PIs; Office namespaces and `mso-*`. | `docsan/css`, `html` | `html/H08`, `H09`, `H11`, `H13`, `H19`, `H20` | 4 | M6-2 |
| **M6-4** Data URIs and companions | `DataUri` per 3h; in archives: image members, generic XML members (D3), links through `RenameMap`, the `_files` convention. | `docsan/url`, `container`, `xml` | `html/H10`, `html/all.html`, `zip/Z11` | 1 | M6-3, M2-2, M3-4 |

- Check M6-1: `python3 -m gate run --fixture html/H01 --fixture html/H05 --fixture html/H14 --fixture html/H15 --fixture docx/D21 --fixture docx/all --baseline /dev/null`
- Check M6-2, M6-3: the same form with the item's fixtures.
- Check M6-4: `python3 -m gate run --format html --fixture zip/Z11 --baseline /dev/null`

### M7. Mixed archives

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M7-1** Mixed archive | Nothing new is expected; this item proves one mapping and one budget across txt, docx, xlsx, pptx and html members, fixes what the integration shows, and adds the cross-member tests of section 6. | as needed | `zip/Z01` | 0 | everything above |

- Check: `python3 -m gate run --format zip --baseline /dev/null`, then `make gate && make baseline-shrink` printing `0 entries`.

### M8. Empty baseline

| Item | Builds | Files | Green | Baseline | Needs |
|---|---|---|---|---|---|
| **M8-1** Close out | The tests for requirements the gate does not check (section 6); option matrix; kill and re-sanitize tests; timing review against the 60 s budget in `gate.toml`; `sanitizer/README.md`. | tests, docs | none | 0 | M7-1 |

- Check: `make verify` three times in a row.

### After M8 (not milestones)

| Item | What |
|---|---|
| H-1 | Rule tables for the Office extension namespaces, generated from the schemas if D11 allows. Measured by the number of unknown-markup warnings on public documents in standard mode. |
| H-2 | Robustness run on the corpora in `docs/test-corpus-sources.md`, outside the repository: contract exit codes only, no crash, no hang. |
| H-3 | Whatever D4 decides for fonts and media. |

---

## 6. Tests below the gate

Tests live in `src/test/java`, run with the in-repository runner (D12), and use hand-made inputs under `src/test/resources` with invented content. They never open `fixtures/`. They do read two contract files directly, so there is no copy to drift: `contract/tokenization-vectors.json` and `contract/report.schema.json`.

### Per module

| Module | Tests |
|---|---|
| `text.Uni`, `text.Units` | **The vectors.** For each of the 24: `units(text)` equals `units`, `tokens(text)` equals `tokens`, `mask(text)` equals `mask`. Then for each vector text and 50 keys: the scramble has the same mask and length. Code points above U+FFFF; unpaired surrogates. |
| `scramble` | Same unit, same output; different units of 4+ letters, different outputs; a unit of 2+ characters never maps to itself; no output contains a token from a given avoid set; outputs unique after case folding; two keys differ; one key repeats; leading-zero rule; forbidden scheme words; charset restriction; per-letter agreement across units below 0.9 (the L-09 measure in `gate/evaluate.py`). |
| `text` codec | Round trip of every sample is byte-identical when nothing is scrambled. Detection table of 3f, one sample per row, plus the confusable pairs of **[spike 4]**. |
| `leak` | Each layer finds a planted token: raw, UTF-16, entity, percent, backslash, base64 at three alignments, nested zip, zip comment, extra field, member name. Self-check exits 7 when a handler is replaced by a copy. |
| `zip` | Every row of the table in 2.5 from a hand-built archive; zip64 input; reader ignores bytes outside the structure. Writer output read back by `java.util.zip.ZipFile` and compared field by field with the constants in 3j. |
| `xml` | Skeleton identity: with value spans blanked, output equals input byte for byte. Attribute values with `&#10;`, text with `&#13;`, CDATA, both quote styles, UTF-16 parts. DOCTYPE refused. |
| `opc` | Rename and removal keep every relationship resolving and every part typed; a part with no handler is exit 6. |
| `rules` | Every keep kind rejects a value outside its shape. Every rule file parses. No element in the hand-made samples is unknown. |
| `image` | For each row of 3g: probe(original) equals probe(placeholder); chunk and segment lists are exactly the expected ones. |
| `ooxml.*`, `html`, `css` | One sample per hiding place in section 4, including those without a fixture (X18, X27, P05, P06, P16, D16, Z12), with a planted word at each location; the word is gone and the part is otherwise identical. |
| `report` | Every exit path produces a report that passes `SchemaCheck`. Vocabulary test (2.9). Two seeded runs give the same report but for `timing`. |
| `cli` | Every option of CONTRACT 1.1; every exit code reachable; nothing written to stdout; no file created outside `$TMPDIR` and the output directory (directories compared before and after). |

### Contract requirements the gate does not check yet

From `docs/checks.md`, "Not built yet".

| Gate item | Requirement | Covered here by |
|---|---|---|
| V-01 schema validation | F2 | With D11(ii): `javax.xml.validation` against the ECMA-376 schemas, error classes of output compared with input. Without: the skeleton test plus keep-kind validators (a kept value is unchanged; a changed value has the shape its kind requires). |
| V-04 HTML validation | F2 | HTML skeleton identity: markup bytes of input and output are equal. |
| L-06 metadata on media | C4, C6 | `image` tests: placeholders contain only the listed chunks and segments. |
| S-03 XML diff with text masked | F4 | Skeleton identity (stronger: bytes, not structure). |
| S-05 nothing identical unless allowlisted | F6, C1 | Keep audit: in every sample, each value equal in input and output is attributed to a keep rule; the list of kept values per sample is a reviewed expected file. |
| S-06 formulas | F8 | Output formulas re-tokenize; every sheet reference names a sheet of the output workbook; every name is a defined name, table or function; cell references are unchanged. |
| S-07 number and date types | F9 | Numeric cells still match the number grammar with the same decimals and exponent; date cells stay non-negative serials of the same digit count; style indexes and `styles.xml` formats unchanged. |
| X-01 re-sanitize | O3 | Each sample's output is sanitized again: exit 0, and the tests above pass on the second output. |
| X-02 zip versus alone | (design only) | Equal bytes when no re-draw crossed members; the exception is documented in 3b. |
| R-01 page count | F11 (SHOULD) | Not covered. Needs a renderer comparison of input and output. |
| K-01 kill mid-run | C11, O6 | The process is started on a large generated input and killed at 20 random moments; the output directory is empty every time. |
| K-04 filesystem audit | O5 | The `cli` directory comparison, plus a source test: file creation only through `RunContext`. |
| network | O4 | Source test: no import of `java.net` socket or URL-connection classes. |
| options the harness never passes (`gate/runner.py` passes four) | 1.1 | `--numbers keep`, `--dates randomize` and `keep`, `--unknown-members omit`, `--on-member-failure omit` (exit 10), `--strictness standard`, each limit, `--timeout`, both list files. |

L-10, L-11, the T2 corpus and agent review are properties of the pipeline, not of the tool; nothing here replaces them.

---

## 7. Risks

Most likely first.

| # | Risk | How it would show | Fallback |
|---|---|---|---|
| R1 | **Output that LibreOffice opens and Word or Excel rejects.** The gate has one Office reader (V-02) and no schema validation. A scrambled enumeration or a bad identifier passes every check. | Not at the gate. A user reports "unreadable content". | Keep-kind validators and the skeleton test (section 6); schema validation in tests (D11); the owner opens each `all.*` output in Office once per milestone, or adds V-01. |
| R2 | **A wrong keep rule leaks.** The self-check trusts keep rules, and the gate's allowlist is the vocabulary shared by fixture and golden (`gate/fixtures/build.py` `derive_allowlist`), so a kept word that is structural somewhere is not flagged (blind spot 9, `docs/pipeline-design.md`). | Only if a canary sits at that place. | Validators on every keep kind; the keep audit files are short and reviewable, which is the review the design asks for. |
| R3 | **Real documents refused.** Rule tables cover what the fixtures use; Office writes many extension namespaces. Under D6(a) strict mode refuses them. | Exit 6 on the first real file. | H-1; `--strictness standard` meanwhile. |
| R4 | **Legacy encoding misdetected.** A single-byte file in another code page is read as windows-1252; bytes that are letters there but punctuation in windows-1252 are kept. Steps 7 and 8 of 3f rest on one heuristic. | Nothing fails. Stray original characters in the output. | Refuse non-Unicode text with no declared charset (exit 3), or add an `--encoding` option (contract change). |
| R5 | **Report vocabulary collides with content.** L-08 fails when a word of a handler id also occurs in the input and the gate does not allowlist it. | L-08 on some fresh-seed run. | Replace handler ids with opaque codes; one table. |
| R6 | **Time.** About 260 JVM starts per gate run; 60 s per document. `LayerWalker` decoding base64 runs can be slow on large inputs. | K-05 time-outs; slow `make verify`. | Class-data-sharing archive in `build.sh`; cap derived layers per member as the gate does (`gate/layers.py` `MAX_LAYERS`). |
| R7 | **No free outputs left.** In a very large input most three-letter words may be taken; a short unit then cannot avoid every input token and stay unique. After 200 attempts the engine accepts a collision. | L-01 or D-04 on large documents, not on the fixtures. The report counter shows it. | The same reasoning as decision A1 in `docs/decisions.md` for short digit runs; raise it if the counter is ever non-zero on a fixture. |
| R8 | **Unicode data skew.** A developer on Python 3.11 or 3.13 sees S-04 or L-01 differences for the code points in 3c. | Local failures CI does not show. | Use Python 3.12 locally (`gate-issues/009`). |
| R9 | **Zeroed printer settings.** Excel's handling of an all-zero settings part is unverified here (no Office available). | A repair prompt in Excel. | Remove the part and accept a dangling `r:id`; needs the owner to try both in Excel once. |
| R10 | **HTML outside the tokenizer's model.** Where `html.parser` and the WHATWG rules disagree about what is text, the two may count text nodes differently; skeleton identity makes the counts equal on both sides, but a URL rewrite inside a region the gate treats as text changes its length. | S-04 on an HTML fixture. | Leave URL attributes inside raw-text regions as scrambled text. |
| R11 | **Non-determinism.** Hash iteration order, the clock, the default time zone or locale reaching the output. | D-01. | Ordered maps only; `Locale.ROOT` everywhere; no clock in output. A source test bans `HashMap` iteration in handlers. |
| R12 | **Author-chosen names survive by contract.** F4 fixes element and attribute names: custom elements, `data-*` names. | Nothing fails. | Named in `gate-issues/010`; the deny-list cannot help because names are not values. |

---

## Appendix: spikes

Run outside the repository under `/tmp`, not committed. OpenJDK 21.0.13 (Ubuntu build).

| # | Question | What was run | Result |
|---|---|---|---|
| 1 | Do `Character.getType`, `getName`, `digit` and `toLowerCase(Locale.ROOT)` after NFC agree with Python's `unicodedata`? | Both dumped every letter, mark and decimal digit code point; the dumps were compared against Python 3.11, 3.12 and 3.13. | The three tables in 3c. With Python 3.12: zero differences except the first name word of 6,145 Tangut ideographs. |
| 2 | What does `ZipOutputStream` write for 1980-01-01? | Five archives written with different `ZipEntry` calls, read back with Python's `zipfile`. | `setTimeLocal(1980-01-01T00:00)` and `setLastModifiedTime` add extra field `5554 0500 01…` to every entry; `setTime(315532800000L)` under `TZ=UTC` adds none; deflated entries always carry flag `0x808` and a data descriptor. |
| 3 | Can the JDK's StAX reader support a byte-preserving rewrite? | A small document parsed with `SUPPORT_DTD=false`, offsets printed per event. | `getCharacterOffset()` is the end of the event's markup; attributes have no positions; `&#10;` in an attribute arrives as a newline; a start and end of `<e/>` report the same offset. A document with an internal entity is rejected. Error messages quote element names from the input. |
| 4 | Are the legacy charsets present, and are the decoders strict? | `Charset.isSupported` for ten names; strict decodes of windows-1252 samples. | All present (windows-1252, Shift_JIS, windows-31j, GB18030, EUC-KR, Big5, ISO-8859-15, windows-1251). Byte 0x81 is unmappable in windows-1252. "Müller Résumé naïve façade" in windows-1252 is rejected by strict Shift_JIS, windows-31j and UTF-8. Shift_JIS encodes 6,356 of the 20,992 CJK Unified Ideographs. |
| 5 | Can `javax.imageio` write placeholders with exact header facts and nothing else? | PNGs of 13 depth and colour combinations, one interlaced, one with `pHYs`; grey and colour JPEGs, one with density 300. Read back with the gate's `png_info` and `jpeg_info`. | Every PNG has the requested depth, colour type and interlace and only `IHDR`, `PLTE` where a palette, `pHYs` where set, `IDAT`, `IEND`; `pHYs` came back as `(3780, 3780, 1)`. JPEG: one or three components, 8 bit, JFIF density as set, no Adobe segment; two writes identical. Writers available: BMP, GIF, JPEG, PNG, TIFF, WBMP. |
| 6 | Does the gate accept the places where this plan departs from the golden? | The golden of eight fixtures was modified and passed to `gate.evaluate.evaluate` and `gate.render.opens`: `customXml/*` removed with relationships and content types updated (`docx/D15`, `xlsx/X20`, `xlsx/X23`); VBA removed (`docx/D22`, `xlsx/X22`); printer settings zeroed in place (`xlsx/X24`); `core.xml` and `app.xml` replaced by minimal regenerated parts, sheet titles dropped (all eight, including `docx/D13`, `xlsx/X09`). | No findings on any of the eight. LibreOffice opened the six with removed or zeroed parts. |
| 7 | Do the detection steps of 3f classify the text fixtures correctly? | For every file under `fixtures/t1/txt` and the three `html/H15` files: strict UTF-8 and strict Shift_JIS decodes, NUL positions, bytes in valid UTF-8 sequences, windows-1252 letters touching a letter. | `T02-utf16le-nobom` decodes as strict UTF-8 (86 of 188 bytes are NUL at odd offsets). `T03-shift-jis`: UTF-8 no, Shift_JIS yes, 2 of 29 high bytes in valid UTF-8 sequences. `T03-windows-1252`: both no, 8 letters inside words. `T04-invalid-utf8`: both no, 0 inside words, 0 valid sequences. Every other file is strict UTF-8 or has a BOM. |
