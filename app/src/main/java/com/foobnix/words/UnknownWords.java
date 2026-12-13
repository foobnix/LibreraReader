package com.foobnix.words;

import android.content.Context;
import android.graphics.RectF;

import com.foobnix.LibreraApp;
import com.foobnix.android.utils.LOG;
import com.foobnix.model.AppAnnotation;
import com.foobnix.pdf.info.model.AnnotationType;

import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class UnknownWords {

    public static final String COLOR = "#4FC3F7";

    public static final AppAnnotation MARK = new AppAnnotation();

    static {
        MARK.color = COLOR;
        MARK.setType(AnnotationType.HIGHLIGHT);
    }

    public static class Entry {
        public String text = "";
        public String sentence = "";
        public String translation = "";
        public String book = "";
        public long time;

        public String key() {
            return normalize(text);
        }

        public boolean isWord() {
            return UnknownWords.isWord(text);
        }
    }

    private static UnknownWords instance;

    private final File file;
    private final List<Entry> entries = new ArrayList<Entry>();
    private volatile Set<String> keys = Collections.emptySet();

    public static synchronized UnknownWords get() {
        if (instance == null) {
            instance = new UnknownWords(LibreraApp.context);
        }
        return instance;
    }

    private UnknownWords(final Context context) {
        file = new File(context.getFilesDir(), "unknown-words.json");
        load();
    }

    public static String normalize(final String text) {
        if (text == null) {
            return "";
        }
        String s = text.replace('’', '\'').replace('­', ' ').trim().toLowerCase(Locale.ROOT);
        s = s.replaceAll("\\s+", " ");
        int start = 0;
        int end = s.length();
        while (start < end && !Character.isLetterOrDigit(s.charAt(start))) {
            start++;
        }
        while (end > start && !Character.isLetterOrDigit(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    public static boolean isWord(final String text) {
        final String n = normalize(text);
        return n.length() > 0 && n.indexOf(' ') < 0;
    }

    static List<String> baseForms(final String w) {
        final List<String> out = new ArrayList<String>();
        if (w.endsWith("'s")) {
            out.add(w.substring(0, w.length() - 2));
        }
        if (w.endsWith("ies") && w.length() > 4) {
            out.add(w.substring(0, w.length() - 3) + "y");
        }
        if (w.endsWith("ied") && w.length() > 4) {
            out.add(w.substring(0, w.length() - 3) + "y");
        }
        if (w.endsWith("es") && w.length() > 3) {
            out.add(w.substring(0, w.length() - 2));
        }
        if (w.endsWith("s") && !w.endsWith("ss") && w.length() > 3) {
            out.add(w.substring(0, w.length() - 1));
        }
        if (w.endsWith("ed") && w.length() > 4) {
            addStem(out, w.substring(0, w.length() - 2));
        }
        if (w.endsWith("ing") && w.length() > 5) {
            addStem(out, w.substring(0, w.length() - 3));
        }
        return out;
    }

    private static void addStem(final List<String> out, final String stem) {
        out.add(stem);
        out.add(stem + "e");
        final int n = stem.length();
        if (n > 2 && stem.charAt(n - 1) == stem.charAt(n - 2)) {
            out.add(stem.substring(0, n - 1));
        }
    }

    private String matchKey(final String normalized, final Set<String> set) {
        if (normalized.isEmpty() || set.isEmpty()) {
            return null;
        }
        if (set.contains(normalized)) {
            return normalized;
        }
        for (String form : baseForms(normalized)) {
            if (set.contains(form)) {
                return form;
            }
        }
        return null;
    }

    public boolean contains(final String text) {
        return matchKey(normalize(text), keys) != null;
    }

    public synchronized void add(final String text, final String sentence, final String translation, final String book) {
        final String key = normalize(text);
        if (key.isEmpty()) {
            return;
        }
        Entry found = null;
        for (Entry e : entries) {
            if (e.key().equals(key)) {
                found = e;
                break;
            }
        }
        if (found == null) {
            found = new Entry();
            found.text = isWord(text) ? key : text.trim();
            found.time = System.currentTimeMillis();
            entries.add(0, found);
        }
        if (sentence != null && !sentence.trim().isEmpty() && found.sentence.isEmpty()) {
            found.sentence = sentence.trim();
        }
        if (translation != null && !translation.trim().isEmpty()) {
            found.translation = translation.trim();
        }
        if (book != null && !book.isEmpty() && found.book.isEmpty()) {
            found.book = book;
        }
        changed();
    }

    public synchronized boolean remove(final String text) {
        final String key = matchKey(normalize(text), keys);
        final String wanted = key != null ? key : normalize(text);
        boolean removed = false;
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).key().equals(wanted)) {
                entries.remove(i);
                removed = true;
            }
        }
        if (removed) {
            changed();
        }
        return removed;
    }

    public synchronized List<Entry> list() {
        return new ArrayList<Entry>(entries);
    }

    public List<RectF> rectsOn(final TextWord[][] lines) {
        final List<RectF> result = new ArrayList<RectF>();
        final Set<String> set = keys;
        if (lines == null || set.isEmpty()) {
            return result;
        }
        for (TextWord[] line : lines) {
            if (line == null) {
                continue;
            }
            for (TextWord word : line) {
                if (word == null || word.w == null) {
                    continue;
                }
                if (matchKey(normalize(word.w), set) != null) {
                    result.add(new RectF(word));
                }
            }
        }
        return result;
    }

    public String exportText() {
        final StringBuilder out = new StringBuilder();
        for (Entry e : list()) {
            out.append(e.text);
            if (!e.translation.isEmpty()) {
                out.append(" — ").append(e.translation);
            }
            if (!e.sentence.isEmpty()) {
                out.append("\n    ").append(e.sentence);
            }
            out.append('\n');
        }
        return out.toString();
    }

    private void changed() {
        final Set<String> next = new HashSet<String>();
        for (Entry e : entries) {
            if (e.isWord()) {
                next.add(e.key());
            }
        }
        keys = next;
        save();
    }

    private synchronized void load() {
        entries.clear();
        try {
            if (file.exists()) {
                final String json = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                final JSONArray array = new JSONArray(json);
                for (int i = 0; i < array.length(); i++) {
                    final JSONObject o = array.getJSONObject(i);
                    final Entry e = new Entry();
                    e.text = o.optString("text");
                    e.sentence = o.optString("sentence");
                    e.translation = o.optString("translation");
                    e.book = o.optString("book");
                    e.time = o.optLong("time");
                    if (!e.text.isEmpty()) {
                        entries.add(e);
                    }
                }
            }
        } catch (Throwable e) {
            LOG.e(e);
        }
        final Set<String> next = new HashSet<String>();
        for (Entry e : entries) {
            if (e.isWord()) {
                next.add(e.key());
            }
        }
        keys = next;
    }

    private synchronized void save() {
        try {
            final JSONArray array = new JSONArray();
            for (Entry e : entries) {
                final JSONObject o = new JSONObject();
                o.put("text", e.text);
                o.put("sentence", e.sentence);
                o.put("translation", e.translation);
                o.put("book", e.book);
                o.put("time", e.time);
                array.put(o);
            }
            final File tmp = new File(file.getPath() + ".tmp");
            try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                writer.write(array.toString(1));
            }
            if (!tmp.renameTo(file)) {
                LOG.d("UnknownWords", "rename failed");
            }
        } catch (Throwable e) {
            LOG.e(e);
        }
    }
}
