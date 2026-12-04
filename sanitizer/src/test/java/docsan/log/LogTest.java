package docsan.log;

import docsan.core.ExitCode;
import docsan.core.SanitizeException;
import docsan.testkit.Check;
import docsan.testkit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class LogTest {

    private static String capture(Runnable r) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        PrintStream old = Log.redirect(new PrintStream(b, true, StandardCharsets.UTF_8));
        try {
            r.run();
        } finally {
            Log.redirect(old);
        }
        return b.toString(StandardCharsets.UTF_8);
    }

    @Test
    public void eventIsACodeAndNumbers() {
        Check.eq("docsan: E0204 3 -1\n", capture(() -> Log.event(LogCode.USAGE_BAD_VALUE, 3, -1)), "line");
        Check.eq("docsan: E7001\n", capture(() -> Log.event(LogCode.NOT_IMPLEMENTED)), "no numbers");
    }

    @Test
    public void codesAreUniqueAndPrintNoWords() {
        Set<Integer> seen = new HashSet<>();
        for (LogCode c : LogCode.values()) {
            Check.isTrue(seen.add(c.number()), "unique " + c);
            Check.isTrue(c.id().matches("E[0-9]{4}"), "id shape " + c);
        }
    }

    @Test
    public void crashPrintsClassAndFramesButNeverTheMessage() {
        String out = capture(() -> Log.crash(new IllegalStateException("Quillborne secret",
                new java.io.IOException("Vantreck detail"))));
        Check.isTrue(out.startsWith("docsan: E7004\njava.lang.IllegalStateException"), "class name");
        Check.isTrue(out.contains("caused by java.io.IOException"), "cause");
        Check.isTrue(out.contains("\tat docsan.log.LogTest"), "frames");
        Check.isFalse(out.contains("Quillborne") || out.contains("Vantreck") || out.contains("secret"), "no message");
    }

    /** PLAN.md 2.9: no logging or error API takes text. */
    @Test
    public void noLoggingOrErrorApiTakesText() {
        List<Executable> api = new ArrayList<>();
        for (Method m : Log.class.getDeclaredMethods()) {
            if (Modifier.isPublic(m.getModifiers()) && !m.getName().equals("crash") && !m.getName().equals("redirect")) {
                api.add(m);
            }
        }
        for (Constructor<?> c : SanitizeException.class.getConstructors()) {
            api.add(c);
        }
        Check.isTrue(api.size() >= 2, "found the API");
        for (Executable e : api) {
            for (Class<?> p : e.getParameterTypes()) {
                Check.isFalse(CharSequence.class.isAssignableFrom(p) || p == Object.class
                        || Throwable.class.isAssignableFrom(p) || p == Object[].class, "text parameter in " + e);
            }
        }
    }

    @Test
    public void sanitizeExceptionCarriesNoMessage() {
        SanitizeException e = new SanitizeException(ExitCode.CORRUPT_INPUT, LogCode.IO_ERROR, 4);
        Check.isTrue(e.getMessage() == null, "message");
        Check.eq(ExitCode.CORRUPT_INPUT, e.code(), "code");
        Check.eq(4L, e.numbers()[0], "numbers");
        Check.fails(IllegalArgumentException.class, () -> new SanitizeException(ExitCode.OK, LogCode.IO_ERROR), "OK");
    }
}
