package docsan.log;

/**
 * Every event the tool can log. A line on stderr is {@code docsan: E<id> [numbers...]}; the names below
 * are for readers of the source and are never printed, so stderr carries no word that could also occur
 * in an input (L-08). Numbers are indexes and counts, never content.
 */
public enum LogCode {
    /** Printed by {@code bin/sanitize} itself when the jar is missing (exit 70, no report). */
    NOT_BUILT(1),

    // 2xx: misuse, exit 2. The number, where there is one, is the argument's position in argv.
    USAGE_UNKNOWN_OPTION(201),
    USAGE_MISSING_VALUE(202),
    USAGE_DUPLICATE_OPTION(203),
    USAGE_BAD_VALUE(204),
    /** Number: ordinal of the missing option in {@code Args.Opt}. */
    USAGE_MISSING_REQUIRED(205),
    USAGE_POSITIONAL(206),
    USAGE_INPUT_NOT_REGULAR(207),
    USAGE_INPUT_NOT_READABLE(208),
    USAGE_OUTPUT_DIR_NOT_DIRECTORY(209),
    USAGE_OUTPUT_DIR_NOT_WRITABLE(210),
    USAGE_OUTPUT_EXISTS(211),
    USAGE_REPORT_PARENT_MISSING(212),
    USAGE_REPORT_INSIDE_OUTPUT_DIR(213),
    USAGE_REPORT_NOT_FILE(214),
    USAGE_REPORT_COLLIDES(215),
    USAGE_SEED_FILE(216),
    USAGE_LIST_FILE(217),
    USAGE_TMPDIR(218),
    USAGE_TMPDIR_FILESTORE(219),
    USAGE_TMPDIR_INSIDE_OUTPUT_DIR(220),
    /** The usage report was not written because no safe report path was given. */
    USAGE_REPORT_SKIPPED(221),

    // 3xx: unsupported type, exit 3 (detection, PLAN.md 2.4).
    /** Content of no known kind (binary, or a top-level member type such as XML). */
    TYPE_UNKNOWN_CONTENT(301),
    /** OLE compound file without an encrypted package: .doc, .xls, .ppt, .msg. */
    TYPE_LEGACY_OLE(302),
    TYPE_PDF(303),
    TYPE_RTF(304),
    /** MIME multipart (MHTML, a saved web archive or mail). */
    TYPE_MIME(305),
    TYPE_ODF(306),
    /** An image as the whole input. */
    TYPE_IMAGE(307),
    /** An OPC package whose main part has a content type outside the nine supported ones (D13 item 3). */
    TYPE_OPC_MAIN_UNSUPPORTED(308),
    /** An OPC package with no office-document relationship (XPS and other package formats). */
    TYPE_OPC_NO_MAIN(309),
    /** A zip member stored with a method other than stored or deflate (D13 item 4). */
    TYPE_ZIP_METHOD(310),
    /** Extension and content disagree under {@code --strictness strict} (CONTRACT 1.2). */
    TYPE_EXTENSION_MISMATCH(311),
    /** The input's extension cannot be written as the report's relative path (gate-issues/006 item 3). */
    TYPE_EXTENSION_UNEXPRESSIBLE(312),
    /**
     * A UTF-8 text whose undecodable bytes form words of another encoding (PLAN.md 3f, risk R4): keeping them would
     * copy the words, changing them would break F10. Number: the item index.
     */
    TYPE_TEXT_HIDDEN_LEGACY_WORDS(313),
    /**
     * An XML part in an encoding other than UTF-8 or UTF-16: another declared encoding, or UTF-32 or EBCDIC bytes
     * (PLAN.md D10, M3-1). OOXML parts are UTF-8 or UTF-16 (ECMA-376 Part 2, 8.1.4).
     */
    XML_ENCODING_UNSUPPORTED(314),
    /** An XML part whose declaration names a version other than 1.0 (XML 1.1 has other characters and line ends). */
    XML_VERSION_UNSUPPORTED(315),
    /**
     * An HTML document whose encodings disagree (M6-1, PLAN.md 3f): its byte-order mark names one encoding and a
     * {@code charset} declaration or the XML declaration names another, so any reading could hide text in bytes that
     * are read in the other (D13 reading of CONTRACT 1.2: no salvage).
     */
    TYPE_HTML_ENCODING_CONFLICT(316),

