"""T1 pptx fixtures (P01-P04, P07-P15; no fixture yet for P05, P06, P16)."""
from __future__ import annotations

from .binfmt import png_bytes
from .ooxml import REL, XML, Package, add_docprops, ext_target, x
from .spec import Spec

P_NS = ('xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" '
        'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" '
        'xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"')
CT = "application/vnd.openxmlformats-officedocument.presentationml."
GRP = ('<p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x="0" y="0"/>'
       '<a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>')
CLR_MAP = ('<p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" '
           'accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/>')
OVR = "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr>"
THEME = (XML + '<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Office Theme"><a:themeElements>'
         '<a:clrScheme name="Office"><a:dk1><a:sysClr val="windowText" lastClr="000000"/></a:dk1><a:lt1><a:sysClr val="window" '
         'lastClr="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="1F497D"/></a:dk2><a:lt2><a:srgbClr val="EEECE1"/></a:lt2>'
         '<a:accent1><a:srgbClr val="4F81BD"/></a:accent1><a:accent2><a:srgbClr val="C0504D"/></a:accent2>'
         '<a:accent3><a:srgbClr val="9BBB59"/></a:accent3><a:accent4><a:srgbClr val="8064A2"/></a:accent4>'
         '<a:accent5><a:srgbClr val="4BACC6"/></a:accent5><a:accent6><a:srgbClr val="F79646"/></a:accent6>'
         '<a:hlink><a:srgbClr val="0000FF"/></a:hlink><a:folHlink><a:srgbClr val="800080"/></a:folHlink></a:clrScheme>'
         '<a:fontScheme name="Office"><a:majorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont>'
         '<a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont></a:fontScheme>'
         '<a:fmtScheme name="Office"><a:fillStyleLst>' + '<a:solidFill><a:schemeClr val="phClr"/></a:solidFill>' * 3
         + '</a:fillStyleLst><a:lnStyleLst>'
         + "".join(f'<a:ln w="{w}"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:ln>' for w in (9525, 25400, 38100))
         + '</a:lnStyleLst><a:effectStyleLst>' + '<a:effectStyle><a:effectLst/></a:effectStyle>' * 3
         + '</a:effectStyleLst><a:bgFillStyleLst>' + '<a:solidFill><a:schemeClr val="phClr"/></a:solidFill>' * 3
         + "</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>")


def run(text: str, rpr: str = '<a:rPr lang="en-US"/>') -> str:
    return f"<a:r>{rpr}<a:t>{x(text)}</a:t></a:r>"


def sp(sid: int, name: str, runs: str, ph: str = "", geom=(457200, 1600200, 8229600, 1143000), nv_extra: str = "",
       descr: str = "", title: str = "") -> str:
    ox, oy, cx, cy = geom
    attrs = (f' descr="{x(descr)}"' if descr else "") + (f' title="{x(title)}"' if title else "")
    cnv = f'<p:cNvPr id="{sid}" name="{x(name)}"{attrs}>{nv_extra}</p:cNvPr>' if nv_extra else f'<p:cNvPr id="{sid}" name="{x(name)}"{attrs}/>'
    return (f'<p:sp><p:nvSpPr>{cnv}<p:cNvSpPr/><p:nvPr>{ph}</p:nvPr></p:nvSpPr><p:spPr><a:xfrm><a:off x="{ox}" y="{oy}"/>'
            f'<a:ext cx="{cx}" cy="{cy}"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr>'
            f"<p:txBody><a:bodyPr/><a:lstStyle/><a:p>{runs}</a:p></p:txBody></p:sp>")


class Slide:
    def __init__(self, n: int, hidden: bool = False):
        self.part = f"ppt/slides/slide{n}.xml"
        self.hidden = hidden
        self.shapes: list[str] = []
        self.cust_data = ""
        self._id = 1

    def nid(self) -> int:
        self._id += 1
        return self._id

    def xml(self) -> str:
        show = ' show="0"' if self.hidden else ""
        return (XML + f"<p:sld {P_NS}{show}><p:cSld><p:spTree>{GRP}{''.join(self.shapes)}</p:spTree>{self.cust_data}</p:cSld>"
                f"{OVR}</p:sld>")


