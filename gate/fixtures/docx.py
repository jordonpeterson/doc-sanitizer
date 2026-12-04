"""T1 docx fixtures (hiding places D01-D24, except D16 embedded fonts).

Files are assembled from raw XML so every byte is ours and every canary site
is known.  They are not authored in Word: app-specific artifacts are missing
(design doc, "Making fixtures").  LibreOffice opening each one is part of the
fixture self-test.
"""
from __future__ import annotations

from .binfmt import png_bytes
from .ooxml import REL, XML, Package, add_docprops, ext_target, vba_blob, x
from .spec import Spec

W_NS = ('xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" '
        'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"')
DOC_NS = (W_NS + ' xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" '
          'xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" '
          'xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture" '
          'xmlns:mc="http://schemas.openxmlformats.org/markup-compatibility/2006" '
          'xmlns:wps="http://schemas.microsoft.com/office/word/2010/wordprocessingShape" '
          'xmlns:v="urn:schemas-microsoft-com:vml" xmlns:o="urn:schemas-microsoft-com:office:office" '
          'xmlns:w10="urn:schemas-microsoft-com:office:word" '
          'xmlns:w14="http://schemas.microsoft.com/office/word/2010/wordml" mc:Ignorable="w14"')
CT = "application/vnd.openxmlformats-officedocument.wordprocessingml."
LINK_STYLE = '<w:rStyle w:val="Hyperlink"/>'
PLACEHOLDER_STYLE = '<w:rStyle w:val="PlaceholderText"/>'
SETTINGS_ORDER = ["attachedTemplate", "mailMerge", "defaultTabStop", "docVars", "rsids"]


def r(text: str, rpr: str = "") -> str:
    props = f"<w:rPr>{rpr}</w:rPr>" if rpr else ""
    return f'<w:r>{props}<w:t xml:space="preserve">{x(text)}</w:t></w:r>'


class Docx:
    def __init__(self, b, macro: bool = False):
        self.b = b
        self.macro = macro
        self.pkg = Package()
        self.body: list[str] = []
        self.sect: list[str] = []
        self.settings: dict[str, str] = {"defaultTabStop": '<w:defaultTabStop w:val="720"/>'}
        self.styles: list[str] = []
        self.props_loc: str | None = None
        self.doc = "word/document.xml"
        self.settings_part = "word/settings.xml"
        self._late: list = []
        self._ids = iter(range(100, 10_000))

    def nid(self) -> int:
        return next(self._ids)

    def p(self, *runs: str, ppr: str = "", attrs: str = ""):
        props = f"<w:pPr>{ppr}</w:pPr>" if ppr else ""
        self.body.append(f"<w:p{attrs}>{props}{''.join(runs)}</w:p>")

    def part(self, name: str, xml: str, ctype: str, rtype: str, source: str | None = None) -> str:
        self.pkg.add(name, xml, ctype)
        return self.pkg.rel(source or self.doc, rtype, name)

    def build(self, stored: bool = False) -> bytes:
        pkg, b = self.pkg, self.b
        main_ct = "application/vnd.ms-word.document.macroEnabled.main+xml" if self.macro else CT + "document.main+xml"
        document = (XML + f"<w:document {DOC_NS}><w:body>{''.join(self.body)}<w:sectPr>{''.join(self.sect)}"
                    '<w:pgSz w:w="12240" w:h="15840"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" '
                    'w:left="1440" w:header="720" w:footer="720" w:gutter="0"/></w:sectPr></w:body></w:document>')
        styles = (XML + f"<w:styles {W_NS}><w:docDefaults><w:rPrDefault><w:rPr>"
                  '<w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/><w:sz w:val="22"/>'
                  '<w:lang w:val="en-US"/></w:rPr></w:rPrDefault></w:docDefaults>'
                  '<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>'
                  '<w:style w:type="character" w:styleId="Hyperlink"><w:name w:val="Hyperlink"/>'
                  '<w:rPr><w:color w:val="0563C1"/><w:u w:val="single"/></w:rPr></w:style>'
                  '<w:style w:type="character" w:styleId="PlaceholderText"><w:name w:val="Placeholder Text"/>'
                  f'<w:rPr><w:color w:val="808080"/></w:rPr></w:style>{"".join(self.styles)}</w:styles>')
        settings = (XML + f"<w:settings {W_NS}>" + "".join(self.settings.get(k, "") for k in SETTINGS_ORDER)
                    + "</w:settings>")
        # the main part must be first so relationship sources exist in order
        parts = dict(pkg.parts)
        pkg.parts.clear()
        pkg.add(self.doc, document, main_ct)
        pkg.rel("", REL + "officeDocument", self.doc)
        pkg.add("word/styles.xml", styles, CT + "styles+xml")
        pkg.rel(self.doc, REL + "styles", "word/styles.xml")
        pkg.add(self.settings_part, settings, CT + "settings+xml")
        pkg.rel(self.doc, REL + "settings", self.settings_part)
        pkg.parts.update(parts)
        add_docprops(pkg, b, "Microsoft Office Word", self.props_loc)
        return pkg.build(stored=stored)


