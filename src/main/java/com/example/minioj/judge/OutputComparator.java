package com.example.minioj.judge;

import java.util.ArrayList;
import java.util.List;

public final class OutputComparator {

    private OutputComparator() {
    }

    public static boolean matches(String expected, String actual) {
        return normalize(expected).equals(normalize(actual));
    }

    private static String normalize(String s) {
        if (s == null) {
            return "";
        }
        String unified = s.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = unified.split("\n", -1);
        List<String> cleaned = new ArrayList<>(lines.length);
        for (String line : lines) {
            cleaned.add(line.replaceAll("[ \\t]+$", ""));
        }
        while (!cleaned.isEmpty() && cleaned.get(cleaned.size() - 1).isEmpty()) {
            cleaned.remove(cleaned.size() - 1);
        }
        return String.join("\n", cleaned);
    }
}