class Pptx:
    def __init__(self, b):
        self.b = b
        self.pkg = Package()
        self.pres = "ppt/presentation.xml"
        self.slides: list[Slide] = []
        self.master_title = "Click to edit Master title style"
        self.master_body = "Click to edit Master text styles"
        self.layout_name = "Title Slide"
        self.layout_title = "Click to edit Master title style"
        self.pres_extra: dict[str, str] = {}
        self.props_loc: str | None = None
        self.notes_master = False
        self.slide()

    def slide(self, hidden: bool = False) -> Slide:
        s = Slide(len(self.slides) + 1, hidden)
        self.slides.append(s)
        return s

    @property
    def s1(self) -> Slide:
        return self.slides[0]

    def build(self) -> bytes:
        pkg, b = self.pkg, self.b
        feature_parts = dict(pkg.parts)
        pkg.parts.clear()
        pkg.add(self.pres, "", CT + "presentation.main+xml")
        pkg.rel("", REL + "officeDocument", self.pres)
        master, layout, theme = "ppt/slideMasters/slideMaster1.xml", "ppt/slideLayouts/slideLayout1.xml", "ppt/theme/theme1.xml"
        title_ph, body_ph = '<p:ph type="title"/>', '<p:ph type="body" idx="1"/>'
        pkg.add(master, XML + f"<p:sldMaster {P_NS}><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg>"
                f"<p:spTree>{GRP}{sp(2, 'Title Placeholder 1', run(self.master_title), title_ph, (457200, 274638, 8229600, 1143000))}"
                f"{sp(3, 'Text Placeholder 2', run(self.master_body), body_ph)}</p:spTree></p:cSld>{CLR_MAP}"
                '<p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles><p:titleStyle>'
                '<a:lvl1pPr><a:defRPr sz="4400"/></a:lvl1pPr></p:titleStyle><p:bodyStyle><a:lvl1pPr><a:defRPr sz="3200"/></a:lvl1pPr>'
                '</p:bodyStyle><p:otherStyle><a:lvl1pPr><a:defRPr sz="1800"/></a:lvl1pPr></p:otherStyle></p:txStyles></p:sldMaster>',
                CT + "slideMaster+xml")
        pkg.rel(master, REL + "slideLayout", layout)
        pkg.rel(master, REL + "theme", theme)
        pkg.add(layout, XML + f'<p:sldLayout {P_NS} type="title" preserve="1"><p:cSld name="{x(self.layout_name)}"><p:spTree>{GRP}'
                f"{sp(2, 'Title 1', run(self.layout_title), title_ph, (685800, 2130425, 7772400, 1470025))}</p:spTree></p:cSld>"
                f"{OVR}</p:sldLayout>", CT + "slideLayout+xml")
        pkg.rel(layout, REL + "slideMaster", master)
        pkg.add(theme, THEME, "application/vnd.openxmlformats-officedocument.theme+xml")
        rid_master = pkg.rel(self.pres, REL + "slideMaster", master)
        ids = []
        for i, s in enumerate(self.slides):
            pkg.add(s.part, s.xml(), CT + "slide+xml")
            pkg.rel(s.part, REL + "slideLayout", layout)
            rid = pkg.rel(self.pres, REL + "slide", s.part)
            if i == 0:
                slide1_rid = rid
            ids.append(f'<p:sldId id="{256 + i}" r:id="{rid}"/>')
        pkg.parts.update(feature_parts)
        pres = (XML + f'<p:presentation {P_NS} saveSubsetFonts="1"><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="{rid_master}"/>'
                f"</p:sldMasterIdLst>{self.pres_extra.get('notesMasterIdLst', '')}<p:sldIdLst>{''.join(ids)}</p:sldIdLst>"
                '<p:sldSz cx="9144000" cy="6858000" type="screen4x3"/><p:notesSz cx="6858000" cy="9144000"/>'
                f"{self.pres_extra.get('custShowLst', '')}{self.pres_extra.get('extLst', '')}</p:presentation>")
        pkg.parts[self.pres] = pres.replace("@@SLIDE1@@", slide1_rid).encode("utf-8")
        add_docprops(pkg, b, "Microsoft Office PowerPoint", self.props_loc)
        return pkg.build()


# --- features -------------------------------------------------------------
# NB: slide relationships are added by features before build() adds the layout
# relationship, so features must use the rId returned by pkg.rel().

