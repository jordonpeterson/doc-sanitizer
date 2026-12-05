package docsan.scramble;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.log.LogCode;
import docsan.text.Uni;
import docsan.text.Units;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The user's {@code --allowlist} and {@code --deny-list} files (decision D7, gate-issues/007).
 *
 * <ul>
 *   <li><b>Format.</b> UTF-8 (a leading BOM is ignored), one entry per line (LF, CRLF or CR), leading and trailing
 *       white space ignored, empty lines and lines starting with {@code #} ignored. A file that is not valid
 *       UTF-8 is exit 2.</li>
 *   <li><b>Allowlist.</b> Each entry is exactly one scramble unit (CONTRACT 1.7); anything else is exit 2. A unit
 *       equal to an entry after NFC and lower-casing ({@link Uni#norm}) is copied unchanged.</li>
 *   <li><b>Deny-list.</b> Each entry is a string. A value containing an entry (both normalized) is never kept:
 *       a handler's keep rule yields to it ({@link #denied}), an allowlist entry containing one is void, and the
 *       engine re-draws any output that contains one. The self-check searches the output for every entry
 *       ({@link #denyNormalized}).</li>
 * </ul>
 *
 * Counts are of distinct normalized entries. Errors carry the 1-based line number, never the line.
 */
public final class UserLists {
    public static final UserLists NONE = new UserLists(new LinkedHashMap<>(), List.of(), 0);

    /** normalized entry to the entry as written (first occurrence), allowlist entries not voided by the deny-list */
    private final Map<String, String> allow;
    private final List<String> deny;
    private final int allowCount;

    private UserLists(Map<String, String> allow, List<String> deny, int allowCount) {
        this.allow = allow;
        this.deny = List.copyOf(deny);
        this.allowCount = allowCount;
    }

    /** Reads both files (either may be null). Misuse is exit 2 with {@link LogCode#USAGE_LIST_FILE}. */
    public static UserLists load(Path allowlist, Path denyList) throws SanitizeException, IOException {
        return parse(allowlist == null ? null : Files.readAllBytes(allowlist),
                denyList == null ? null : Files.readAllBytes(denyList));
    }

    /** Parses both files' bytes (either may be null). */
    public static UserLists parse(byte[] allowBytes, byte[] denyBytes) throws SanitizeException {
        List<String> denyLines = denyBytes == null ? List.of() : lines(denyBytes);
        List<String> deny = new ArrayList<>();
        for (String line : denyLines) {
            if (line != null) {
                String n = Uni.norm(line);
                if (!deny.contains(n)) {
                    deny.add(n);
                }
            }
        }
        Map<String, String> allow = new LinkedHashMap<>();
        Map<String, Boolean> seen = new HashMap<>();
        List<String> allowLines = allowBytes == null ? List.of() : lines(allowBytes);
        for (int i = 0; i < allowLines.size(); i++) {
            String line = allowLines.get(i);
            if (line == null) {
                continue;
            }
            List<Units.Unit> u = Units.units(line);
            if (u.size() != 1 || u.get(0).start() != 0 || u.get(0).end() != line.length()) {
                throw new SanitizeException(ExitCode.USAGE_ERROR, LogCode.USAGE_LIST_FILE, i + 1);
            }
            String n = Uni.norm(line);
            if (seen.putIfAbsent(n, Boolean.TRUE) == null && !containsAny(n, deny)) {
                allow.put(n, line);
            }
        }
        return new UserLists(allow, deny, seen.size());
    }

    /** Entries per line; null for a line that holds no entry. */
    private static List<String> lines(byte[] bytes) throws SanitizeException {
        String text;
        try {
            CharBuffer cb = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes));
            text = cb.toString();
        } catch (CharacterCodingException e) {
            throw new SanitizeException(ExitCode.USAGE_ERROR, LogCode.USAGE_LIST_FILE, 0);
        }
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        List<String> out = new ArrayList<>();
        for (String raw : text.split("\r\n|\r|\n", -1)) {
            String s = raw.strip();
            out.add(s.isEmpty() || s.startsWith("#") ? null : s);
        }
        return out;
    }

    private static boolean containsAny(String normalized, List<String> entries) {
        for (String e : entries) {
            if (normalized.contains(e)) {
                return true;
            }
        }
        return false;
    }

    /** Distinct allowlist entries in the file, voided ones included ({@code config.user_allowlist_entries}). */
    public int allowEntries() {
        return allowCount;
    }

    /** Distinct deny-list entries ({@code config.deny_list_entries}). */
    public int denyEntries() {
        return deny.size();
    }

    /** The allowlist entry, as written, that keeps this unit; null when the unit is not allowlisted. */
    public String allowEntry(String unit) {
        return allow.isEmpty() ? null : allow.get(Uni.norm(unit));
    }

    /** Normalized forms of the effective allowlist entries, in file order. */
    List<String> allowNormalized() {
        return List.copyOf(allow.keySet());
    }

    /** Whether {@code value} contains a deny-list entry, both normalized: such a value must not be kept. */
    public boolean denied(CharSequence value) {
        return !deny.isEmpty() && deniedNormalized(Uni.norm(value));
    }

    /** {@link #denied} for a value already normalized with {@link Uni#norm}. */
    public boolean deniedNormalized(String normalized) {
        return !deny.isEmpty() && containsAny(normalized, deny);
    }

    /** The deny-list entries after {@link Uni#norm}, in file order, for the self-check. */
    public List<String> denyNormalized() {
        return deny;
    }
}
