package docsan.xml;

import docsan.testkit.Check;
import docsan.testkit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Review M3-1-a item 1: rewriting a part at the size and value bounds fits in {@link #HEAP}, well under the
 * launcher's 1 GiB, which leaves the rest for detection, pass 1, the engine and pass 3.
 */
public class XmlMemoryTest {
    static final String HEAP = "-Xmx320m";

    private static void probe(String shape) throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        Process p = new ProcessBuilder(List.of(java.toString(), HEAP, "-cp", System.getProperty("java.class.path"),
                XmlMemoryProbe.class.getName(), shape)).redirectErrorStream(true).start();
        byte[] out = p.getInputStream().readAllBytes();
        Check.isTrue(p.waitFor(120, TimeUnit.SECONDS), shape + ": finished");
        String text = new String(out, StandardCharsets.UTF_8);
        Check.isTrue(p.exitValue() == 0 && text.contains("OK"), shape + " under " + HEAP + ": " + text);
    }

    @Test
    public void largestValuesFit() throws Exception {
        probe("text");
        probe("attr");
    }

    @Test
    public void manySmallElementsFit() throws Exception {
        probe("cells");
    }
}
