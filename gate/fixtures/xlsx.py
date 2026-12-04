"""T1 xlsx fixtures (hiding places X01-X28, except X18 charts and X27 slicers)."""
from __future__ import annotations

import base64
import struct

from .binfmt import png_bytes, zip_bytes
from .ooxml import REL, XML, Package, add_docprops, ext_target, vba_blob, x
from .spec import Spec

S_NS = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
SR_NS = S_NS + ' xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"'
CT = "application/vnd.openxmlformats-officedocument.spreadsheetml."
SHEET_SLOTS = ["sheetPr", "cols", "sheetData", "autoFilter", "sortState", "conditionalFormatting", "dataValidations",
               "hyperlinks", "pageMargins", "pageSetup", "headerFooter", "drawing", "legacyDrawing", "tableParts"]
COLS = "ABCDEFGH"


class Sheet:
    def __init__(self, name: str, state: str | None = None):
        self.name = name
        self.state = state
        self.rows: dict[int, dict[str, str]] = {}
        self.row_attrs: dict[int, str] = {}
        self.slots: dict[str, str] = {}
        self.part = ""
        self._row = 0

    def next_row(self) -> int:
        self._row += 1
        return self._row

    def put(self, ref_col: str, row: int, cell_xml: str):
        self.rows.setdefault(row, {})[ref_col] = cell_xml

    def xml(self) -> str:
        rows = []
        for n in sorted(self.rows):
            cells = "".join(self.rows[n][c] for c in sorted(self.rows[n]))
            rows.append(f'<row r="{n}"{self.row_attrs.get(n, "")}>{cells}</row>')
        slots = dict(self.slots)
        slots["sheetData"] = f"<sheetData>{''.join(rows)}</sheetData>"
        slots.setdefault("pageMargins", '<pageMargins left="0.7" right="0.7" top="0.75" bottom="0.75" header="0.3" footer="0.3"/>')
        return XML + f"<worksheet {SR_NS}>" + "".join(slots.get(k, "") for k in SHEET_SLOTS) + "</worksheet>"


