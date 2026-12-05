package docsan.xml;

import javax.xml.namespace.QName;
import java.util.List;

/**
 * One piece of an XML part, as {@link XmlScanner} finds it (PLAN.md 2.2, D10). {@link #start()} and {@link #end()}
 * are the token's character span in the decoded part (the part's text after its byte-order mark), so the span
 * {@code text.substring(start, end)} is exactly the token's markup as written. Values are decoded as an XML
 * processor reports them: references resolved, line ends normalized, attribute whitespace normalized.
 */
public sealed interface XmlToken
        permits XmlToken.Start, XmlToken.End, XmlToken.Text, XmlToken.CData, XmlToken.Comment, XmlToken.Pi,
                XmlToken.Decl {
    int start();

    int end();

    /**
     * An attribute of a start tag. Not a token: it belongs to its {@link Start}.
     *
     * @param rawName     the name as written ({@code w:val})
     * @param name        the expanded name; a namespace declaration has the XMLNS namespace and its prefix as local
     *                    part ({@code xmlns} for the default declaration)
     * @param nameStart   where the name starts
     * @param valueStart  first character inside the quotes
     * @param valueEnd    the closing quote
     * @param quote       {@code '"'} or {@code '\''}
     * @param value       the decoded value
     * @param declaration a namespace declaration ({@code xmlns}, {@code xmlns:p})
     */
    record Attr(String rawName, QName name, int nameStart, int valueStart, int valueEnd, char quote, String value,
                boolean declaration) {
    }

    /** A start tag or an empty-element tag. An empty element is followed by an {@link End} of zero width. */
    record Start(int start, int end, String rawName, QName name, List<Attr> attributes, boolean empty)
            implements XmlToken {
        public Start {
            attributes = List.copyOf(attributes);
        }
    }

    /** An end tag; for an empty-element tag, a zero-width token at the tag's end. */
    record End(int start, int end, String rawName, QName name) implements XmlToken {
    }

    /** Character data and references between markup. Inside the root element it is content. */
    record Text(int start, int end, String value) implements XmlToken {
    }

    /** A CDATA section; {@link #value()} is what lies between {@code <![CDATA[} and {@code ]]>}. */
    record CData(int start, int end, String value) implements XmlToken {
    }

    /** A comment; {@link #value()} is what lies between {@code <!--} and {@code -->}. */
    record Comment(int start, int end, String value) implements XmlToken {
    }

    /** A processing instruction; {@link #value()} is its data after the target and the space that follows it. */
    record Pi(int start, int end, String target, String value) implements XmlToken {
    }

    /** The XML declaration. {@code encoding} and {@code standalone} are null when absent. */
    record Decl(int start, int end, String version, String encoding, String standalone) implements XmlToken {
    }
}