# --- features -------------------------------------------------------------

def d01(d):
    b = d.b
    d.p(r(b.words(6) + " "), r(b.canary("D01", "paragraph")), r(" " + b.words(3) + "."))
    for _ in range(5):
        d.p(r(b.words(14) + "."))
    cell = ('<w:tc><w:tcPr><w:tcW w:w="4680" w:type="dxa"/></w:tcPr><w:p>{}</w:p></w:tc>')
    d.body.append('<w:tbl><w:tblPr><w:tblW w:w="0" w:type="auto"/></w:tblPr><w:tblGrid><w:gridCol w:w="4680"/>'
                  '<w:gridCol w:w="4680"/></w:tblGrid><w:tr>' + cell.format(r(b.canary("D01", "table-cell")))
                  + cell.format(r(b.number("D01", "table-number"))) + "</w:tr></w:tbl>")
    d.p(r(b.stamp("D01", "date", date_only=True)), r(" "), r(b.number("D01", "number")))


def d02(d):
    b = d.b
    hdr = XML + f"<w:hdr {W_NS}><w:p>{r(b.canary('D02', 'header'))}</w:p></w:hdr>"
    ftr = XML + f"<w:ftr {W_NS}><w:p>{r(b.canary('D02', 'footer'))}{r(' ' + b.words(2))}</w:p></w:ftr>"
    rid_h = d.part("word/header1.xml", hdr, CT + "header+xml", REL + "header")
    rid_f = d.part("word/footer1.xml", ftr, CT + "footer+xml", REL + "footer")
    d.sect.append(f'<w:headerReference w:type="default" r:id="{rid_h}"/><w:footerReference w:type="default" r:id="{rid_f}"/>')

    def notes(tag, ref, site):
        sep = (f'<w:{tag} w:type="separator" w:id="-1"><w:p><w:r><w:separator/></w:r></w:p></w:{tag}>'
               f'<w:{tag} w:type="continuationSeparator" w:id="0"><w:p><w:r><w:continuationSeparator/></w:r></w:p></w:{tag}>')
        return (XML + f"<w:{tag}s {W_NS}>{sep}<w:{tag} w:id=\"1\"><w:p><w:r><w:{ref}/></w:r>"
                f"{r(' ' + b.canary('D02', site))}</w:p></w:{tag}></w:{tag}s>")

    d.part("word/footnotes.xml", notes("footnote", "footnoteRef", "footnote"), CT + "footnotes+xml", REL + "footnotes")
    d.part("word/endnotes.xml", notes("endnote", "endnoteRef", "endnote"), CT + "endnotes+xml", REL + "endnotes")
    d.p(r(b.words(3)), '<w:r><w:footnoteReference w:id="1"/></w:r>', r(" " + b.words(2)),
        '<w:r><w:endnoteReference w:id="1"/></w:r>')


