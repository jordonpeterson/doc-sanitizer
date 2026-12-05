package docsan.xml;

import docsan.core.Budget;

import java.nio.charset.StandardCharsets;

/**
 * Run in a child JVM with a small heap by {@link XmlMemoryTest}: rewrites a part at {@link XmlScanner#MAX_PART_BYTES}
 * in the shape named by the argument, every value non-Latin-1 so strings take two bytes per char. Prints "OK".
 */
public final class XmlMemoryProbe {
    private XmlMemoryProbe() {
    }

    public static void main(String[] args) throws Exception {
        int limit = XmlScanner.MAX_PART_BYTES - 64;
        int value = XmlScanner.MAX_VALUE_CHARS;
        StringBuilder b = new StringBuilder(limit).append("<r>");
        long size = 7;
        switch (args[0]) {
            case "text" -> {
                String node = "<t>日" + "a".repeat(value - 1) + "</t>";
                long nb = node.getBytes(StandardCharsets.UTF_8).length;
                for (; size + nb < limit; size += nb) {
                    b.append(node);
                }
            }
            case "attr" -> {
                String node = "<t a='日" + "a".repeat(value - 1) + "'/>";
                long nb = node.getBytes(StandardCharsets.UTF_8).length;
                for (; size + nb < limit; size += nb) {
                    b.append(node);
                }
            }
            case "cells" -> {
                String node = "<c r=\"A1\" s=\"3\"><v>日 Lorem 12</v></c>";
                long nb = node.getBytes(StandardCharsets.UTF_8).length;
                for (; size + nb < limit; size += nb) {
                    b.append(node);
                }
            }
            default -> throw new IllegalArgumentException();
        }
        byte[] part = b.append("</r>").toString().getBytes(StandardCharsets.UTF_8);
        b = null;
        XmlRewriter.Result r = XmlRewriter.rewrite(part, new XmlKit.AllValues(XmlKit::shift, false), Budget.unlimited());
        System.out.println(r.changed() && part.length <= XmlScanner.MAX_PART_BYTES ? "OK" : "UNCHANGED");
    }
}