class Xlsx:
    def __init__(self, b, macro: bool = False):
        self.b = b
        self.macro = macro
        self.pkg = Package()
        self.wb = "xl/workbook.xml"
        self.sheets: list[Sheet] = []
        self.sst: list[str] = []          # <si> bodies
        self._sst_index: dict[str, int] = {}
        self.defined: list[str] = []
        self.wb_extra: dict[str, str] = {}
        self.num_fmts: list[str] = []
        self.cell_styles: list[str] = []
        self.dxfs: list[str] = []
        self.props_loc: str | None = None
        self.sheet("Sheet1")

    # -- building blocks -------------------------------------------------
    def sheet(self, name: str, state: str | None = None) -> Sheet:
        sh = Sheet(name, state)
        sh.part = f"xl/worksheets/sheet{len(self.sheets) + 1}.xml"
        self.sheets.append(sh)
        return sh

    @property
    def s1(self) -> Sheet:
        return self.sheets[0]

    def si(self, body: str) -> int:
        self.sst.append(body)
        return len(self.sst) - 1

    def shared(self, text: str) -> int:
        if text not in self._sst_index:
            self._sst_index[text] = self.si(f'<t xml:space="preserve">{x(text)}</t>')
        return self._sst_index[text]

    def text(self, sh: Sheet, col: str, row: int, text: str):
        sh.put(col, row, f'<c r="{col}{row}" t="s"><v>{self.shared(text)}</v></c>')

    def num(self, sh: Sheet, col: str, row: int, value: str, style: int = 0):
        s = f' s="{style}"' if style else ""
        sh.put(col, row, f'<c r="{col}{row}"{s}><v>{value}</v></c>')

    def formula(self, sh: Sheet, col: str, row: int, f: str, cached: str, t: str = "str"):
        sh.put(col, row, f'<c r="{col}{row}" t="{t}"><f>{x(f)}</f><v>{x(cached)}</v></c>')

    def sheet_part(self, sh: Sheet, name: str, data, ctype: str | None, rtype: str, default_ext=None) -> str:
        self.pkg.add(name, data, ctype, default_ext)
        return self.pkg.rel(sh.part, rtype, name)

    # -- assembly ----------------------------------------------------------
    def build(self, stored: bool = False) -> bytes:
        pkg, b = self.pkg, self.b
        feature_parts = dict(pkg.parts)
        pkg.parts.clear()
        main_ct = "application/vnd.ms-excel.sheet.macroEnabled.main+xml" if self.macro else CT + "sheet.main+xml"
        pkg.add(self.wb, "", main_ct)           # placeholder keeps the main part first
        pkg.rel("", REL + "officeDocument", self.wb)
        sheets_xml = []
        for i, sh in enumerate(self.sheets, 1):
            pkg.add(sh.part, sh.xml(), CT + "worksheet+xml")
            rid = pkg.rel(self.wb, REL + "worksheet", sh.part)
            state = f' state="{sh.state}"' if sh.state else ""
            sheets_xml.append(f'<sheet name="{x(sh.name)}" sheetId="{i}"{state} r:id="{rid}"/>')
        styles = (XML + f"<styleSheet {S_NS}>"
                  + (f'<numFmts count="{len(self.num_fmts)}">{"".join(self.num_fmts)}</numFmts>' if self.num_fmts else "")
                  + '<fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>'
                  '<fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills>'
                  '<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>'
                  '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
                  '<cellXfs count="3"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>'
                  '<xf numFmtId="14" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>'
                  '<xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs>'
                  f'<cellStyles count="{1 + len(self.cell_styles)}"><cellStyle name="Normal" xfId="0" builtinId="0"/>'
                  f'{"".join(self.cell_styles)}</cellStyles>'
                  + (f'<dxfs count="{len(self.dxfs)}">{"".join(self.dxfs)}</dxfs>' if self.dxfs else "")
                  + "</styleSheet>")
        pkg.add("xl/styles.xml", styles, CT + "styles+xml")
        pkg.rel(self.wb, REL + "styles", "xl/styles.xml")
        sst = (XML + f'<sst {S_NS} count="{len(self.sst)}" uniqueCount="{len(self.sst)}">'
               + "".join(f"<si>{body}</si>" for body in self.sst) + "</sst>")
        pkg.add("xl/sharedStrings.xml", sst, CT + "sharedStrings+xml")
        pkg.rel(self.wb, REL + "sharedStrings", "xl/sharedStrings.xml")
        pkg.parts.update(feature_parts)
        workbook = (XML + f"<workbook {SR_NS}><sheets>{''.join(sheets_xml)}</sheets>"
                    + self.wb_extra.get("externalReferences", "")
                    + (f"<definedNames>{''.join(self.defined)}</definedNames>" if self.defined else "")
                    + self.wb_extra.get("pivotCaches", "") + "</workbook>")
        pkg.parts[self.wb] = workbook.encode("utf-8")
        titles = "".join(f"<vt:lpstr>{x(sh.name)}</vt:lpstr>" for sh in self.sheets)
        add_docprops(pkg, b, "Microsoft Excel", self.props_loc,
                     extra_app=f'<TitlesOfParts><vt:vector size="{len(self.sheets)}" baseType="lpstr">{titles}</vt:vector></TitlesOfParts>')
        return pkg.build(stored=stored)


# --- features -------------------------------------------------------------

def base_rows(w: Xlsx):
    b, sh = w.b, w.s1
    row = sh.next_row()
    w.text(sh, "A", row, b.words(2))
    w.text(sh, "B", row, b.words(1))
    row = sh.next_row()
    w.text(sh, "A", row, b.words(3))
    w.num(sh, "B", row, b.literal("1250"))


def x01(w):
    b, sh = w.b, w.s1
    c = b.canary("X01", "shared-string")
    row = sh.next_row()
    w.text(sh, "A", row, c)
    w.text(sh, "B", row, c)                       # same string referenced twice
    w.text(sh, "C", row, b.canary("X01", "shared-string-2") + " " + b.words(2))


