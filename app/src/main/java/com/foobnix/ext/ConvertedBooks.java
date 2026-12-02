package com.foobnix.ext;

import com.foobnix.android.utils.LOG;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Which converted books stay in {@link CacheZipUtils#CACHE_BOOK_DIR} when another is opened.
 *
 * Only the book being opened used to be kept, so going back to the book read before converted it
 * all over again - for a large EPUB that is most of the time it takes to open. Now the books
 * opened last are kept too, up to {@link #KEEP_BOOKS} of them and {@link #KEEP_BYTES} in all.
 *
 * A book here is the files whose names start with its cache file's name: the converted copy, its
 * footnotes ({@code .json}) and the like. Only a converted {@code .epub} is kept for later. It is
 * a book on its own, while a loose {@code .html} has images and stylesheets beside it under other
 * names, which are cleared as before.
 */
public final class ConvertedBooks {

    /** The books kept, the one being opened among them. */
    static final int KEEP_BOOKS = 5;

    /** The most the books kept may take, beyond the one being opened, which is always kept. */
    static final long KEEP_BYTES = 256L * 1024 * 1024;

    /** The names of the books kept, the one opened last first. */
    static final String RECENT = ".recent";

    /** Kept whatever is opened, as removeFiles always did. */
    private static final String OUTLINE = "outline";

    private ConvertedBooks() {
    }

    /**
     * Clears the cache of everything but the book being opened and those opened before it that
     * are still kept.
     *
     * @param current the cache file of the book being opened; null leaves the cache alone, as a
     *                format with no cache file of its own always did
     */
    public static synchronized void keep(final File dir, final File current) {
        if (dir == null || current == null) {
            return;
        }
        try {
            final File[] files = dir.listFiles();
            if (files == null) {
                return;
            }
            final List<String> recent = read(dir);
            final String name = current.getName();
            recent.remove(name);
            recent.add(0, name);

            final List<String> kept = new ArrayList<String>();
            kept.add(name);
            long bytes = 0;
            for (int i = 1; i < recent.size() && kept.size() < KEEP_BOOKS; i++) {
                final String other = recent.get(i);
                if (!other.endsWith(".epub")) {
                    continue;
                }
                final long size = sizeOf(files, other);
                if (size == 0 || bytes + size > KEEP_BYTES) {
                    // Gone already, or too big to fit beside those more recent
                    continue;
                }
                bytes += size;
                kept.add(other);
            }

            for (File file : files) {
                final String fileName = file.getName();
                if (fileName.equals(OUTLINE) || fileName.equals(RECENT) || isKept(fileName, kept)) {
                    continue;
                }
                if (file.isDirectory()) {
                    CacheZipUtils.deleteDir(file);
                } else {
                    file.delete();
                }
                LOG.d("ConvertedBooks removed", file);
            }
            write(dir, kept);
            LOG.d("ConvertedBooks kept", kept, bytes / 1024 + "KB");
        } catch (Throwable e) {
            LOG.e(e);
        }
    }

    private static boolean isKept(final String fileName, final List<String> kept) {
        for (String name : kept) {
            if (fileName.startsWith(name)) {
                return true;
            }
        }
        return false;
    }

    private static long sizeOf(final File[] files, final String name) {
        long size = 0;
        for (File file : files) {
            if (file.isFile() && file.getName().startsWith(name)) {
                size += file.length();
            }
        }
        return size;
    }

    static List<String> read(final File dir) {
        final List<String> names = new ArrayList<String>();
        final File file = new File(dir, RECENT);
        if (!file.isFile()) {
            return names;
        }
        BufferedReader in = null;
        try {
            in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                // A name with a path in it would let a damaged list reach outside the folder
                if (!line.isEmpty() && line.indexOf('/') < 0 && !names.contains(line)) {
                    names.add(line);
                }
            }
        } catch (Throwable e) {
            LOG.e(e);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Throwable e) {
                    LOG.e(e);
                }
            }
        }
        return names;
    }

    private static void write(final File dir, final List<String> names) {
        OutputStream out = null;
        try {
            final StringBuilder text = new StringBuilder();
            for (String name : names) {
                text.append(name).append('\n');
            }
            out = new FileOutputStream(new File(dir, RECENT));
            out.write(text.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) {
            LOG.e(e);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable e) {
                    LOG.e(e);
                }
            }
        }
    }
}