def d03(d):
    b = d.b
    author, when = b.canary("D03", "author"), b.stamp("D03", "date")
    comments = (XML + f'<w:comments {W_NS}><w:comment w:id="0" w:author="{x(author)}" w:date="{when}" w:initials="ZQ">'
                f"<w:p><w:r><w:annotationRef/></w:r>{r(b.canary('D03', 'comment-text'))}</w:p></w:comment></w:comments>")
    people = (XML + '<w15:people xmlns:w15="http://schemas.microsoft.com/office/word/2012/wordml">'
              f'<w15:person w15:author="{x(author)}"><w15:presenceInfo w15:providerId="AD" '
              f'w15:userId="S::{x(b.canary("D03", "user-id"))}@{b.host("D03", "user-host")}::1"/></w15:person></w15:people>')
    d.part("word/comments.xml", comments, CT + "comments+xml", REL + "comments")
    d.part("word/people.xml", people, CT + "people+xml", "http://schemas.microsoft.com/office/2011/relationships/people")
    d.p('<w:commentRangeStart w:id="0"/>', r(b.words(3)), '<w:commentRangeEnd w:id="0"/>',
        '<w:r><w:commentReference w:id="0"/></w:r>')


def d04(d):
    b = d.b

    def box(site):
        return f"<w:txbxContent><w:p>{r(b.canary('D04', site))}</w:p></w:txbxContent>"

    drawing = ('<w:drawing><wp:anchor distT="0" distB="0" distL="114300" distR="114300" simplePos="0" '
               'relativeHeight="251659264" behindDoc="0" locked="0" layoutInCell="1" allowOverlap="1">'
               '<wp:simplePos x="0" y="0"/><wp:positionH relativeFrom="column"><wp:posOffset>0</wp:posOffset></wp:positionH>'
               '<wp:positionV relativeFrom="paragraph"><wp:posOffset>0</wp:posOffset></wp:positionV>'
               '<wp:extent cx="1828800" cy="457200"/><wp:effectExtent l="0" t="0" r="0" b="0"/>'
               '<wp:wrapSquare wrapText="bothSides"/><wp:docPr id="10" name="Text Box 10"/><wp:cNvGraphicFramePr/>'
               '<a:graphic><a:graphicData uri="http://schemas.microsoft.com/office/word/2010/wordprocessingShape">'
               '<wps:wsp><wps:cNvSpPr txBox="1"/><wps:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="1828800" cy="457200"/></a:xfrm>'
               '<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></wps:spPr>'
               f'<wps:txbx>{box("drawingml-choice")}</wps:txbx><wps:bodyPr/></wps:wsp></a:graphicData></a:graphic>'
               "</wp:anchor></w:drawing>")
    fallback = ('<w:pict><v:shape id="TextBox10" o:spid="_x0000_s1026" type="#_x0000_t202" '
                f'style="position:absolute;width:144pt;height:36pt"><v:textbox>{box("vml-fallback")}</v:textbox></v:shape></w:pict>')
    d.p(f'<w:r><mc:AlternateContent><mc:Choice Requires="wps">{drawing}</mc:Choice>'
        f"<mc:Fallback>{fallback}</mc:Fallback></mc:AlternateContent></w:r>", r(b.words(2)))
    d.p('<w:r><w:pict><v:rect id="LegacyBox" style="width:144pt;height:36pt">'
        f'<v:textbox>{box("vml-legacy")}</v:textbox></v:rect></w:pict></w:r>')


def d05(d):
    b = d.b
    when = b.stamp("D05", "date")
    a1, a2, a3 = b.canary("D05", "del-author"), b.canary("D05", "ins-author"), b.canary("D05", "format-author")
    d.p(r(b.words(2) + " "),
        f'<w:del w:id="{d.nid()}" w:author="{x(a1)}" w:date="{when}"><w:r><w:delText xml:space="preserve">'
        f'{x(b.canary("D05", "deleted-text"))}</w:delText></w:r></w:del>',
        f'<w:ins w:id="{d.nid()}" w:author="{x(a2)}" w:date="{when}">{r(b.canary("D05", "inserted-text"))}</w:ins>',
        f'<w:r><w:rPr><w:b/><w:rPrChange w:id="{d.nid()}" w:author="{x(a3)}" w:date="{when}"><w:rPr/></w:rPrChange></w:rPr>'
        f'<w:t xml:space="preserve"> {x(b.words(1))}</w:t></w:r>')


