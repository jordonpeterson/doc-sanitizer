package docsan.log;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * The tool's only logger (PLAN.md 2.9). {@link #event} is the whole API for events: no overload takes a
 * {@code String}, an {@code Object} or a {@code Throwable}, because those can carry input text (the JDK's
 * XML parser quotes input in its messages). Everything goes to stderr; nothing is written to stdout.
 */
public final class Log {
    private static volatile PrintStream sink = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.err),
            true, StandardCharsets.US_ASCII);

    private Log() {
    }

    public static void event(LogCode code, long... numbers) {
        StringBuilder sb = new StringBuilder("docsan: ").append(code.id());
        if (numbers != null) {
            for (long n : numbers) {
                sb.append(' ').append(n);
            }
        }
        PrintStream out = sink;
        synchronized (out) {
            out.println(sb);
            out.flush();
        }
    }

    /**
     * For the top-level handler of an unexpected throwable only: prints {@link LogCode#UNCAUGHT}, then the class
     * name and stack frames of the throwable and its causes. Never a message.
     */
    public static void crash(Throwable t) {
        StringBuilder sb = new StringBuilder("docsan: ").append(LogCode.UNCAUGHT.id());
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable c = t; c != null && seen.add(c); c = c.getCause()) {
            sb.append('\n').append(c == t ? "" : "caused by ").append(c.getClass().getName());
            for (StackTraceElement f : c.getStackTrace()) {
                sb.append("\n\tat ").append(f.getClassName()).append('.').append(f.getMethodName())
                        .append(':').append(f.getLineNumber());
            }
        }
        PrintStream out = sink;
        synchronized (out) {
            out.println(sb);
            out.flush();
        }
    }

    /** Tests only: send log lines elsewhere. Returns the previous sink. */
    public static PrintStream redirect(PrintStream to) {
        PrintStream old = sink;
        sink = to;
        return old;
    }
}
