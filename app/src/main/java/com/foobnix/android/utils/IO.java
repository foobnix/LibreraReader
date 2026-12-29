package com.foobnix.android.utils;

import com.foobnix.mobi.parser.IOUtils;

import com.foobnix.LibreraApp;

import org.librera.JSONArray;
import org.librera.JSONException;
import org.librera.JSONTokener;
import org.librera.LinkedJSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class IO {

    static HashMap<Integer, Object> locks = new HashMap<>();

    /**
     * The thread every background write goes through, in the order the writes were asked for.
     *
     * It used to be the app's one shared worker, the same thread that renders book pages and
     * reads outlines - so a page turned and the phone locked left the reading position queued
     * behind work that could take seconds, and a process killed in the background in the
     * meantime never wrote it at all.
     */
    private static final ExecutorService writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "@T IO writer"));

    // Two threads asking for the same file at once could each make a lock of their own.
    public static synchronized Object getLock(File file) {
        Object l = locks.get(file.hashCode());
        if (l == null) {
            l = new Object();
            locks.put(file.hashCode(), l);
        } else {
            LOG.d("mylock", file.getPath(), l);
        }
        return l;
    }


    public static void writeObj(File file, Object o) {
        //new Thread(() -> writeObjAsync(file, o), "@T writeObj").start();
        writer.execute(() -> writeObjSync(file, o));
    }

    /** Whether the file now holds it: a failed write leaves the old content in place. */
    public static boolean writeObjSync(File file, Object o) {
        LOG.d("writeObjAsync", file.getPath());
        if (o instanceof LinkedJSONObject || o instanceof JSONArray) {
            LOG.d("writeObjAsync", "LinkedJSONObject");
            return IO.writeString(file, o.toString());
        } else if (o instanceof String) {
            LOG.d("writeObjAsync", "String");
            return IO.writeString(file, (String) o);
        } else {
            //LOG.d("writeObjAsync", "Class", o.getClass().getName());
            return IO.writeString(file, Objects.toJSONString(o));
        }
    }

    public static void readObj(File file, Object o) {

        try {
            if (!file.exists()) {
                LOG.d("readObj not exsits", file.getPath());
                return;
            }

            // Read as the other profile files are: a settings file cut short keeps every setting
            // still readable in it, and a copy of itself, instead of every setting going back to
            // its default and being saved that way at the next change.
            Objects.loadFromJson(o, readJsonObject(file));

        } catch (Exception e) {
            LOG.e(e);
        }

    }

    /**
     * What a profile file that cannot be read whole is copied to, beside it: the file's name, this,
     * and the time the file was last changed.
     */
    public static final String DAMAGED_SUFFIX = ".damaged-";

    /**
     * The object in the file; for one that cannot be read whole, every entry before the damage.
     *
     * A file that could not be read whole - cut short by an interrupted copy or sync, say - used
     * to read as empty, and every save reads the file, puts its one change and writes it back: the
     * progress file was left with the one book just read, every other book's position gone, and
     * nothing kept of what was there. Bookmarks, annotations, tags and settings went the same way.
     * Now the damaged file is first copied beside itself, and the entries that are still whole are
     * read as they are. An entry cut short is left out rather than guessed at - a number cut in
     * two still reads as a number - and stays in the copy.
     */
    public static LinkedJSONObject readJsonObject(File file) {

        final String s = readString(file);
        if (isBlank(s)) {
            return new LinkedJSONObject();
        }

        try {
            return new LinkedJSONObject(s);
        } catch (JSONException e) {
            LOG.e(e, "readJsonObject damaged", file);
            keepDamaged(file, s);
            final LinkedJSONObject whole = wholeEntries(s);
            LOG.d("readJsonObject recovered", file, whole.length());
            return whole;
        }

    }

    /** As {@link #readJsonObject}, for the files that hold a list: favorites, recent, excluded. */
    public static JSONArray readJsonArray(File file) {

        final String s = readString(file);
        if (isBlank(s)) {
            return new JSONArray();
        }

        try {
            return new JSONArray(s);
        } catch (JSONException e) {
            LOG.e(e, "readJsonArray damaged", file);
            keepDamaged(file, s);
            final JSONArray whole = wholeItems(s);
            LOG.d("readJsonArray recovered", file, whole.length());
            return whole;
        }
    }

    /**
     * Nothing written yet. Not a file of zero bytes, though, which is what a file being written
     * when the power went often is left as: trimmed, it looked empty too, and was never kept.
     */
    private static boolean isBlank(String s) {
        return TxtUtils.isEmpty(s) && s.indexOf('\u0000') < 0;
    }

    /**
     * Whether the value that comes next ends in a mark of its own: an object, a list or a quoted
     * text that could be read is whole, even with nothing after it. A number or a word cut short
     * reads as one too, so it is whole only once what follows it is read.
     */
    private static boolean hasClosingMark(JSONTokener x) throws JSONException {
        final char c = x.nextClean();
        x.back();
        return c == '{' || c == '[' || c == '"' || c == '\'';
    }

    /** Each key and value read in turn, up to the first that is not whole. */
    static LinkedJSONObject wholeEntries(String s) {
        final LinkedJSONObject res = new LinkedJSONObject();
        try {
            final JSONTokener x = new JSONTokener(s);
            if (x.nextClean() != '{') {
                return res;
            }
            for (; ; ) {
                char c = x.nextClean();
                if (c != '"' && c != '\'') {
                    return res;
                }
                final String key = x.nextString(c);
                if (x.nextClean() != ':') {
                    return res;
                }
                final boolean closed = hasClosingMark(x);
                final Object value = x.nextValue();
                c = x.nextClean();
                final boolean last = c != ',';
                if (last && c != '}' && !closed) {
                    return res;
                }
                if (value != null && !res.has(key)) {
                    res.put(key, value);
                }
                if (last) {
                    return res;
                }
            }
        } catch (Exception e) {
            return res;
        }
    }

    /** Each item read in turn, up to the first that is not whole. */
    static JSONArray wholeItems(String s) {
        final JSONArray res = new JSONArray();
        try {
            final JSONTokener x = new JSONTokener(s);
            if (x.nextClean() != '[') {
                return res;
            }
            if (x.nextClean() == ']') {
                return res;
            }
            x.back();
            for (; ; ) {
                final boolean closed = hasClosingMark(x);
                final Object value = x.nextValue();
                final char c = x.nextClean();
                final boolean last = c != ',';
                if (last && c != ']' && !closed) {
                    return res;
                }
                res.put(value);
                if (last) {
                    return res;
                }
            }
        } catch (Exception e) {
            return res;
        }
    }

    /**
     * A copy of a damaged file, beside it, named by when the file was last changed: read again
     * and again until the next save, the same damage is copied once, and a later one is not
     * written over an earlier copy.
     */
    private static void keepDamaged(File file, String content) {
        try {
            final File copy = new File(file.getParentFile(), file.getName() + DAMAGED_SUFFIX + file.lastModified());
            if (copy.exists()) {
                return;
            }
            if (!copyFile(file, copy)) {
                // Not readable as bytes any more for some reason: what was read is still worth keeping.
                writeString(copy, content);
            }
            LOG.d("lib-IO", "damaged file kept", copy);
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * The last file read or written, held as one value so its name and its content can never
     * come from two different files.
     *
     * They used to be two separate fields. A thread that had set the name but not yet the
     * content left a moment where another thread asking for that file was handed the previous
     * file's text - and a save reading the progress file that way wrote it back as some other
     * file plus one book, losing every other book's position. Nor was the content ever checked
     * against the disk, so a file replaced by sync went on being read as it was before.
     */
    private static final class Cached {
        final String path;
        final long modified;
        final long length;
        final String content;

        Cached(File file, String content) {
            this.path = file.getPath();
            this.modified = file.lastModified();
            this.length = file.length();
            this.content = content;
        }

        boolean isFor(File file) {
            return path.equals(file.getPath()) && modified == file.lastModified() && length == file.length();
        }
    }

    private static volatile Cached cached;

    public static String readString(File file) {
        return readString(file, false);
    }

    public static String readStringFromAsset(String assetName) throws IOException {
        InputStream open = LibreraApp.context.getAssets().open(assetName);
        return readString(open);
    }

    public static String readString(InputStream open) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        IOUtils.copy(open, out);
        return out.toString().trim();
    }


    public static String readString(File file, boolean withSeparator) {
        final Cached hit = cached;
        if (!withSeparator && hit != null && hit.isFor(file)) {
            LOG.d("lib-IO", "read cache", file);
            return hit.content;
        }
        synchronized (getLock(file)) {

            try {
                if (!file.exists()) {
                    return "";
                }
                LOG.d("lib-IO", "read file", file);
                StringBuilder builder = new StringBuilder();
                String aux = "";
                BufferedReader reader = new BufferedReader(new FileReader(file));
                String separator = System.getProperty("line.separator");

                while ((aux = reader.readLine()) != null) {
                    builder.append(aux);
                    if (withSeparator) {
                        builder.append(separator);
                    }
                }
                reader.close();
                final String content = builder.toString();
                if (!withSeparator) {
                    cached = new Cached(file, content);
                }
                return content;
            } catch (Exception e) {
                LOG.e(e);
            }
            return "";
        }
    }

    public static boolean writeString(File file, String string) {
        if (string == null) {
            string = "";
        }
        synchronized (getLock(file)) {
            if (!writeBytes(file, string.getBytes())) {
                return false;
            }
            cached = new Cached(file, string);
            return true;
        }
    }

    /** Puts the bytes in the file, all of them or, when that fails, none. */
    public static boolean writeBytes(File file, byte[] bytes) {

        synchronized (getLock(file)) {

            try {
                LOG.d("lib-IO", "write file", file);
                new File(file.getParent()).mkdirs();

                // Written beside the file and then put in its place, so the file is always
                // either the old content or the new one. Written in place, a process killed
                // in the background part way through - a locked phone is where that happens -
                // left it empty or cut short, and an unreadable progress file reads as no
                // progress at all: every book back to its first page.
                final File tmp = new File(file.getPath() + ".tmp");
                OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp));
                try {
                    out.write(bytes);
                    out.flush();
                } finally {
                    out.close();
                }
                if (!tmp.renameTo(file)) {
                    LOG.d("lib-IO", "rename failed, writing in place", file);
                    tmp.delete();
                    OutputStream direct = new BufferedOutputStream(new FileOutputStream(file));
                    try {
                        direct.write(bytes);
                        direct.flush();
                    } finally {
                        direct.close();
                    }
                }

                // Sync finds what changed by this time, and shared storage can go on reporting the
                // one before after a file is put in place: the change would then never leave the
                // device, while the file itself reads as new.
                file.setLastModified(System.currentTimeMillis());

                // What was read of it before may be told apart by nothing: the same length, written
                // within the same second
                cached = null;

            } catch (Exception e) {
                LOG.e(e);
                return false;
            }
            return true;
        }
    }

    /** Whether two files hold the same bytes. */
    public static boolean sameContent(File a, File b) throws IOException {
        if (a.length() != b.length()) {
            return false;
        }
        try (InputStream in1 = new BufferedInputStream(new FileInputStream(a), 64 * 1024);
             InputStream in2 = new BufferedInputStream(new FileInputStream(b), 64 * 1024)) {
            for (int c = in1.read(); c >= 0; c = in1.read()) {
                if (c != in2.read()) {
                    return false;
                }
            }
            return in2.read() < 0;
        }
    }

    public static boolean copyFile(File from, File to) {
        try {
            new File(to.getParent()).mkdirs();

            InputStream input = new BufferedInputStream(new FileInputStream(from));
            OutputStream output = new BufferedOutputStream(new FileOutputStream(to));

            IOUtils.copyClose(input, output);

            LOG.d("Copy file form to", from, to);
        } catch (IOException e) {
            LOG.e(e);
            return false;
        }
        return true;
    }

    public static boolean copyFile(InputStream from, File to) {
        try {
            new File(to.getParent()).mkdirs();

            InputStream input = new BufferedInputStream(from);
            OutputStream output = new BufferedOutputStream(new FileOutputStream(to));

            IOUtils.copyClose(input, output);

            LOG.d("Copy file form to", from, to);
        } catch (IOException e) {
            LOG.e(e);
            return false;
        }
        return true;
    }
}
