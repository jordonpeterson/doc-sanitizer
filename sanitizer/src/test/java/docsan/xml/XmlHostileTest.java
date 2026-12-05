package docsan.xml;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.Limits;
import docsan.core.RunBudget;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

import static docsan.xml.XmlKit.refuses;

/** Hostile XML ends with a contract exit code, fast and with bounded memory; never exit 70 (M3-1). */
public class XmlHostileTest {
    private static final long FAST_MILLIS = 5_000;

    private static byte[] bytes(StringBuilder b) {
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void refusedFast(ExitCode code, LogCode reason, byte[] part, String what) {
        long t0 = System.nanoTime();
        refuses(code, reason, () -> XmlOracle.check(part, Budget.unlimited()), what);
        refuses(code, reason, () -> XmlRewriter.rewrite(part, new XmlKit.AllValues(XmlKit::shift), Budget.unlimited()),
                what + " (rewrite)");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(ms < FAST_MILLIS, what + " took " + ms + " ms");
    }

    private static StringBuilder nested(int depth) {
        StringBuilder b = new StringBuilder(depth * 7);
        b.append("<a>".repeat(depth)).append("</a>".repeat(depth));
        return b;
    }

    @Test
    public void deepNesting() throws Exception {
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_DEPTH, bytes(nested(1_000_000)), "a million levels");
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_DEPTH, bytes(nested(XmlScanner.MAX_DEPTH + 1)),
                "one level too many");
        Check.eq((long) XmlScanner.MAX_DEPTH,
                XmlOracle.check(bytes(nested(XmlScanner.MAX_DEPTH)), Budget.unlimited()).elements(),
                "the deepest allowed nesting passes the scanner and StAX");
    }

    private static StringBuilder attributes(int n) {
        StringBuilder b = new StringBuilder("<r");
        for (int i = 0; i < n; i++) {
            b.append(" a").append(i).append("='").append(i).append('\'');
        }
        return b.append("/>");
    }

    @Test
    public void hugeAttributeCounts() throws Exception {
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_ATTRIBUTES, bytes(attributes(1_000_000)),
                "a million attributes");
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_ATTRIBUTES, bytes(attributes(XmlScanner.MAX_ATTRIBUTES + 1)),
                "one attribute too many");
        Check.eq((long) XmlScanner.MAX_ATTRIBUTES,
                XmlOracle.check(bytes(attributes(XmlScanner.MAX_ATTRIBUTES)), Budget.unlimited()).attributes(),
                "the most attributes allowed pass the scanner and StAX");
        StringBuilder decls = new StringBuilder("<r");
        for (int i = 0; i < XmlScanner.MAX_ATTRIBUTES + 1; i++) {
            decls.append(" xmlns:p").append(i).append("='urn:").append(i).append('\'');
        }
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_ATTRIBUTES, bytes(decls.append("/>")),
                "declarations count as attributes");
    }

    @Test
    public void enormousNames() throws Exception {
        String big = "n".repeat(20_000_000);
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_NAME, bytes(new StringBuilder("<").append(big).append("/>")),
                "element name");
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_NAME,
                bytes(new StringBuilder("<r ").append(big).append("='1'/>")), "attribute name");
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_NAME,
                bytes(new StringBuilder("<r><?").append(big).append("?></r>")), "instruction target");
        String max = "n".repeat(XmlScanner.MAX_NAME);
        String limitDoc = "<" + max + " " + max.replace('n', 'm') + "='1'><?" + max + " x?></" + max + ">";
        Check.eq(1L, XmlOracle.check(limitDoc.getBytes(StandardCharsets.UTF_8), Budget.unlimited()).elements(),
                "the longest names allowed pass the scanner and StAX");
    }

    @Test
    public void billionLaughs() {
        StringBuilder dtd = new StringBuilder("<?xml version='1.0'?><!DOCTYPE lolz [<!ENTITY lol0 'lol'>");
        for (int i = 1; i < 10; i++) {
            dtd.append("<!ENTITY lol").append(i).append(" '").append(("&lol" + (i - 1) + ";").repeat(10)).append("'>");
        }
        dtd.append("]><lolz>&lol9;</lolz>");
        refusedFast(ExitCode.CORRUPT_INPUT, LogCode.XML_DOCTYPE, bytes(dtd), "with a DTD");
        StringBuilder noDtd = new StringBuilder("<lolz>").append("&lol9;".repeat(1_000_000)).append("</lolz>");
        refusedFast(ExitCode.CORRUPT_INPUT, LogCode.XML_MALFORMED, bytes(noDtd), "without a DTD: undeclared");
        refusedFast(ExitCode.CORRUPT_INPUT, LogCode.XML_MALFORMED,
                bytes(new StringBuilder("<r>&").append("x".repeat(10_000_000)).append(";</r>")), "a huge reference");
    }

    /** Review M3-1-a item 1: one value is bounded on its own (exit 8), so a part at the size bound fits the heap. */
    @Test
    public void hugeValues() {
        int n = XmlScanner.MAX_VALUE_CHARS + 1;
        String big = "\u65e5" + "a".repeat(n);
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_VALUE, bytes(new StringBuilder("<r>").append(big).append("</r>")),
                "text");
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_VALUE,
                bytes(new StringBuilder("<r a='").append(big).append("'/>")), "attribute");
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_VALUE,
                bytes(new StringBuilder("<r><!--").append(big).append("--></r>")), "comment");
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_VALUE,
                bytes(new StringBuilder("<r><?p ").append(big).append("?></r>")), "instruction");
        String half = "a".repeat(n / 2 + 1);
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_VALUE,
                bytes(new StringBuilder("<r>").append(half).append("<![CDATA[").append(half).append("]]></r>")),
                "one text node across a section");
        refuses(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_VALUE,
                () -> XmlRewriter.rewrite(bytes(new StringBuilder("<r>a</r>")),
                        new XmlKit.AllValues(v -> "b".repeat(n)), Budget.unlimited()), "a value the visitor asks for");
    }

    @Test
    public void oversizedPart() {
        byte[] part = new byte[XmlScanner.MAX_PART_BYTES + 1];
        refusedFast(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_XML_PART, part, "over the part bound");
    }

    /** Many small constructs: every search is bounded by its construct, so time stays linear. */
    @Test
    public void manySmallConstructsStayLinear() throws Exception {
        StringBuilder b = new StringBuilder("<r>");
        for (int i = 0; i < 200_000; i++) {
            b.append("<!-- c --><?p d?><![CDATA[x]]>&#65;<e a='&amp;'/>");
        }
        b.append("</r>");
        byte[] part = bytes(b);
        long t0 = System.nanoTime();
        XmlRewriter.Result r = XmlRewriter.rewrite(part, new XmlKit.AllValues(XmlKit::shift), Budget.unlimited());
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Check.isTrue(r.changed(), "rewritten");
        Check.eq(200_001L, r.counts().elements(), "elements");
        Check.isTrue(ms < 4 * FAST_MILLIS, "a " + part.length + "-byte part took " + ms + " ms");
    }

    /** The run's timeout reaches the scanner and the oracle: exit 8, not a hang. */
    @Test
    public void timeoutReachesTheScanner() {
        AtomicLong now = new AtomicLong(0);
        RunBudget budget = RunBudget.start(Limits.DEFAULTS.withTimeoutMillis(1), 0, now::get);
        now.set(10_000_000_000L);
        byte[] part = bytes(new StringBuilder("<r>").append("x ".repeat(200_000)).append("</r>"));
        refuses(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TIMEOUT, () -> XmlOracle.check(part, budget), "scanner ticks");
        byte[] events = bytes(new StringBuilder("<r>").append("<e/>".repeat(5_000)).append("</r>"));
        refuses(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_TIMEOUT, () -> XmlOracle.count(events, budget), "oracle ticks");
    }
}
