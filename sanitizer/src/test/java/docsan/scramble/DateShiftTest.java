package docsan.scramble;

import docsan.core.Options;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** CONTRACT 1.7 dates, D13 item 8: one offset per run, shape kept, valid dates. */
public class DateShiftTest {
    private static ScrambleEngine engine(String seed, Options.Dates mode) {
        return new ScrambleEngine(ScrambleEngineTest.key(seed), AvoidSet.EMPTY, UserLists.NONE,
                Options.Numbers.SCRAMBLE_DIGITS, mode);
    }

    @Test
    public void offsetRange() {
        for (int i = 0; i < 300; i++) {
            DateShift.Offset o = new DateShift(ScrambleEngineTest.key("o" + i), Options.Dates.SHIFT_PER_RUN).runOffset();
            int d = Math.abs(o.days());
            Check.isTrue(d >= 30 && d <= 3650, "days " + o.days());
            Check.isTrue(o.seconds() >= 1 && o.seconds() <= 86399, "seconds " + o.seconds());
        }
    }

    @Test
    public void isoDatesMoveByOneWholeDayOffset() {
        for (int i = 0; i < 50; i++) {
            ScrambleEngine e = engine("iso" + i, Options.Dates.SHIFT_PER_RUN);
            String a = e.dateTime("2021-03-15", DateShift.Form.ISO);
            String b = e.dateTime("2024-02-29", DateShift.Form.ISO);
            Check.isTrue(a.matches("\\d{4}-\\d{2}-\\d{2}"), "shape " + a);
            long da = ChronoUnit.DAYS.between(LocalDate.parse("2021-03-15"), LocalDate.parse(a));
            long db = ChronoUnit.DAYS.between(LocalDate.parse("2024-02-29"), LocalDate.parse(b));
            Check.eq(da, db, "one offset per run");
            Check.isTrue(Math.abs(da) >= 30 && Math.abs(da) <= 3650, "range " + da);
        }
    }

    @Test
    public void isoDateTimesKeepTheirShape() {
        ScrambleEngine e = engine("dt", Options.Dates.SHIFT_PER_RUN);
        String w3c = e.dateTime("2023-11-02T08:15:30Z", DateShift.Form.ISO);
        Check.isTrue(w3c.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"), "W3CDTF " + w3c);
        long secs = ChronoUnit.SECONDS.between(LocalDateTime.parse("2023-11-02T08:15:30"),
                LocalDateTime.parse(w3c.substring(0, 19)));
        Check.isTrue(secs % 86400 != 0, "seconds moved too");
        String zone = e.dateTime("2023-11-02 08:15+05:30", DateShift.Form.ISO);
        Check.isTrue(zone.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}\\+05:30"), "minutes and zone " + zone);
        String frac = e.dateTime("2023-11-02T08:15:30.123456", DateShift.Form.ISO);
        Check.isTrue(frac.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{6}"), "fraction " + frac);
        Check.isFalse(frac.endsWith(".123456"), "fraction digits scrambled");
        LocalDateTime.parse(frac);   // still a valid date-time
    }

    @Test
    public void serialsKeepDigitCountAndDecimals() {
        for (int i = 0; i < 50; i++) {
            ScrambleEngine e = engine("serial" + i, Options.Dates.SHIFT_PER_RUN);
            String a = e.dateTime("45123", DateShift.Form.SERIAL_1900);
            String b = e.dateTime("45200", DateShift.Form.SERIAL_1900);
            Check.isTrue(a.matches("\\d{5}"), "integer " + a);
            Check.eq(Long.parseLong(a) - 45123, Long.parseLong(b) - 45200, "one offset");
            String f = e.dateTime("45123.75", DateShift.Form.SERIAL_1904);
            Check.isTrue(f.matches("\\d{5}\\.\\d{2}"), "decimals " + f);
            String t = e.dateTime("0.5", DateShift.Form.SERIAL_1900);
            Check.isTrue(t.matches("0\\.\\d"), "time of day " + t);
        }
    }

    @Test
    public void shapeThatCannotHoldFallsBackToAScramble() {
        ScrambleEngine e = engine("edge", Options.Dates.SHIFT_PER_RUN);
        String s = e.dateTime("5", DateShift.Form.SERIAL_1900);
        Check.isTrue(s.matches("[1-9]"), "scrambled as a number " + s);
        String bad = e.dateTime("2023-02-30", DateShift.Form.ISO);
        Check.isTrue(bad.matches("\\d{4}-\\d{2}-\\d{2}"), "invalid date scrambled as text " + bad);
        String odd = e.dateTime("March 2023", DateShift.Form.ISO);
        Check.eq(10, odd.length(), "text scramble keeps length");
        Check.isFalse(odd.startsWith("March"), "scrambled");
    }

    @Test
    public void keepAndRandomize() {
        ScrambleEngine keep = engine("k", Options.Dates.KEEP);
        Check.eq("2021-03-15", keep.dateTime("2021-03-15", DateShift.Form.ISO), "keep");
        ScrambleEngine r = engine("r", Options.Dates.RANDOMIZE);
        String a = r.dateTime("2021-03-15", DateShift.Form.ISO);
        Check.eq(a, r.dateTime("2021-03-15", DateShift.Form.ISO), "same value, same output");
        int differ = 0;
        long d0 = ChronoUnit.DAYS.between(LocalDate.parse("2021-03-15"), LocalDate.parse(a));
        for (int i = 1; i <= 20; i++) {
            String v = LocalDate.parse("2021-03-15").plusDays(i).toString();
            long d = ChronoUnit.DAYS.between(LocalDate.parse(v), LocalDate.parse(r.dateTime(v, DateShift.Form.ISO)));
            if (d != d0) {
                differ++;
            }
        }
        Check.isTrue(differ >= 18, "offsets per value: " + differ);
    }
}
