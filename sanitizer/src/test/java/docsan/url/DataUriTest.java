package docsan.url;

import docsan.core.Budget;
import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.image.ImageFormat;
import docsan.leak.KeptTokens;
import docsan.log.LogCode;
import docsan.scramble.AvoidSet;
import docsan.scramble.RunKey;
import docsan.scramble.ScrambleEngine;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.function.IntPredicate;

/** M6-4: {@link DataUri} (PLAN.md 3h). Every word is invented; no fixture content. */
public class DataUriTest {
    private static final List<String> WORDS = List.of("quillborne", "vantreck", "marrowpins", "brannoway",
            "ostrelline", "plovercorp");

    /** A budget that counts what it is told, with a nesting bound. */
    static final class Counting implements Budget {
        final int maxDepth;
        int depth;
        int deepest;
        long decoded;

        Counting(int maxDepth) {
            this.maxDepth = maxDepth;
        }

        @Override
        public void member() {
        }

        @Override
        public void inflated(long delta, long producedSoFar, long compressedSoFar) {
        }

        @Override
        public void decoded(long delta) {
            decoded += delta;
        }

        @Override
        public void enter() throws SanitizeException {
            if (depth + 1 > maxDepth) {
                throw new SanitizeException(ExitCode.RESOURCE_LIMIT, LogCode.LIMIT_NESTING, depth + 1L);
            }
            depth++;
            deepest = Math.max(deepest, depth);
        }

        @Override
        public void leave() {
            depth--;
        }

        @Override
        public void tick() {
        }
    }

    private static ScrambleEngine engine() {
        return new ScrambleEngine(RunKey.fromSeed("data uri".getBytes(StandardCharsets.US_ASCII)),
                AvoidSet.ofText(String.join(" ", WORDS)));
    }

    private static DataUri uri(KeptTokens kept, Budget budget, DataUri.Payloads p) {
        ScrambleEngine e = engine();
        return new DataUri(e, kept, budget, new UrlRewriter(e, kept), p);
    }

