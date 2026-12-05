package docsan.xml;

/**
 * Changes a visitor asks for (PLAN.md 2.2, frozen after M3-1). Values are decoded values: the rewriter escapes what
 * must be escaped so that a parser reading the output reports exactly the value given, and writes every character
 * of the value that equals the input's at the same position exactly as the input wrote it.
 *
 * <p>Only the method that fits the token is allowed: {@link #replaceAttr} for a start tag, {@link #replaceText} for
 * a text node, a comment or a processing instruction. A later call for the same value replaces an earlier one.
 */
public interface XmlEdit {
    /** Replaces the decoded value of attribute {@code attrIndex} of the start tag. */
    void replaceAttr(int attrIndex, String decodedValue);

    /** Replaces the decoded value of the text node, the comment body or the instruction's data. */
    void replaceText(String decodedValue);
}
