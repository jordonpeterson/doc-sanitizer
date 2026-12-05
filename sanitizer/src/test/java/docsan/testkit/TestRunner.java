package docsan.testkit;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * The in-repository test runner (D12): finds every {@code *Test} class under the given class directories,
 * runs each {@link Test} method on a fresh instance in name order, prints failures, and exits 1 if any test
 * failed or none was found. System property {@code docsan.testFilter} limits the run to classes or methods
 * whose {@code Class.method} name contains it.
 */
public final class TestRunner {
    private TestRunner() {
    }

    public static void main(String[] args) throws Exception {
        String filter = System.getProperty("docsan.testFilter", "");
        List<String> classes = new ArrayList<>();
        for (String dir : args) {
            Path root = Path.of(dir);
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> s = Files.walk(root)) {
                s.filter(p -> p.getFileName().toString().endsWith("Test.class"))
                        .filter(p -> !p.getFileName().toString().contains("$"))
                        .forEach(p -> classes.add(className(root, p)));
            }
        }
        classes.sort(Comparator.naturalOrder());
        int run = 0;
        int failed = 0;
        for (String cn : classes) {
            Class<?> c = Class.forName(cn);
            if (Modifier.isAbstract(c.getModifiers())) {
                continue;
            }
            List<Method> methods = new ArrayList<>();
            for (Method m : c.getDeclaredMethods()) {
                if (m.isAnnotationPresent(Test.class)) {
                    methods.add(m);
                }
            }
            methods.sort(Comparator.comparing(Method::getName));
            for (Method m : methods) {
                String name = c.getSimpleName() + "." + m.getName();
                if (!filter.isEmpty() && !(c.getName() + "." + m.getName()).contains(filter)) {
                    continue;
                }
                run++;
                try {
                    Object o = c.getDeclaredConstructor().newInstance();
                    m.setAccessible(true);
                    m.invoke(o);
                } catch (InvocationTargetException e) {
                    failed++;
                    report(name, e.getCause());
                } catch (ReflectiveOperationException e) {
                    failed++;
                    report(name, e);
                }
            }
        }
        System.out.println("docsan tests: " + run + " run, " + failed + " failed");
        if (failed > 0 || run == 0) {
            System.exit(1);
        }
    }

    private static void report(String name, Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        System.out.println("FAIL " + name);
        System.out.println(sw.toString().lines().limit(12).map(l -> "    " + l)
                .reduce("", (a, b) -> a + b + "\n"));
    }

    private static String className(Path root, Path file) {
        String rel = root.relativize(file).toString();
        return rel.substring(0, rel.length() - ".class".length()).replace(java.io.File.separatorChar, '.');
    }
}
