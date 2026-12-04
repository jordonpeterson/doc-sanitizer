"""T1 HTML fixtures (hiding places H01-H20; H16 lives in the zip fixtures)."""
from __future__ import annotations

import base64
import urllib.parse

from .binfmt import png_bytes
from .spec import Spec


def _b64(data) -> str:
    if isinstance(data, str):
        data = data.encode("utf-8")
    return base64.b64encode(data).decode("ascii")


def _ent_dec(s: str) -> str:
    return "".join(f"&#{ord(c)};" for c in s)


def _ent_hex(s: str) -> str:
    return "".join(f"&#x{ord(c):X};" for c in s)


def _page(b, head: str = "", body: str = "", title: bool = True, charset: str = "utf-8", html_attrs: str = ' lang="en"') -> str:
    t = f"<title>{b.words(2)}</title>\n" if title else ""
    return (f"<!DOCTYPE html>\n<html{html_attrs}>\n<head>\n<meta charset=\"{charset}\">\n{t}{head}</head>\n"
            f"<body>\n{body}</body>\n</html>\n")


# Each feature returns (head, body).

def h01(b):
    c1, c2, c3 = b.pieces("H01", "split-inline", 4, 8)
    body = (f"<h1>{b.words(3)}</h1>\n"
            f"<p>{b.words(4)} {b.canary('H01', 'paragraph')} {b.words(2)}.</p>\n"
            f"<p>{c1}<b>{c2}</b><i>{c3}</i></p>\n"
            f"<ul><li>{b.canary('H01', 'list-item')}</li><li>{b.number('H01', 'number')}</li></ul>\n"
            f"<table><tr><th>{b.words(1)}</th><td>{b.canary('H01', 'table-cell')}</td></tr></table>\n"
            f"<pre>{b.canary('H01', 'pre')}\n  {b.words(2)}</pre>\n")
    return "", body


def h02(b):
    head = (f"<title>{b.canary('H02', 'title')}</title>\n"
            f"<meta name=\"description\" content=\"{b.canary('H02', 'meta-description')} {b.words(2)}\">\n"
            f"<meta name=\"author\" content=\"{b.canary('H02', 'meta-author')}\">\n"
            f"<meta name=\"keywords\" content=\"{b.canary('H02', 'meta-keywords')}, {b.words(1)}\">\n"
            f"<meta property=\"og:title\" content=\"{b.canary('H02', 'meta-og')}\">\n"
            f"<meta http-equiv=\"refresh\" content=\"900; url={b.url('H02', 'refresh')}\">\n")
    return head, f"<p>{b.words(3)}</p>\n"


def h03(b):
    body = (f"<img src=\"pic.png\" alt=\"{b.canary('H03', 'alt')}\" title=\"{b.canary('H03', 'title')}\">\n"
            f"<input type=\"text\" placeholder=\"{b.canary('H03', 'placeholder')}\" value=\"{b.canary('H03', 'value')}\" "
            f"aria-label=\"{b.canary('H03', 'aria-label')}\">\n"
            f"<div data-owner=\"{b.canary('H03', 'data-attr')}\" data-batch=\"{b.number('H03', 'data-number')}\" "
            f"aria-description=\"{b.canary('H03', 'aria-description')}\">{b.words(2)}</div>\n"
            f"<label for=\"f1\">{b.canary('H03', 'label')}</label><input id=\"f1\">\n"
            f"<abbr title=\"{b.canary('H03', 'abbr-title')}\">{b.words(1)}</abbr>\n")
    return "", body


def h04(b):
    u = b.url
    body = (f"<a href=\"{u('H04', 'href')}\">{b.words(2)}</a>\n"
            f"<img alt=\"\" src=\"{u('H04', 'src', '.png')}\" srcset=\"{u('H04', 'srcset1', '.png')} 1x, {u('H04', 'srcset2', '.png')} 2x\">\n"
            f"<form action=\"{u('H04', 'action')}\"><button formaction=\"{u('H04', 'formaction')}\">{b.words(1)}</button></form>\n"
            f"<video poster=\"{u('H04', 'poster', '.jpg')}\" src=\"{u('H04', 'video-src', '.mp4')}\"></video>\n"
            f"<blockquote cite=\"{u('H04', 'cite')}\">{b.words(3)}</blockquote>\n"
            f"<table background=\"{u('H04', 'background', '.gif')}\"><tr><td>{b.words(1)}</td></tr></table>\n"
            f"<a href=\"mailto:{b.canary('H04', 'mailto.local')}@{b.host('H04', 'mailto.host')}\">{b.words(1)}</a>\n"
            f"<a href=\"{b.unc('H04', 'unc', '.docx')}\">{b.words(1)}</a>\n")
    return "", body


