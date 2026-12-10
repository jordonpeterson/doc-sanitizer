package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Security descriptors in SDDL (work item H-2, {@link Sddl}): the grammar's tokens, aliases and well-known SIDs are
 * kept, an account domain's SIDs are regenerated alike (one domain stays one domain), a domain's well-known relative
 * ids stay, GUIDs are regenerated, and anything outside the grammar does not parse (the caller scrambles it as text).
 * Every SID and GUID here is invented.
 */
public class SddlTest {
    static ScrambleEngine engine() {
        return new ScrambleEngine(RunKey.fromSeed("sddl".getBytes(StandardCharsets.US_ASCII)), AvoidSet.EMPTY);
    }

    static String rewrite(String v, ScrambleEngine e, List<String> kept) {
        return Sddl.rewrite(v, e, kept::add);
    }

    @Test
    public void aDomainAccountIsRegeneratedAndTheGrammarKept() {
        ScrambleEngine e = engine();
        List<String> kept = new ArrayList<>();
        String in = "O:WDG:WDD:(A;;CC;;;S-1-5-21-1111111111-2222222222-3333333333-765432)";
        String out = rewrite(in, e, kept);
        Check.isTrue(out.startsWith("O:WDG:WDD:(A;;CC;;;S-1-5-21-"), "structure kept: " + out);
        Check.isTrue(out.endsWith(")"), "closed");
        String[] subs = out.substring(out.indexOf("S-1-5-21-") + 9, out.length() - 1).split("-");
        Check.eq(4, subs.length, "four sub-authorities");
        for (String s : new String[] {"1111111111", "2222222222", "3333333333", "765432"}) {
            Check.isFalse(out.contains(s), "regenerated: " + s);
        }
        Check.eq(10, subs[0].length(), "digit count kept");
        Check.eq(6, subs[3].length(), "the relative id's digit count kept");
        Check.isTrue(Long.parseLong(subs[1]) <= 0xFFFFFFFFL, "32-bit");
        Check.isTrue(kept.contains("O:WDG:WDD:(A;;CC;;; )"), "the kept skeleton, as one text: " + kept);
        // the same domain maps alike; its well-known relative ids (below 1000) stay
        String admins = rewrite("O:S-1-5-21-1111111111-2222222222-3333333333-512", e, kept);
        Check.eq("O:S-1-5-21-" + subs[0] + "-" + subs[1] + "-" + subs[2] + "-512", admins, "same domain, RID 512");
        Check.eq(out, rewrite(in, e, kept), "deterministic");
        Check.isFalse(out.equals(rewrite(in, new ScrambleEngine(RunKey.fromSeed(new byte[] {9}), AvoidSet.EMPTY),
                kept)), "another run, another domain");
    }

    @Test
    public void wellKnownSidsAndGuidsAreHandled() {
        ScrambleEngine e = engine();
        List<String> kept = new ArrayList<>();
        String in = "O:BAG:SYD:PAI(A;OICI;FA;;;S-1-5-32-544)(D;;0x1f01ff;;;S-1-1-0)(A;;GR;;;S-1-5-18)"
                + "(OA;CIIO;RP;4c164200-20c0-11d0-a768-00aa006e0529;bf967aba-0de6-11d0-a285-00aa003049e2;AU)"
                + "S:AI(ML;;NW;;;S-1-16-12288)";
        String out = rewrite(in, e, kept);
        for (String k : List.of("S-1-5-32-544", "S-1-1-0", "S-1-5-18", "S-1-16-12288", "O:BAG:SYD:PAI(A;OICI;FA;;;",
                "(D;;0x1f01ff;;;", "(OA;CIIO;RP;", ";AU)S:AI(ML;;NW;;;")) {
            Check.isTrue(out.contains(k), "kept: " + k + " in " + out);
        }
        Check.isFalse(out.contains("4c164200") || out.contains("bf967aba"), "GUIDs regenerated: " + out);
        Check.eq(in.length(), out.length(), "same length");
        Check.isTrue(Sddl.parses(out), "the output is a descriptor of the grammar");
    }

    @Test
    public void otherSidsKeepOnlyTheirKind() {
        String out = rewrite("D:(A;;CC;;;S-1-12-1-3141592653-589793238-462643383-279502884)", engine(),
                new ArrayList<>());
        Check.isTrue(out.startsWith("D:(A;;CC;;;S-1-12-1-"), "authority and kind kept: " + out);
        for (String s : List.of("3141592653", "589793238", "462643383", "279502884")) {
            Check.isFalse(out.contains(s), "regenerated: " + s);
        }
    }

    @Test
    public void valuesOutsideTheGrammarDoNotParse() {
        for (String v : List.of("", "Tamberlyn Oakes", "O:WD G:WD", "D:(XA;;FA;;;WD;(@User.Dept==\"Larkspur\"))",
                "D:(A;;CC;;;S-1-5-21-99999999999-1-2-3)", "D:(A;;ZZ;;;WD)", "G:WDO:WD", "D:(A;;CC;;;WD",
                "D:(A;;CC;;;QQ)", "D:NO_ACCESS_CONTROL")) {
            Check.isFalse(Sddl.parses(v), "refused: " + v);
            Check.eq(null, Sddl.rewrite(v, engine(), s -> { }), "no rewrite: " + v);
            Check.isFalse(Idents.form(Idents.Shape.SDDL, v), "not of the shape: " + v);
        }
        Check.isTrue(Sddl.parses("O:WD"), "a lone owner");
        Check.isTrue(Sddl.parses("D:P"), "an empty, protected DACL");
    }
}