    // 4xx: encrypted or protected, exit 4.
    /** OLE compound file holding an encrypted OOXML package. */
    ENCRYPTED_OLE(401),
    /** A zip member with the encryption flag or an AES extra field. Number: central-directory index. */
    ENCRYPTED_MEMBER(402),

    // 5xx: corrupt input, exit 5.
    /** Zero bytes, and the extension is not .txt or absent. */
    CORRUPT_EMPTY(501),
    /** No end-of-central-directory record. */
    ZIP_NO_END_RECORD(502),
    /** The central directory, or a member's data, lies outside the file. */
    ZIP_BOUNDS(503),
    /** A central-directory entry is malformed. Number: index. */
    ZIP_DIRECTORY_ENTRY(504),
    /** A local header is missing or disagrees with its directory entry. Number: index. */
    ZIP_LOCAL_HEADER(505),
    /** A member's data does not inflate, or its size or CRC disagrees. Number: index. */
    ZIP_MEMBER_DATA(506),
    /** A package part is not well-formed XML. Number: central-directory index. */
    OPC_XML(507),
    /** A package part has a document type declaration (refused, never processed). Number: index. */
    OPC_DOCTYPE(508),
    /** The main part has no content type. */
    OPC_MAIN_UNTYPED(509),
    /** More than one office-document relationship at the package root. */
    OPC_MAIN_AMBIGUOUS(510),
    /** A package part the root relationships need is missing or is not where they say. */
    OPC_PART_MISSING(511),
    /** An XML part is not well-formed (XML 1.0 and Namespaces in XML), found by the lossless scanner (M3-1). */
    XML_MALFORMED(512),
    /** An XML part has a document type declaration: refused, never processed (CONTRACT O7). */
    XML_DOCTYPE(513),
    /** An XML part's bytes do not decode in its encoding, or hold a character XML 1.0 does not allow. */
    XML_BAD_BYTES(514),
    /** An XML part's byte-order mark or first bytes disagree with the encoding its declaration names. */
    XML_ENCODING_MISMATCH(515),
    /** The StAX oracle rejects an XML part the lossless scanner accepted (D10). */
    XML_ORACLE_REJECTS(516),
    /** The StAX oracle and the lossless scanner count the elements, attributes or declarations differently (D10). */
    XML_ORACLE_DISAGREES(517),
    /** A package (an Office file) without {@code [Content_Types].xml} (ECMA-376 Part 2, 10.1.2). */
    OPC_NO_CONTENT_TYPES(518),
    /**
     * {@code [Content_Types].xml} breaks the package rules: another root, a {@code Default} or {@code Override}
     * without its attributes, an extension or part name given twice, a part name that is not absolute.
     */
    OPC_CONTENT_TYPES_INVALID(519),
    /** A part whose name no {@code Override} and whose extension no {@code Default} types. Number: index. */
    OPC_PART_UNTYPED(520),
    /**
     * A member name that is no part name (ECMA-376 Part 2, 6.2.2): an empty segment, a segment ending with a dot, or a
     * part name that is also the folder of another part. Number: index.
     */
    OPC_PART_NAME_INVALID(521),
    /**
     * A relationships part that breaks the package rules: another root or content type, a relationship without
     * {@code Id}, {@code Type} or {@code Target}, an {@code Id} given twice, a {@code TargetMode} other than
     * {@code Internal} or {@code External}. Number: index.
     */
    OPC_RELATIONSHIPS_INVALID(522),
    /** A relationships part whose source part does not exist, or is itself a relationships part. Number: index. */
    OPC_RELATIONSHIPS_ORPHAN(523),
    /** A package without its package relationships part {@code _rels/.rels}. */
    OPC_NO_ROOT_RELATIONSHIPS(524),
    /**
     * An image whose header or structure cannot be read (M3-4, PLAN.md 3g): truncated, inconsistent, or a size of
     * zero. Numbers: the format ({@code docsan.image.ImageFormat} ordinal), and where the probe stopped.
     */
    IMAGE_CORRUPT(525),
    /**
     * A worksheet cell of type shared string whose value names no string of the workbook's shared-strings part: not
     * a non-negative integer below their count (M4-1, review M4-1-a finding 3; CONTRACT 1.2: corrupt, no salvage).
     * Number: the part's index in its package.
     */
    SML_SHARED_STRING_INDEX(526),
    /**
     * A {@code data:} URL whose content cannot be decoded (M6-4, PLAN.md 3h; CONTRACT 1.2: corrupt, no salvage, never
     * copied). Number: 1 no comma after the media type, 2 a {@code %} not followed by two hexadecimal digits, 3 base64
     * that is not valid (a character outside the alphabet, both alphabets, padding inside or a length of 4n+1), 4 bytes
     * that are not valid in the payload's charset, 5 a character that is not a scalar value (a lone surrogate).
     */
    DATA_URI_INVALID(527),

