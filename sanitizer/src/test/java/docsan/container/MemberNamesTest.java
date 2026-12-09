package docsan.container;

import docsan.core.MemberPath;
import docsan.leak.KeptTokens;
import docsan.leak.MemberReading;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Uni;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** {@link MemberNames} (CONTRACT 1.3, C5) and {@link ArchivePlan}. All names are invented. */
public class MemberNamesTest {
    private static ScrambleEngine engine(String seed, String avoid) {
        return new ScrambleEngine(RunKey.fromSeed(seed.getBytes(StandardCharsets.US_ASCII)), AvoidSet.ofText(avoid));
    }

    private static String ext(String n) {
        int slash = n.lastIndexOf('/');
        int dot = n.lastIndexOf('.');
        return dot > slash + 1 ? n.substring(dot) : "";
    }

    @Test
    public void everyComponentIsScrambledKeepingShapeDepthAndExtension() throws Exception {
        String[] in = {"quillborne/", "quillborne/vantreck notes.txt", "quillborne/sub/Marrow-9.csv", "top.html",
                "top_files/image001.png", "README", "x.weird"};
        KeptTokens kept = new KeptTokens();
        MemberNames names = new MemberNames(engine("names", String.join(" ", in)), kept);
        List<String> out = new ArrayList<>();
        for (String n : in) {
            out.add(names.name(n));
        }
        for (int i = 0; i < in.length; i++) {
            String a = in[i];
            String b = out.get(i);
            Check.eq(a.length(), b.length(), "length " + b);
            Check.eq(Uni.mask(a), Uni.mask(b), "classes " + b);
            Check.eq(a.chars().filter(c -> c == '/').count(), b.chars().filter(c -> c == '/').count(), "depth");
            Check.isFalse(a.equals(b), "changed " + b);
        }
        Check.eq(".txt", ext(out.get(1)), "known extension kept");
        Check.eq(".csv", ext(out.get(2)), "known extension kept");
        Check.eq(".weird", ext(out.get(6)), "every extension kept (CONTRACT 1.3, review M2-2-a)");
        Check.isTrue(kept.test("txt") && kept.test("csv") && kept.test("html") && kept.test("weird"),
                "kept extensions recorded");
        Check.isFalse(kept.test("quillborne") || kept.test("readme"), "nothing else kept");
        // One folder name for every member inside it, and for the folder entry itself.
        String folder = out.get(0);
        Check.isTrue(out.get(1).startsWith(folder) && out.get(2).startsWith(folder), "folder shared");
        // The same component maps alike in another place: the page and its companion folder stay linked.
        String page = out.get(3);
        String stem = page.substring(0, page.length() - ".html".length());
        Check.isTrue(out.get(4).startsWith(stem + "_"), "companion folder follows the page: " + out);
        // The rename map knows files and folders, with and without the slash.
        RenameMap m = names.renames();
        Check.eq(out.get(1), m.outputName(in[1]), "file");
        Check.eq(folder, m.outputName("quillborne/"), "folder entry");
        Check.eq(folder.substring(0, folder.length() - 1), m.outputName("quillborne"), "folder without slash");
        Check.isTrue(m.outputName("quillborne/sub/") != null, "implicit folder");
        Check.eq(names.name(in[1]), out.get(1), "asking twice");
        Check.eq(in.length, names.renamed(), "renamed count");
    }

    @Test
    public void aCompanionFolderFollowsItsPageWhicheverComesFirst() throws Exception {
        // M6-4, H16: <stem>_files beside <stem>.htm is named <page's output stem>_files, whatever the order.
        String[] in = {"Quillborne_files/", "Quillborne_files/image001.png", "Quillborne_files/filelist.xml",
                "Quillborne.htm", "sub/Vantreck_files/x.png", "sub/Vantreck.html", "Marrowpins_files/y.png",
                "Brannoway_files.txt"};
        KeptTokens kept = new KeptTokens();
        MemberNames names = new MemberNames(engine("companions", String.join(" ", in)), kept);
        names.expect(List.of(in));
        List<String> out = new ArrayList<>();
        for (String n : in) {
            out.add(names.name(n));
        }
        String page = out.get(3);
        String stem = page.substring(0, page.length() - ".htm".length());
        Check.eq(stem + "_files/", out.get(0), "folder entry named after the page");
        Check.isTrue(out.get(1).startsWith(stem + "_files/") && out.get(2).startsWith(stem + "_files/"),
                "members inside it: " + out);
        String sub = out.get(5);
        String subStem = sub.substring(sub.indexOf('/') + 1, sub.length() - ".html".length());
        Check.isTrue(out.get(4).startsWith(sub.substring(0, sub.indexOf('/') + 1) + subStem + "_files/"),
                "in a sub-folder, with .html: " + out);
        Check.isFalse(out.get(6).contains("_files/"), "no page, no companion: " + out.get(6));
        Check.isFalse(out.get(7).contains("_files"), "a file is no companion folder: " + out.get(7));
        Check.isTrue(kept.test("files"), "the convention's word is kept");
        for (String o : out) {
            String low = o.toLowerCase(java.util.Locale.ROOT);
            Check.isFalse(low.contains("quillborne") || low.contains("vantreck") || low.contains("marrowpins"),
                    "names scrambled: " + o);
        }
        // Without the list of members, no folder is a companion.
        MemberNames plain = new MemberNames(engine("companions", String.join(" ", in)), new KeptTokens());
        Check.isFalse(plain.name("Quillborne_files/a.png").startsWith(plain.name("Quillborne.htm")
                .replace(".htm", "") + "_files/"), "the suffix is scrambled like any word");
    }