def x02(w):
    b = w.b
    w.si(f"<t>{x(b.canary('X02', 'unreferenced'))}</t>")
    w.si(f"<t>{x(b.canary('X02', 'unreferenced-2'))} {x(b.words(1))}</t>")


def x03(w):
    b, sh = w.b, w.s1
    c1, c2, c3 = b.pieces("X03", "rich-text-split", 4, 8)
    idx = w.si(f"<r><t>{c1}</t></r><r><rPr><b/><sz val=\"11\"/></rPr><t>{c2}</t></r><r><t>{c3}</t></r>")
    row = sh.next_row()
    sh.put("A", row, f'<c r="A{row}" t="s"><v>{idx}</v></c>')


def x04(w):
    b, sh = w.b, w.s1
    idx = w.si(f"<t>{b.script('X04', 'base-text', 'han', 4)}</t><rPh sb=\"0\" eb=\"4\"><t>{b.script('X04', 'phonetic', 'katakana', 6)}</t></rPh>"
               '<phoneticPr fontId="0"/>')
    row = sh.next_row()
    sh.put("A", row, f'<c r="A{row}" t="s"><v>{idx}</v></c>')


def x05(w):
    b, sh = w.b, w.s1
    row = sh.next_row()
    sh.put("A", row, f'<c r="A{row}" t="inlineStr"><is><t>{x(b.canary("X05", "inline"))}</t></is></c>')
    c1, c2 = b.pieces("X05", "inline-rich-split", 6)
    sh.put("B", row, f'<c r="B{row}" t="inlineStr"><is><r><t>{c1}</t></r><r><rPr><i/></rPr><t>{c2}</t></r></is></c>')


def x06(w):
    b, sh = w.b, w.s1
    row = sh.next_row()
    w.num(sh, "A", row, b.number("X06", "integer"))
    w.num(sh, "B", row, b.number("X06", "decimal") + "." + b.literal("25"))
    w.num(sh, "C", row, "-" + b.number("X06", "negative"))
    w.num(sh, "D", row, b.fixed("X06", "date-serial", "48047.56742"), style=1)


def x07(w):
    b, sh = w.b, w.s1
    c = b.canary("X07", "formula-literal")
    row = sh.next_row()
    w.formula(sh, "A", row, f'IF(B1>0,"{c}","{b.words(1)}")', b.words(1))
    w.formula(sh, "B", row, f'COUNTIF(A1:A9,"{b.canary("X07", "criteria-literal")}")', "0", t="n")


def x08(w):
    b, sh = w.b, w.s1
    row = sh.next_row()
    w.formula(sh, "A", row, "A1&B1", b.canary("X08", "cached-string"))
    sh.put("B", row, f'<c r="B{row}"><f>SUM(B1:B2)</f><v>{b.number("X08", "cached-number")}</v></c>')


def x09(w):
    b, sh = w.b, w.s1
    name = b.canary("X09", "sheet-name")
    other = w.sheet(name)
    w.text(other, "A", 1, b.words(2))
    row = sh.next_row()
    w.formula(sh, "A", row, f"'{name}'!A1", b.words(1))
    w.formula(sh, "B", row, f"COUNTA('{name}'!A1:A5)", "1", t="n")
    w.defined.append(f"<definedName name=\"ZQSheetRef\">'{x(name)}'!$A$1</definedName>")


