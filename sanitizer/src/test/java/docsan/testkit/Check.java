package docsan.testkit;

import java.util.Arrays;
import java.util.Objects;

/** Assertions for the in-repository runner. */
public final class Check {
    private Check() {
    }

    public static void isTrue(boolean cond, String what) {
        if (!cond) {
            throw new AssertionError(what);
        }
    }

    public static void isFalse(boolean cond, String what) {
        isTrue(!cond, what);
    }

    public static void eq(Object expected, Object actual, String what) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(what + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void eq(long expected, long actual, String what) {
        if (expected != actual) {
            throw new AssertionError(what + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void bytesEq(byte[] expected, byte[] actual, String what) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError(what + ": byte arrays differ");
        }
    }

    public interface Body {
        void run() throws Exception;
    }

    /** Runs {@code body}, which must throw an instance of {@code type}; returns it. */
    public static <T extends Throwable> T fails(Class<T> type, Body body, String what) {
        try {
            body.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            throw new AssertionError(what + ": expected " + type.getSimpleName() + " but got " + t, t);
        }
        throw new AssertionError(what + ": expected " + type.getSimpleName() + " but nothing was thrown");
    }
}
