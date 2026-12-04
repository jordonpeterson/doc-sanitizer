"""Hiding-place catalog (design doc section 4) and check metadata (section 5).

The catalog is the denominator of the scoreboard: every ID here is either
canaried by a T1 fixture or shown as a pipeline gap ("no fixture").
"""

HIDING_PLACES = {
    "xlsx": {
        "X01": "shared strings (referenced)",
        "X02": "unreferenced shared strings",
        "X03": "rich-text runs (split canary)",
        "X04": "phonetic runs",
        "X05": "inline strings",
        "X06": "numeric values",
        "X07": "formula string literals",
        "X08": "cached formula results",
        "X09": "sheet names (workbook, formulas, defined names, app.xml)",
        "X10": "comments, threaded comments, persons",
        "X11": "data-validation lists, prompts, error text",
        "X12": "conditional-format text",
        "X13": "headers/footers",
        "X14": "defined names",
        "X15": "table and column names",
        "X16": "autofilter/sort values",
        "X17": "pivot cache definitions and records",
        "X18": "chart caches, titles, embedded chart workbook",
        "X19": "external links, UNC paths",
        "X20": "connections, query tables, Power Query",
        "X21": "hidden and very-hidden sheets, hidden rows/columns",
        "X22": "VBA",
        "X23": "document properties, custom XML",
        "X24": "printer settings",
        "X25": "image metadata and image file names",
        "X26": "custom style names, number-format literals",
        "X27": "slicer/timeline captions",
        "X28": "hyperlink location, display text, tooltip",
    },
    "pptx": {
        "P01": "slide text",
        "P02": "layout and master placeholder text",
        "P03": "notes, notes master, handout master",
        "P04": "comments and authors (legacy and modern)",
        "P05": "chart caches and embedded workbooks",
        "P06": "SmartArt data and cached drawing",
        "P07": "alt text",
        "P08": "section names, custom shows",
        "P09": "tags",
        "P10": "media, media file names, poster frames",
        "P11": "hidden slides",
        "P12": "hyperlink and action targets",
        "P13": "embedded objects",
        "P14": "properties, thumbnail",
        "P15": "table cells, grouped shapes, AlternateContent branches",
        "P16": "embedded font names",
    },
    "docx": {
        "D01": "body text",
        "D02": "headers, footers, footnotes, endnotes",
        "D03": "comments and people",
        "D04": "text boxes (all kinds, both AlternateContent branches)",
        "D05": "tracked changes: deleted text, author, date",
        "D06": "field instructions and cached field results",
        "D07": "content-control placeholders, list items, data bindings",
        "D08": "alt text",
        "D09": "bookmark names",
        "D10": "glossary document",
        "D11": "hyperlink targets",
        "D12": "rsids",
        "D13": "properties, thumbnail",
        "D14": "embedded objects",
        "D15": "custom XML",
        "D16": "embedded fonts",
        "D17": "attached-template path",
        "D18": "hidden text, white-on-white",
        "D19": "canary split across three runs",
        "D20": "numbering literals, custom style names",
        "D21": "altChunk (embedded HTML/RTF)",
        "D22": "VBA (.docm)",
        "D23": "document variables",
        "D24": "mail-merge data-source paths",
    },
    "html": {
        "H01": "text nodes",
        "H02": "title, meta content, refresh URL",
        "H03": "alt, title, placeholder, value, aria-*, data-*, label",
        "H04": "href, src, srcset, action, formaction, poster, cite, background",
        "H05": "comments, including Office conditional comments",
        "H06": "script bodies, on* handlers, javascript: URLs",
        "H07": "JSON-LD",
        "H08": "style blocks and inline styles",
        "H09": "inline SVG text, title, desc",
        "H10": "data: URIs",
        "H11": "hidden, display:none, template, noscript",
        "H12": "form values, option, textarea",
        "H13": "Office HTML: o:p, mso-*, VML text boxes, XML islands",
        "H14": "character references",
        "H15": "declared vs actual encoding, BOM",
        "H16": "_files/ companions",
        "H17": "base href, link canonical/alternate/icon",
        "H18": "iframe srcdoc",
        "H19": "CDATA, processing instructions",
        "H20": "id, class, name values",
    },
    "txt": {
        "T01": "words, numbers, emails, URLs",
        "T02": "UTF-8 and UTF-16, with and without BOM",
        "T03": "legacy encodings",
        "T04": "invalid byte sequences, kept byte-for-byte",
        "T05": "CRLF / LF / CR / mixed, no trailing newline",
        "T06": "tabs, NBSP, zero-width characters, soft hyphen, BiDi controls",
        "T07": "RTL with combining marks, CJK, emoji sequences",
        "T08": "look-alike characters inside words",
        "T09": "embedded base64/hex blobs",
        "T10": "CSV/TSV/JSON/log-shaped text",
        "T11": "very long lines, empty and whitespace-only files",
    },
    "zip": {
        "Z01": "member names, top-level and nested",
        "Z02": "archive and member comments",
        "Z03": "extra fields",
        "Z04": "timestamps",
        "Z05": "local-header vs central-directory mismatch",
        "Z06": "duplicate and case-colliding names",
        "Z07": "unsafe paths, symlinks (exit 6)",
        "Z08": "nesting depth, bombs (exit 8)",
        "Z09": "unknown member types",
        "Z10": "password-protected member (exit 4)",
        "Z11": "Word web-page export with _files/",
        "Z12": "polyglots, prepended data",
        "Z13": "trailing data after the end of the archive",
    },
}

FORMATS = list(HIDING_PLACES)


def format_of_location(loc: str) -> str:
    for fmt, places in HIDING_PLACES.items():
        if loc in places:
            return fmt
    raise KeyError(loc)


# Severity: B blocker, M major, m minor.  IDs follow the design doc; S-09 is
# an addition (zip metadata), see docs/checks.md.
CHECKS = {
    "K-01": ("B", "exit code, output existence and report agree"),
    "K-02": ("B", "report validates against contract/report.schema.json"),
    "K-03": ("B", "report matches what the gate recomputes"),
    "K-04": ("B", "sandbox audit: input untouched, no stray writes"),
    "K-05": ("B", "expected exit code, within the time budget"),
    "V-02": ("M", "LibreOffice opens the output and converts it to PDF"),
    "V-03": ("M", "independent reader loads the output; references resolve"),
    "V-05": ("B", "encoding, BOM and line endings identical"),
    "L-01": ("B", "no original token survives in any decoded layer"),
    "L-02": ("B", "canary search on raw bytes and inflated members"),
    "L-03": ("B", "canary search after recursive decoding"),
    "L-04": ("B", "no unaccounted or new package members"),
    "L-05": ("B", "no external references, foreign URLs or UNC paths"),
    "L-07": ("B", "member and internal names carry no original token"),
    "L-08": ("B", "report and logs carry no original token"),
    "L-09": ("B", "mapping is not a per-character substitution"),
    "S-01": ("B", "part list unchanged apart from permitted removals"),
    "S-02": ("B", "structural counts per part unchanged"),
    "S-04": ("M", "each text node keeps length, category and script"),
    "S-08": ("M", "image placeholders match the originals' specs"),
    "S-09": ("B", "zip comments and extra fields removed, timestamps constant"),
    "D-01": ("B", "same seed twice gives byte-identical output and report"),
    "D-02": ("M", "no seed twice gives different mappings"),
    "D-03": ("B", "identical sources map identically across parts"),
    "D-04": ("M", "distinct sources stay distinct"),
}

BLOCKING = {"B", "M"}


def severity(check: str) -> str:
    return CHECKS[check][0]
