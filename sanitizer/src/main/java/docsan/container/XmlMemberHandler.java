package docsan.container;

import docsan.core.Blob;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.rules.Kind;
import docsan.rules.Prefixes;
import docsan.rules.Rule;
import docsan.rules.RuleLoader;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.ScrambleFailure;
import docsan.url.UrlRewriter;
import docsan.xml.ElementPath;
import docsan.xml.Namespaces;
import docsan.xml.XmlEdit;
import docsan.xml.XmlRewriter;
import docsan.xml.XmlToken;
import docsan.xml.XmlVisitor;

import javax.xml.namespace.QName;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A well-formed XML member of a plain archive (D3, option b; work item M6-4): every text node, attribute value,
 * comment and instruction value is scrambled as text by the run's one engine. Nothing is kept by its meaning.
 *
 * <p><b>Names.</b> Element and attribute names, prefixes and instruction targets cannot be rewritten (D10: the lossless
 * rewriter changes values only), and an author can type them. So, as for package parts (PLAN.md 2.7, review M3-3-a),
 * a name is accepted only when a rule table names it ({@link #RULES}: DrawingML, VML with the {@code xml} root of a
 * VML drawing, and the Office web-page file list) in a namespace the specifications define
 * ({@link Namespaces#known}); a prefix only when it is conventional for its namespace ({@link Prefixes}). Anything
 * else is exit 6 ({@link LogCode#MARKUP_FOREIGN_NAME}) in every strictness. An XML file of any other vocabulary is
 * therefore refused, or left out under {@code --on-member-failure omit}.
 *
 * <p><b>Values.</b> A namespace declaration keeps a URI of {@link Namespaces}, any other is scrambled. An attribute
 * whose rule is {@code URL} is a link: a relative path that leads to another member of the archive is rewritten to that
 * member's output name ({@link UrlRewriter#member}), so a web page's {@code filelist.xml} still lists the renamed
 * files (hiding place H16); any other relative reference is scrambled as a relative path, an absolute one goes to the
 * placeholder host. Every other value is text.
 *
 * <p>Handler id {@code file.text}, action {@code scrambled}.
 */
public final class XmlMemberHandler implements Handler {
    /** A word of the report schema. */
    public static final String ID = "file.text";
    /** The rule tables whose names an XML member may use (after {@code xml.rules} and {@code mc.rules}). */
    static final List<String> RULES = List.of("dml", "vml", "webpage");

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Blob transform(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        return rewrite(in, ctx);
    }

    /** The sanitized bytes of the XML document {@code in}; links follow {@code ctx.siblings()} when it has a self. */
    public static Blob rewrite(Blob in, HandlerContext ctx) throws SanitizeException, IOException {
        ctx.budget().tick();
        Visitor v = new Visitor(RuleLoader.load(RULES.toArray(new String[0])), ctx);
        try {
            return Blob.of(XmlRewriter.rewrite(in.bytes(), v, ctx.budget()).bytes());
        } catch (ScrambleFailure f) {
            throw f.reason();
        }
    }

    /** What a log number says the refused thing is (as {@code RuleVisitor}'s). */
    static final int ELEMENT = 1;
    static final int ATTRIBUTE = 2;
    static final int INSTRUCTION = 4;
    static final int PREFIX = 5;

    private static final class Visitor implements XmlVisitor {
        private final RuleSet rules;
        private final ScrambleEngine engine;
        private final KeptTokens kept;
        private final UrlRewriter urls;
        private final RenameMap siblings;
        private final int partIndex;
        private final Set<String> names = new HashSet<>();

        Visitor(RuleSet rules, HandlerContext ctx) {
            this.rules = rules;
            this.engine = ctx.engine();
            this.kept = ctx.kept();
            this.urls = new UrlRewriter(engine, kept);
            this.siblings = ctx.siblings();
            this.partIndex = RuleVisitor.policy(ctx).partIndex();
            kept.keep(RuleVisitor.MARKUP_WORDS);
        }

        @Override
        public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) throws SanitizeException {
            QName el = e.name();
            for (XmlToken.Attr a : e.attributes()) {
                if (a.declaration() && !Prefixes.acceptable(a.rawName().equals("xmlns") ? ""
                        : a.name().getLocalPart(), a.value())) {
                    throw foreign(PREFIX);
                }
            }
            if (!known(el, el.getNamespaceURI()) || !rules.knows(el)) {
                throw foreign(ELEMENT);
            }
            keepName(e.rawName());
            for (int i = 0; i < e.attributes().size(); i++) {
                XmlToken.Attr a = e.attributes().get(i);
                String v;
                if (a.declaration()) {
                    if (Namespaces.known(a.value())) {
                        kept.keep(a.value(), Kind.KEEP_NS.name());
                        v = a.value();
                    } else {
                        v = engine.text(a.value());
                    }
                } else {
                    QName an = a.name();
                    String uri = an.getNamespaceURI().isEmpty() ? el.getNamespaceURI() : an.getNamespaceURI();
                    if (!known(an, uri)) {
                        throw foreign(ATTRIBUTE);
                    }
                    Rule r = rules.attrRule(null, el, an);
                    v = r != null && r.kind() == Kind.URL ? link(a.value()) : engine.text(a.value());
                }
                keepName(a.rawName());
                if (!v.equals(a.value())) {
                    edit.replaceAttr(i, v);
                }
            }
        }

        /** Whether {@code name} may stand in the output: named by the rules, in a namespace the specifications define. */
        private boolean known(QName name, String uri) {
            return rules.knowsName(name) && (uri.isEmpty() || Namespaces.known(uri));
        }

        /** A link to another member, or a URL elsewhere (see the class comment). */
        private String link(String value) {
            if (value.isBlank()) {
                return value;
            }
            if (UrlRewriter.absolute(value)) {
                return urls.external(value);
            }
            String self = siblings.self();
            if (self != null) {
                String m = urls.member(value, self, siblings::outputNameFolding);
                if (m != null) {
                    return m;
                }
            }
            return urls.relative(value);
        }

        @Override
        public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) throws SanitizeException {
            String v = engine.text(t.value());
            if (!v.equals(t.value())) {
                edit.replaceText(v);
            }
        }

        @Override
        public void comment(XmlToken.Comment c, ElementPath path, XmlEdit edit) throws SanitizeException {
            String v = engine.text(c.value());
            if (!v.equals(c.value())) {
                edit.replaceText(v);
            }
        }

        @Override
        public void pi(XmlToken.Pi p, ElementPath path, XmlEdit edit) throws SanitizeException {
            if (rules.instruction(p.target()) == null) {
                throw foreign(INSTRUCTION);
            }
            keepName(p.target());
            String v = engine.text(p.value());
            if (!v.equals(p.value())) {
                edit.replaceText(v);
            }
        }

        private void keepName(String raw) throws SanitizeException {
            if (names.add(raw)) {
                int colon = raw.indexOf(':');
                if (colon > 0 && !Prefixes.acceptable(raw.substring(0, colon))) {
                    throw foreign(PREFIX);
                }
                kept.keep(raw);
            }
        }

        private SanitizeException foreign(int what) {
            return new SanitizeException(ExitCode.POLICY_VIOLATION, LogCode.MARKUP_FOREIGN_NAME, partIndex, what);
        }
    }
}