    private static DataUri uri() {
        return uri(new KeptTokens(), new Counting(2), DataUri.TEXT_ONLY);
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String body(String url) {
        int c = url.indexOf(',');
        int h = url.indexOf('#', c);
        return url.substring(c + 1, h < 0 ? url.length() : h);
    }

    private static void noWords(String s, String what) {
        String low = s.toLowerCase(Locale.ROOT);
        for (String w : WORDS) {
            Check.isFalse(low.contains(w), w + " survives in " + what + ": " + s);
        }
    }

    private static SanitizeException refused(DataUri u, String value, int exit, LogCode code) {
        SanitizeException e = Check.fails(SanitizeException.class, () -> u.rewrite(value), value);
        Check.eq(exit, e.code().code(), "exit for " + value);
        Check.eq(code, e.reason(), "reason for " + value);
        return e;
    }

    @Test
    public void aTextPayloadIsDecodedScrambledAndEncodedAgain() throws SanitizeException {
        String in = "data:text/plain;base64," + b64("Quillborne met Vantreck at 4471902.");
        String out = uri().rewrite(in);
        Check.isTrue(out.startsWith("data:text/plain;base64,"), "type and marker kept: " + out);
        String text = new String(Base64.getDecoder().decode(body(out)), StandardCharsets.UTF_8);
        Check.eq("Quillborne met Vantreck at 4471902.".length(), text.length(), "same length: " + text);
        Check.eq(' ', text.charAt(10), "punctuation and white space stay");
        Check.isTrue(text.endsWith("."), "punctuation stays");
        noWords(text, "the decoded payload");
        Check.isFalse(text.contains("4471902"), "digits scrambled");
    }

    @Test
    public void schemeAndMarkerKeepTheirSpelling() throws SanitizeException {
        String out = uri().rewrite("  DATA:Text/Plain ; BASE64," + b64("quillborne") + " ");
        Check.isTrue(out.startsWith("DATA:Text/Plain ; BASE64,"), out);
    }

    @Test
    public void theBase64FormIsReused() throws SanitizeException {
        DataUri u = uri();
        // URL-safe alphabet without padding: the payload's bytes give both '-' and '_' in their encoding.
        byte[] raw = "quillborne?>?>vantreck~~".getBytes(StandardCharsets.UTF_8);
        String url = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        Check.isTrue(url.contains("-") || url.contains("_"), "precondition: url-safe characters in " + url);
        String out = body(u.rewrite("data:;base64," + url));
        Check.isFalse(out.contains("+") || out.contains("/") || out.contains("="), "url-safe, unpadded: " + out);
        // Padding kept.
        String padded = b64("quillborne");
        Check.isTrue(padded.endsWith("="), "precondition");
        Check.isTrue(body(u.rewrite("data:;base64," + padded)).endsWith("="), "padding kept");
        // Line wrapping: the first line's width and the separator, repeated.
        String s = b64("Quillborne and Vantreck walked from Ostrelline to Brannoway with the marrowpins.");
        StringBuilder wrapped = new StringBuilder();
        for (int i = 0; i < s.length(); i += 16) {
            if (i > 0) {
                wrapped.append("\r\n ");
            }
            wrapped.append(s, i, Math.min(s.length(), i + 16));
        }
        String w = body(u.rewrite("data:text/plain;base64," + wrapped));
        String[] lines = w.split("\r\n ", -1);
        Check.isTrue(lines.length > 2, "wrapped: " + w);
        for (int i = 0; i < lines.length - 1; i++) {
            Check.eq(16, lines[i].length(), "width of line " + i + " in " + w);
        }
        String text = new String(Base64.getDecoder().decode(w.replace("\r\n ", "")), StandardCharsets.UTF_8);
        noWords(text, "the wrapped payload");
    }

    @Test
    public void thePercentFormEscapesTheSameCharacters() throws SanitizeException {
        String out = uri().rewrite("data:,%3cp%3eQuillborne%20vantreck%3c%2fp%3e");
        String b = body(out);
        // Escaped as before with the lower-case hex kept; letters raw, except a run that would be read glued to the
        // hexadecimal letter of the escape before it (%3cp reads "cp", %3eQuill "eQuill"): those are escaped too.
        Check.isTrue(b.matches("%3c%[0-9a-f]{2}%3e(%[0-9a-f]{2}){10}%20[a-z]{8}%3c%2f%[0-9a-f]{2}%3e"),
                "escaped as before: " + out);
        noWords(URLDecoder.decode(b, StandardCharsets.UTF_8), "the percent payload");
        // Letters that were escaped stay escaped (their class was escaped), raw ones raw.
        String esc = body(uri().rewrite("data:,%51%55%49%4C%4C"));
        Check.isTrue(esc.matches("(%[0-9A-F]{2}){5}"), "letters stay escaped: " + esc);
        Check.isFalse(URLDecoder.decode(esc, StandardCharsets.UTF_8).equalsIgnoreCase("QUILL"), "and changed");
        // Non-ASCII written raw in a UTF-8 payload stays raw; '%' and '#' can never stand raw.
        String raw = body(uri().rewrite("data:text/plain;charset=utf-8,Quillbörne"));
        Check.eq(10, raw.codePointCount(0, raw.length()), "raw characters stay raw: " + raw);
    }

    @Test
    public void aDeclaredCharsetDecidesTheBytes() throws SanitizeException {
        String le = Base64.getEncoder().encodeToString("Quillborne".getBytes(StandardCharsets.UTF_16LE));
        String out = uri().rewrite("data:text/plain;charset=utf-16le;base64," + le);
        Check.isTrue(out.startsWith("data:text/plain;charset=utf-16le;base64,"), out);
        byte[] p = Base64.getDecoder().decode(body(out));
        Check.eq(20, p.length, "two bytes per character");
        String text = new String(p, StandardCharsets.UTF_16LE);
        Check.eq(10, text.length(), text);
        Check.isTrue(Character.isUpperCase(text.charAt(0)), "classes kept: " + text);
        noWords(text, "the UTF-16 payload");
        // A legacy charset holding ASCII only.
        String w = uri().rewrite("data:text/plain;charset=windows-1252,quillborne");
        Check.isTrue(w.startsWith("data:text/plain;charset=windows-1252,"), w);
        noWords(w, "a windows-1252 payload");
    }

    @Test
    public void parametersAreTextUnlessOnAClosedList() throws SanitizeException {
        KeptTokens kept = new KeptTokens();
        DataUri u = uri(kept, new Counting(2), DataUri.TEXT_ONLY);
        String out = u.rewrite("data:text/plain;charset=quillborne;name=vantreck.txt;marrowpins=brannoway;ostrelline,x");
        Check.isTrue(out.startsWith("data:text/plain;charset="), out);
        Check.isTrue(out.contains(";name="), "a listed parameter name is kept: " + out);
        noWords(out, "the parameters");
        Check.isFalse(kept.test("quillborne") || kept.test("vantreck"), "nothing of the values is kept");
        // A known charset label is kept, quoted or not.
        Check.isTrue(u.rewrite("data:text/plain;charset=\"UTF-8\",x").startsWith("data:text/plain;charset=\"UTF-8\","),
                "a quoted known label is kept");
        // An unknown text subtype is text: the type word stays, the subtype is scrambled.
        String sub = u.rewrite("data:text/x-quillborne,x");
        Check.isTrue(sub.startsWith("data:text/") && sub.length() == "data:text/x-quillborne,x".length(), sub);
        noWords(sub, "an unknown text subtype");
    }

    @Test
    public void aFragmentIsText() throws SanitizeException {
        String out = uri().rewrite("data:,x#quillborne");
        Check.isTrue(out.matches("data:,.#[A-Za-z]{10}"), out);
        noWords(out, "the fragment");
    }

    @Test
    public void whatCannotBeReadIsRefusedAndNeverCopied() {
        DataUri u = uri();
        refused(u, "data:text/plain;base64", 5, LogCode.DATA_URI_INVALID);                    // no comma
        refused(u, "data:text/plain#quillborne,x", 5, LogCode.DATA_URI_INVALID);              // fragment first
        refused(u, "data:,quill%2", 5, LogCode.DATA_URI_INVALID);
        refused(u, "data:,quill%zzborne", 5, LogCode.DATA_URI_INVALID);
        refused(u, "data:;base64,QUJDR", 5, LogCode.DATA_URI_INVALID);                       // 4n+1
        refused(u, "data:;base64,QU=JD", 5, LogCode.DATA_URI_INVALID);                        // padding inside
        refused(u, "data:;base64,ab+c_d==", 5, LogCode.DATA_URI_INVALID);                     // two alphabets
        refused(u, "data:;base64,QUJD*", 5, LogCode.DATA_URI_INVALID);
        refused(u, "data:text/plain;charset=utf-8;base64,/w==", 5, LogCode.DATA_URI_INVALID);  // not UTF-8
        refused(u, "data:text/plain;charset=utf-16le;base64,QUJD", 5, LogCode.DATA_URI_INVALID); // odd length
        refused(u, "data:application/octet-stream;base64,QUJD", 6, LogCode.DATA_URI_UNSUPPORTED);
        refused(u, "data:quillborne,x", 6, LogCode.DATA_URI_UNSUPPORTED);                      // no subtype
        refused(u, "data:image/png;base64,QUJD", 6, LogCode.DATA_URI_UNSUPPORTED);           // no image handler here
        refused(u, "data:;base64,/w==", 6, LogCode.DATA_URI_UNSUPPORTED);                     // no charset, not UTF-8
    }

    @Test
    public void eachPayloadIsANestingLevelAndItsBytesAreCounted() throws SanitizeException {
        Counting budget = new Counting(2);
        List<DataUri> self = new ArrayList<>();
        DataUri.Payloads nesting = new DataUri.Payloads() {
            @Override
            public String css(String sheet, IntPredicate encodable) throws SanitizeException {
                int at = sheet.indexOf("data:");
                return at < 0 ? sheet : sheet.substring(0, at) + self.get(0).rewrite(sheet.substring(at));
            }

            @Override
            public byte[] html(byte[] payload) {
                throw new AssertionError();
            }

            @Override
            public byte[] xml(byte[] payload) {
                throw new AssertionError();
            }

            @Override
            public byte[] image(byte[] payload, ImageFormat format) {
                throw new AssertionError();
            }

            @Override
            public byte[] archive(byte[] payload) {
                throw new AssertionError();
            }
        };
        DataUri u = uri(new KeptTokens(), budget, nesting);
        self.add(u);
        String two = "data:text/css;base64," + b64("data:text/plain," + "quillborne");
        String out = u.rewrite(two);
        Check.eq(2, budget.deepest, "two levels");
        Check.eq(0, budget.depth, "every level left");
        Check.isTrue(budget.decoded >= "quillborne".length(), "decoded bytes counted");
        noWords(new String(Base64.getDecoder().decode(body(out)), StandardCharsets.UTF_8), "the nested payload");
        String three = "data:text/css;base64," + b64("data:text/css," + "data:text/plain,quillborne");
        SanitizeException e = refused(u, three, 8, LogCode.LIMIT_NESTING);
        Check.eq(0, budget.depth, "levels left after a refusal: " + e.numbers()[0]);
    }

    @Test
    public void onlyLongMixedRunsAreRecordedAndOnlyWhereTheyStand() throws SanitizeException {
        // Review M6-4: pass 3 blanks a run the tool wrote only where it wrote it, and only when a leak checker would
        // blank it too (40 characters or more, mixing cases and digits).
        KeptTokens kept = new KeptTokens();
        String mixed = "UXVpbGxib3JuZSBtZXQgVmFudHJlY2sgYXQgOTk5OTk5";    // 44 characters, mixed
        String plain = "QUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFB";    // 44 characters, too few lower case
        int mark = kept.mark();
        kept.encoded(mixed);
        kept.encoded(plain);
        kept.encoded("QnJhbm5vd2F5");                                      // short
        String page = "<p>x</p><a href=\"data:;base64," + mixed + "\">" + plain + "</a>";
        byte[] doc = page.getBytes(StandardCharsets.UTF_8);
        kept.place(doc, mark, 1, true);
        List<KeptTokens.Span> spans = kept.blanks(sha(doc));
        Check.eq(1, spans.size(), "the long mixed run only: " + spans);
        Check.eq(page.indexOf(mixed), spans.get(0).offset(), "its exact place");
        Check.eq(mixed.length(), spans.get(0).length(), "its length");
        Check.eq(null, kept.blanks(sha("other".getBytes(StandardCharsets.UTF_8))), "nowhere else");
        Check.eq(mark, kept.mark(), "placed runs are no longer pending");
        // A whole rewrite records the runs of the base64 body it writes.
        int m2 = kept.mark();
        String url = uri(kept, new Counting(2), DataUri.TEXT_ONLY).rewrite("data:;base64," + b64("x"));
        Check.isTrue(url.startsWith("data:;base64,"), url);
        Check.eq(m2, kept.mark(), "a four-character run is never recorded");
        Check.isFalse(kept.test("quillborne"), "nothing kept");
    }

    @Test
    public void aBase64RunAfterAnEscapeIsNotGluedToIt() throws SanitizeException {
        // Review M6-4-a F4 ii: %2F followed by raw letters reads as one word ("FPz"); the letters are escaped too.
        String out = body(uri().rewrite("data:;base64,Pz8%2FPw%3D%3D"));     // "????": nothing to scramble
        Check.eq("Pz8%2F%50%77%3D%3D", out, "the letters after the escape's hex letter are escaped too");
    }

    @Test
    public void jsonKeepsItsThreeLiteralNamesOnly() throws SanitizeException {
        KeptTokens kept = new KeptTokens();
        String out = uri(kept, new Counting(2), DataUri.TEXT_ONLY).rewrite("data:application/json,"
                + "%7B%22quillborne%22%3Atrue%2C%22vantreck%22%3Anull%2C%22x%22%3Afalse%2C%22y%22%3A%22True%22%7D");
        String json = URLDecoder.decode(body(out), StandardCharsets.UTF_8);
        Check.isTrue(json.contains(":true,") && json.contains(":null,") && json.contains(":false,"), json);
        Check.isFalse(json.contains("\"True\""), "only the exact literal names: " + json);
        noWords(json, "the JSON payload");
    }

    private static String sha(byte[] b) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