def base_slide(p: Pptx):
    b, s = p.b, p.s1
    s.shapes.append(sp(s.nid(), "Title 1", run(b.words(3)), '<p:ph type="title"/>', (457200, 274638, 8229600, 1143000)))


def p01(p):
    b, s = p.b, p.s1
    c1, c2, c3 = b.pieces("P01", "split-runs", 4, 8)
    runs = (run(b.words(4) + " ") + run(b.canary("P01", "body-text")) + "</a:p><a:p>" + run(c1)
            + run(c2, '<a:rPr lang="en-US" b="1"/>') + run(c3) + "</a:p><a:p>"
            + f'<a:fld id="{{B6F15528-21DE-4FAA-801E-634DDDAF4B2B}}" type="slidenum"><a:rPr lang="en-US"/><a:t>{x(b.number("P01", "field-text"))}</a:t></a:fld>')
    s.shapes.append(sp(s.nid(), "Content 2", runs, '<p:ph idx="1"/>'))
    for _ in range(3):
        s.shapes.append(sp(s.nid(), "TextBox", run(b.words(12) + "."), geom=(457200, 4000000, 8229600, 400000)))


def p02(p):
    b = p.b
    p.master_title = b.canary("P02", "master-title")
    p.master_body = b.canary("P02", "master-body")
    p.layout_title = b.canary("P02", "layout-title")
    p.layout_name = b.canary("P02", "layout-name")


def p03(p):
    b, s = p.b, p.s1
    notes, nm, theme2 = "ppt/notesSlides/notesSlide1.xml", "ppt/notesMasters/notesMaster1.xml", "ppt/theme/theme2.xml"
    body = sp(2, "Notes Placeholder 1", run(b.canary("P03", "notes-text")), '<p:ph type="body" idx="1"/>')
    p.pkg.add(notes, XML + f"<p:notes {P_NS}><p:cSld><p:spTree>{GRP}{body}</p:spTree></p:cSld>{OVR}</p:notes>", CT + "notesSlide+xml")
    p.pkg.rel(notes, REL + "notesMaster", nm)
    p.pkg.rel(notes, REL + "slide", s.part)
    p.pkg.rel(s.part, REL + "notesSlide", notes)
    hdr = sp(2, "Header Placeholder 1", run(b.canary("P03", "notes-master-header")), '<p:ph type="hdr" sz="quarter"/>',
             (0, 0, 2971800, 458788))
    p.pkg.add(nm, XML + f'<p:notesMaster {P_NS}><p:cSld><p:bg><p:bgRef idx="1001"><a:schemeClr val="bg1"/></p:bgRef></p:bg>'
              f"<p:spTree>{GRP}{hdr}</p:spTree></p:cSld>{CLR_MAP}</p:notesMaster>", CT + "notesMaster+xml")
    p.pkg.rel(nm, REL + "theme", theme2)
    p.pkg.add(theme2, THEME, "application/vnd.openxmlformats-officedocument.theme+xml")
    rid = p.pkg.rel(p.pres, REL + "notesMaster", nm)
    p.pres_extra["notesMasterIdLst"] = f'<p:notesMasterIdLst><p:notesMasterId r:id="{rid}"/></p:notesMasterIdLst>'


def p04(p):
    b, s = p.b, p.s1
    authors = (XML + f'<p:cmAuthorLst {P_NS}><p:cmAuthor id="0" name="{x(b.canary("P04", "author-name"))}" initials="ZQ" '
               'lastIdx="1" clrIdx="0"/></p:cmAuthorLst>')
    p.pkg.add("ppt/commentAuthors.xml", authors, CT + "commentAuthors+xml")
    p.pkg.rel(p.pres, REL + "commentAuthors", "ppt/commentAuthors.xml")
    comments = (XML + f'<p:cmLst {P_NS}><p:cm authorId="0" dt="{b.stamp("P04", "comment-date")}" idx="1">'
                f'<p:pos x="10" y="10"/><p:text>{x(b.canary("P04", "comment-text"))}</p:text></p:cm></p:cmLst>')
    p.pkg.add("ppt/comments/comment1.xml", comments, CT + "comments+xml")
    p.pkg.rel(s.part, REL + "comments", "ppt/comments/comment1.xml")