def x10(w):
    b, sh = w.b, w.s1
    comments = (XML + f"<comments {S_NS}><authors><author>{x(b.canary('X10', 'comment-author'))}</author></authors>"
                f'<commentList><comment ref="A1" authorId="0"><text><r><t>{x(b.canary("X10", "comment-text"))}</t></r></text>'
                "</comment></commentList></comments>")
    w.sheet_part(sh, "xl/comments1.xml", comments, CT + "comments+xml", REL + "comments")
    vml = ('<xml xmlns:v="urn:schemas-microsoft-com:vml" xmlns:o="urn:schemas-microsoft-com:office:office" '
           'xmlns:x="urn:schemas-microsoft-com:office:excel"><o:shapelayout v:ext="edit"><o:idmap v:ext="edit" data="1"/>'
           '</o:shapelayout><v:shapetype id="_x0000_t202" coordsize="21600,21600" o:spt="202" path="m,l,21600r21600,l21600,xe">'
           '<v:stroke joinstyle="miter"/><v:path gradientshapeok="t" o:connecttype="rect"/></v:shapetype>'
           '<v:shape id="_x0000_s1025" type="#_x0000_t202" style="position:absolute;margin-left:60pt;margin-top:2pt;'
           'width:108pt;height:60pt;z-index:1;visibility:hidden" fillcolor="#ffffe1" o:insetmode="auto">'
           '<v:fill color2="#ffffe1"/><v:shadow on="t" color="black" obscured="t"/><v:path o:connecttype="none"/>'
           '<v:textbox style="mso-direction-alt:auto"><div style="text-align:left"></div></v:textbox>'
           '<x:ClientData ObjectType="Note"><x:MoveWithCells/><x:SizeWithCells/><x:Anchor>1, 15, 0, 2, 3, 15, 3, 16</x:Anchor>'
           "<x:AutoFill>False</x:AutoFill><x:Row>0</x:Row><x:Column>0</x:Column></x:ClientData></v:shape></xml>")
    rid = w.sheet_part(sh, "xl/drawings/vmlDrawing1.vml", vml, None, REL + "vmlDrawing",
                       default_ext=("vml", "application/vnd.openxmlformats-officedocument.vmlDrawing"))
    sh.slots["legacyDrawing"] = f'<legacyDrawing r:id="{rid}"/>'
    pid = b.fixed("X10", "person-guid", "{7A51C0DE-0A10-4BEE-9F2A-C0FFEE51A10A}")
    tc_ns = 'xmlns="http://schemas.microsoft.com/office/spreadsheetml/2018/threadedcomments"'
    threaded = (XML + f'<ThreadedComments {tc_ns}><threadedComment ref="A1" dT="{b.stamp("X10", "thread-date")}" '
                f'personId="{pid}" id="{{00000000-0000-0000-0000-0000000000A1}}"><text>{x(b.canary("X10", "threaded-text"))}</text>'
                "</threadedComment></ThreadedComments>")
    w.sheet_part(sh, "xl/threadedComments/threadedComment1.xml", threaded, "application/vnd.ms-excel.threadedcomments+xml",
                 "http://schemas.microsoft.com/office/2017/10/relationships/threadedComment")
    persons = (XML + f'<personList {tc_ns}><person displayName="{x(b.canary("X10", "person-name"))}" id="{pid}" '
               f'userId="{x(b.canary("X10", "person-user"))}@{b.host("X10", "person-host")}" providerId="AD"/></personList>')
    w.pkg.add("xl/persons/person.xml", persons, "application/vnd.ms-excel.person+xml")
    w.pkg.rel(w.wb, "http://schemas.microsoft.com/office/2017/10/relationships/person", "xl/persons/person.xml")


def x11(w):
    b, sh = w.b, w.s1
    items = f"{b.canary('X11', 'list-item-1')},{b.canary('X11', 'list-item-2')},{b.words(1)}"
    sh.slots["dataValidations"] = (
        '<dataValidations count="1"><dataValidation type="list" allowBlank="1" showInputMessage="1" showErrorMessage="1" '
        f'sqref="E2" promptTitle="{x(b.canary("X11", "prompt-title"))}" prompt="{x(b.canary("X11", "prompt"))}" '
        f'errorTitle="{x(b.canary("X11", "error-title"))}" error="{x(b.canary("X11", "error"))}">'
        f"<formula1>\"{x(items)}\"</formula1></dataValidation></dataValidations>")


def x12(w):
    b, sh = w.b, w.s1
    c = b.canary("X12", "contains-text")
    w.dxfs.append('<dxf><font><b/></font></dxf>')
    sh.slots["conditionalFormatting"] = (
        f'<conditionalFormatting sqref="A1:A9"><cfRule type="containsText" dxfId="0" priority="1" operator="containsText" text="{c}">'
        f'<formula>NOT(ISERROR(SEARCH("{c}",A1)))</formula></cfRule></conditionalFormatting>')


