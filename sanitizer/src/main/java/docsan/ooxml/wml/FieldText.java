package docsan.ooxml.wml;

import docsan.core.Budget;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.rules.Kind;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.text.Units;
import docsan.xml.ElementPath;
import docsan.xml.XmlEdit;
import docsan.xml.XmlRewriter;
import docsan.xml.XmlToken;
import docsan.xml.XmlVisitor;

import javax.xml.namespace.QName;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Complex fields of one WordprocessingML part (ECMA-376 Part 1, 17.16.2: {@code w:fldChar} begin, instruction,
 * separate, result, end): an instruction is written in one or more {@code w:instrText} (or, deleted,
 * {@code w:delInstrText}) text nodes, split wherever the application cut its runs, possibly in the middle of the field
 * type or a bookmark name, and may hold whole nested fields between its pieces. So the instruction can only be read
 * whole, and each piece can only be rewritten once the whole is known.
 *
 * <p>{@link #collect} reads the part first, without changing it: it follows the {@code fldChar} nesting, joins each
 * field's pieces (with {@link FieldCodes#NESTED} where a nested field stands), rewrites the joined instruction
 * ({@link FieldCodes#rewrite}, which keeps its length) and cuts the result back into the pieces. Pieces outside any
 * field's instruction (a lone {@code w:instrText}, a field left unbalanced) are rewritten as instructions of their
 * own. {@link Visitor} then writes the pieces, node by node and in the same order, while the part is rewritten by its
 * rules; any other node goes to {@link RuleVisitor} as before. Every piece keeps its length (a text node, F5).
 */
final class FieldText {
    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final QName INSTR_TEXT = new QName(W, "instrText");
    static final QName DEL_INSTR_TEXT = new QName(W, "delInstrText");
    static final QName FLD_CHAR = new QName(W, "fldChar");
    static final QName FLD_CHAR_TYPE = new QName(W, "fldCharType");

    private static final byte[] MARK = "instrText".getBytes(StandardCharsets.US_ASCII);

    private FieldText() {
    }

    /** Whether {@code part} may hold an instruction text node: it names one, or it is not UTF-8 (UTF-16 parts). */
    static boolean mayHold(byte[] part) {
        if (part.length >= 2 && (part[0] == 0 || part[1] == 0 || (part[0] & 0xFF) >= 0xFE)) {
            return true;
        }
        outer:
        for (int i = 0; i + MARK.length <= part.length; i++) {
            for (int j = 0; j < MARK.length; j++) {
                if (part[i + j] != MARK[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /** The rewritten instruction pieces of {@code part}, in document order; empty when it holds none. */
    static List<String> collect(byte[] part, FieldCodes codes, KeptTokens kept, Budget budget)
            throws SanitizeException {
        if (!mayHold(part)) {
            return List.of();
        }
        Collector c = new Collector(codes, kept);
        XmlRewriter.rewrite(part, c, budget);
        c.finish();
        return c.outputs;
    }

    static boolean instruction(QName element) {
        return INSTR_TEXT.equals(element) || DEL_INSTR_TEXT.equals(element);
    }

    /** One complex field whose instruction is being read: its pieces' indexes, -1 where a nested field stands. */
    private static final class Field {
        final List<Integer> parts = new ArrayList<>();
        boolean instruction = true;
    }

    /** Reads the part without changing it. */
    private static final class Collector implements XmlVisitor {
        private final FieldCodes codes;
        private final KeptTokens kept;
        private final List<String> inputs = new ArrayList<>();
        private final List<String> outputs = new ArrayList<>();
        private final Deque<Field> open = new ArrayDeque<>();

        Collector(FieldCodes codes, KeptTokens kept) {
            this.codes = codes;
            this.kept = kept;
        }

        @Override
        public void start(XmlToken.Start e, ElementPath path, XmlEdit edit) {
            if (!FLD_CHAR.equals(e.name())) {
                return;
            }
            String type = null;
            for (XmlToken.Attr a : e.attributes()) {
                if (FLD_CHAR_TYPE.equals(a.name())) {
                    type = a.value();
                }
            }
            if ("begin".equals(type)) {
                Field parent = open.peek();
                if (parent != null && parent.instruction) {
                    parent.parts.add(-1);
                }
                open.push(new Field());
            } else if ("separate".equals(type)) {
                if (!open.isEmpty()) {
                    open.peek().instruction = false;
                }
            } else if ("end".equals(type)) {
                if (!open.isEmpty()) {
                    done(open.pop());
                }
            }
        }

        @Override
        public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) {
            if (!instruction(path.last())) {
                return;
            }
            int index = inputs.size();
            inputs.add(t.value());
            outputs.add(null);
            Field f = open.peek();
            if (f != null && f.instruction) {
                f.parts.add(index);
            } else {
                outputs.set(index, codes.rewrite(t.value()));
            }
        }

        @Override
        public void comment(XmlToken.Comment c, ElementPath path, XmlEdit edit) {
        }

        @Override
        public void pi(XmlToken.Pi p, ElementPath path, XmlEdit edit) {
        }

        void finish() {
            while (!open.isEmpty()) {
                done(open.pop());
            }
        }

        private void done(Field f) {
            StringBuilder joined = new StringBuilder();
            for (int i : f.parts) {
                if (i < 0) {
                    joined.append(FieldCodes.NESTED);
                } else {
                    joined.append(inputs.get(i));
                }
            }
            String in = joined.toString();
            String out = codes.rewrite(in);
            List<int[]> spans = new ArrayList<>();
            int at = 0;
            for (int i : f.parts) {
                if (i < 0) {
                    at++;
                } else {
                    int len = inputs.get(i).length();
                    outputs.set(i, out.substring(at, at + len));
                    spans.add(new int[] {at, at + len});
                    at += len;
                }
            }
            keepSplitUnits(in, out, spans);
        }

        /**
         * A unit the instruction keeps (a field type, a format word) that the pieces cut stands in the output as the
         * pieces' parts of it, each a word of its own between markup: those parts are kept too, and recorded so (the
         * whole was recorded by {@link FieldCodes}). A unit is kept exactly when it comes out unchanged: the engine
         * never maps a unit of two or more characters to itself.
         */
        private void keepSplitUnits(String in, String out, List<int[]> spans) {
            if (spans.size() < 2) {
                return;
            }
            Units.scan(in, (start, end, kind) -> {
                if (end - start < 2 || !in.regionMatches(start, out, start, end - start)) {
                    return;
                }
                for (int[] p : spans) {
                    int a = Math.max(start, p[0]);
                    int b = Math.min(end, p[1]);
                    if (a < b && (a > start || b < end)) {
                        kept.keep(in.substring(a, b), Kind.FIELD.name());
                    }
                }
            });
        }
    }

    /**
     * The rule visitor of a WordprocessingML part with its instruction pieces: each {@code w:instrText} and
     * {@code w:delInstrText} text node takes the next piece {@link #collect} made for it; every other node is
     * rewritten by its rule.
     */
    static final class Visitor extends RuleVisitor {
        private final List<String> pieces;
        private final FieldCodes codes;
        private int next;

        Visitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
                UnaryOperator<String> relationships, List<String> pieces, FieldCodes codes) {
            super(rules, values, kept, policy, relationships);
            this.pieces = pieces;
            this.codes = codes;
        }

        @Override
        public void text(XmlToken.Text t, ElementPath path, XmlEdit edit) throws SanitizeException {
            if (!instruction(path.last())) {
                super.text(t, path, edit);
                return;
            }
            String v = next < pieces.size() ? pieces.get(next) : null;
            next++;
            if (v == null || v.length() != t.value().length()) {
                v = codes.rewrite(t.value());   // cannot happen: both passes read the same nodes in the same order
            }
            if (!v.equals(t.value())) {
                edit.replaceText(v);
            }
        }
    }
}