def h05(b):
    head = f"<!-- {b.words(2)} {b.canary('H05', 'head-comment')} -->\n"
    body = (f"<!--{b.canary('H05', 'body-comment')}-->\n<p>{b.words(2)}</p>\n"
            f"<!--[if gte mso 9]><xml><o:DocumentProperties><o:Author>{b.canary('H05', 'conditional-author')}</o:Author>"
            f"<o:Company>{b.canary('H05', 'conditional-company')}</o:Company></o:DocumentProperties></xml><![endif]-->\n")
    return head, body


def h06(b):
    esc = b.wrapped("H06", "js-hex-escape", lambda v: "".join("\\x%02x" % ord(c) for c in v))
    body = (f"<script>var owner = \"{b.canary('H06', 'script-string')}\"; /* {b.canary('H06', 'script-comment')} */\n"
            f"var hidden = \"{esc}\";\nconsole.log(owner + \"{b.number('H06', 'script-number')}\");</script>\n"
            f"<button onclick=\"alert('{b.canary('H06', 'onclick')}')\">{b.words(1)}</button>\n"
            f"<a href=\"javascript:void(document.title='{b.canary('H06', 'javascript-url')}')\">{b.words(1)}</a>\n"
            f"<img alt=\"\" src=\"pic.png\" onerror=\"this.alt='{b.canary('H06', 'onerror')}'\">\n")
    return "", body


def h07(b):
    ju = b.wrapped("H07", "json-unicode-escape", lambda v: "".join("\\u%04x" % ord(c) for c in v))
    head = ("<script type=\"application/ld+json\">{\"@context\":\"https://schema.org\",\"@type\":\"Organization\","
            f"\"name\":\"{b.canary('H07', 'name')}\",\"url\":\"{b.url('H07', 'url')}\","
            f"\"founder\":{{\"@type\":\"Person\",\"name\":\"{ju}\"}},\"taxID\":\"{b.number('H07', 'number')}\"}}</script>\n")
    return head, f"<p>{b.words(2)}</p>\n"


def h08(b):
    css = b.wrapped("H08", "css-escape", lambda v: "".join("\\%X " % ord(c) for c in v))
    head = (f"<style>\n.note::before {{ content: \"{b.canary('H08', 'content')}\"; }}\n"
            f".logo {{ background: url(\"{b.url('H08', 'style-url', '.png')}\"); font-family: \"Calibri\", sans-serif; }}\n"
            f".mark::after {{ content: \"{css}\"; }}\n/* {b.canary('H08', 'css-comment')} */\n"
            f"@import url(\"{b.url('H08', 'import', '.css')}\");\n</style>\n")
    body = (f"<p class=\"note logo\" style=\"background-image:url('{b.url('H08', 'inline-url', '.png')}'); "
            f"font-family: Arial\">{b.words(2)}</p>\n")
    return head, body


def h09(b):
    c1, c2 = b.pieces("H09", "tspan-split", 6)
    body = ("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" width=\"160\" height=\"48\" "
            "viewBox=\"0 0 160 48\">"
            f"<title>{b.canary('H09', 'svg-title')}</title><desc>{b.canary('H09', 'svg-desc')}</desc>"
            f"<text x=\"4\" y=\"16\">{b.canary('H09', 'svg-text')}</text>"
            f"<text x=\"4\" y=\"32\"><tspan>{c1}</tspan><tspan font-weight=\"bold\">{c2}</tspan></text>"
            f"<a xlink:href=\"{b.url('H09', 'xlink')}\"><rect width=\"8\" height=\"8\"/></a>"
            f"<metadata>{b.canary('H09', 'svg-metadata')}</metadata></svg>\n")
    return "", body


def h10(b):
    png = png_bytes(8, 6, {"Author": b.canary("H10", "png-in-data-uri")})
    blob = '{"owner":"' + b.canary('H10', 'base64-json') + '"}'
    pct = urllib.parse.quote(f"<p>{b.canary('H10', 'percent-html')}</p>", safe="")
    body = (f"<img alt=\"\" src=\"data:text/plain;base64,{_b64(b.canary('H10', 'base64-text'))}\">\n"
            f"<a href=\"data:text/html,{pct}\">{b.words(1)}</a>\n"
            f"<img alt=\"\" src=\"data:image/png;base64,{_b64(png)}\">\n"
            f"<object data=\"data:application/json;base64,{_b64(blob)}\"></object>\n"
            f"<a href=\"data:text/plain;charset=utf-16le;base64,{_b64(b.canary('H10', 'base64-utf16').encode('utf-16-le'))}\">{b.words(1)}</a>\n")
    return "", body


