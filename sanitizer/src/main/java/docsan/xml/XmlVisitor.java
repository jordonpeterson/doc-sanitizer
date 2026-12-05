package docsan.xml;

import docsan.core.SanitizeException;

/**
 * What a part handler implements (PLAN.md 2.2, frozen after M3-1). {@link XmlRewriter} calls it once per start tag,
 * end tag and text node, and once per comment and processing instruction wherever they stand (before and after the
 * root element too, with an empty path), in document order; an edit made through {@link XmlEdit} replaces that
 * value and nothing else.
 *
 * <p>A text node is the character data, references and CDATA sections between two pieces of other markup, given as
 * one {@link XmlToken.Text} whose value is their concatenation. Whitespace outside the root element is not offered.
 *
 * <p>Comments and processing instructions have no default on purpose: what to do with them is each handler's
 * decision (default-deny). A value left as it is goes to the output as it is; the self-check (PLAN.md 2.8) is the
 * backstop, not a policy.
 */
public interface XmlVisitor {
    /** A start tag; {@code path} ends with this element. {@code e.attributes()} indexes {@link XmlEdit#replaceAttr}. */
    void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException;

    /** A text node; {@code path} ends with the enclosing element. */
    void text(XmlToken.Text t, ElementPath path, XmlEdit edit) throws SanitizeException;

    /** A comment, inside or outside the root element; {@link XmlEdit#replaceText} replaces its body. */
    void comment(XmlToken.Comment c, ElementPath path, XmlEdit edit) throws SanitizeException;

    /**
     * A processing instruction; {@link XmlEdit#replaceText} replaces its data (the target is kept). Those before or
     * after the root element are offered too, with an empty path.
     */
    void pi(XmlToken.Pi p, ElementPath path, XmlEdit edit) throws SanitizeException;

    /** An end tag; {@code path} still ends with the element being closed. */
    default void end(XmlToken.End e, ElementPath path) throws SanitizeException {
    }
}
