package docsan.ooxml.wml;

import docsan.container.HandlerContext;
import docsan.core.Blob;
import docsan.core.SanitizeException;
import docsan.opc.ContentTypes;
import docsan.opc.OpcPackage;
import docsan.opc.PackagePlan;
import docsan.rules.Kind;
import docsan.rules.ValueRewriter;
import docsan.xml.ElementPath;
import docsan.xml.XmlScanner;
import docsan.xml.XmlToken;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The {@code STYLE_ID} kind (PLAN.md D9 and 3i "Built-in style names", as amended in review M3-6-a; work item
 * M3-6), one per package.
 *
 * <p>A WordprocessingML style is defined once, in a styles part ({@code w:styles/w:style}, ECMA-376 Part 1, the
 * clause on style), and referenced by its ID from every part (paragraph, run and table styles, numbering, other
 * styles, settings), often from parts the package holds before the styles part. So every styles part of the package
 * is read first ({@link PackagePlan#read}), and each ID and name a style marked {@code customStyle} has is recorded.
 *
 * <p>A value is kept only when
 * <ul>
 *   <li>it is on the fixed table of application built-in styles ({@code docsan/ooxml/wml/builtin-styles.txt}: Word's
 *       primary style names from [MS-OE376], the IDs Word writes for them, LibreOffice's export names), as an ID
 *       ({@code id}) or as a name ({@code name}: a style's name and a latent style's name), exactly as written;</li>
 *   <li>no style of any styles part of the package that has it as its ID or name is marked {@code customStyle};
 *       and</li>
 *   <li>it holds no deny-list entry.</li>
 * </ul>
 * "Not marked custom" alone is not enough: LibreOffice writes user-defined styles without {@code customStyle}
 * (review M3-6-a finding 1). Anything else is scrambled as a name ({@link ValueRewriter#name}): IDs in one scope and
 * names in another, so the same ID maps the same in its definition and in every reference, in every part of the
 * document (D9: "consistently in all references"). When the plan has no reader (a plan made outside the package
 * handler), nothing is known to be custom and only the table decides.
 */
public final class StyleIds {
    /** The rule arguments this rewriter is plugged for. */
    public static final List<String> ARGUMENTS = List.of("id", "name");
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final QName STYLES = new QName(W, "styles");
    private static final QName STYLE = new QName(W, "style");
    private static final QName NAME = new QName(W, "name");
    private static final QName STYLE_ID = new QName(W, "styleId");
    private static final QName CUSTOM = new QName(W, "customStyle");
    private static final QName VAL = new QName(W, "val");
    /** Styles parts: ECMA-376 Part 1, the Style Definitions part; Word 2010's copy with effects ([MS-DOCX]). */
    private static final Set<String> STYLE_PARTS = Set.of(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml",
            "application/vnd.ms-word.styleswitheffects+xml");
    /** ST_OnOff true values (ECMA-376 Part 1, ST_OnOff). */
    private static final Set<String> TRUE = Set.of("1", "true", "on");
    /** The table of built-in IDs and names: "id" or "name", a tab, the value. */
    private static final Set<String> BUILT_IN = table();
    static final String ID_SCOPE = "style-id";
    static final String NAME_SCOPE = "style-name";

    /** IDs and names a style marked customStyle has, in any styles part of the package. */
    private final Set<String> customIds = new HashSet<>();
    private final Set<String> customNames = new HashSet<>();
    private boolean loaded;

    /** Reads every styles part of {@code plan}'s package, once. */
    void load(PackagePlan plan, HandlerContext ctx) throws SanitizeException, IOException {
        if (loaded) {
            return;
        }
        loaded = true;
        for (OpcPackage.Member m : plan.pkg().members()) {
            if (m.kind() != OpcPackage.Kind.PART || plan.removed(m.index())
                    || !STYLE_PARTS.contains(ContentTypes.mediaType(m.contentType()))) {
                continue;
            }
            Blob b = plan.read(m);
            if (b != null) {
                scan(b.bytes(), ctx.budget());
            }
        }
    }

    /** Records the styles of one styles part. */
    void scan(byte[] part, docsan.core.Budget budget) throws SanitizeException {
        XmlScanner.Cursor c = XmlScanner.cursor(XmlScanner.decode(part), budget);
        ElementPath path = c.path();
        String id = null;
        Boolean builtIn = null;
        for (XmlToken t; (t = c.next()) != null; ) {
            if (t instanceof XmlToken.Start s) {
                if (s.name().equals(STYLE) && STYLES.equals(path.parent())) {
                    id = null;
                    boolean custom = false;
                    for (XmlToken.Attr a : s.attributes()) {
                        if (a.name().equals(STYLE_ID)) {
                            id = a.value();
                        } else if (a.name().equals(CUSTOM)) {
                            custom = TRUE.contains(a.value().strip());
                        }
                    }
                    builtIn = !custom;
                    if (id != null && custom) {
                        customIds.add(id);
                    }
                } else if (s.name().equals(NAME) && builtIn != null && STYLE.equals(path.parent())
                        && path.depth() == 3) {
                    for (XmlToken.Attr a : s.attributes()) {
                        if (a.name().equals(VAL) && !builtIn) {
                            customNames.add(a.value());
                        }
                    }
                }
            } else if (t instanceof XmlToken.End e && e.name().equals(STYLE) && path.depth() == 2) {
                builtIn = null;
            }
        }
    }

    /** The value {@code value} of a {@code STYLE_ID argument} rule becomes. */
    String rewrite(String argument, String value, ValueRewriter values, docsan.leak.KeptTokens kept) {
        boolean keep = switch (argument) {
            case "id" -> !customIds.contains(value);
            case "name" -> !customNames.contains(value);
            default -> throw new IllegalArgumentException("not a STYLE_ID argument");
        };
        if (keep && builtIn(argument, value) && !values.engine().denied(value)) {
            kept.keep(value, Kind.STYLE_ID.name());
            return value;
        }
        return values.name(argument.equals("id") ? ID_SCOPE : NAME_SCOPE, value);
    }

    /** Whether {@code value} is on the built-in table as an ID ({@code kind} "id") or a name ("name"). */
    static boolean builtIn(String kind, String value) {
        return BUILT_IN.contains(kind + "\t" + value);
    }

    private static Set<String> table() {
        Set<String> out = new HashSet<>();
        try (InputStream in = StyleIds.class.getResourceAsStream("/docsan/ooxml/wml/builtin-styles.txt")) {
            if (in == null) {
                throw new IllegalStateException("no built-in style table");
            }
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.split("\t", -1);
                if (f.length != 3 || !(f[0].equals("id") || f[0].equals("name")) || f[1].isEmpty()) {
                    throw new IllegalStateException("built-in style table: bad line");
                }
                out.add(f[0] + "\t" + f[1]);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Set.copyOf(out);
    }
}