def p07(p):
    b, s = p.b, p.s1
    s.shapes.append(sp(s.nid(), b.canary("P07", "shape-name"), run(b.words(2)), geom=(457200, 3000000, 3000000, 600000),
                       descr=b.canary("P07", "descr"), title=b.canary("P07", "title")))


def p08(p):
    b = p.b
    p.pres_extra["custShowLst"] = (f'<p:custShowLst><p:custShow name="{x(b.canary("P08", "custom-show"))}" id="0"><p:sldLst>'
                                   '<p:sld r:id="@@SLIDE1@@"/></p:sldLst></p:custShow></p:custShowLst>')
    p.pres_extra["extLst"] = ('<p:extLst><p:ext uri="{521415D9-36F7-43E2-AB2F-B90AF26B5E84}">'
                              '<p14:sectionLst xmlns:p14="http://schemas.microsoft.com/office/powerpoint/2010/main">'
                              f'<p14:section name="{x(b.canary("P08", "section-name"))}" id="{{6B1A2C3D-0000-4000-8000-000000000008}}">'
                              '<p14:sldIdLst><p14:sldId id="256"/></p14:sldIdLst></p14:section></p14:sectionLst></p:ext></p:extLst>')


def p09(p):
    b, s = p.b, p.s1
    tags = (XML + f'<p:tagLst {P_NS}><p:tag name="{x(b.canary("P09", "tag-name"))}" val="{x(b.canary("P09", "tag-value"))}"/>'
            "</p:tagLst>")
    p.pkg.add("ppt/tags/tag1.xml", tags, CT + "tags+xml")
    rid = p.pkg.rel(s.part, REL + "tags", "ppt/tags/tag1.xml")
    s.cust_data = f'<p:custDataLst><p:tags r:id="{rid}"/></p:custDataLst>'


def p10(p):
    b, s = p.b, p.s1
    media = f"ppt/media/{b.canary('P10', 'media-name')}.png"
    p.pkg.add(media, png_bytes(64, 48, {"Author": b.canary("P10", "png-author")}), default_ext=("png", "image/png"))
    rid = p.pkg.rel(s.part, REL + "image", media)
    s.shapes.append(f'<p:pic><p:nvPicPr><p:cNvPr id="{s.nid()}" name="{x(b.canary("P10", "pic-name"))}.png" '
                    f'descr="{x(b.canary("P10", "pic-descr"))}"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="{rid}"/>'
                    '<a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x="5000000" y="3000000"/>'
                    '<a:ext cx="609600" cy="457200"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic>')


def p11(p):
    b = p.b
    hidden = p.slide(hidden=True)
    hidden.shapes.append(sp(hidden.nid(), "Title 1", run(b.canary("P11", "hidden-slide-title")), '<p:ph type="title"/>',
                            (457200, 274638, 8229600, 1143000)))
    hidden.shapes.append(sp(hidden.nid(), "TextBox 2", run(b.canary("P11", "hidden-slide-text") + " " + b.words(2))))


def p12(p):
    b, s = p.b, p.s1
    rid = p.pkg.rel(s.part, REL + "hyperlink", b.url("P12", "run-link"), external=True)
    rid2 = p.pkg.rel(s.part, REL + "hyperlink", ext_target(b.unc("P12", "shape-action", ".pptx")), external=True)
    link = f'<a:rPr lang="en-US"><a:hlinkClick r:id="{rid}" tooltip="{x(b.canary("P12", "tooltip"))}"/></a:rPr>'
    s.shapes.append(sp(s.nid(), "Action Box", run(b.canary("P12", "link-text"), link), geom=(457200, 5000000, 3000000, 400000),
                       nv_extra=f'<a:hlinkClick r:id="{rid2}" action="ppaction://hlinkfile"/>'))