def _field(instr: str, result: str) -> list[str]:
    return ['<w:r><w:fldChar w:fldCharType="begin"/></w:r>',
            f'<w:r><w:instrText xml:space="preserve">{x(instr)}</w:instrText></w:r>',
            '<w:r><w:fldChar w:fldCharType="separate"/></w:r>', r(result), '<w:r><w:fldChar w:fldCharType="end"/></w:r>']


def d06(d):
    b = d.b
    d.p(f'<w:fldSimple w:instr=" DOCPROPERTY  &quot;{x(b.canary("D06", "fldsimple-instr"))}&quot;  \\* MERGEFORMAT ">'
        f'{r(b.canary("D06", "fldsimple-result"))}</w:fldSimple>')
    path = (f"{b.literal('C')}:\\{b.literal('Users')}\\{b.canary('D06', 'filename-user')}\\{b.literal('Documents')}"
            f"\\{b.canary('D06', 'filename-file')}.docx")
    d.p(*_field(" FILENAME \\p ", path))
    link = f"{b.literal('https')}://{b.host('D06', 'hyperlink-host', placeholder=False)}/{b.canary('D06', 'hyperlink-path')}"
    d.p(*_field(f' HYPERLINK "{link}" \\o "{b.canary("D06", "hyperlink-tooltip")}" ', b.canary("D06", "hyperlink-result")))
    share = (f"\\\\{b.canary('D06', 'includetext-server')}\\{b.literal('share')}\\{b.canary('D06', 'includetext-file')}.docx")
    d.p(*_field(f' INCLUDETEXT "{share}" ', b.words(2)))
    d.p(*_field(" AUTHOR ", b.canary("D06", "author-result")))


def d07(d):
    b = d.b
    ns = b.canary("D07", "binding-namespace")
    d.body.append(
        f'<w:sdt><w:sdtPr><w:alias w:val="{x(b.canary("D07", "alias"))}"/><w:tag w:val="{x(b.canary("D07", "tag"))}"/>'
        '<w:id w:val="1234567"/><w:showingPlcHdr/>'
        f'<w:dataBinding w:prefixMappings="xmlns:ns0=\'urn:zq:{x(ns)}\'" w:xpath="/ns0:root[1]/ns0:{x(b.canary("D07", "binding-xpath"))}[1]" '
        'w:storeItemID="{00000000-0000-0000-0000-000000000001}"/>'
        f'<w:dropDownList><w:listItem w:displayText="{x(b.canary("D07", "list-display"))}" w:value="{x(b.canary("D07", "list-value"))}"/>'
        f'<w:listItem w:displayText="{x(b.words(1))}" w:value="2"/></w:dropDownList></w:sdtPr>'
        f'<w:sdtContent><w:p>{r(b.canary("D07", "placeholder-text"), PLACEHOLDER_STYLE)}</w:p></w:sdtContent></w:sdt>')


def d08(d):
    b = d.b
    media = f"word/media/{b.canary('D08', 'media-name')}.png"
    d.pkg.add(media, png_bytes(64, 48, {"Author": b.canary("D08", "png-author"), "Comment": b.canary("D08", "png-comment")}),
              default_ext=("png", "image/png"))
    rid = d.pkg.rel(d.doc, REL + "image", media)
    d.p('<w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0"><wp:extent cx="609600" cy="457200"/>'
        f'<wp:docPr id="1" name="{x(b.canary("D08", "docpr-name"))}" descr="{x(b.canary("D08", "docpr-descr"))}" '
        f'title="{x(b.canary("D08", "docpr-title"))}"/>'
        '<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect="1"/></wp:cNvGraphicFramePr>'
        '<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic><pic:nvPicPr>'
        f'<pic:cNvPr id="1" name="{x(b.canary("D08", "pic-name"))}.png" descr="{x(b.canary("D08", "pic-descr"))}"/>'
        f'<pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="{rid}"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>'
        '<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="609600" cy="457200"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/>'
        "</a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>")


