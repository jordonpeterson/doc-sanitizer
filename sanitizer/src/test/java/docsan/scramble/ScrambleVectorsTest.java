package docsan.scramble;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;
import docsan.text.Uni;
import docsan.text.Units;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

/**
 * PLAN.md section 6: the scramble of each tokenization vector over 50 keys keeps the mask and the length, contains
 * none of the vector's tokens, and keeps every non-unit character. Read from {@code contract/} directly.
 */
public class ScrambleVectorsTest {
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> vectors() throws IOException {
        Map<String, Object> f = (Map<String, Object>) MiniJson.parse(
                Files.readAllBytes(TestPaths.contract().resolve("tokenization-vectors.json")));
        return (List<Map<String, Object>>) f.get("vectors");
    }

    @Test
    public void eachVectorOverFiftyKeysKeepsMaskAndLength() throws IOException {
        List<Map<String, Object>> vs = vectors();
        Check.eq(24, vs.size(), "vectors");
        for (int k = 0; k < 50; k++) {
            for (int i = 0; i < vs.size(); i++) {
                String text = (String) vs.get(i).get("text");
                AvoidSet avoid = AvoidSet.ofText(text);
                ScrambleEngine e = new ScrambleEngine(ScrambleEngineTest.key("vector key " + k), avoid);
                String out = e.text(text);
                String what = "vector " + i + " key " + k;
                Check.eq(text.length(), out.length(), what + " length");
                Check.eq(Uni.mask(text), Uni.mask(out), what + " mask");
                Check.eq(Units.units(text), Units.units(out), what + " units");
                Check.isFalse(avoid.hitBy(out), what + " no input token survives");
                Check.eq(0, e.exhausted(), what + " exhausted");
            }
        }
    }

    @Test
    public void allVectorsInOneRunShareOneMapping() throws IOException {
        StringBuilder all = new StringBuilder();
        for (Map<String, Object> v : vectors()) {
            all.append((String) v.get("text")).append('\n');
        }
        AvoidSet avoid = AvoidSet.ofText(all);
        ScrambleEngine e = new ScrambleEngine(ScrambleEngineTest.key("one run"), avoid);
        String a = e.text(all);
        String b = e.text(all);
        Check.eq(a, b, "memo across calls");
        Check.isFalse(avoid.hitBy(a), "no input token survives");
        Check.eq(Uni.mask(all), Uni.mask(a), "mask");
    }
}
