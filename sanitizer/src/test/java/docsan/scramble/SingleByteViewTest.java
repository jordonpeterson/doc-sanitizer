package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Units;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * H-4a: a drawn character beyond ASCII must not make a piece of a single-byte reading of the output an input token.
 * A leak checker reads a layer that is not valid UTF-8 as Latin-1 and as windows-1252; U+1ED1 (bytes E1 BB 91) is
 * {@code á»‘} there, which cuts a word in two. Invented words.
 */
public class SingleByteViewTest {
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");
    /** A word with a ligature (U+FB01), as scrambled units with a non-ASCII letter are common in real documents. */
    private static final String UNIT = "deﬁned";

    private static List<String> views(String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        List<String> out = new ArrayList<>();
        out.add(new String(b, StandardCharsets.ISO_8859_1));
        out.add(new String(b, WINDOWS_1252));
        return out;
    }

    private static boolean hit(AvoidSet avoid, String s) {
        for (String v : views(s)) {
            if (avoid.hitBy(v)) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void noPieceOfASingleByteReadingIsAnInputToken() {
        int premise = 0;
        for (int seed = 0; seed < 300; seed++) {
            RunKey key = RunKey.fromSeed(("single-byte " + seed).getBytes(StandardCharsets.US_ASCII));
            String first = new ScrambleEngine(key, AvoidSet.EMPTY).unit(UNIT, Units.Kind.WORD);
            // The input holds a word that a single-byte reading of this draw would show: the longest run of ASCII
            // letters of three or more in it (the draw's own UTF-8 reading is one word and does not hold it).
            if (first.chars().allMatch(c -> c < 0x80)) {
                continue;
            }
            String token = null;
            List<String> found = new ArrayList<>();
            for (String v : views(first)) {
                Units.addTokens(v, found);
            }
            for (String t : found) {
                if (t.chars().allMatch(c -> c < 0x80) && (token == null || t.length() > token.length())) {
                    token = t;
                }
            }
            if (token == null) {
                continue;
            }
            AvoidSet avoid = AvoidSet.ofText(token);
            Check.isFalse(avoid.hitBy(first), "premise: the reading of the draw as one word holds no token: " + first);
            Check.isTrue(hit(avoid, first), "premise: a single-byte reading holds the token " + token + " in " + first);
            premise++;
            ScrambleEngine e = new ScrambleEngine(key, avoid);
            String second = e.unit(UNIT, Units.Kind.WORD);
            Check.isFalse(avoid.hitBy(second), "no token in the unit: " + second);
            Check.isFalse(hit(avoid, second), "no token in a single-byte reading of " + second + " (avoid " + token + ")");
            Check.eq(0L, e.exhausted(), "met by re-drawing");
        }
        Check.isTrue(premise >= 5, "the premise held often enough: " + premise);
    }

    @Test
    public void anAsciiResultIsNotAffected() {
        // Nothing beyond ASCII: no single-byte reading differs, so the draw is the same with or without a token set.
        AvoidSet avoid = AvoidSet.ofText("zzz yyy");
        for (int seed = 0; seed < 20; seed++) {
            RunKey key = RunKey.fromSeed(("ascii " + seed).getBytes(StandardCharsets.US_ASCII));
            Check.eq(new ScrambleEngine(key, AvoidSet.EMPTY).unit("quillborne", Units.Kind.WORD),
                    new ScrambleEngine(key, avoid).unit("quillborne", Units.Kind.WORD), "same draw");
        }
    }
}