def x13(w):
    b, sh = w.b, w.s1
    sh.slots["headerFooter"] = (f"<headerFooter><oddHeader>&amp;L{x(b.canary('X13', 'header-left'))}&amp;C&amp;P / &amp;N"
                                f"&amp;R{x(b.canary('X13', 'header-right'))}</oddHeader>"
                                f"<oddFooter>&amp;L&amp;F&amp;C{x(b.canary('X13', 'footer-center'))}</oddFooter></headerFooter>")


def x14(w):
    b, sh = w.b, w.s1
    name = b.canary("X14", "defined-name")
    w.defined.append(f'<definedName name="{name}" comment="{x(b.canary("X14", "name-comment"))}">Sheet1!$A$1:$B$2</definedName>')
    w.defined.append(f'<definedName name="{b.canary("X14", "hidden-name")}" hidden="1">Sheet1!$B$2</definedName>')
    row = sh.next_row()
    w.formula(sh, "A", row, f"COUNTA({name})", "4", t="n")


def x15(w):
    b = w.b
    sh = w.sheet("Sheet" + str(len(w.sheets) + 1))
    tname, c1, c2 = b.canary("X15", "table-name"), b.canary("X15", "column-1"), b.canary("X15", "column-2")
    w.text(sh, "A", 1, c1)
    w.text(sh, "B", 1, c2)
    w.text(sh, "A", 2, b.words(1))
    w.num(sh, "B", 2, b.literal("42"))
    w.text(sh, "A", 3, b.words(1))
    w.num(sh, "B", 3, b.literal("17"))
    w.formula(sh, "D", 1, f"SUM({tname}[{c2}])", "59", t="n")
    table = (XML + f'<table {S_NS} id="1" name="{tname}" displayName="{tname}" ref="A1:B3" totalsRowShown="0">'
             f'<autoFilter ref="A1:B3"/><tableColumns count="2"><tableColumn id="1" name="{c1}"/><tableColumn id="2" name="{c2}"/>'
             '</tableColumns><tableStyleInfo name="TableStyleMedium2" showFirstColumn="0" showLastColumn="0" showRowStripes="1" '
             'showColumnStripes="0"/></table>')
    rid = w.sheet_part(sh, "xl/tables/table1.xml", table, CT + "table+xml", REL + "table")
    sh.slots["tableParts"] = f'<tableParts count="1"><tablePart r:id="{rid}"/></tableParts>'


def x16(w):
    b, sh = w.b, w.s1
    sh.slots["autoFilter"] = (
        f'<autoFilter ref="A1:B9"><filterColumn colId="0"><filters><filter val="{x(b.canary("X16", "filter-value"))}"/></filters>'
        f'</filterColumn><filterColumn colId="1"><customFilters><customFilter operator="greaterThan" val="{b.number("X16", "custom-filter")}"/>'
        "</customFilters></filterColumn></autoFilter>")
    sh.slots["sortState"] = (f'<sortState ref="A2:B9"><sortCondition ref="A2:A9" customList="{x(b.canary("X16", "sort-list"))},'
                             f'{x(b.words(1))}"/></sortState>')


