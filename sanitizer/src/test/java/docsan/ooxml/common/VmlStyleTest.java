package docsan.ooxml.common;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.report.WarningCode;
import docsan.rules.Kind;
import docsan.rules.Rule;
import docsan.rules.RuleVisitor;
import docsan.rules.ValueRewriter;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** The VML value syntaxes of the VML_STYLE kind (M3-5). Every word is invented. */
public class VmlStyleTest {
    record Env(VmlStyle style, KeptTokens kept, List<WarningCode> warnings) {
        String rewrite(String syntax, String value) throws SanitizeException {
            return style.rewrite(rule(syntax), value, null);
        }
    }

    static Rule rule(String... args) {
        return new Rule(Kind.VML_STYLE, null, false, null, null, null, null, null, null, null, List.of(args));
    }

    static Env env(Options.Strictness s, String deny) throws Exception {
        UserLists lists = deny == null ? UserLists.NONE
                : UserLists.parse(null, deny.getBytes(StandardCharsets.UTF_8));
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("vml style".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText("Quellmarsh Brandiwick Fenwhistle absolute"), lists, Options.Numbers.SCRAMBLE_DIGITS,
                Options.Dates.SHIFT_PER_RUN);
        KeptTokens kept = new KeptTokens();
        List<WarningCode> warnings = new ArrayList<>();
        return new Env(new VmlStyle(engine, kept, new RuleVisitor.Policy(s, 4, warnings::add)), kept, warnings);
    }

    static Env strict() throws Exception {
        return env(Options.Strictness.STRICT, null);
    }

    @Test
    public void knownPropertiesWithTheirValuesAreKept() throws Exception {
        Env e = strict();
        for (String v : List.of(
                "position:absolute;margin-left:60pt;margin-top:2pt;width:108pt;height:60pt;z-index:1;visibility:hidden",
                "position:absolute;left:0;text-align:left;margin-left:-.5in;width:144pt;height:36pt;"
                        + "z-index:-251658240;mso-wrap-distance-left:9pt;mso-position-horizontal:absolute;"
                        + "mso-position-horizontal-relative:text;mso-position-vertical-relative:line;"
                        + "mso-width-percent:400;mso-width-relative:margin;mso-fit-shape-to-text:t;v-text-anchor:top",
                "flip:x y;rotation:45;mso-rotate:90",
                "font-family:\"Arial Black\";v-text-kern:t;font-size:36pt;font-weight:bold",
                "font-family:'Gill Sans', Garamondish",
                "mso-direction-alt:auto",
                " width : 10pt ; height:5pt;",
                "")) {
            Check.eq(v, e.rewrite("style", v), "kept: " + v);
        }
        Check.isTrue(e.kept().count("VML_STYLE") > 10, "kept pieces recorded with the kind");
        Check.eq(List.of(), e.warnings(), "no warnings");
    }

    @Test
    public void aKnownPropertyWithAnotherValueKeepsItsNameOnly() throws Exception {
        Env e = strict();
        String in = "position:Quellmarsh;width:Brandiwick;mso-wrap-style:tight;font-family:Fenwhistle 123";
        String out = e.rewrite("style", in);
        Check.eq(in.length(), out.length(), "length kept: " + out);
        Check.isTrue(out.startsWith("position:") && out.contains(";width:") && out.contains(";mso-wrap-style:")
                && out.contains(";font-family:"), "names kept: " + out);
        for (String w : List.of("Quellmarsh", "Brandiwick", "tight", "Fenwhistle", "123")) {
            Check.isFalse(out.contains(w), "value scrambled: " + w + " in " + out);
        }
        // a quoted value may hold the separator; it is one declaration
        String q = "font-family:\"Odd;Fenwhistle\";width:1pt";
        String qo = e.rewrite("style", q);
        Check.isTrue(qo.startsWith("font-family:\"") && qo.endsWith("\";width:1pt") && !qo.contains("Fenwhistle"),
                "quoted separator: " + qo);
        // the id a text box chain refers to is scrambled as ids are
        String next = e.rewrite("style", "mso-next-textbox:#Quellmarsh");
        Check.isTrue(next.startsWith("mso-next-textbox:#") && !next.contains("Quellmarsh"), "reference: " + next);
        Check.eq(e.rewrite("style", "mso-next-textbox:#Quellmarsh"), next, "the same everywhere");
    }

    @Test
    public void anUnknownPropertyIsMarkupWithNoRule() throws Exception {
        SanitizeException x = Check.fails(SanitizeException.class,
                () -> strict().rewrite("style", "width:1pt;mso-quellmarsh-glide:auto"), "strict");
        Check.eq(ExitCode.POLICY_VIOLATION, x.code(), "exit 6 under strict");
        Check.eq(LogCode.MARKUP_NO_RULE, x.reason(), "reason");
        Check.eq(4L, x.numbers()[0], "part index");
        Check.eq((long) VmlStyle.STYLE_PROPERTY, x.numbers()[1], "what");
        Check.fails(SanitizeException.class, () -> strict().rewrite("style", "width:1pt;Brandiwick"),
                "a declaration without a colon is no known property");

        Env s = env(Options.Strictness.STANDARD, null);
        String out = s.rewrite("style", "width:1pt;mso-quellmarsh-glide:auto");
        Check.isTrue(out.startsWith("width:1pt;") && !out.contains("quellmarsh") && out.contains(":"),
                "scrambled under standard: " + out);
        Check.eq(List.of(WarningCode.UNKNOWN_TEXT), s.warnings(), "a warning");
    }

