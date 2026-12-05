package docsan.report;

import docsan.testkit.Check;
import docsan.testkit.MiniJson;
import docsan.testkit.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class JsonWriterTest {
    @Test
    public void roundTripsThroughAStrictParser() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("s", "quote \" backslash \\ tab \t nl \n cr \r ctl \u0001 del \u007f ls   ж 😀");
        m.put("n", 12L);
        m.put("big", new BigDecimal("12345678901234567890"));
        m.put("b", true);
        m.put("z", null);
        m.put("l", Arrays.asList(1, "x", null, new ArrayList<>(), new LinkedHashMap<>()));
        Object back = MiniJson.parse(JsonWriter.write(m));
        Map<?, ?> r = (Map<?, ?>) back;
        Check.eq(m.get("s"), r.get("s"), "string");
        Check.eq(List.of("s", "n", "big", "b", "z", "l"), List.copyOf(r.keySet()), "key order");
        Check.eq(0, new BigDecimal(12).compareTo((BigDecimal) r.get("n")), "number");
        Check.eq(0, new BigDecimal("12345678901234567890").compareTo((BigDecimal) r.get("big")), "big number");
    }

    @Test
    public void escapesUnpairedSurrogatesAndKeepsOtherTextAsUtf8() {
        String out = new String(JsonWriter.write("a\uD800b\uDC00cé"), StandardCharsets.UTF_8);
        Check.eq("\"a\\ud800b\\udc00cé\"\n", out, "escaped");
    }

    @Test
    public void isDeterministic() {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < 50; i++) {
            m.put("k" + i, i);
        }
        Check.bytesEq(JsonWriter.write(m), JsonWriter.write(new LinkedHashMap<>(m)), "same bytes");
    }

    @Test
    public void refusesWhatTheReportNeverHolds() {
        Check.fails(IllegalArgumentException.class, () -> JsonWriter.write(1.5d), "double");
        Check.fails(IllegalArgumentException.class, () -> JsonWriter.write(new BigDecimal("1.5")), "fraction");
        Check.fails(IllegalArgumentException.class, () -> JsonWriter.write(new Object()), "object");
        Check.fails(IllegalArgumentException.class, () -> JsonWriter.write(Map.of(1, 2)), "non-string key");
    }
}