def x17(w):
    b = w.b
    definition = (XML + f'<pivotCacheDefinition {SR_NS} r:id="rId1" refreshedBy="{x(b.canary("X17", "refreshed-by"))}" '
                  'refreshedDate="48047.5" createdVersion="6" refreshedVersion="6" minRefreshableVersion="3" recordCount="2">'
                  '<cacheSource type="worksheet"><worksheetSource ref="A1:B3" sheet="Sheet1"/></cacheSource><cacheFields count="2">'
                  f'<cacheField name="{x(b.canary("X17", "field-name"))}" numFmtId="0"><sharedItems count="2">'
                  f'<s v="{x(b.canary("X17", "shared-item"))}"/><s v="{x(b.words(1))}"/></sharedItems></cacheField>'
                  f'<cacheField name="{x(b.canary("X17", "field-name-2"))}" numFmtId="0"><sharedItems containsSemiMixedTypes="0" '
                  'containsString="0" containsNumber="1" containsInteger="1"/></cacheField></cacheFields></pivotCacheDefinition>')
    records = (XML + f'<pivotCacheRecords {SR_NS} count="2"><r><x v="0"/><n v="{b.number("X17", "record-number")}"/></r>'
               f'<r><s v="{x(b.canary("X17", "record-string"))}"/><n v="12"/></r></pivotCacheRecords>')
    w.pkg.add("xl/pivotCache/pivotCacheDefinition1.xml", definition, CT + "pivotCacheDefinition+xml")
    rid = w.pkg.rel(w.wb, REL + "pivotCacheDefinition", "xl/pivotCache/pivotCacheDefinition1.xml")
    w.pkg.add("xl/pivotCache/pivotCacheRecords1.xml", records, CT + "pivotCacheRecords+xml")
    w.pkg.rel("xl/pivotCache/pivotCacheDefinition1.xml", REL + "pivotCacheRecords", "xl/pivotCache/pivotCacheRecords1.xml")
    w.wb_extra["pivotCaches"] = f'<pivotCaches><pivotCache cacheId="1" r:id="{rid}"/></pivotCaches>'


def x19(w):
    b = w.b
    link = (XML + f'<externalLink {SR_NS}><externalBook r:id="rId1"><sheetNames><sheetName val="{x(b.canary("X19", "sheet-name"))}"/>'
            f'</sheetNames><definedNames><definedName name="{b.canary("X19", "defined-name")}" refersTo="=Sheet1!$A$1"/></definedNames>'
            f'<sheetDataSet><sheetData sheetId="0"><row r="1"><cell r="A1" t="str"><v>{x(b.canary("X19", "cached-cell"))}</v></cell>'
            f'<cell r="B1"><v>{b.number("X19", "cached-number")}</v></cell></row></sheetData></sheetDataSet></externalBook></externalLink>')
    w.pkg.add("xl/externalLinks/externalLink1.xml", link, CT + "externalLink+xml")
    rid = w.pkg.rel(w.wb, REL + "externalLink", "xl/externalLinks/externalLink1.xml")
    w.pkg.rel("xl/externalLinks/externalLink1.xml", REL + "externalLinkPath", ext_target(b.unc("X19", "path", ".xlsx")), external=True)
    w.wb_extra["externalReferences"] = f'<externalReferences><externalReference r:id="{rid}"/></externalReferences>'


def x20(w):
    b = w.b
    conn = (f"Provider=SQLOLEDB.1;Password={b.canary('X20', 'password')};User ID={b.canary('X20', 'user')};"
            f"Initial Catalog={b.canary('X20', 'database')};Data Source={b.canary('X20', 'server')}")
    connections = (XML + f'<connections {S_NS}><connection id="1" name="{x(b.canary("X20", "connection-name"))}" '
                   f'description="{x(b.canary("X20", "description"))}" type="1" refreshedVersion="6" savePassword="1">'
                   f'<dbPr connection="{x(conn)}" command="SELECT * FROM {x(b.canary("X20", "table"))}"/></connection>'
                   f'<connection id="2" name="{x(b.words(1))}" type="4" refreshedVersion="6"><webPr url="{x(b.url("X20", "web-query"))}"/>'
                   "</connection></connections>")
    w.pkg.add("xl/connections.xml", connections, CT + "connections+xml")
    w.pkg.rel(w.wb, REL + "connections", "xl/connections.xml")
    # Power Query: base64( header + zip(Formulas/Section1.m) ) inside a customXml part
    m_code = (f"section Section1;\nshared Query1 = let Source = Sql.Database(\"{b.canary('X20', 'power-query-server')}\", "
              f"\"{b.canary('X20', 'power-query-database')}\") in Source;\n")
    # stored, not deflated: these bytes end up base64-encoded inside an XML text
    # node, and deflate output differs between zlib builds
    inner = zip_bytes([("Formulas/Section1.m", m_code.encode())], stored=True)
    mash = struct.pack("<II", 0, len(inner)) + inner
    item = ('<?xml version="1.0" encoding="utf-8"?>'
            f'<DataMashup xmlns="http://schemas.microsoft.com/DataMashup">{base64.b64encode(mash).decode()}</DataMashup>')
    w.pkg.add("customXml/item1.xml", item)
    w.pkg.rel(w.wb, REL + "customXml", "customXml/item1.xml")


