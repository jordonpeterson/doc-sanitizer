package docsan.leak;

import docsan.testkit.Check;
import docsan.testkit.Test;

/** Review M1-5-a: text spelled in symbols; review M1-5-a2 finding 2: subdivision flags are not text. */
public class SymbolReadingTest {
    static String tags(String ascii) {
        StringBuilder b = new StringBuilder();
        ascii.codePoints().forEach(c -> b.appendCodePoint(0xE0000 + c));
        return b.toString();
    }

    private static final String FLAG = "🏴";
    private static final String CANCEL = new String(Character.toChars(0xE007F));

    @Test
    public void spelledTextIsRead() {
        Check.eq("Tag:[Henrietta]", SymbolReading.of("Tag:[" + tags("Henrietta") + "]"), "tags");
        Check.eq("hen", SymbolReading.of("ⓗⓔⓝ"), "circled");
        Check.eq("hen", SymbolReading.of("⠓⠑⠝"), "braille");
        Check.eq(null, SymbolReading.of("plain words ™ ℡"), "nothing to fold");
    }

    @Test
    public void subdivisionFlagsAreNotText() {
        for (String code : new String[] {"gbeng", "gbsct", "gbwls"}) {
            String flag = FLAG + tags(code) + CANCEL;
            Check.eq(null, SymbolReading.of("Go " + flag + "!"), "flag " + code);
            Check.eq(null, SymbolReading.of(flag + flag), "two flags " + code);
        }
    }

    @Test
    public void otherTagRunsAfterAFlagAreStillRead() {
        Check.eq(FLAG + "henrietta ", SymbolReading.of(FLAG + tags("henrietta") + CANCEL), "not a flag code");
        Check.eq(FLAG + "gbeng", SymbolReading.of(FLAG + tags("gbeng")), "no cancel tag");
        Check.eq(FLAG + "gbengx ", SymbolReading.of(FLAG + tags("gbengx") + CANCEL), "longer code");
        Check.eq("x gbeng ", SymbolReading.of("x" + CANCEL + tags("gbeng") + CANCEL), "no flag before");
    }
}
