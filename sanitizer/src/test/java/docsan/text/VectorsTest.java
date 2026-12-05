package docsan.text;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * CONTRACT 1.7: the tokenization vectors, read from {@code contract/tokenization-vectors.json} itself (no copy that
 * could drift). For every vector: units, tokens and the per-character mask.
 */
public class VectorsTest {
    @SuppressWarnings("unchecked")
    private static Map<String, Object> file() throws IOException {
        return (Map<String, Object>) MiniJson.parse(
                Files.readAllBytes(TestPaths.contract().resolve("tokenization-vectors.json")));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> vectors() throws IOException {
        return (List<Map<String, Object>>) file().get("vectors");
    }

    private static String label(int i, Map<String, Object> v) {
        return "vector " + i + " " + escape((String) v.get("text"));
    }

    private static String escape(String s) {
        StringBuilder b = new StringBuilder();
        s.codePoints().forEach(cp -> {
            if (cp >= 0x20 && cp < 0x7f) {
                b.appendCodePoint(cp);
            } else {
                b.append(String.format("\\u{%X}", cp));
            }
        });
        return b.toString();
    }

    @Test
    public void thereAre24Vectors() throws IOException {
        Check.eq(24, vectors().size(), "vector count");
    }

    @Test
    public void thresholdsMatchTheFile() throws IOException {
        Map<String, Object> f = file();
        Check.eq(new BigDecimal(Units.MIN_WORD), f.get("min_word"), "min_word");
        Check.eq(new BigDecimal(Units.MIN_DIGIT_RUN), f.get("min_digit_run"), "min_digit_run");
        Check.eq(new BigDecimal(Units.MIN_HEX_WORD), f.get("min_hex_word"), "min_hex_word");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void units() throws IOException {
        int i = 0;
        for (Map<String, Object> v : vectors()) {
            String text = (String) v.get("text");
            List<List<String>> actual = new ArrayList<>();
            for (Units.Unit u : Units.units(text)) {
                actual.add(List.of(u.text(text), u.kind().label()));
            }
            Check.eq(v.get("units"), actual, label(i++, v) + " units");
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void tokens() throws IOException {
        int i = 0;
        for (Map<String, Object> v : vectors()) {
            String text = (String) v.get("text");
            Check.eq(new TreeSet<>((List<String>) v.get("tokens")), Units.tokens(text), label(i++, v) + " tokens");
        }
    }

    @Test
    public void mask() throws IOException {
        int i = 0;
        for (Map<String, Object> v : vectors()) {
            String text = (String) v.get("text");
            Check.eq(v.get("mask"), Uni.mask(text), label(i++, v) + " mask");
        }
    }

    /** The streaming form gives the same tokens as the set form. */
    @Test
    public void addTokensAgreesWithTokens() throws IOException {
        for (Map<String, Object> v : vectors()) {
            String text = (String) v.get("text");
            List<String> streamed = new ArrayList<>();
            Units.addTokens(text, streamed);
            Check.eq(Units.tokens(text), new TreeSet<>(streamed), escape(text));
        }
    }
}
