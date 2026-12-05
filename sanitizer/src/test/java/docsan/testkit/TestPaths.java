package docsan.testkit;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Locations the tests need. Tests read {@code contract/} directly and never {@code fixtures/} or {@code .local/}. */
public final class TestPaths {
    private TestPaths() {
    }

    /** The repository root, from the {@code docsan.repo} system property the Gradle task sets. */
    public static Path repo() {
        String p = System.getProperty("docsan.repo");
        if (p == null) {
            throw new IllegalStateException("docsan.repo is not set; run the tests with ./gradlew test");
        }
        return Path.of(p);
    }

    public static Path contract() {
        return repo().resolve("contract");
    }

    /** The {@code sanitizer/} directory. */
    public static Path sanitizer() {
        String p = System.getProperty("docsan.sanitizer");
        return p != null ? Path.of(p) : repo().resolve("sanitizer");
    }

    /** A test resource under {@code src/test/resources/}. */
    public static Path resource(String relative) {
        return sanitizer().resolve("src/test/resources").resolve(relative);
    }

    /** A fresh empty directory under {@code java.io.tmpdir}. */
    public static Path tempDir() throws IOException {
        return Files.createTempDirectory("docsan-test-");
    }

    /** Every path under {@code root}, relative, sorted; directories end with "/". */
    public static List<String> listing(Path root) throws IOException {
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            s.filter(p -> !p.equals(root)).sorted().forEach(p ->
                    out.add(root.relativize(p) + (Files.isDirectory(p) ? "/" : "")));
        }
        return out;
    }

    public static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                dir.toFile().setWritable(true);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