def p13(p):
    from .xlsx import embedded_workbook
    b, s = p.b, p.s1
    emb = f"ppt/embeddings/{b.canary('P13', 'embedding-name')}.xlsx"
    p.pkg.add(emb, embedded_workbook(b, "P13"),
              default_ext=("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
    preview = "ppt/media/image-ole1.png"
    p.pkg.add(preview, png_bytes(96, 48), default_ext=("png", "image/png"))
    rid_emb, rid_img = p.pkg.rel(s.part, REL + "package", emb), p.pkg.rel(s.part, REL + "image", preview)
    s.shapes.append(f'<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="{s.nid()}" name="Object 1"/><p:cNvGraphicFramePr/><p:nvPr/>'
                    '</p:nvGraphicFramePr><p:xfrm><a:off x="6000000" y="5000000"/><a:ext cx="914400" cy="457200"/></p:xfrm>'
                    '<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/presentationml/2006/ole">'
                    f'<p:oleObj name="Worksheet" r:id="{rid_emb}" imgW="914400" imgH="457200" progId="Excel.Sheet.12"><p:embed/>'
                    f'<p:pic><p:nvPicPr><p:cNvPr id="0" name=""/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="{rid_img}"/>'
                    '<a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x="6000000" y="5000000"/>'
                    '<a:ext cx="914400" cy="457200"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic>'
                    "</p:oleObj></a:graphicData></a:graphic></p:graphicFrame>")


def p14(p):
    p.props_loc = "P14"


def p15(p):
    b, s = p.b, p.s1

    def tc(text):
        return f"<a:tc><a:txBody><a:bodyPr/><a:lstStyle/><a:p>{run(text)}</a:p></a:txBody><a:tcPr/></a:tc>"

    s.shapes.append(f'<p:graphicFrame><p:nvGraphicFramePr><p:cNvPr id="{s.nid()}" name="Table 5"/><p:cNvGraphicFramePr>'
                    '<a:graphicFrameLocks noGrp="1"/></p:cNvGraphicFramePr><p:nvPr/></p:nvGraphicFramePr><p:xfrm>'
                    '<a:off x="457200" y="3200400"/><a:ext cx="4064000" cy="741680"/></p:xfrm><a:graphic>'
                    '<a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/table"><a:tbl><a:tblPr firstRow="1" bandRow="1"/>'
                    '<a:tblGrid><a:gridCol w="2032000"/><a:gridCol w="2032000"/></a:tblGrid><a:tr h="370840">'
                    f'{tc(b.canary("P15", "table-cell"))}{tc(b.number("P15", "table-number"))}</a:tr></a:tbl></a:graphicData>'
                    "</a:graphic></p:graphicFrame>")
    inner = (sp(s.nid(), "Grouped 1", run(b.canary("P15", "group-shape-1")), geom=(457200, 5600000, 2000000, 400000))
             + sp(s.nid(), "Grouped 2", run(b.canary("P15", "group-shape-2")), geom=(2600000, 5600000, 2000000, 400000)))
    s.shapes.append(f'<p:grpSp><p:nvGrpSpPr><p:cNvPr id="{s.nid()}" name="Group 6"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr>'
                    '<a:xfrm><a:off x="457200" y="5600000"/><a:ext cx="4143000" cy="400000"/><a:chOff x="457200" y="5600000"/>'
                    f'<a:chExt cx="4143000" cy="400000"/></a:xfrm></p:grpSpPr>{inner}</p:grpSp>')


FEATURES = [("P01", "slide-text", p01), ("P02", "master-layout", p02), ("P03", "notes", p03), ("P04", "comments", p04),
            ("P07", "alt-text", p07), ("P08", "sections-custom-shows", p08), ("P09", "tags", p09), ("P10", "media", p10),
            ("P11", "hidden-slide", p11), ("P12", "hyperlinks", p12), ("P13", "embedded-workbook", p13),
            ("P14", "properties", p14), ("P15", "table-group", p15)]


def _single(feature):
    def render(b):
        p = Pptx(b)
        base_slide(p)
        feature(p)
        return p.build()
    return render


def _all(b):
    p = Pptx(b)
    base_slide(p)
    for _loc, _name, feature in FEATURES:
        feature(p)
    return p.build()


def minimal_pptx(b, loc: str, site: str) -> bytes:
    p = Pptx(b)
    p.s1.shapes.append(sp(p.s1.nid(), "Title 1", run(b.canary(loc, site)), '<p:ph type="title"/>',
                          (457200, 274638, 8229600, 1143000)))
    return p.build()


SPECS = [Spec(f"pptx/{loc}-{name}.pptx", "pptx", _single(feature)) for loc, name, feature in FEATURES]
SPECS.append(Spec("pptx/all.pptx", "pptx", _all))