def d09(d):
    b = d.b
    name = b.canary("D09", "bookmark-name")
    d.p(f'<w:bookmarkStart w:id="1" w:name="{x(name)}"/>', r(b.words(2)), '<w:bookmarkEnd w:id="1"/>')
    d.p(*_field(f" REF {name} \\h ", b.words(1)))
    d.p(f'<w:hyperlink w:anchor="{x(name)}" w:history="1">{r(b.words(1), LINK_STYLE)}</w:hyperlink>')


def d10(d):
    b = d.b
    glossary = (XML + f"<w:glossaryDocument {W_NS}><w:docParts><w:docPart><w:docPartPr>"
                f'<w:name w:val="{x(b.canary("D10", "docpart-name"))}"/><w:category><w:name w:val="{x(b.canary("D10", "category"))}"/>'
                '<w:gallery w:val="placeholder"/></w:category><w:behaviors><w:behavior w:val="content"/></w:behaviors>'
                '<w:guid w:val="{00000000-0000-0000-0000-00000000000A}"/></w:docPartPr>'
                f"<w:docPartBody><w:p>{r(b.canary('D10', 'docpart-body'))}</w:p></w:docPartBody></w:docPart></w:docParts>"
                "</w:glossaryDocument>")
    d.part("word/glossary/document.xml", glossary, CT + "document.glossary+xml", REL + "glossaryDocument")


def d11(d):
    b = d.b
    rid = d.pkg.rel(d.doc, REL + "hyperlink", b.url("D11", "target"), external=True)
    d.p(f'<w:hyperlink r:id="{rid}" w:tooltip="{x(b.canary("D11", "tooltip"))}" w:history="1">'
        f'{r(b.canary("D11", "display-text"), LINK_STYLE)}</w:hyperlink>')
    rid2 = d.pkg.rel(d.doc, REL + "hyperlink", ext_target(b.unc("D11", "unc", ".docx")), external=True)
    rid3 = d.pkg.rel(d.doc, REL + "hyperlink",
                     f"mailto:{b.canary('D11', 'mailto-local')}@{b.host('D11', 'mailto-host')}", external=True)
    d.p(f'<w:hyperlink r:id="{rid2}">{r(b.words(1))}</w:hyperlink>', f'<w:hyperlink r:id="{rid3}">{r(b.words(1))}</w:hyperlink>')


def d12(d):
    b = d.b
    root, a, c = b.hexid("D12", "rsid-root"), b.hexid("D12", "rsid-paragraph"), b.hexid("D12", "rsid-run")
    d.p(f'<w:r w:rsidRPr="{c}"><w:t>{x(b.words(2))}</w:t></w:r>', attrs=f' w:rsidR="{a}" w:rsidRDefault="{root}" w:rsidP="{c}"')
    d.settings["rsids"] = f'<w:rsids><w:rsidRoot w:val="{root}"/><w:rsid w:val="{root}"/><w:rsid w:val="{a}"/><w:rsid w:val="{c}"/></w:rsids>'


def d13(d):
    d.props_loc = "D13"
    d.p(r(d.b.words(3)))