def h11(b):
    body = (f"<p hidden>{b.canary('H11', 'hidden-attr')}</p>\n"
            f"<div style=\"display:none\">{b.canary('H11', 'display-none')}</div>\n"
            f"<template><p>{b.canary('H11', 'template')}</p></template>\n"
            f"<noscript>{b.canary('H11', 'noscript')}</noscript>\n"
            f"<span style=\"visibility:hidden;font-size:0\">{b.canary('H11', 'visibility-hidden')}</span>\n"
            f"<details><summary>{b.canary('H11', 'summary')}</summary>{b.canary('H11', 'details')}</details>\n")
    return "", body


def h12(b):
    body = (f"<form><input type=\"hidden\" name=\"token\" value=\"{b.canary('H12', 'hidden-input')}\">\n"
            f"<input type=\"text\" value=\"{b.canary('H12', 'text-input')}\">\n"
            f"<select><option value=\"{b.canary('H12', 'option-value')}\">{b.canary('H12', 'option-text')}</option>"
            f"<option selected>{b.words(1)}</option></select>\n"
            f"<textarea>{b.canary('H12', 'textarea')}\n{b.words(2)}</textarea>\n"
            f"<datalist id=\"dl\"><option value=\"{b.canary('H12', 'datalist')}\"></datalist>\n"
            f"<output>{b.canary('H12', 'output')}</output></form>\n")
    return "", body


def h14(b):
    body = (f"<p>{_ent_dec(b.canary('H14', 'decimal-refs'))}</p>\n"
            f"<p>{_ent_hex(b.canary('H14', 'hex-refs'))}</p>\n"
            f"<p title=\"{_ent_dec(b.canary('H14', 'attr-refs'))}\">&lt;{b.canary('H14', 'named-refs')}&gt; &amp; &copy; &nbsp;{b.words(1)}</p>\n")
    return "", body


def h17(b):
    u = b.url
    head = (f"<base href=\"{u('H17', 'base')}/\">\n<link rel=\"canonical\" href=\"{u('H17', 'canonical')}\">\n"
            f"<link rel=\"alternate\" hreflang=\"de\" href=\"{u('H17', 'alternate')}\">\n"
            f"<link rel=\"icon\" href=\"{u('H17', 'icon', '.ico')}\">\n"
            f"<link rel=\"stylesheet\" href=\"{u('H17', 'stylesheet', '.css')}\">\n")
    return head, f"<p>{b.words(2)}</p>\n"


def h18(b):
    body = (f"<iframe title=\"{b.words(1)}\" srcdoc=\"&lt;p&gt;{b.canary('H18', 'srcdoc-text')}&lt;/p&gt;"
            f"&lt;script&gt;var x='{b.canary('H18', 'srcdoc-script')}'&lt;/script&gt;\"></iframe>\n"
            f"<iframe title=\"{b.words(1)}\" src=\"{b.url('H18', 'iframe-src')}\"></iframe>\n")
    return "", body


def h19(b):
    body = ("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"80\" height=\"20\">"
            f"<text x=\"2\" y=\"12\"><![CDATA[{b.canary('H19', 'cdata')}]]></text></svg>\n"
            f"<?zq-note owner=\"{b.canary('H19', 'processing-instruction')}\"?>\n<p>{b.words(2)}</p>\n")
    return "", body


def h20(b):
    cid, cls, name = b.canary("H20", "id"), b.canary("H20", "class"), b.canary("H20", "name")
    head = f"<style>#{cid} {{ color: #333; }} .{cls} {{ margin: 0; }}</style>\n"
    body = (f"<div id=\"{cid}\" class=\"{cls} box\"><a name=\"{name}\" href=\"#{cid}\">{b.words(1)}</a></div>\n"
            f"<label for=\"{cid}\">{b.words(1)}</label><input name=\"{name}\">\n"
            f"<script>document.getElementById(\"{cid}\");</script>\n")
    return head, body


