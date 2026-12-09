package docsan.cli;

import docsan.image.ImageKit;
import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.SchemaCheck;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.testkit.ZipMaker;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * M6-4, hiding place H16: a web page saved with its companion folder ({@code page.htm} and {@code page_files/}), as a
 * zip. Members are renamed, the folder follows the page, and every link between members (the page's {@code src} and
 * {@code href}, the file list's {@code HRef}) still resolves; XML members are scrambled (D3 b); members no handler takes
 * are refused or left out (D14). Hand-made archives; every word is invented.
 */
public class WebPageArchiveRunTest {
    private static final List<String> WORDS = List.of("quillborne", "vantreck", "marrowpins", "brannoway",
            "ostrelline", "plovercorp");
    private static final Pattern LINK = Pattern.compile("(?i)(?:src|href)=\"([^\"]*)\"");

    private static final String OFFICE = "urn:schemas-microsoft-com:office:office";

    private static ZipMaker page() {
        ZipMaker z = new ZipMaker();
        z.add("Quillborne Report.htm", ("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Vantreck</title>"
                + "<link rel=File-List href=\"Quillborne%20Report_files/filelist.xml\"></head><body>"
                + "<p>Marrowpins for Brannoway</p><img src=\"Quillborne%20Report_files/image001.png\" alt=\"Ostrelline\">"
                + "<a href=\"./Quillborne%20Report_files/image002.png#plovercorp\">x</a>"
                + "<a href=\"Quillborne%20Report.htm?Vantreck=1\">self</a></body></html>").getBytes(StandardCharsets.UTF_8));
        z.add("Quillborne Report_files/image001.png", ImageKit.png(4, 3, 8, 2, false, null));
        z.add("Quillborne Report_files/image002.png", ImageKit.png(2, 2, 8, 0, false, null));
        z.add("Quillborne Report_files/filelist.xml", ("<xml xmlns:o=\"" + OFFICE + "\">\n"
                + " <o:MainFile HRef=\"../Quillborne%20Report.htm\"/>\n <o:File HRef=\"image001.png\"/>\n"
                + " <o:File HRef=\"image002.png\"/>\n <o:File HRef=\"colorschememapping.xml\"/>\n"
                + " <o:File HRef=\"filelist.xml\"/>\n</xml>").getBytes(StandardCharsets.UTF_8));
        z.add("Quillborne Report_files/colorschememapping.xml", ("<?xml version=\"1.0\" encoding=\"UTF-8\" "
                + "standalone=\"yes\"?>\r\n<a:clrMap xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" "
                + "bg1=\"lt1\" tx1=\"dk1\"/><!-- Vantreck -->").getBytes(StandardCharsets.UTF_8));
        return z;
    }

    /** A theme package as Word writes it beside a page: an OPC package of a type no handler takes. */
    private static byte[] theme() {
        ZipMaker t = new ZipMaker();
        t.add("[Content_Types].xml", ("<?xml version=\"1.0\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/"
                + "2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package."
                + "relationships+xml\"/><Override PartName=\"/theme/theme/theme1.xml\" ContentType=\"application/vnd."
                + "openxmlformats-officedocument.theme+xml\"/></Types>").getBytes(StandardCharsets.UTF_8));
        t.add("_rels/.rels", ("<?xml version=\"1.0\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/"
                + "2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/"
                + "officeDocument/2006/relationships/officeDocument\" Target=\"theme/theme/theme1.xml\"/>"
                + "</Relationships>").getBytes(StandardCharsets.UTF_8));
        t.add("theme/theme/theme1.xml", ("<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" "
                + "name=\"Quillborne\"/>").getBytes(StandardCharsets.UTF_8));
        return t.bytes();
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                out.put(e.getName(), z.readAllBytes());
            }
        }
        return out;
    }

    private static Sandbox.Result run(Sandbox s, String... extra) throws IOException {
        Sandbox.Result r = s.run(s.args(extra));
        Check.eq(List.of(), SchemaCheck.report().validate(r.report()), "schema");
        String all = (r.stderr() + new String(r.report(), StandardCharsets.UTF_8)).toLowerCase(Locale.ROOT);
        for (String w : WORDS) {
            Check.isFalse(all.contains(w), "input word in report or log: " + w);
        }
        return r;
    }

    private static Map<String, byte[]> output(Sandbox s) throws IOException {
        List<String> l = TestPaths.listing(s.out);
        Check.eq(1, l.size(), "one output");
        return unzip(Files.readAllBytes(s.out.resolve(l.get(0))));
    }

    /** Where {@code ref}, written in member {@code from}, leads: a path in the archive, or null for a URL elsewhere. */
    private static String resolve(String from, String ref) {
        String path = ref.replaceAll("[?#].*", "");
        int slash = from.lastIndexOf('/');
        List<String> segs = new ArrayList<>(slash < 0 ? List.of() : List.of(from.substring(0, slash).split("/")));
        for (String seg : URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8).split("/")) {
            if (seg.equals("..")) {
                segs.remove(segs.size() - 1);
            } else if (!seg.equals(".") && !seg.isEmpty()) {
                segs.add(seg);
            }
        }
        return String.join("/", segs);
    }

    @Test
    public void membersAreRenamedAndEveryLinkStillResolves() throws Exception {
        try (Sandbox s = new Sandbox("Quillborne.zip", page().bytes())) {
            Sandbox.Result r = run(s);
            Check.eq(0, r.exit(), "exit; log " + r.stderr());
            Map<String, byte[]> out = output(s);
            List<String> names = new ArrayList<>(out.keySet());
            Check.eq(5, names.size(), "every member: " + names);
            String page = names.get(0);
            Check.isTrue(page.endsWith(".htm") && !page.contains("/"), "the page: " + page);
            String folder = page.substring(0, page.length() - ".htm".length()) + "_files/";
            for (String n : names.subList(1, names.size())) {
                Check.isTrue(n.startsWith(folder), "the companion folder follows the page: " + n);
            }
            for (String n : names) {
                String low = n.toLowerCase(Locale.ROOT);
                Check.isFalse(low.contains("quillborne") || low.contains("report") || low.contains("image")
                        || low.contains("filelist") || low.contains("colorschememapping"), "renamed: " + n);
                String body = new String(out.get(n), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
                for (String w : WORDS) {
                    Check.isFalse(body.contains(w), w + " survives in " + n);
                }
            }
            String html = new String(out.get(page), StandardCharsets.UTF_8);
            Matcher m = LINK.matcher(html);
            int links = 0;
            while (m.find()) {
                String target = resolve(page, m.group(1));
                Check.isTrue(out.containsKey(target), "page link " + m.group(1) + " leads to a member: " + names);
                links++;
            }
            Check.eq(4, links, "every link of the page: " + html);
            Check.isTrue(html.contains("%20"), "escapes stay where they were: " + html);
            String list = names.get(3);
            String xml = new String(out.get(list), StandardCharsets.UTF_8);
            Matcher h = Pattern.compile("HRef=\"([^\"]*)\"").matcher(xml);
            int hrefs = 0;
            while (h.find()) {
                Check.isTrue(out.containsKey(resolve(list, h.group(1))), "file list entry " + h.group(1) + ": " + names);
                hrefs++;
            }
            Check.eq(5, hrefs, "every entry of the file list: " + xml);
            Check.isTrue(xml.startsWith("<xml xmlns:o=\"" + OFFICE + "\">"), "the file list's markup stays: " + xml);
            String map = new String(out.get(names.get(4)), StandardCharsets.UTF_8);
            Check.isTrue(map.contains("<a:clrMap xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" bg1=\""),
                    "a DrawingML member keeps its markup: " + map);
            Check.isFalse(map.contains("bg1=\"lt1\""), "every value is scrambled, even an enumeration (D3 b): " + map);
            Map<?, ?> rep = (Map<?, ?>) MiniJson.parse(r.report());
            List<?> parts = (List<?>) rep.get("parts");
            Check.eq("file.text", ((Map<?, ?>) parts.get(3)).get("handler"), "XML members: file.text");
            Check.eq("scrambled", ((Map<?, ?>) parts.get(3)).get("action"), "XML members: scrambled");
        }
    }

    @Test
    public void aBaseUrlStopsLinksFromFollowingMembers() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("Quillborne.htm", ("<!DOCTYPE html><html><head><base href=\"https://plovercorp.example/\"></head><body>"
                + "<img src=\"Quillborne_files/a.png\"></body></html>").getBytes(StandardCharsets.UTF_8));
        z.add("Quillborne_files/a.png", ImageKit.png(2, 2, 8, 0, false, null));
        try (Sandbox s = new Sandbox("Quillborne.zip", z.bytes())) {
            Check.eq(0, run(s).exit(), "exit");
            Map<String, byte[]> out = output(s);
            List<String> names = new ArrayList<>(out.keySet());
            String html = new String(out.get(names.get(0)), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("src=\"([^\"]*)\"").matcher(html);
            Check.isTrue(m.find(), html);
            Check.isTrue(!m.group(1).startsWith(names.get(1).substring(0, names.get(1).indexOf('/'))),
                    "a link resolved against a base URL is not mapped to the member: " + html + " " + names);
        }
    }

    @Test
    public void theThemeAndEditDataAreRefusedOrLeftOut() throws Exception {
        ZipMaker z = page();
        z.add("Quillborne Report_files/themedata.thmx", theme());
        z.add("Quillborne Report_files/editdata.mso", new byte[] {'A', 'c', 't', 'i', 'v', 'e', 0, 0, 1, (byte) 0xF0,
            (byte) 0x9C, 0, 0, 0, 0x78, (byte) 0x9C, 3, 0, 0, 0, 0, 1, 0x40, 0x7F});
        try (Sandbox s = new Sandbox("Quillborne.zip", z.bytes())) {
            Sandbox.Result r = run(s);
            Check.eq(6, r.exit(), "the contract's default refuses an unknown member: " + r.stderr());
            Check.isTrue(r.stderr().startsWith("docsan: E0605 5"), "the theme, by index: " + r.stderr());
            Check.eq(List.of(), TestPaths.listing(s.out), "no output");
        }
        try (Sandbox s = new Sandbox("Quillborne.zip", z.bytes())) {
            Sandbox.Result r = run(s, "--unknown-members", "omit");
            Check.eq(10, r.exit(), "left out and listed: " + r.stderr());
            Map<String, byte[]> out = output(s);
            Check.eq(5, out.size(), "the five members with a handler: " + out.keySet());
            List<?> parts = (List<?>) ((Map<?, ?>) MiniJson.parse(r.report())).get("parts");
            Check.eq(7, parts.size(), "every input member listed");
            for (int i : new int[] {5, 6}) {
                Map<?, ?> p = (Map<?, ?>) parts.get(i);
                Check.eq("omitted", p.get("action"), "member " + i);
                Check.isTrue(p.get("path") == null, "no name for member " + i);
                Check.eq("policy:unknown_member", p.get("reason"), "reason");
            }
        }
    }

    @Test
    public void anXmlMemberOfAnotherVocabularyIsRefused() throws Exception {
        ZipMaker z = new ZipMaker();
        z.add("a.txt", "Quillborne".getBytes(StandardCharsets.UTF_8));
        z.add("invoice.xml", "<invoice><customer>Vantreck</customer></invoice>".getBytes(StandardCharsets.UTF_8));
        try (Sandbox s = new Sandbox("Quillborne.zip", z.bytes())) {
            Sandbox.Result r = run(s);
            Check.eq(6, r.exit(), "element names an author typed cannot stand: " + r.stderr());
            Check.isTrue(r.stderr().startsWith("docsan: E0611"), r.stderr());
        }
        try (Sandbox s = new Sandbox("Quillborne.zip", z.bytes())) {
            Sandbox.Result r = run(s, "--on-member-failure", "omit");
            Check.eq(10, r.exit(), "left out under omit: " + r.stderr());
            Check.eq(1, output(s).size(), "the text member stays");
        }
        // An XML member's extension is checked like any member's (CONTRACT 1.2, D6): .xml only.
        ZipMaker y = new ZipMaker();
        y.add("list.txt", ("<xml xmlns:o=\"" + OFFICE + "\"><o:File HRef=\"a.png\"/></xml>").getBytes(StandardCharsets.UTF_8));
        try (Sandbox s = new Sandbox("Quillborne.zip", y.bytes())) {
            Sandbox.Result r = run(s);
            Check.eq(3, r.exit(), "an XML member named .txt under strict: " + r.stderr());
        }
    }

    @Test
    public void aLinkInAnotherCaseOrToAMissingFileKeepsTheFolders() throws Exception {
        // b-F3a: a link that differs from the member's name only in case resolves when one member matches; a link to a
        // missing file in the companion folder keeps the folder's output name and scrambles the file name.
        ZipMaker z = new ZipMaker();
        z.add("Quillborne.htm", ("<!DOCTYPE html><html><body><img src=\"Quillborne_files/IMAGE001.PNG\">"
                + "<img src=\"Quillborne_files/vantreck.png\"></body></html>").getBytes(StandardCharsets.UTF_8));
        z.add("Quillborne_files/image001.png", ImageKit.png(2, 2, 8, 0, false, null));
        try (Sandbox s = new Sandbox("Quillborne.zip", z.bytes())) {
            Check.eq(0, run(s).exit(), "exit");
            Map<String, byte[]> out = output(s);
            List<String> names = new ArrayList<>(out.keySet());
            String html = new String(out.get(names.get(0)), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("src=\"([^\"]*)\"").matcher(html);
            Check.isTrue(m.find(), html);
            Check.eq(names.get(1), m.group(1), "the case-only difference resolves to the member");
            Check.isTrue(m.find(), html);
            String folder = names.get(1).substring(0, names.get(1).indexOf('/') + 1);
            Check.isTrue(m.group(1).startsWith(folder) && !m.group(1).toLowerCase(Locale.ROOT).contains("vantreck"),
                    "the missing file keeps the folder's name, its own is scrambled: " + m.group(1));
        }
    }
}