def x21(w):
    b = w.b
    hidden = w.sheet(b.canary("X21", "hidden-sheet-name"), "hidden")
    hidden.put("A", 1, f'<c r="A1" t="inlineStr"><is><t>{x(b.canary("X21", "hidden-sheet-cell"))}</t></is></c>')
    very = w.sheet(b.canary("X21", "very-hidden-sheet-name"), "veryHidden")
    very.put("A", 1, f'<c r="A1" t="inlineStr"><is><t>{x(b.canary("X21", "very-hidden-sheet-cell"))}</t></is></c>')
    sh = w.s1
    row = sh.next_row()
    sh.row_attrs[row] = ' hidden="1"'
    w.text(sh, "A", row, b.canary("X21", "hidden-row"))
    sh.slots["cols"] = '<cols><col min="6" max="6" width="9" hidden="1"/></cols>'
    row = sh.next_row()
    w.text(sh, "F", row, b.canary("X21", "hidden-column"))


def x22(w):
    w.macro = True
    w.pkg.add("xl/vbaProject.bin", vba_blob(w.b, "X22"), "application/vnd.ms-office.vbaProject")
    w.pkg.rel(w.wb, "http://schemas.microsoft.com/office/2006/relationships/vbaProject", "xl/vbaProject.bin")


def x23(w):
    b = w.b
    w.props_loc = "X23"
    item = (XML + f'<zq:record xmlns:zq="urn:zq:qms"><zq:documentNumber>{x(b.canary("X23", "customxml-number"))}</zq:documentNumber>'
            f'<zq:owner>{x(b.canary("X23", "customxml-owner"))}</zq:owner></zq:record>')
    w.pkg.add("customXml/item9.xml", item)
    w.pkg.rel(w.wb, REL + "customXml", "customXml/item9.xml")


def x24(w):
    b, sh = w.b, w.s1
    printer = f"\\\\{b.canary('X24', 'print-server')}\\{b.canary('X24', 'printer-name')}"
    blob = (printer.encode("utf-16-le").ljust(64, b"\x00") + struct.pack("<HHHH", 0x0401, 220, 0, 0) + b"\x00" * 148
            + b.canary("X24", "driver-ascii").encode() + b"\x00" * 20)
    rid = w.sheet_part(sh, "xl/printerSettings/printerSettings1.bin", blob, None, REL + "printerSettings",
                       default_ext=("bin", CT + "printerSettings"))
    sh.slots["pageSetup"] = f'<pageSetup paperSize="9" orientation="portrait" r:id="{rid}"/>'


def x25(w):
    b, sh = w.b, w.s1
    media = f"xl/media/{b.canary('X25', 'media-name')}.png"
    drawing = (XML + '<xdr:wsDr xmlns:xdr="http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing" '
               'xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" '
               'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><xdr:twoCellAnchor editAs="oneCell">'
               "<xdr:from><xdr:col>3</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>1</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from>"
               "<xdr:to><xdr:col>5</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>5</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to>"
               f'<xdr:pic><xdr:nvPicPr><xdr:cNvPr id="2" name="{x(b.canary("X25", "shape-name"))}" descr="{x(b.canary("X25", "shape-descr"))}"/>'
               '<xdr:cNvPicPr/></xdr:nvPicPr><xdr:blipFill><a:blip r:embed="rId1"/><a:stretch><a:fillRect/></a:stretch></xdr:blipFill>'
               '<xdr:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="609600" cy="457200"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/>'
               "</a:prstGeom></xdr:spPr></xdr:pic><xdr:clientData/></xdr:twoCellAnchor></xdr:wsDr>")
    rid = w.sheet_part(sh, "xl/drawings/drawing1.xml", drawing, "application/vnd.openxmlformats-officedocument.drawing+xml",
                       REL + "drawing")
    w.pkg.add(media, png_bytes(64, 48, {"Author": b.canary("X25", "png-author"), "Software": b.canary("X25", "png-software")}),
              default_ext=("png", "image/png"))
    w.pkg.rel("xl/drawings/drawing1.xml", REL + "image", media)
    sh.slots["drawing"] = f'<drawing r:id="{rid}"/>'


