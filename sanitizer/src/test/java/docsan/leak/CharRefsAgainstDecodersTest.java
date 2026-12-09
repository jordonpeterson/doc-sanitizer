package docsan.leak;

import docsan.html.CharRefs;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.util.Random;

/**
 * M6-1: the rewriter's reference reading ({@link CharRefs}, text mode) and the leak checker's ({@link Decoders}) must
 * agree on every string, or a reference could hide a word from one of them. Hand-made strings and a seeded random
 * mix of reference-like pieces.
 */
public class CharRefsAgainstDecodersTest {
    private static void same(String s) {
        Check.eq(Decoders.unescape(s).toString(), CharRefs.decode(s, 0, s.length(), false), "reading of <" + s + ">");
    }

    @Test
    public void handMadeStringsAgree() {
        for (String s : new String[] {"", "&", "&&", "&amp;", "&amp", "&ampx", "&amp;amp;", "&#65;", "&#65", "&#x41;",
            "&#X41", "&#;", "&#x;", "&#0;", "&#128;", "&#xD800;", "&#x10FFFF;", "&#x110000;", "&copy", "&copy;",
            "&copyx", "&notit;", "&notin;", "&nbsp&nbsp;", "&NotEqualTilde;", "&Afr;", "&nvle;", "a&b&c;d", "&lt&gt",
            "&#9999999999999999999999;", "&zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz;", "&AMP;", "&Amp;"}) {
            same(s);
        }
    }

    @Test
    public void randomMixesAgree() {
        String[] pieces = {"&", "amp", "copy", "not", "in", ";", "#", "x", "X", "41", "e9", "80", "D800", "lt", "gt",
            "nbsp", " ", "a", "=", "-", "Z", "9"};
        Random r = new Random(6001);
        for (int i = 0; i < 3000; i++) {
            StringBuilder b = new StringBuilder();
            int n = 1 + r.nextInt(8);
            for (int k = 0; k < n; k++) {
                b.append(pieces[r.nextInt(pieces.length)]);
            }
            same(b.toString());
        }
    }
}