    // 6xx: policy violations, exit 6.
    /**
     * Content of a type no handler claims (C2, default-deny, PLAN.md 2.7). For a package part (PLAN.md 2.6), number:
     * the part's index in its package.
     */
    POLICY_UNCLAIMED(601),
    /**
     * An archive member name that is absolute, has a {@code ..} segment, a backslash, a drive letter, a NUL or no
     * characters (CONTRACT 1.3, PLAN.md 2.5). Number: central-directory index.
     */
    ZIP_UNSAFE_NAME(602),
    /** Two member names equal after NFC and case folding (duplicate or case collision). Number: the later index. */
    ZIP_DUPLICATE_NAME(603),
    /** A member whose external attributes make it a symbolic link or another non-regular file. Number: index. */
    ZIP_LINK(604),
    /**
     * An archive member no handler can take, under {@code --unknown-members fail} (CONTRACT 1.3, D14). Number:
     * the member's central-directory index in its archive.
     */
    UNKNOWN_MEMBER(605),
    /**
     * A relationship whose type is no relationship type of the package specifications (PLAN.md 3i): its URI is
     * neither listed in {@code docsan/opc/part-names.rules} nor under a base the specifications own. Number: the
     * index of its relationships part.
     */
    OPC_RELATIONSHIP_TYPE_UNKNOWN(606),
    /**
     * An embedded package part whose bytes are no Office package this tool sanitizes (C7: sanitized recursively or
     * the run fails).
     */
    OPC_EMBEDDED_UNSUPPORTED(607),
    /**
     * A part whose content type is not in {@code docsan/opc/content-types.rules} exactly (no parameters, review
     * M3-2-a): a content type is written to the output as it is, so only listed ones are. Number: index.
     */
    OPC_CONTENT_TYPE_UNKNOWN(609),
    /**
     * Markup with no rule inside a claimed part, under {@code --strictness strict} (D6): a known element or attribute
     * name where no rule expects it, a text node where none expects text, or a markup-compatibility list entry with
     * an undeclared prefix or an unknown name. Numbers: the part's index, what it is (1 element, 2 attribute, 3 text,
     * 6 list entry; in HTML 7 markup inside a body a browser reads as text or raw text, 8 a tag whose effect on foreign
     * content depends on the part of the HTML tree the tool does not track, review M6-3-a F1).
     */
    MARKUP_NO_RULE(610),
    /**
     * A name that cannot be kept and cannot be changed (D6, M3-3, review M3-3-a): an element or attribute name the
     * rule tables do not know (in any namespace), a processing instruction whose target has no rule, or a namespace
     * prefix that is neither conventional nor a machine form ({@code docsan.rules.Prefixes}). Names are never
     * rewritten (F4), so such a name could carry content into the output: refused in every strictness. Numbers: the
     * part's index, what it is (1 element, 2 attribute, 4 instruction, 5 prefix, 7 a namespace declaration that mixes
     * strict and transitional markup in one part, H-3c).
     */
    MARKUP_FOREIGN_NAME(611),
    /**
     * An image the tool cannot make a placeholder for (M3-4, PLAN.md 3g): a format it does not know (number 8), or a
     * variant it cannot write (a four-component or 12-bit JPEG, a TIFF in CMYK). Numbers: the format
     * ({@code docsan.image.ImageFormat} ordinal), and which variant.
     */
    IMAGE_UNSUPPORTED(612),
    /** A document-properties part whose root is not the one its schema defines (M3-4). Number: the part's index. */
    PROPERTIES_UNKNOWN_ROOT(613),
    /**
     * An embedded font (M3-7, D4, gate-issues/004): a part of a font content type, or any part a font relationship
     * points at. A font file cannot be scrambled (its name table holds family, vendor and copyright strings) and is
     * not on CONTRACT 1.8's removable list, so the document is refused. Number: the part's index in its package.
     */
    EMBEDDED_FONT(614),
    /**
     * Embedded audio or video (M5-3, D4, gate-issues/004): a part of an audio or video content type, or any part an
     * audio, video or media relationship points at. The JDK has no encoder for blank media of those formats, and
     * CONTRACT 1.8 does not let the tool remove the part (C6's "or removed" conflicts with 1.8), so the document is
     * refused. Linked media (an external relationship) is not a part and is not refused. Number: the part's index in
     * its package.
     */
    EMBEDDED_MEDIA(615),
    /**
     * A {@code data:} URL the tool cannot sanitize (M6-4, PLAN.md 3h, C7). Number: 1 a media type no handler takes,
     * 2 a media type that does not parse, 3 a charset the payload cannot be decoded in or written back in, 4 an image
     * whose content is not the format its type names, 5 an archive in which a member would be left out (the report
     * cannot list it), 6 a payload with bytes outside ASCII, no charset, and not UTF-8, 7 an archive type whose content
     * is no plain archive or Office package.
     */
    DATA_URI_UNSUPPORTED(616),
    /**
     * An embedded object the tool cannot write a placeholder for (H-1d, PLAN.md 2.2 "As built (H-1d)"): a part behind
     * an OLE object, embedded-package or image relationship with a listed object content type whose bytes are neither
     * an OLE compound file nor a PDF (number 1), or whose bytes are not of the kind its content type names (number 2).
     */
    EMBEDDED_OBJECT_UNSUPPORTED(617),
    /**
     * Added in H-2 (review H-2 finding 3), under {@code --strictness strict}: a protection element's password verifier
     * names a hash algorithm this tool does not compute (MD2, MD4, RIPEMD, WHIRLPOOL, an unlisted name or id, a custom
     * CryptoAPI algorithm), so it could only be regenerated as random bytes, which no known password opens
     * ({@code docsan.rules.Protection}). Warning-class (D6): under {@code standard} the run goes on with the warning
     * {@code UNKNOWN_HASH_TYPE}. Numbers: the part's index.
     */
    PROTECTION_HASH_UNKNOWN(618),

