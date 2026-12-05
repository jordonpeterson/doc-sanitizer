package docsan.scramble;

import java.util.Set;

/**
 * File extensions {@link ScrambleEngine#memberName} keeps (CONTRACT 1.3 "Extension ... kept"). Each is a file-type
 * name defined by a format specification or a registry, not a word an author chose: the formats the contract
 * supports and their templates (CONTRACT 1.2), the parts and media OOXML packages and saved web pages carry
 * (ECMA-376 Part 2 and the media types they reference), and plain-text kinds D6 accepts as {@code txt}. Matched
 * without regard to case; the original spelling is kept. Any other extension is scrambled with the stem.
 */
final class MemberExtensions {
    private MemberExtensions() {
    }

    static final Set<String> KNOWN = Set.of(
            // CONTRACT 1.2 formats, macro-enabled variants and templates
            "docx", "docm", "dotx", "dotm", "xlsx", "xlsm", "xltx", "xltm", "xlsb", "pptx", "pptm", "potx", "potm",
            "ppsx", "ppsm", "sldx", "thmx", "zip",
            // web pages and their companion files
            "html", "htm", "xhtml", "mht", "mhtml", "css", "js", "mso",
            // package parts
            "xml", "rels", "bin", "vml", "xsd", "xsl", "xslt", "dat", "odttf", "fntdata", "ttf", "otf", "woff",
            "woff2", "eot",
            // plain text (D6)
            "txt", "csv", "tsv", "log", "md", "json",
            // images
            "png", "jpg", "jpeg", "jpe", "jfif", "gif", "bmp", "dib", "tif", "tiff", "emf", "wmf", "emz", "wmz",
            "svg", "ico", "webp", "wdp", "jxr", "hdp", "pcx", "pict", "pct",
            // audio and video
            "mp3", "mp4", "m4a", "m4v", "wav", "wma", "wmv", "avi", "mov", "mpg", "mpeg", "mid", "midi", "aac",
            "ogg");
}
