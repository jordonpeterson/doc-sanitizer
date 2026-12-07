package docsan.url;

import docsan.leak.KeptTokens;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.scramble.UserLists;
import docsan.core.Options;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Uni;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * PresentationML hyperlink actions (M5-2): the verbs and parameter names [MS-OI29500] 2.1.1395 (a) reserves are kept
 * with the constant values it writes out; every other parameter value, every parameter it does not give the verb, and
 * any other verb are scrambled. Every word is invented.
 */
public class PpActionTest {
    static ScrambleEngine engine(String avoid) {
        return new ScrambleEngine(RunKey.fromSeed("actions".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(avoid));
    }

    @Test
    public void reservedValuesAreKept() {
        ScrambleEngine e = engine("");
        KeptTokens kept = new KeptTokens();
        for (String v : List.of("ppaction://hlinkfile", "ppaction://hlinksldjump", "ppaction://program",
                "ppaction://noaction", "ppaction://media", "ppaction://customshow",
                "ppaction://hlinkshowjump?jump=endshow", "ppaction://hlinkshowjump?jump=firstslide",
                "ppaction://hlinkshowjump?jump=lastslide", "ppaction://hlinkshowjump?jump=lastslideviewed",
                "ppaction://hlinkshowjump?jump=nextslide", "ppaction://hlinkshowjump?jump=previousslide")) {
            Check.eq(v, PpAction.rewrite(v, e, kept), "kept: " + v);
        }
        Check.isTrue(kept.test("ppaction") && kept.test("hlinkshowjump") && kept.test("lastslideviewed"),
                "kept tokens recorded for the self-check");
        for (String verb : List.of("customshow", "hlinkfile", "hlinkpres", "hlinkshowjump", "hlinksldjump", "macro",
                "program", "noaction", "media", "ole")) {
            Check.isTrue(PpAction.verb(verb), "listed verb: " + verb);
        }
    }

    @Test
    public void parameterValuesAreScrambled() {
        ScrambleEngine e = engine("Quillborne Vantreck 4417 Marrowpins");
        KeptTokens kept = new KeptTokens();
        Check.eq("ppaction://customshow?id=4417&return=true",
                PpAction.rewrite("ppaction://customshow?id=4417&return=true", e, kept),
                "a custom show's id is kept as custShow/@id is (review M5-2-a), return=true kept");
        for (String id : List.of("+4", "4x", "Quillborne", "44170000000", "4294967296", "\u0664")) {
            String show = PpAction.rewrite("ppaction://customshow?id=" + id + "&return=Vantreck", e, kept);
            Check.isTrue(show.startsWith("ppaction://customshow?id=") && !show.contains("id=" + id + "&")
                    && !show.endsWith("Vantreck"), "an id not of custShow/@id's form, a return other than true: " + show);
        }
        Check.eq("ppaction://customshow?id=4294967295", PpAction.rewrite("ppaction://customshow?id=4294967295", e,
                kept), "the largest unsigned int");
        Check.isFalse(PpAction.rewrite("ppaction://hlinkpres?slideindex=4417", e, kept).endsWith("4417"),
                "only the custom show's id is kept");
        String macro = PpAction.rewrite("ppaction://macro?name=Module1.Quillborne", e, kept);
        Check.isTrue(macro.startsWith("ppaction://macro?name=") && !macro.contains("Quillborne")
                && Uni.mask(macro).equals(Uni.mask("ppaction://macro?name=Module1.Quillborne")), "macro: " + macro);
        String ole = PpAction.rewrite("ppaction://ole?verb=1", e, kept);
        Check.isTrue(ole.matches("ppaction://ole\\?verb=[02-9]"), "an OLE verb's number: " + ole);
        String pres = PpAction.rewrite("ppaction://hlinkpres?slideindex=12&slidetitle=Vantreck", e, kept);
        Check.isTrue(pres.startsWith("ppaction://hlinkpres?slideindex=") && !pres.contains("Vantreck")
                && !pres.contains("slidetitle"), "a parameter the list does not give the verb: " + pres);
        String jump = PpAction.rewrite("ppaction://hlinkshowjump?jump=Marrowpins", e, kept);
        Check.isTrue(jump.startsWith("ppaction://hlinkshowjump?jump=") && !jump.contains("Marrowpins"),
                "a jump that is not a listed word: " + jump);
        Check.isTrue(PpAction.rewrite("ppaction://hlinkshowjump?jump=4417", e, kept)
                .matches("ppaction://hlinkshowjump\\?jump=\\d{4}"), "a slide number");
        String bare = PpAction.rewrite("ppaction://macro?Quillborne", e, kept);
        Check.isTrue(bare.startsWith("ppaction://macro?") && !bare.contains("Quillborne"), "a piece without '='");
        Check.isFalse(kept.test("quillborne") || kept.test("vantreck"), "no scrambled value recorded as kept");
    }

    @Test
    public void otherVerbsAndValuesAreScrambledWhole() {
        ScrambleEngine e = engine("quillborne Vantreck");
        KeptTokens kept = new KeptTokens();
        for (String v : List.of("ppaction://quillborne", "ppaction://quillborne?jump=nextslide",
                "ppaction://HLINKFILE", "ppaction:hlinkfile", "Vantreck", "macro://hlinkfile")) {
            String out = PpAction.rewrite(v, e, kept);
            Check.isFalse(out.startsWith("ppaction://") && out.length() > 11 && v.startsWith("ppaction://")
                    && out.substring(11).equals(v.substring(11)), "not kept: " + v);
            Check.isTrue(Uni.mask(out).equals(Uni.mask(v)), "scrambled as text: " + out);
        }
        Check.eq(0, kept.size(), "nothing kept");
    }

    @Test
    public void denyListBeatsTheList() throws Exception {
        UserLists lists = UserLists.parse(null, "nextslide\n".getBytes(StandardCharsets.UTF_8));
        ScrambleEngine e = new ScrambleEngine(RunKey.fromSeed(new byte[] {3}), AvoidSet.EMPTY, lists,
                Options.DEFAULT_NUMBERS, Options.DEFAULT_DATES);
        String out = PpAction.rewrite("ppaction://hlinkshowjump?jump=nextslide", e, new KeptTokens());
        Check.isTrue(out.startsWith("ppaction://hlinkshowjump?jump=") && !out.endsWith("nextslide"),
                "a denied constant is scrambled: " + out);
    }
}