    @Test
    public void denyListEntriesAreNeverKept() throws Exception {
        Env e = env(Options.Strictness.STRICT, "absolute\n21600\n");
        String out = e.rewrite("style", "position:absolute;width:1pt");
        Check.isFalse(out.contains("absolute"), "denied keyword scrambled: " + out);
        Check.isTrue(out.endsWith(";width:1pt"), "the rest kept");
        Check.isFalse(e.rewrite("numbers", "21600,21600").contains("21600"), "denied number list scrambled");
    }

    @Test
    public void numberLists() throws Exception {
        Env e = strict();
        for (String v : List.of("21600,21600", "-10800,-10800", ",,5400", "1, 15, 0, 2, 3, 15, 3, 16",
                "2.88pt,2.88pt,2.88pt,2.88pt", "@3,@3,@4,@5", "#0,topLeft", "0 #ffffe1;.5 black", "50%",
                "52429f", "1 1", "dashdot", "0,0;10800,0;21600,10800")) {
            Check.eq(v, e.rewrite("numbers", v), "kept: " + v);
        }
        for (String v : List.of("21600,Quellmarsh", "1234567890123456,1", "@12345", "Brandiwick", "#0;topLeftish")) {
            String out = e.rewrite("numbers", v);
            Check.isFalse(out.equals(v), "scrambled: " + v);
            Check.eq(v.length(), out.length(), "length kept");
        }
        // item by item, keeping units (review M3-5-a finding 5)
        String inset = e.rewrite("numbers", "0.0590277777777778in,0.0590277777777778in,1pt,Quellmarsh");
        Check.isTrue(inset.matches("0\\.\\d{16}in,0\\.\\d{16}in,1pt,[A-Za-z]{10}") && !inset.contains("0590277777777778")
                && !inset.contains("Quellmarsh"), "digits scrambled, units and good items kept: " + inset);
    }

    @Test
    public void paths() throws Exception {
        Env e = strict();
        for (String v : List.of("m,l,21600r21600,l21600,xe", "m@0,nfqx0@0l0@2qy@0,21600em@1,nsm@0,21600l@1,21600nse",
                "m 0 0 l 100 -100 c 1,2,3,4,5,6 x e", "ar0,0,21600,21600,0,10800,21600,10800e",
                "wr-21600,,21600,43200,,,21600,21600nfewr-21600,,21600,43200,,,21600,21600l,21600nsxe")) {
            Check.eq(v, e.rewrite("path", v), "kept: " + v);
        }
        for (String v : List.of("m,l,21600 zz", "m0,0 Quellmarsh", "m0.5,0e", "m@99999,0e", "m2147483648,0e",
                "m007,0e")) {
            Check.isFalse(e.rewrite("path", v).equals(v), "scrambled: " + v);
        }
        // words made of command letters are not paths (review M3-5-a finding 1)
        for (String v : List.of("letter", "alert", "the", "wall", "heater", "alarm", "meet the letter at the wall heater",
                "exe", "ex", "tree", "halt", "hire", "art", "arm", "m,l", "xex", "nsxex", "nfnse", "m0,0xxe")) {
            Check.isFalse(VmlStyle.path(v), "not a path: " + v);
            Check.isFalse(e.rewrite("path", v).equals(v), "scrambled: " + v);
        }
    }

    @Test
    public void formulas() throws Exception {
        Env e = strict();
        for (String v : List.of("val #0", "sum width 0 #0", "prod @0 2929 10000", "if @1 #0 0", "sumangle #0 0 180")) {
            Check.eq(v, e.rewrite("formula", v), "kept: " + v);
        }
        for (String v : List.of("sum Quellmarsh 0", "product @0 1 2", "val", "sum 1 2 3 4", "val #0 Brandiwick")) {
            Check.isFalse(e.rewrite("formula", v).equals(v), "scrambled: " + v);
        }
    }

    @Test
    public void aRuleMustNameASyntax() throws Exception {
        Env e = strict();
        for (Rule r : List.of(rule(), rule("css"), rule("style", "numbers"))) {
            SanitizeException x = Check.fails(SanitizeException.class, () -> e.style().rewrite(r, "width:1pt", null),
                    "args " + r.args());
            Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "exit 70");
            Check.eq(LogCode.RULE_KIND_NOT_BUILT, x.reason(), "reason");
        }
        Check.eq(VmlStyle.Syntax.PATH, VmlStyle.syntax(rule("path")), "path");
    }

    @Test
    public void withoutThePlugTheKindIsNotBuilt() throws Exception {
        ScrambleEngine engine = new ScrambleEngine(RunKey.fromSeed("x".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(""));
        ValueRewriter plain = new ValueRewriter(engine, new KeptTokens());
        SanitizeException x = Check.fails(SanitizeException.class, () -> plain.rewrite(rule("style"), "width:1pt",
                null), "not plugged");
        Check.eq(ExitCode.INTERNAL_ERROR, x.code(), "exit 70");
        Check.eq((long) Kind.VML_STYLE.ordinal(), x.numbers()[0], "the kind");
    }
}
