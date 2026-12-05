package docsan.ooxml.sml;

import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.ooxml.sml.formula.FormulaRewriter;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleSet;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rule visitor of every SpreadsheetML part (work item M4-1, review M4-1-a finding 2): a {@link RuleVisitor} that
 * reads the escapes of {@code s:ST_Xstring} (ECMA-376 Part 1, 22.9.2.19). A string stores a UTF-16 code unit XML
 * cannot hold, or one the writer chose to escape, as {@code _xHHHH_}; Excel writes {@code _x000D_} for every carriage
 * return in a cell, and {@code _x005F_} for an underscore that would otherwise start an escape. A {@code TEXT} or
 * {@code NAME} value is decoded first, so the escaped characters are scrambled by their class like any other (a
 * control character stays as it is, an escaped letter becomes another letter of its class), and every escaped
 * position is written back as an escape in the input's hexadecimal case; a {@code FORMULA} likewise (M4-2: its
 * rewrite keeps the length). Every other kind gets the value as written.
 */
class SmlVisitor extends RuleVisitor {
    private static final Pattern ESCAPE = Pattern.compile("_x([0-9A-Fa-f]{4})_");

    private final FormulaRewriter formulas;

    /**
     * @param formulas the package's formula rewriter (M4-2), which also rewrites every {@code NAME defined-name}
     *                 value, so a name maps alike in its definition and in formulas and the built-in {@code _xlnm.}
     *                 names are kept
     */
    SmlVisitor(RuleSet rules, ValueRewriter values, KeptTokens kept, Policy policy,
               UnaryOperator<String> relationships, FormulaRewriter formulas) {
        super(rules, values, kept, policy, relationships);
        this.formulas = formulas;
    }

    /** A value by its rule, the escapes already decoded: defined names through the formula rewriter. */
    private String plain(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if (r.kind() == Kind.NAME && FormulaRewriter.DEFINED_NAME_SCOPE.equals(r.scope())) {
            return formulas.definedName(value);
        }
        return super.rewrite(r, value, scope);
    }

    @Override
    protected String rewrite(Rule r, String value, ValueRewriter.Scope scope) throws SanitizeException {
        if ((r.kind() != Kind.TEXT && r.kind() != Kind.NAME && r.kind() != Kind.FORMULA) || value.indexOf("_x") < 0) {
            return plain(r, value, scope);
        }
        Matcher m = ESCAPE.matcher(value);
        StringBuilder decoded = new StringBuilder(value.length());
        // per decoded UTF-16 unit: 0 written as is, 1 escaped in upper-case hex, 2 in lower-case hex
        StringBuilder form = new StringBuilder(value.length());
        int last = 0;
        boolean any = false;
        while (m.find()) {
            any = true;
            decoded.append(value, last, m.start());
            form.append("\0".repeat(m.start() - last));
            decoded.append((char) Integer.parseInt(m.group(1), 16));
            form.append(m.group(1).chars().anyMatch(c -> c >= 'a' && c <= 'f') ? '\2' : '\1');
            last = m.end();
        }
        if (!any) {
            return plain(r, value, scope);
        }
        decoded.append(value, last, value.length());
        form.append("\0".repeat(value.length() - last));
        String out = plain(r, decoded.toString(), scope);
        if (out.length() != decoded.length()) {
            throw new IllegalStateException("a scrambled string changed length");
        }
        StringBuilder b = new StringBuilder(value.length());
        for (int i = 0; i < out.length(); i++) {
            char f = form.charAt(i);
            if (f == '\0') {
                b.append(out.charAt(i));
            } else {
                String hex = String.format(java.util.Locale.ROOT, f == '\2' ? "%04x" : "%04X", (int) out.charAt(i));
                b.append("_x").append(hex).append('_');
            }
        }
        return b.toString();
    }
}
