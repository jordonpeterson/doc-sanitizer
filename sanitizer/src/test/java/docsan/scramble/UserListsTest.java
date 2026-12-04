package docsan.scramble;

import docsan.core.ExitCode;
import docsan.core.Options;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.text.Uni;
import docsan.text.Units;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** D7 (gate-issues/007): list file format and matching, and how the engine applies both lists. */
public class UserListsTest {
    private static byte[] u(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static ScrambleEngine engine(UserLists l) {
        return new ScrambleEngine(ScrambleEngineTest.key("lists"), AvoidSet.EMPTY, l, Options.Numbers.SCRAMBLE_DIGITS,
                Options.Dates.SHIFT_PER_RUN);
    }

    @Test
    public void format() throws SanitizeException {
        UserLists l = UserLists.parse(u("﻿# comment\r\n  Kestrel  \r\n\r\nHARBOUR\rharbour\n12345\n"),
                u("# none\n\n"));
        Check.eq(3, l.allowEntries(), "distinct entries");
        Check.eq(0, l.denyEntries(), "deny entries");
        Check.eq("Kestrel", l.allowEntry("kestrel"), "case-insensitive, entry as written");
        Check.eq("HARBOUR", l.allowEntry("Harbour"), "first spelling");
        Check.eq("12345", l.allowEntry("12345"), "digit unit");
        Check.eq(null, l.allowEntry("Kestrels"), "whole unit only");
        Check.eq(0, UserLists.NONE.allowEntries() + UserLists.NONE.denyEntries(), "none");
    }

    @Test
    public void nfcMatching() throws SanitizeException {
        UserLists l = UserLists.parse(u("Résumé\n"), null);
        Check.eq("Résumé", l.allowEntry("RÉSUMÉ"), "composed unit matches decomposed entry");
    }

    @Test
    public void misuseIsExit2() {
        SanitizeException e = Check.fails(SanitizeException.class,
                () -> UserLists.parse(u("ok\ntwo words\n"), null), "two units");
        Check.eq(ExitCode.USAGE_ERROR, e.code(), "exit 2");
        Check.eq(LogCode.USAGE_LIST_FILE, e.reason(), "reason");
        Check.eq(2L, e.numbers()[0], "line number, not the line");
        Check.fails(SanitizeException.class, () -> UserLists.parse(u("a-b\n"), null), "punctuation");
        Check.fails(SanitizeException.class, () -> UserLists.parse(u("ab1\n"), null), "letters and digits");
        SanitizeException bad = Check.fails(SanitizeException.class,
                () -> UserLists.parse(null, new byte[] {'o', 'k', (byte) 0xC3, '\n'}), "invalid UTF-8");
        Check.eq(ExitCode.USAGE_ERROR, bad.code(), "exit 2");
        Check.isFalse(e.toString().contains("two"), "no content in the exception");
    }

    @Test
    public void allowlistedUnitsAreKeptAndCounted() throws SanitizeException {
        ScrambleEngine e = engine(UserLists.parse(u("Kestrel\n"), null));
        String out = e.text("Kestrel and KESTREL near kestrels");
        Check.isTrue(out.startsWith("Kestrel ") && out.contains(" KESTREL "), "kept as written in the input");
        Check.isFalse(out.endsWith("kestrels"), "another unit is scrambled");
        e.text("Kestrel");
        Check.eq(Map.of("Kestrel", 3L), e.allowlistSurvivors(), "survivors counted per occurrence");
        Check.isFalse(Uni.norm(e.unit("Kestrul", Units.Kind.WORD)).equals("kestrel"), "nothing maps onto an entry");
    }

    @Test
    public void denyListWins() throws SanitizeException {
        UserLists l = UserLists.parse(u("Kestrel\nHarbour\n"), u("STREL\n"));
        Check.eq(1, l.denyEntries(), "deny entries");
        Check.eq(2, l.allowEntries(), "allow entries still counted");
        Check.eq(null, l.allowEntry("Kestrel"), "an allowlist entry containing a deny entry is void");
        Check.eq("Harbour", l.allowEntry("harbour"), "other entry stands");
        Check.isTrue(l.denied("<w:style w:styleId=\"Kestrel\"/>"), "a kept value containing it");
        Check.isFalse(l.denied("Harbour"), "not denied");
        Check.eq(List.of("strel"), l.denyNormalized(), "normalized for the self-check");
        ScrambleEngine e = engine(l);
        Check.isTrue(e.denied("kestrel"), "engine answers for handlers");
        Check.isFalse(e.text("Kestrel").equals("Kestrel"), "scrambled");
    }

    @Test
    public void noOutputContainsADenyEntry() throws SanitizeException {
        ScrambleEngine e = engine(UserLists.parse(null, u("e\n")));
        for (String w : ScrambleEngineTest.words(500, 6, 11)) {
            Check.isFalse(e.unit(w, Units.Kind.WORD).contains("e"), "deny entry in output");
        }
        Check.eq(0, e.exhausted(), "exhausted");
        ScrambleEngine x = engine(UserLists.parse(null, u("X\n")));
        for (char c = 'a'; c <= 'z'; c++) {
            Check.isFalse(x.unit(String.valueOf(c), Units.Kind.WORD).equals("x"), "single letter " + c);
        }
    }
}