FEATURES = [("H01", "text-nodes", h01), ("H02", "title-meta", h02), ("H03", "attributes", h03),
            ("H04", "url-attributes", h04), ("H05", "comments", h05), ("H06", "script", h06),
            ("H07", "json-ld", h07), ("H08", "style", h08), ("H09", "svg", h09), ("H10", "data-uri", h10),
            ("H11", "hidden", h11), ("H12", "forms", h12), ("H14", "char-refs", h14), ("H17", "head-links", h17),
            ("H18", "iframe-srcdoc", h18), ("H19", "cdata-pi", h19), ("H20", "id-class-name", h20)]


def _single(loc, feature):
    def render(b):
        head, body = feature(b)
        return _page(b, head, body, title=(loc != "H02")).encode("utf-8")
    return render


def _all(b):
    heads, bodies = [], []
    for _loc, _name, feature in FEATURES:
        head, body = feature(b)
        heads.append(head)
        bodies.append(body)
    return _page(b, "".join(heads), "".join(bodies), title=False).encode("utf-8")


def _h13(b):
    """Synthetic approximation of Word 'Web Page, Filtered' output.  Replace
    with a real Office export when one is available (design doc, Gaps)."""
    text = (
        "<html xmlns:v=\"urn:schemas-microsoft-com:vml\" xmlns:o=\"urn:schemas-microsoft-com:office:office\" "
        "xmlns:w=\"urn:schemas-microsoft-com:office:word\" xmlns=\"http://www.w3.org/TR/REC-html40\">\n<head>\n"
        "<meta http-equiv=Content-Type content=\"text/html; charset=utf-8\">\n"
        "<meta name=ProgId content=Word.Document>\n<meta name=Generator content=\"Microsoft Word 15\">\n"
        f"<link rel=File-List href=\"{b.canary('H13', 'file-list')}_files/filelist.xml\">\n"
        f"<title>{b.canary('H13', 'title')}</title>\n"
        f"<!--[if gte mso 9]><xml>\n <o:DocumentProperties>\n  <o:Author>{b.canary('H13', 'xml-island-author')}</o:Author>\n"
        f"  <o:LastAuthor>{b.canary('H13', 'xml-island-last-author')}</o:LastAuthor>\n"
        f"  <o:Company>{b.canary('H13', 'xml-island-company')}</o:Company>\n </o:DocumentProperties>\n</xml><![endif]-->\n"
        f"<style>\n<!--\n p.MsoNormal {{mso-style-name:\"{b.canary('H13', 'mso-style-name')}\"; margin:0in; "
        "font-size:11.0pt; font-family:\"Calibri\",sans-serif;}\n-->\n</style>\n</head>\n"
        "<body lang=EN-US style='tab-interval:.5in'>\n<div class=WordSection1>\n"
        f"<p class=MsoNormal>{b.canary('H13', 'mso-paragraph')}<o:p></o:p></p>\n"
        "<!--[if gte vml 1]><v:shape id=\"_x0000_s1026\" type=\"#_x0000_t202\" style='position:absolute;width:120pt'>\n"
        f" <v:textbox><div>{b.canary('H13', 'vml-textbox')}</div></v:textbox>\n</v:shape><![endif]-->\n"
        f"<p class=MsoNormal><span style='mso-bookmark:{b.canary('H13', 'mso-bookmark')}'>{b.words(2)}</span>"
        f"<span style='display:none;mso-hide:all'>{b.canary('H13', 'mso-hide')}</span></p>\n"
        "</div>\n</body>\n</html>\n")
    return text.encode("utf-8")


def _h15(codec: str, bom: bytes, declared: str):
    def render(b):
        body = (f"<p>{b.literal('Müller façade Résumé')} {b.canary('H15', 'paragraph')}</p>\n"
                f"<p title=\"{b.canary('H15', 'attribute')}\">{b.words(2)} © ±</p>\n")
        return bom + _page(b, "", body, charset=declared).encode(codec)
    return render


SPECS = [Spec(f"html/{loc}-{name}.html", "html", _single(loc, feature), encoding="utf-8")
         for loc, name, feature in FEATURES]
SPECS += [
    Spec("html/H13-office-html.htm", "html", _h13, encoding="utf-8",
         note="synthetic; not a real Office export"),
    Spec("html/H15-utf8-bom.html", "html", _h15("utf-8", b"\xef\xbb\xbf", "utf-8"), encoding="utf-8-sig"),
    Spec("html/H15-windows-1252.html", "html", _h15("cp1252", b"", "windows-1252"), encoding="cp1252"),
    Spec("html/H15-utf16le-bom.html", "html", _h15("utf-16-le", b"\xff\xfe", "utf-16"), encoding="utf-16-le-bom"),
    Spec("html/all.html", "html", _all, encoding="utf-8"),
]