    // 7xx: self-leak check, exit 7 (PLAN.md 2.8).
    /**
     * Original tokens or deny-list entries survive in the output, or the scramble engine could not avoid one.
     * Numbers: surviving tokens found, outputs the engine counted as exhausted.
     */
    SELF_LEAK_SURVIVORS(701),

    // 8xx: resource limits, exit 8.
    LIMIT_MEMBERS(801),
    LIMIT_TOTAL_BYTES(802),
    /** Number: central-directory index. */
    LIMIT_RATIO(803),
    /**
     * The layer walker's own bound (PLAN.md 3a): decoded layers of one part exceed what it will hold or count.
     * Numbers: the part index, the layers walked.
     */
    LIMIT_LAYERS(804),
    /** A plain text above {@code TxtHandler.MAX_BYTES}, the size it is handled in one piece (review M1-5-a). */
    LIMIT_TEXT_SIZE(805),
    /** The run ran out of memory (the launcher's heap); never a defect report (review M1-5-a). */
    LIMIT_MEMORY(806),
    /** Pass 1's set of distinct input tokens outgrew its bound (review M1-5-a2): exit 8 within seconds, not a thrash. */
    LIMIT_TOKENS(807),
    /** A container deeper than {@code --max-nesting} (D2: the input is depth 0). Number: the depth reached. */
    LIMIT_NESTING(808),
    /** {@code --timeout} passed (D13 item 2). */
    LIMIT_TIMEOUT(809),
    /** Two members' data overlap, or a member's data runs into the next header (PLAN.md 2.5). Number: index. */
    LIMIT_OVERLAP(810),
    /**
     * A member larger than the layer walker reads in one piece ({@code LayerWalker.MAX_MEMBER_BYTES}). Number:
     * index.
     */
    LIMIT_MEMBER_SIZE(811),
    /**
     * An output archive would need zip64, which the writer does not produce (PLAN.md 3j): a member or an offset of
     * 4 GiB or more, more than 65535 members, a name over 65535 bytes. Number: members written so far.
     */
    LIMIT_OUTPUT_ARCHIVE(812),
    /** An XML part nested deeper than {@code XmlScanner.MAX_DEPTH} elements. */
    LIMIT_XML_DEPTH(813),
    /** An XML element with more than {@code XmlScanner.MAX_ATTRIBUTES} attributes, declarations included. */
    LIMIT_XML_ATTRIBUTES(814),
    /** A name in an XML part (element, attribute, target, reference) longer than {@code XmlScanner.MAX_NAME}. */
    LIMIT_XML_NAME(815),
    /** An XML part larger than {@code XmlScanner.MAX_PART_BYTES}, the size it is rewritten in one piece. */
    LIMIT_XML_PART(816),
    /**
     * One value of an XML part (a text node, an attribute value, a comment, an instruction's data, or a value a
     * visitor asks for) longer than {@code XmlScanner.MAX_VALUE_CHARS} (review M3-1-a).
     */
    LIMIT_XML_VALUE(817),
    /**
     * A package needs a relationship id or a part-name ordinal of six digits or more when renumbered (review M3-2-a:
     * such a number could equal an input token).
     */
    LIMIT_PACKAGE_NUMBERING(818),
    /**
     * An image whose placeholder would be too large to write (M3-4): more pixels, frames or bytes than
     * {@code docsan.image.Placeholders} writes. Number: the format ({@code docsan.image.ImageFormat} ordinal).
     */
    LIMIT_IMAGE_SIZE(819),

