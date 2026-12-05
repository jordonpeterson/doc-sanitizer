package docsan.xml;

/** Character classes of XML 1.0 (Fifth Edition), section 2.2 and 2.3. Code points, not chars. */
final class XmlChars {
    private XmlChars() {
    }

    /** {@code Char}: what an XML 1.0 document may contain at all, literally or by reference. */
    static boolean isChar(int cp) {
        return cp == 0x9 || cp == 0xA || cp == 0xD
                || (cp >= 0x20 && cp <= 0xD7FF)
                || (cp >= 0xE000 && cp <= 0xFFFD)
                || (cp >= 0x10000 && cp <= 0x10FFFF);
    }

    /** {@code S}. */
    static boolean isSpace(int c) {
        return c == 0x20 || c == 0x9 || c == 0xA || c == 0xD;
    }

    /** {@code NameStartChar}. */
    static boolean isNameStart(int c) {
        return c == ':' || (c >= 'A' && c <= 'Z') || c == '_' || (c >= 'a' && c <= 'z')
                || (c >= 0xC0 && c <= 0xD6) || (c >= 0xD8 && c <= 0xF6) || (c >= 0xF8 && c <= 0x2FF)
                || (c >= 0x370 && c <= 0x37D) || (c >= 0x37F && c <= 0x1FFF) || (c >= 0x200C && c <= 0x200D)
                || (c >= 0x2070 && c <= 0x218F) || (c >= 0x2C00 && c <= 0x2FEF) || (c >= 0x3001 && c <= 0xD7FF)
                || (c >= 0xF900 && c <= 0xFDCF) || (c >= 0xFDF0 && c <= 0xFFFD) || (c >= 0x10000 && c <= 0xEFFFF);
    }

    /** {@code NameChar}. */
    static boolean isNameChar(int c) {
        return isNameStart(c) || c == '-' || c == '.' || (c >= '0' && c <= '9') || c == 0xB7
                || (c >= 0x300 && c <= 0x36F) || (c >= 0x203F && c <= 0x2040);
    }

    private static final String[][] PREDEFINED = {
            {"lt;", "<"}, {"gt;", ">"}, {"amp;", "&"}, {"apos;", "'"}, {"quot;", "\""}};

    /**
     * Decodes the reference starting with the {@code &} at {@code at} into {@code v} and returns the index after it,
     * or -1 when it is not a well-formed reference to a legal character or a predefined entity. With no DTD, no
     * other entity is declared (XML 1.0, 4.1, WFC: Entity Declared).
     */
    static int reference(CharSequence t, int at, StringBuilder v) {
        int len = t.length();
        int p = at + 1;
        if (p < len && t.charAt(p) == '#') {
            p++;
            int radix = 10;
            if (p < len && t.charAt(p) == 'x') {
                radix = 16;
                p++;
            }
            int digits = p;
            int cp = 0;
            while (p < len && t.charAt(p) < 0x80 && Character.digit(t.charAt(p), radix) >= 0) {
                cp = cp * radix + Character.digit(t.charAt(p), radix);
                if (cp > 0x10FFFF) {
                    return -1;
                }
                p++;
            }
            if (p == digits || p >= len || t.charAt(p) != ';' || !isChar(cp)) {
                return -1;
            }
            v.appendCodePoint(cp);
            return p + 1;
        }
        for (String[] e : PREDEFINED) {
            if (startsWith(t, p, e[0])) {
                v.append(e[1]);
                return p + e[0].length();
            }
        }
        return -1;
    }

    static boolean startsWith(CharSequence t, int at, String s) {
        if (at < 0 || at + s.length() > t.length()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (t.charAt(at + i) != s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** An NCName of Namespaces in XML: a Name without a colon. */
    static boolean isNcName(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (cp == ':' || !(i == 0 ? isNameStart(cp) : isNameChar(cp))) {
                return false;
            }
            i += Character.charCount(cp);
        }
        return true;
    }
}
