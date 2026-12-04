package docsan.core;

import docsan.testkit.Check;
import docsan.testkit.Test;
import docsan.testkit.TestPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Rules that are easiest to hold by reading the production source. */
public class SourceTest {
    private static List<Path> mainSources() throws Exception {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(TestPaths.sanitizer().resolve("src/main/java"))) {
            s.filter(p -> p.toString().endsWith(".java")).forEach(out::add);
        }
        Check.isTrue(!out.isEmpty(), "found sources");
        return out;
    }

    private static void forbid(Pattern p, String why) throws Exception {
        for (Path f : mainSources()) {
            String text = Files.readString(f);
            Check.isFalse(p.matcher(text).find(), why + ": " + f.getFileName());
        }
    }

    /** O4: no network. */
    @Test
    public void noNetworkClasses() throws Exception {
        forbid(Pattern.compile("\\bjava\\.net\\.(?!URI\\b)|\\bjava\\.net\\.http\\b|\\bSocket\\b|\\bURLConnection\\b"),
                "network");
    }

    /** PLAN.md 2.9: nothing on stdout, no exception text anywhere. */
    @Test
    public void noStdoutAndNoExceptionText() throws Exception {
        forbid(Pattern.compile("System\\.out|printStackTrace|getMessage\\(|getLocalizedMessage\\("),
                "stdout or exception text");
    }

    /**
     * O5, PLAN.md 6 ("file creation only through RunContext"): the calls that create, write or move files appear only
     * in the run's temporary directory ({@code RunContext}), the report writer, and the final move in the controller.
     */
    @Test
    public void filesAreCreatedOnlyWhereAllowed() throws Exception {
        Pattern p = Pattern.compile("Files\\.(createTempFile|createTempDirectory|createFile|createDirector(y|ies)"
                + "|newOutputStream|newBufferedWriter|newByteChannel|write|writeString|createLink|createSymbolicLink"
                + "|move|copy)\\(|new (java\\.io\\.)?(FileOutputStream|RandomAccessFile|FileWriter|PrintWriter)\\((?!java\\.io\\.FileDescriptor)"
                + "|FileChannel\\.open\\(");
        List<String> allowed = List.of("RunContext.java", "ReportBuilder.java", "RunController.java");
        for (Path f : mainSources()) {
            if (allowed.contains(f.getFileName().toString())) {
                continue;
            }
            Check.isFalse(p.matcher(Files.readString(f)).find(), "file creation outside RunContext: " + f.getFileName());
        }
    }

    /** D12, AGENTS.md: JDK only. */
    @Test
    public void onlyJdkAndOwnImports() throws Exception {
        Pattern imp = Pattern.compile("(?m)^import\\s+(?:static\\s+)?([a-zA-Z0-9_.]+)");
        for (Path f : mainSources()) {
            var m = imp.matcher(Files.readString(f));
            while (m.find()) {
                String name = m.group(1);
                Check.isTrue(name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("docsan."),
                        "import " + name + " in " + f.getFileName());
            }
        }
    }
}
