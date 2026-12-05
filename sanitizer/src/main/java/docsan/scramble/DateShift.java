package docsan.scramble;

import docsan.core.Options;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dates (CONTRACT 1.1 {@code --dates}, 1.7, F9; reading D13 item 8 of gate-issues/010).
 *
 * <ul>
 *   <li>{@code shift-per-run}: one offset per run, derived from the run key: whole days in ±[30, 3650] plus
 *       seconds in [1, 86399]. A value without a time part moves by whole days only; a value with minutes but no
 *       seconds moves by whole minutes.</li>
 *   <li>{@code randomize}: an offset of the same kind per distinct value, derived from the key and the value, so a
 *       value maps to the same output everywhere in the run.</li>
 *   <li>{@code keep}: unchanged.</li>
 * </ul>
 *
 * The result keeps the value's shape: the same separators, zone and field widths for ISO 8601 text, the same
 * integer digit count and the same number of decimals for a serial. When the offset would change the shape or
 * leave the valid range, the opposite offset is tried; when that fails too, {@link #shift} returns null and the
 * caller scrambles the value as a number or text instead.
 */
public final class DateShift {
    public static final int MIN_DAYS = 30;
    public static final int MAX_DAYS = 3650;

    public enum Form {
        /** Spreadsheet serial, 1900 date system: day 1 is 1900-01-01; integer part 0 is a time of day. */
        SERIAL_1900(2958465),
        /** Spreadsheet serial, 1904 date system. */
        SERIAL_1904(2957003),
        /**
         * ISO 8601 / W3CDTF: {@code YYYY-MM-DD}, optionally {@code T} or a space and {@code hh:mm}, {@code :ss},
         * a fraction with {@code .} or {@code ,}, and a zone ({@code Z}, {@code ±hh}, {@code ±hh:mm}, {@code ±hhmm}).
         */
        ISO(0);

        /** Largest serial (9999-12-31). */
        final long max;

        Form(long max) {
            this.max = max;
        }
    }

    /** An offset: days (non-zero, sign included) and seconds in [1, 86399]. */
    record Offset(int days, int seconds) {
        Offset negate() {
            return new Offset(-days, -seconds);
        }
    }

    private static final Pattern ISO = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})(?:([T ])(\\d{2}):(\\d{2})(?::(\\d{2})(?:([.,])(\\d+))?)?)?"
                    + "(Z|[+-]\\d{2}(?::?\\d{2})?)?");
    private static final Pattern SERIAL = Pattern.compile("(\\d+)(?:\\.(\\d+))?");
    private static final BigDecimal DAY_SECONDS = BigDecimal.valueOf(86400);

    private final RunKey key;
    private final Options.Dates mode;
    private final Offset runOffset;

    public DateShift(RunKey key, Options.Dates mode) {
        this.key = key;
        this.mode = mode;
        this.runOffset = offset(key.mac("docsan date shift 1".getBytes(StandardCharsets.US_ASCII)));
    }

    public Options.Dates mode() {
        return mode;
    }

    /** The run's offset (for tests). */
    Offset runOffset() {
        return runOffset;
    }

    static Offset offset(byte[] h) {
        long a = u32(h, 0);
        long b = u32(h, 4);
        long c = u32(h, 8);
        int days = MIN_DAYS + (int) (a % (MAX_DAYS - MIN_DAYS + 1));
        if ((b & 1) == 1) {
            days = -days;
        }
        int secs = 1 + (int) (c % 86399);
        return new Offset(days, secs);
    }

    private static long u32(byte[] h, int at) {
        return ((h[at] & 0xFFL) << 24) | ((h[at + 1] & 0xFFL) << 16) | ((h[at + 2] & 0xFFL) << 8) | (h[at + 3] & 0xFFL);
    }

    private Offset offsetFor(String value, Form form) {
        if (mode != Options.Dates.RANDOMIZE) {
            return runOffset;
        }
        byte[] v = value.getBytes(StandardCharsets.UTF_8);
        byte[] msg = new byte[v.length + 2];
        msg[0] = 0x03;
        msg[1] = (byte) form.ordinal();
        System.arraycopy(v, 0, msg, 2, v.length);
        return offset(key.mac(msg));
    }

    /**
     * The shifted value, or null when it does not parse or cannot keep its shape. Under {@code keep} the value
     * itself. {@code fraction} rewrites the digits of an ISO fraction of a second (they are not shifted, but
     * they may be a token).
     */
    public String shift(String value, Form form, UnaryOperator<String> fraction) {
        if (mode == Options.Dates.KEEP) {
            return value;
        }
        Offset off = offsetFor(value, form);
        String r = form == Form.ISO ? iso(value, off, fraction) : serial(value, form, off);
        if (r == null) {
            r = form == Form.ISO ? iso(value, off.negate(), fraction) : serial(value, form, off.negate());
        }
        return r;
    }

    private static String iso(String value, Offset off, UnaryOperator<String> fraction) {
        Matcher m = ISO.matcher(value);
        if (!m.matches()) {
            return null;
        }
        try {
            int y = Integer.parseInt(m.group(1));
            int mo = Integer.parseInt(m.group(2));
            int d = Integer.parseInt(m.group(3));
            StringBuilder b = new StringBuilder(value.length());
            if (m.group(4) == null) {
                LocalDate nd = LocalDate.of(y, mo, d).plusDays(off.days());
                if (!yearOk(nd.getYear())) {
                    return null;
                }
                date(b, nd.getYear(), nd.getMonthValue(), nd.getDayOfMonth());
            } else {
                int hh = Integer.parseInt(m.group(5));
                int mi = Integer.parseInt(m.group(6));
                boolean hasSec = m.group(7) != null;
                int ss = hasSec ? Integer.parseInt(m.group(7)) : 0;
                long secs = hasSec ? off.seconds() : off.seconds() / 60 * 60;
                LocalDateTime t = LocalDateTime.of(y, mo, d, hh, mi, ss).plusDays(off.days()).plusSeconds(secs);
                if (!yearOk(t.getYear())) {
                    return null;
                }
                date(b, t.getYear(), t.getMonthValue(), t.getDayOfMonth());
                b.append(m.group(4));
                two(b, t.getHour()).append(':');
                two(b, t.getMinute());
                if (hasSec) {
                    b.append(':');
                    two(b, t.getSecond());
                    if (m.group(8) != null) {
                        String f = fraction.apply(m.group(9));
                        if (f.length() != m.group(9).length()) {
                            throw new IllegalStateException("fraction changed length");
                        }
                        b.append(m.group(8)).append(f);
                    }
                }
            }
            if (m.group(10) != null) {
                b.append(m.group(10));
            }
            return b.toString();
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static boolean yearOk(int y) {
        return y >= 1 && y <= 9999;
    }

    private static void date(StringBuilder b, int y, int mo, int d) {
        b.append(String.format(java.util.Locale.ROOT, "%04d-", y));
        two(b, mo).append('-');
        two(b, d);
    }

    private static StringBuilder two(StringBuilder b, int v) {
        if (v < 10) {
            b.append('0');
        }
        return b.append(v);
    }

    private static String serial(String value, Form form, Offset off) {
        Matcher m = SERIAL.matcher(value);
        if (!m.matches()) {
            return null;
        }
        String intPart = m.group(1);
        int scale = m.group(2) == null ? 0 : m.group(2).length();
        BigDecimal v = new BigDecimal(value);
        BigDecimal secs = BigDecimal.valueOf(off.seconds()).divide(DAY_SECONDS, 24, RoundingMode.HALF_EVEN);
        BigDecimal r;
        if (v.compareTo(BigDecimal.ONE) < 0) {
            if (scale == 0) {
                return null;                 // a bare 0 is no date
            }
            r = v.add(secs);                 // a time of day: seconds only, wrapped into the day
            r = r.subtract(new BigDecimal(r.toBigInteger()));
            r = r.setScale(scale, RoundingMode.HALF_EVEN);
            if (r.compareTo(BigDecimal.ONE) >= 0) {
                r = r.subtract(BigDecimal.ONE);
            }
        } else {
            r = v.add(BigDecimal.valueOf(off.days()));
            if (scale > 0) {
                r = r.add(secs);
            }
            r = r.setScale(scale, RoundingMode.HALF_EVEN);
            if (r.compareTo(BigDecimal.ONE) < 0 || r.compareTo(BigDecimal.valueOf(form.max + 1)) >= 0) {
                return null;
            }
        }
        String s = r.toPlainString();
        int dot = s.indexOf('.');
        String ip = dot < 0 ? s : s.substring(0, dot);
        if (ip.length() > intPart.length()) {
            return null;
        }
        if (ip.length() < intPart.length()) {
            if (!intPart.startsWith("0")) {
                return null;                 // the digit count would change
            }
            s = "0".repeat(intPart.length() - ip.length()) + s;
        }
        return s;
    }
}