def x26(w):
    b, sh = w.b, w.s1
    w.num_fmts.append(f'<numFmt numFmtId="164" formatCode="0.00&quot; {x(b.canary("X26", "number-format"))}&quot;"/>')
    w.cell_styles.append(f'<cellStyle name="{x(b.canary("X26", "cell-style-name"))}" xfId="0"/>')
    row = sh.next_row()
    w.num(sh, "A", row, b.literal("3.75"), style=2)


def x28(w):
    b, sh = w.b, w.s1
    rid = w.pkg.rel(sh.part, REL + "hyperlink", b.url("X28", "target"), external=True)
    name = b.canary("X28", "location-name")
    w.defined.append(f'<definedName name="{name}">Sheet1!$A$1</definedName>')
    sh.slots["hyperlinks"] = (
        f'<hyperlinks><hyperlink ref="A1" r:id="{rid}" display="{x(b.canary("X28", "display"))}" tooltip="{x(b.canary("X28", "tooltip"))}"/>'
        f'<hyperlink ref="A2" location="{name}" display="{x(b.words(1))}"/></hyperlinks>')


FEATURES = [("X01", "shared-strings", x01), ("X02", "unreferenced-strings", x02), ("X03", "rich-text", x03),
            ("X04", "phonetic", x04), ("X05", "inline-strings", x05), ("X06", "numbers", x06),
            ("X07", "formula-literals", x07), ("X08", "cached-results", x08), ("X09", "sheet-names", x09),
            ("X10", "comments", x10), ("X11", "data-validation", x11), ("X12", "conditional-format", x12),
            ("X13", "header-footer", x13), ("X14", "defined-names", x14), ("X15", "tables", x15),
            ("X16", "autofilter", x16), ("X17", "pivot-cache", x17), ("X19", "external-links", x19),
            ("X20", "connections", x20), ("X21", "hidden", x21), ("X22", "vba", x22), ("X23", "properties", x23),
            ("X24", "printer-settings", x24), ("X25", "image", x25), ("X26", "styles", x26), ("X28", "hyperlinks", x28)]


def _single(feature):
    def render(b):
        w = Xlsx(b)
        base_rows(w)
        feature(w)
        return w.build()
    return render


def _all(b):
    w = Xlsx(b)
    base_rows(w)
    for loc, _name, feature in FEATURES:
        if loc not in ("X22",):            # X23's customXml and X20's use different part names
            feature(w)
    return w.build()


def embedded_workbook(b, loc: str) -> bytes:
    """Small workbook embedded in docx / pptx fixtures (nested package)."""
    w = Xlsx(b)
    w.text(w.s1, "A", 1, b.canary(loc, "embedded.shared-string"))
    w.s1.put("B", 1, f'<c r="B1" t="inlineStr"><is><t>{x(b.canary(loc, "embedded.inline-string"))}</t></is></c>')
    w.num(w.s1, "C", 1, b.number(loc, "embedded.number"))
    return w.build()


def minimal_xlsx(b, loc: str, site: str) -> bytes:
    w = Xlsx(b)
    w.text(w.s1, "A", 1, b.canary(loc, site))
    return w.build()


SPECS = [Spec(f"xlsx/{loc}-{name}.{'xlsm' if loc == 'X22' else 'xlsx'}", "xlsx", _single(feature))
         for loc, name, feature in FEATURES]
SPECS.append(Spec("xlsx/all.xlsx", "xlsx", _all))