    // 10xx: omissions, exit 10 (not an error; the run delivers its output).
    /**
     * An archive member left out of the output (D14, CONTRACT 1.3). Numbers: its index in its archive, and the
     * exit code that left it out (6 for an unknown member).
     */
    MEMBER_OMITTED(1001),

    // 70xx: internal, exit 70.
    /** Number: the run step (PLAN.md 2.3) that is not built yet. */
    NOT_IMPLEMENTED(7001),
    REPORT_WRITE_FAILED(7002),
    REPORT_BUILD_FAILED(7003),
    UNCAUGHT(7004),
    IO_ERROR(7005),
    /** Step 9: no hard link could be made (a filesystem without them, say); nothing was placed or overwritten. */
    MOVE_FAILED(7006),
    /** Step 9: {@code out<ext>} appeared in the output directory during the run; it was left alone. */
    MOVE_TARGET_EXISTS(7007),
    /** The run's temporary directory could not be created. */
    TEMP_DIR_FAILED(7008),
    /**
     * The scramble engine found no output for a unit that must be injective (four or more letters, CONTRACT 1.7),
     * or for an identifier: its whole output space is taken. Number: the unit's length in code points.
     */
    SCRAMBLE_SPACE_EXHAUSTED(7009),
    /**
     * A changed character cannot be encoded in the text's encoding (a legacy charset, PLAN.md 3f): the run is
     * refused rather than writing a substitute. Number: the item index in the text, never the character (a character
     * of the input in a log line would be content; review M6-3-a F3).
     */
    TEXT_UNENCODABLE(7010),
    /** An encoded text does not decode back to the same items in its own encoding. Number: the first item index. */
    TEXT_REDECODE_MISMATCH(7011),
    /**
     * A value a visitor asked the XML rewriter to write cannot be written where it goes (a character XML 1.0 does
     * not allow, {@code ]]>} in a CDATA section, {@code --} in a comment, a carriage return in a literal section).
     */
    XML_UNWRITABLE(7012),
    /** The rewritten XML part does not parse, or parses to other counts than its input (D10's output check). */
    XML_OUTPUT_CHECK(7013),
    /**
     * A value of a rule kind that is not built yet (PLAN.md 2.2: never mapped to TEXT as a stopgap). Number: the
     * kind's ordinal in {@code docsan.rules.Kind}; for HTML (M6-1) 100 plus the ordinal of the class in
     * {@code docsan.html.AttrPolicy.Cls} (a class of a later item, or a {@code script} or {@code style} body).
     */
    RULE_KIND_NOT_BUILT(7014),
    /** The JDK's image writer failed on a placeholder, or wrote one that does not probe as asked (M3-4). */
    IMAGE_WRITE_FAILED(7015),
    /**
     * The rewritten HTML does not decode to the text that was written, or its markup is not the input's markup
     * (the output check of M6-1, the HTML counterpart of {@link #XML_OUTPUT_CHECK}). Number: which check (1 decoding,
     * 2 markup).
     */
    HTML_OUTPUT_CHECK(7016);

    private final int number;

    LogCode(int number) {
        this.number = number;
    }

    public int number() {
        return number;
    }

    /** The printed identifier, e.g. {@code E0201}. */
    public String id() {
        return String.format(java.util.Locale.ROOT, "E%04d", number);
    }
}
