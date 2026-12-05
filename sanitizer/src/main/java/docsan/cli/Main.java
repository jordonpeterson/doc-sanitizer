package docsan.cli;

import docsan.log.Log;

import java.nio.file.Path;

/** Entry point. {@code bin/sanitize} starts this class; see CONTRACT 1.1 for the arguments. */
public final class Main {
    private Main() {
    }

    public static void main(String[] argv) {
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> Log.crash(e));
        int code;
        try {
            Path cwd = Path.of("").toAbsolutePath();
            Path tmp = Path.of(System.getProperty("java.io.tmpdir", "/tmp")).toAbsolutePath();
            code = new RunController(cwd, tmp).run(argv);
        } catch (Throwable e) {
            Log.crash(e);
            code = 70;
        }
        System.exit(code);
    }
}