    @Test
    public void namesAreUniqueAfterCaseFoldingEvenWhenShortUnitsCollide() throws Exception {
        // One-digit stems have eight or nine outputs; the engine lets them share once half are taken.
        for (String seed : List.of("a", "b", "c", "d", "e")) {
            MemberNames names = new MemberNames(engine(seed, ""), new KeptTokens());
            Set<String> seen = new HashSet<>();
            for (int i = 1; i <= 9; i++) {
                for (String folder : List.of("", "d/", "D" + i + "/")) {
                    String o = names.name(folder + i + ".txt");
                    Check.isTrue(seen.add(Uni.norm(o)), "unique: " + o);
                    Check.isTrue(o.endsWith(".txt"), "extension kept on a re-draw");
                }
            }
            for (char c = 'a'; c <= 'z'; c++) {
                String o = names.name(c + ".md");
                Check.isTrue(seen.add(Uni.norm(o)), "unique: " + o);
            }
        }
    }

    @Test
    public void smallShapesStayInjectivePerFolderWheneverPossible() throws Exception {
        // Review M2-2-a finding 3: d/a..z.txt and e/A..Z.TXT need all 26 one-letter names in each folder.
        for (String seed : List.of("a", "b", "c", "d", "e", "f", "g", "h")) {
            MemberNames names = new MemberNames(engine(seed, ""), new KeptTokens());
            Set<String> seen = new HashSet<>();
            for (char c = 'a'; c <= 'z'; c++) {
                Check.isTrue(seen.add(Uni.norm(names.name("d/" + c + ".txt"))), "unique in d");
            }
            for (char c = 'A'; c <= 'Z'; c++) {
                String o = names.name("e/" + c + ".TXT");
                Check.isTrue(seen.add(Uni.norm(o)), "unique in e: " + o);
                Check.isTrue(o.endsWith(".TXT"), "extension as written");
            }
            // Ten one-digit stems, nine of them non-zero: every name of the shape is used, none twice.
            Set<String> digits = new HashSet<>();
            for (int i = 0; i <= 9; i++) {
                Check.isTrue(digits.add(names.name("n/" + i + ".md")), "digits unique");
            }
        }
    }

    @Test
    public void thePlanMapsOutputMembersToHowPass1ReadThem() {
        ArchivePlan plan = new ArchivePlan();
        MemberReading html = new MemberReading(true, null);
        MemberReading text = new MemberReading(false, null);
        plan.reading(MemberPath.of(0), text);
        plan.reading(MemberPath.of(2), html);
        plan.reading(MemberPath.of(2, 1), text);
        plan.decided(MemberPath.of(1), new ArchivePlan.Decision(null, ArchivePlan.Omission.ENCRYPTED));
        Check.isTrue(plan.decision(MemberPath.of(1)).omitted(), "decision kept");
        plan.placed(MemberPath.of(0), 0);
        plan.placed(MemberPath.of(2), 1);
        plan.placed(MemberPath.of(2, 1), 0);
        Check.isTrue(plan.reading(MemberPath.of(0)) == text, "first member");
        Check.isTrue(plan.reading(MemberPath.of(1)) == html, "third input member is second output member");
        Check.isTrue(plan.reading(MemberPath.of(1, 0)) == text, "nested");
        Check.isTrue(plan.reading(MemberPath.of(2)) == null, "nothing placed there");
        plan.displaced(MemberPath.of(2));
        Check.isTrue(plan.reading(MemberPath.of(1)) == null && plan.reading(MemberPath.of(1, 0)) == null,
                "a member left out after placing takes its contents with it");
        Check.isTrue(plan.reading(MemberPath.of(0)) == text, "others stay");
        Check.eq("failure:encrypted", ArchivePlan.Omission.ENCRYPTED.reason(), "reason");
        Check.eq(4, ArchivePlan.Omission.ENCRYPTED.exitCode().code(), "exit code");
    }
}