def d14(d):
    from .xlsx import embedded_workbook
    b = d.b
    emb = f"word/embeddings/{b.canary('D14', 'embedding-name')}.xlsx"
    d.pkg.add(emb, embedded_workbook(b, "D14"),
              default_ext=("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
    preview = "word/media/image-ole1.png"
    d.pkg.add(preview, png_bytes(96, 48), default_ext=("png", "image/png"))
    rid_img = d.pkg.rel(d.doc, REL + "image", preview)
    rid_emb = d.pkg.rel(d.doc, REL + "package", emb)
    d.p('<w:r><w:object w:dxaOrig="1440" w:dyaOrig="720"><v:shape id="_x0000_i1025" type="#_x0000_t75" '
        f'style="width:72pt;height:36pt" o:ole=""><v:imagedata r:id="{rid_img}" o:title=""/></v:shape>'
        f'<o:OLEObject Type="Embed" ProgID="Excel.Sheet.12" ShapeID="_x0000_i1025" DrawAspect="Content" '
        f'ObjectID="_1700000000" r:id="{rid_emb}"/></w:object></w:r>')


def d15(d):
    b = d.b
    guid = b.fixed("D15", "store-guid", "{7A51C0DE-0D15-4BEE-9F2A-C0FFEE51D15A}")
    field = b.canary("D15", "element-name")
    item = ('<?xml version="1.0" encoding="UTF-8" standalone="no"?>\n'
            '<p:properties xmlns:p="http://schemas.microsoft.com/office/2006/metadata/properties" '
            'xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><documentManagement>'
            f'<DocumentNumber xmlns="urn:zq:dms">{x(b.canary("D15", "document-number"))}</DocumentNumber>'
            f'<Owner xmlns="urn:zq:dms"><UserInfo><DisplayName>{x(b.canary("D15", "owner-name"))}</DisplayName>'
            f'<AccountId>{b.number("D15", "account-id")}</AccountId><AccountType/></UserInfo></Owner>'
            f'<{field} xmlns="urn:zq:dms">{x(b.words(2))}</{field}>'
            f'<_dlc_DocIdUrl xmlns="urn:zq:dms"><Url>{x(b.text_url("D15", "doc-url"))}</Url>'
            f'<Description>{x(b.canary("D15", "doc-id"))}</Description></_dlc_DocIdUrl>'
            "</documentManagement></p:properties>")
    props = (XML + f'<ds:datastoreItem ds:itemID="{guid}" xmlns:ds="http://schemas.openxmlformats.org/officeDocument/2006/customXml">'
             f'<ds:schemaRefs><ds:schemaRef ds:uri="urn:zq:dms"/><ds:schemaRef ds:uri="urn:zq:{x(b.canary("D15", "schema-uri"))}"/>'
             "</ds:schemaRefs></ds:datastoreItem>")
    d.pkg.add("customXml/item1.xml", item)
    d.pkg.rel(d.doc, REL + "customXml", "customXml/item1.xml")
    d.pkg.add("customXml/itemProps1.xml", props, "application/vnd.openxmlformats-officedocument.customXmlProperties+xml")
    d.pkg.rel("customXml/item1.xml", REL + "customXmlProps", "customXml/itemProps1.xml")


def d17(d):
    b = d.b
    rid = d.pkg.rel(d.settings_part, REL + "attachedTemplate", ext_target(b.unc("D17", "template", ".dotm")), external=True)
    d.settings["attachedTemplate"] = f'<w:attachedTemplate r:id="{rid}"/>'


def d18(d):
    b = d.b
    d.p(r(b.words(2) + " "), r(b.canary("D18", "vanish"), "<w:vanish/>"),
        r(b.canary("D18", "white-on-white"), '<w:color w:val="FFFFFF"/>'),
        r(b.canary("D18", "tiny-font"), '<w:sz w:val="2"/>'), r(b.canary("D18", "web-hidden"), "<w:webHidden/>"))


def d19(d):
    b = d.b
    c1, c2, c3 = b.pieces("D19", "three-runs", 4, 8)
    d.p(r(b.words(1) + " "), r(c1), r(c2, "<w:b/>"), r(c3), r(" " + b.words(1)))
    e1, e2 = b.pieces("D19", "proof-error-split", 6)
    d.p(r(e1), '<w:proofErr w:type="spellStart"/>', r(e2), '<w:proofErr w:type="spellEnd"/>')


def d20(d):
    b = d.b
    numbering = (XML + f'<w:numbering {W_NS}><w:abstractNum w:abstractNumId="0"><w:multiLevelType w:val="hybridMultilevel"/>'
                 '<w:lvl w:ilvl="0"><w:start w:val="1"/><w:numFmt w:val="decimal"/>'
                 f'<w:lvlText w:val="{x(b.canary("D20", "level-text"))} %1."/><w:lvlJc w:val="left"/></w:lvl></w:abstractNum>'
                 '<w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num></w:numbering>')
    d.part("word/numbering.xml", numbering, CT + "numbering+xml", REL + "numbering")
    d.styles.append('<w:style w:type="paragraph" w:customStyle="1" w:styleId="ZQCustom1">'
                    f'<w:name w:val="{x(b.canary("D20", "style-name"))}"/><w:basedOn w:val="Normal"/></w:style>')
    d.p(r(b.words(2)), ppr='<w:pStyle w:val="ZQCustom1"/><w:numPr><w:ilvl w:val="0"/><w:numId w:val="1"/></w:numPr>')


def d21(d):
    b = d.b
    chunk = (f"<html><head><title>{b.canary('D21', 'chunk-title')}</title></head><body>"
             f"<p>{b.canary('D21', 'chunk-text')}</p><!-- {b.canary('D21', 'chunk-comment')} --></body></html>")
    d.pkg.add("word/afchunk1.html", chunk, "text/html")
    rid = d.pkg.rel(d.doc, REL + "aFChunk", "word/afchunk1.html")
    d.body.append(f'<w:altChunk r:id="{rid}"/>')


def d22(d):
    d.macro = True
    d.pkg.add("word/vbaProject.bin", vba_blob(d.b, "D22"), "application/vnd.ms-office.vbaProject")
    d.pkg.rel(d.doc, "http://schemas.microsoft.com/office/2006/relationships/vbaProject", "word/vbaProject.bin")


def d23(d):
    b = d.b
    d.settings["docVars"] = (f'<w:docVars><w:docVar w:name="{x(b.canary("D23", "var-name"))}" '
                             f'w:val="{x(b.canary("D23", "var-value"))}"/></w:docVars>')


def d24(d):
    b = d.b
    src = b.unc("D24", "data-source", ".csv")
    rid = d.pkg.rel(d.settings_part, REL + "mailMergeSource", ext_target(src), external=True)
    conn = (f"Provider=Microsoft.ACE.OLEDB.12.0;User ID={b.canary('D24', 'connect-user')};"
            f"Data Source={b.literal('C')}:\\{b.literal('Users')}\\{b.canary('D24', 'connect-path')}.csv")
    d.settings["mailMerge"] = ('<w:mailMerge><w:mainDocumentType w:val="formLetters"/><w:linkToQuery/><w:dataType w:val="textFile"/>'
                               f'<w:connectString w:val="{x(conn)}"/><w:query w:val="SELECT * FROM `{x(b.canary("D24", "query-table"))}`"/>'
                               f'<w:dataSource r:id="{rid}"/></w:mailMerge>')


FEATURES = [("D01", "body", d01), ("D02", "header-footer-notes", d02), ("D03", "comments-people", d03),
            ("D04", "text-boxes", d04), ("D05", "tracked-changes", d05), ("D06", "fields", d06),
            ("D07", "content-controls", d07), ("D08", "alt-text-media", d08), ("D09", "bookmarks", d09),
            ("D10", "glossary", d10), ("D11", "hyperlinks", d11), ("D12", "rsids", d12), ("D13", "properties", d13),
            ("D14", "embedded-workbook", d14), ("D15", "custom-xml", d15), ("D17", "attached-template", d17),
            ("D18", "hidden-text", d18), ("D19", "split-runs", d19), ("D20", "numbering-styles", d20),
            ("D21", "altchunk", d21), ("D22", "vba", d22), ("D23", "doc-variables", d23), ("D24", "mail-merge", d24)]


def _single(loc, feature):
    def render(b):
        d = Docx(b)
        if loc != "D01":
            d.p(r(b.words(5) + "."))
        feature(d)
        return d.build()
    return render


def _all(b):
    d = Docx(b)
    for loc, _name, feature in FEATURES:
        if loc != "D22":          # keep all.docx macro-free; D22 has its own .docm
            feature(d)
    return d.build()


def minimal_docx(b, loc: str, site: str, stored: bool = False) -> bytes:
    """One-paragraph document with a single canary, for zip fixtures."""
    d = Docx(b)
    d.p(r(b.words(3) + " "), r(b.canary(loc, site)))
    return d.build(stored=stored)


SPECS = [Spec(f"docx/{loc}-{name}.{'docm' if loc == 'D22' else 'docx'}", "docx", _single(loc, feature))
         for loc, name, feature in FEATURES]
SPECS.append(Spec("docx/all.docx", "docx", _all))
