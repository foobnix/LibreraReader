package com.foobnix.ext;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.hypen.HypenUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.BookType;
import org.ebookdroid.core.codec.CodecContext;
import org.ebookdroid.core.codec.CodecDocument;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Every book of a corpus that goes through EpubExtractor - EPUB, MOBI/AZW, DOC/DOCX/RTF/ODT - is
 * opened the way the reader opens it, with hyphenation on, converting on
 * {@link EpubExtractor#convertThreads()} threads; an EPUB is also converted on one thread and on
 * four, and the two copies must hold the same files.
 *
 * Push the books to {@code /data/local/tmp/corpus} (or {@code -e dir}). One CSV row per book goes
 * to {@code Android/data/<package>/files/corpus.csv}. A book that kills the process - a native
 * crash - cannot write its row, so the book is named in {@code corpus-current.txt} before it is
 * opened: run the test again and it records that book as CRASH and goes on from the next one. A
 * book that takes longer than {@code -e timeout} seconds (default 180) is recorded as TIMEOUT and
 * ends the run the same way, as whatever it was doing still holds the engine.
 */
@RunWith(AndroidJUnit4.class)
public class CorpusConversionDeviceTest {

    private static final String TAG = "CORPUS";

    private static final Set<String> FORMATS = new HashSet<String>(Arrays.asList(
            "epub", "mobi", "azw", "azw3", "prc", "doc", "docx", "rtf", "odt"));

    private static final Pattern LANGUAGE = Pattern.compile("<dc:language[^>]*>\\s*([A-Za-z]{2,3})");

    private boolean hyphensBefore;
    private String langBefore;
    private int engineBefore;

    @Before
    public void setUp() {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppsConfig.IS_LOG = false;
        CacheZipUtils.init(context);
        CacheZipUtils.createAllCacheDirs();
        AppProfile.init(context);
        hyphensBefore = BookCSS.get().isAutoHypens;
        langBefore = AppSP.get().hypenLang;
        engineBefore = AppState.get().epubEngine;
        BookCSS.get().isAutoHypens = true;
        AppState.get().epubEngine = AppState.EPUB_ENGINE_MUPDF;
    }

    @After
    public void tearDown() {
        BookCSS.get().isAutoHypens = hyphensBefore;
        AppSP.get().hypenLang = langBefore;
        AppState.get().epubEngine = engineBefore;
        TempHolder.get().loadingCancelled.set(false);
    }

    @Test
    public void corpus() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final String dir = arg("dir", "/data/local/tmp/corpus");
        final long timeout = Long.parseLong(arg("timeout", "180"));
        final File results = new File(context.getExternalFilesDir(null), "corpus.csv");
        final File current = new File(context.getExternalFilesDir(null), "corpus-current.txt");

        final List<String> books = new ArrayList<String>();
        for (String line : shell("find " + dir + " -type f").split("\n")) {
            final String path = line.trim();
            if (FORMATS.contains(extension(path))) {
                books.add(path);
            }
        }
        Collections.sort(books);

        final Set<String> done = new HashSet<String>();
        if (results.isFile()) {
            try (BufferedReader in = new BufferedReader(new FileReader(results))) {
                String line;
                while ((line = in.readLine()) != null) {
                    final int tab = line.indexOf('\t');
                    if (tab > 0) {
                        done.add(line.substring(0, tab));
                    }
                }
            }
        }
        // The book the last run was on when the process died
        if (current.isFile()) {
            final String crashed = read(current).trim();
            if (!crashed.isEmpty() && !done.contains(crashed)) {
                append(results, crashed + "\t" + extension(crashed) + "\t\tCRASH\t\t\t\t\tthe process died on it");
                done.add(crashed);
                Log.i(TAG, "CRASH " + crashed);
            }
            current.delete();
        }
        Log.i(TAG, "start: " + books.size() + " books, " + done.size() + " done, threads "
                + EpubExtractor.convertThreads());

        final ExecutorService runner = Executors.newSingleThreadExecutor();
        int index = 0;
        for (final String path : books) {
            index++;
            if (done.contains(path)) {
                continue;
            }
            write(current, path);
            final Future<String> row = runner.submit(() -> check(context, path));
            String result;
            try {
                result = row.get(timeout, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                append(results, path + "\t" + extension(path) + "\t\tTIMEOUT\t\t\t\t\tover " + timeout + " s");
                current.delete();
                Log.i(TAG, "TIMEOUT " + path + ": ending this run, run again to go on");
                return;
            }
            append(results, path + "\t" + result);
            current.delete();
            Log.i(TAG, index + "/" + books.size() + " " + path + "\t" + result);
        }
        runner.shutdownNow();
        Log.i(TAG, "finished " + results.getPath());
    }

    /** format, kb, result, convert ms on 1 and 4 threads, same?, open ms, pages, error */
    private String check(final Context context, final String path) {
        final String ext = extension(path);
        File book = null;
        String convert1 = "";
        String convert4 = "";
        String same = "";
        try {
            book = copy(context, path, ext);
            final String lang = "epub".equals(ext) ? language(book) : "en";
            AppSP.get().hypenLang = lang;
            HypenUtils.applyLanguage(lang);

            if ("epub".equals(ext)) {
                final File one = new File(CacheZipUtils.CACHE_TEMP, "corpus-1.epub");
                final File four = new File(CacheZipUtils.CACHE_TEMP, "corpus-4.epub");
                long t = System.nanoTime();
                convert(book, one, 1);
                convert1 = String.valueOf((System.nanoTime() - t) / 1000000);
                t = System.nanoTime();
                convert(book, four, 4);
                convert4 = String.valueOf((System.nanoTime() - t) / 1000000);
                final String d1 = digest(one);
                final String d4 = digest(four);
                same = d1.equals(d4) ? "same" : "DIFFERENT";
                one.delete();
                four.delete();
                if (!d1.equals(d4)) {
                    return ext + "\t" + book.length() / 1024 + "\tDIFFERENT\t" + convert1 + "\t" + convert4
                            + "\t" + same + "\t\t\t1 thread " + d1 + " 4 threads " + d4;
                }
            }

            // The reader's own open: the format's context, converting on convertThreads()
            TempHolder.get().loadingCancelled.set(false);
            final long t = System.nanoTime();
            final CodecContext codec = BookType.getCodecContextByPath(book.getPath());
            if (codec == null) {
                return ext + "\t" + book.length() / 1024 + "\tNO_CONTEXT\t" + convert1 + "\t" + convert4 + "\t" + same + "\t\t\t";
            }
            final CodecDocument document = codec.openDocument(book.getPath(), "");
            if (document == null) {
                return ext + "\t" + book.length() / 1024 + "\tNOT_OPENED\t" + convert1 + "\t" + convert4 + "\t" + same
                        + "\t" + (System.nanoTime() - t) / 1000000 + "\t\t"
                        + (TempHolder.get().loadingCancelled.get() ? "cancelled by the system" : "");
            }
            final int pages = document.getPageCount(1080, 2200, BookCSS.get().fontSizeSp);
            final long open = (System.nanoTime() - t) / 1000000;
            document.recycle();
            return ext + "\t" + book.length() / 1024 + "\t" + (pages > 0 ? "OK" : "NO_PAGES") + "\t" + convert1 + "\t"
                    + convert4 + "\t" + same + "\t" + open + "\t" + pages + "\t";
        } catch (Throwable e) {
            final StringWriter trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            final String first = trace.toString().replace('\t', ' ').split("\n")[0]
                    + " " + (trace.toString().split("\n").length > 1 ? trace.toString().split("\n")[1].trim() : "");
            return ext + "\t" + (book == null ? "" : book.length() / 1024) + "\tERROR\t" + convert1 + "\t" + convert4
                    + "\t" + same + "\t\t\t" + first;
        } finally {
            if (book != null) {
                book.delete();
            }
        }
    }


    private static void convert(final File book, final File out, final int threads) throws Exception {
        for (int attempt = 0; ; attempt++) {
            HypenUtils.cache.clear();
            TempHolder.get().loadingCancelled.set(false);
            EpubExtractor.proccessHypensApache(book.getPath(), out.getPath(), null, threads);
            if (!TempHolder.get().loadingCancelled.get() || attempt == 5) {
                return;
            }
        }
    }

    private static String extension(final String path) {
        final int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.US);
    }

    private static String arg(final String name, final String fallback) {
        final String value = InstrumentationRegistry.getArguments().getString(name);
        return value == null ? fallback : value;
    }

    private static String language(final File book) {
        try (ZipFile zip = new ZipFile(book)) {
            final Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                final ZipEntry entry = entries.nextElement();
                if (entry.getName().toLowerCase(Locale.US).endsWith(".opf")) {
                    final StringBuilder text = new StringBuilder();
                    try (InputStreamReader in = new InputStreamReader(zip.getInputStream(entry), "UTF-8")) {
                        final char[] buffer = new char[8192];
                        int read;
                        while ((read = in.read(buffer)) > 0 && text.length() < 200000) {
                            text.append(buffer, 0, read);
                        }
                    }
                    final Matcher m = LANGUAGE.matcher(text);
                    if (m.find()) {
                        return m.group(1).substring(0, 2).toLowerCase(Locale.US);
                    }
                }
            }
        } catch (Throwable e) {
            // not a zip the JDK reads: the converter's own reader may still
        }
        return "en";
    }

    private static String digest(final File book) throws Exception {
        final MessageDigest all = MessageDigest.getInstance("SHA-256");
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(book))) {
            final byte[] buffer = new byte[64 * 1024];
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                all.update(entry.getName().getBytes("UTF-8"));
                int read;
                while ((read = in.read(buffer)) > 0) {
                    all.update(buffer, 0, read);
                }
            }
        }
        final StringBuilder hex = new StringBuilder();
        for (byte b : all.digest()) {
            hex.append(String.format("%02x", b));
        }
        return hex.substring(0, 12);
    }

    private static String read(final File file) throws Exception {
        final StringBuilder text = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = in.readLine()) != null) {
                text.append(line);
            }
        }
        return text.toString();
    }

    private static void write(final File file, final String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes("UTF-8"));
            out.getFD().sync();
        }
    }

    private static void append(final File file, final String line) throws Exception {
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            out.write((line.replace('\n', ' ') + "\n").getBytes("UTF-8"));
            out.getFD().sync();
        }
    }

    private static String shell(final String command) {
        final StringBuilder text = new StringBuilder();
        try {
            final ParcelFileDescriptor pfd = InstrumentationRegistry.getInstrumentation().getUiAutomation()
                    .executeShellCommand(command);
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                final byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    text.append(new String(buffer, 0, read, "UTF-8"));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, command, e);
        }
        return text.toString();
    }

    /** The book in the app's own cache, under a short name with its own extension. */
    private static File copy(final Context context, final String path, final String ext) throws Exception {
        // Its own name per book: engine caches are keyed by the path. executeShellCommand splits
        // on spaces and knows no quotes, so the corpus is pushed under names without any.
        final String name = path.substring(path.lastIndexOf('/') + 1);
        final File out = new File(context.getCacheDir(), "corpus-" + name);
        final ParcelFileDescriptor pfd = InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand("cat " + path);
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
             OutputStream os = new FileOutputStream(out)) {
            final byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                os.write(buffer, 0, read);
            }
        }
        return out;
    }
}
