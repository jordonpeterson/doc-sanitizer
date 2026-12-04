package docsan.testkit;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

public class MiniJsonTest {
    @Test
    public void parsesEveryValueKind() {
        Object v = MiniJson.parse("{\"a\": [1, -2.5, 3e2, true, false, null, \"x\\u00e9\\n\"], \"b\": {}}");
        Map<?, ?> m = (Map<?, ?>) v;
        List<?> a = (List<?>) m.get("a");
        Check.eq(new BigDecimal("1"), a.get(0), "integer");
        Check.eq(0, new BigDecimal("-2.5").compareTo((BigDecimal) a.get(1)), "decimal");
        Check.eq(0, new BigDecimal("300").compareTo((BigDecimal) a.get(2)), "exponent");
        Check.eq(Boolean.TRUE, a.get(3), "true");
        Check.eq(Boolean.FALSE, a.get(4), "false");
        Check.isTrue(a.get(5) == null, "null");
        Check.eq("x\u00e9\n", a.get(6), "escapes");
        Check.isTrue(((Map<?, ?>) m.get("b")).isEmpty(), "empty object");
    }

    @Test
    public void keepsKeyOrder() {
        Map<?, ?> m = (Map<?, ?>) MiniJson.parse("{\"z\":1,\"a\":2,\"m\":3}");
        Check.eq(List.of("z", "a", "m"), List.copyOf(m.keySet()), "order");
    }

    @Test
    public void rejectsMalformedInput() {
        String[] bad = {"", "{", "[1,]", "{\"a\":1,}", "01", "{\"a\":1,\"a\":2}", "\"\u0001\"", "\"\\x\"",
            "[1] x", "{a:1}", "tru", "-", "1.", "\"\\u12\"", "[1 2]"};
        for (String b : bad) {
            Check.fails(MiniJson.ParseError.class, () -> MiniJson.parse(b), "rejects " + b);
        }
        Check.fails(MiniJson.ParseError.class,
                () -> MiniJson.parse(new byte[] {'"', (byte) 0xC3, '"'}), "malformed UTF-8");
    }

    @Test
    public void decodesUtf8() {
        Object v = MiniJson.parse("\"\u0436\uD83D\uDE00\"".getBytes(StandardCharsets.UTF_8));
        Check.eq("\u0436\uD83D\uDE00", v, "utf-8 string");
    }
}
