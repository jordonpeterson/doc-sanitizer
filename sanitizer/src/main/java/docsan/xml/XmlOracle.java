package docsan.xml;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;

/**
 * The well-formedness oracle of D10: the JDK's StAX parser, with DTDs and external entities off, reads a part that
 * the lossless scanner has already accepted, and must count the same elements, attributes and namespace
 * declarations. {@link #check} runs both on an input part; {@link XmlRewriter} runs StAX again on its output.
 *
 * <p>The scanner always goes first. It refuses a document type declaration before StAX could see one, enforces the
 * size, depth, attribute and name bounds with exit 8, and decodes strictly, so StAX is only ever given well-encoded
 * bytes within the bounds (its own limits are set to the same values as a second fence). Exception messages are
 * never read: the parser quotes input in them (spike 3).
 */
public final class XmlOracle {
    private static final int TICK_EVENTS = 1024;

    private XmlOracle() {
    }

    /**
     * Checks an input part: decoded and scanned by {@link XmlScanner}, then parsed by StAX; the counts must agree.
     * Exit 5 when StAX rejects what the scanner accepted, or counts differently: two parsers disagreeing about a
     * part is a reason to refuse it, whatever the cause.
     */
    public static XmlScanner.Counts check(byte[] part, Budget budget) throws SanitizeException {
        return check(part, XmlScanner.decode(part), budget);
    }

    /** {@link #check(byte[], Budget)} for a part already decoded as {@code s}. */
    static XmlScanner.Counts check(byte[] part, XmlScanner.Source s, Budget budget) throws SanitizeException {
        XmlScanner.Counts mine = XmlScanner.check(s, budget);
        XmlScanner.Counts theirs = count(part, budget);
        if (!mine.equals(theirs)) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_ORACLE_DISAGREES);
        }
        return mine;
    }

    /** StAX's counts for {@code part}; exit 5 when it does not parse. Only for bytes the scanner has accepted. */
    static XmlScanner.Counts count(byte[] part, Budget budget) throws SanitizeException {
        XMLStreamReader r = null;
        try {
            r = factory().createXMLStreamReader(new ByteArrayInputStream(part));
            long elements = 0;
            long attributes = 0;
            long declarations = 0;
            long events = 0;
            while (r.hasNext()) {
                int ev = r.next();
                if (++events % TICK_EVENTS == 0) {
                    budget.tick();
                }
                switch (ev) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        elements++;
                        attributes += r.getAttributeCount();
                        declarations += r.getNamespaceCount();
                    }
                    case XMLStreamConstants.DTD, XMLStreamConstants.ENTITY_REFERENCE,
                         XMLStreamConstants.ENTITY_DECLARATION, XMLStreamConstants.NOTATION_DECLARATION ->
                            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_DOCTYPE);
                    default -> {
                    }
                }
            }
            return new XmlScanner.Counts(elements, attributes, declarations);
        } catch (XMLStreamException | RuntimeException e) {
            throw new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.XML_ORACLE_REJECTS);
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (XMLStreamException e) {
                    // nothing held
                }
            }
        }
    }

    private static XMLInputFactory factory() {
        XMLInputFactory f = XMLInputFactory.newDefaultFactory();
        f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
        f.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        f.setProperty(XMLInputFactory.IS_COALESCING, false);
        f.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        f.setProperty("jdk.xml.maxElementDepth", String.valueOf(XmlScanner.MAX_DEPTH));
        f.setProperty("jdk.xml.elementAttributeLimit", String.valueOf(XmlScanner.MAX_ATTRIBUTES));
        f.setProperty("jdk.xml.maxXMLNameLimit", String.valueOf(XmlScanner.MAX_NAME));
        f.setXMLReporter((message, type, info, location) -> {
            // never printed: the parser's messages quote the input
        });
        f.setXMLResolver((publicId, systemId, base, namespace) -> {
            throw new XMLStreamException("no external entities");
        });
        return f;
    }
}
