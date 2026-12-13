package com.foobnix.words;

import org.ebookdroid.droids.mupdf.codec.TextWord;

import java.util.ArrayList;
import java.util.List;

public class Sentences {

    private static final int MAX_WORDS = 60;

    public static String around(final TextWord[][] lines, final List<TextWord> selected) {
        if (lines == null || selected == null || selected.isEmpty()) {
            return "";
        }
        final List<TextWord> words = new ArrayList<TextWord>();
        for (TextWord[] line : lines) {
            if (line == null) {
                continue;
            }
            for (TextWord w : line) {
                if (w != null && w.w != null && w.w.trim().length() > 0) {
                    words.add(w);
                }
            }
        }
        final int first = indexOf(words, selected.get(0));
        final int last = indexOf(words, selected.get(selected.size() - 1));
        if (first < 0 || last < first) {
            return "";
        }
        int start = first;
        while (start > 0 && first - start < MAX_WORDS && !endsSentence(words.get(start - 1).w)) {
            start--;
        }
        int end = last;
        while (end < words.size() - 1 && end - last < MAX_WORDS && !endsSentence(words.get(end).w)) {
            end++;
        }
        final StringBuilder out = new StringBuilder();
        for (int i = start; i <= end; i++) {
            final String w = words.get(i).w.trim();
            if (out.length() > 0 && out.charAt(out.length() - 1) == '-' && i > start) {
                out.setLength(out.length() - 1);
                out.append(w);
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(w);
        }
        return out.toString().replace("\u00AD", "").trim();
    }

    private static int indexOf(final List<TextWord> words, final TextWord word) {
        for (int i = 0; i < words.size(); i++) {
            final TextWord w = words.get(i);
            if (w == word) {
                return i;
            }
        }
        for (int i = 0; i < words.size(); i++) {
            final TextWord w = words.get(i);
            if (w.w.equals(word.w) && Math.abs(w.left - word.left) < 0.002f && Math.abs(w.top - word.top) < 0.002f) {
                return i;
            }
        }
        return -1;
    }

    private static boolean endsSentence(final String w) {
        String s = w.trim();
        while (s.length() > 0 && "\"'”’)»]".indexOf(s.charAt(s.length() - 1)) >= 0) {
            s = s.substring(0, s.length() - 1);
        }
        return s.endsWith(".") || s.endsWith("!") || s.endsWith("?") || s.endsWith("…");
    }
}
