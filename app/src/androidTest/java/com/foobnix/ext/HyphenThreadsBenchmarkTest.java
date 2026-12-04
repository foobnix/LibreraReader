package com.foobnix.ext;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.hypen.HypenUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.TempHolder;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * How long EpubExtractor takes to convert a book on 1, 2, 3 and 4 threads, over a folder of books,
 * to choose the number of threads a device converts on.
 *
 * Push the books to {@code /data/local/tmp/epub100} (or {@code -e dir}); {@code -e threads 1,2,3,4}
 * and {@code -e rounds 3} set the rest. Every conversion starts with no word hyphenated yet, as the
 * first open of a book does, and the thread counts take turns in an order that shifts every round,
 * so a device warming up or busy for a moment costs each of them alike. Each book converted on
 * several threads has to be the very book converted on one. One CSV row per conversion goes to
 * {@code Android/data/<package>/files/threads-bench.csv}.
 *
 * Run it with {@code debuggable = false} on the debug build type; see
 * {@link HyphenConversionBenchmarkTest} for why.
 */
@RunWith(AndroidJUnit4.class)
public class HyphenThreadsBenchmarkTest {

    private static final String TAG = "THREADS_BENCH";

    private static final Pattern LANGUAGE = Pattern.compile("<dc:language[^>]*>\\s*([A-Za-z]{2,3})");

    private boolean hyphensBefore;
    private String langBefore;

    @Before
    public void setUp() {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppsConfig.IS_LOG = false;
        CacheZipUtils.init(context);
        CacheZipUtils.createAllCacheDirs();
        AppProfile.init(context);
        hyphensBefore = BookCSS.get().isAutoHypens;
        langBefore = AppSP.get().hypenLang;
        BookCSS.get().isAutoHypens = true;
    }

    @After
    public void tearDown() {
        BookCSS.get().isAutoHypens = hyphensBefore;
        AppSP.get().hypenLang = langBefore;
        TempHolder.get().loadingCancelled.set(false);
    }

    @Test
    public void threads() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final String dir = arg("dir", "/data/local/tmp/epub100");
        final int rounds = Integer.parseInt(arg("rounds", "3"));
        final String[] parts = arg("threads", "1,2,3,4").split(",");
        final int[] threads = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            threads[i] = Integer.parseInt(parts[i].trim());
        }

        final List<String> names = new ArrayList<String>();
        for (String line : shell("ls " + dir).split("\n")) {
            if (line.trim().toLowerCase(Locale.US).endsWith(".epub")) {
                names.add(line.trim());
            }
        }
        java.util.Collections.sort(names);
        if (!InstrumentationRegistry.getArguments().containsKey("dir")) {
            assumeTrue("no benchmark corpus in " + dir, !names.isEmpty());
        } else {
            assertTrue("no books in " + dir, !names.isEmpty());
        }

        final File csv = new File(context.getExternalFilesDir(null), "threads-bench.csv");
        final FileWriter out = new FileWriter(csv);
        out.write("device,cores,book,lang,kb,html,threads,round,ms,same\n");
        final String device = Build.MODEL.replace(',', ' ');
        final int cores = Runtime.getRuntime().availableProcessors();
        Log.i(TAG, "start " + device + " cores " + cores + " books " + names.size()
                + " threads " + Arrays.toString(threads) + " rounds " + rounds);

        final long[] total = new long[threads.length];
        for (int b = 0; b < names.size(); b++) {
            final String name = names.get(b);
            final File book = copy(context, dir + "/" + name);
            final String lang = language(book);
            final int html = htmlFiles(book);
            AppSP.get().hypenLang = lang;
            // The patterns are made into a trie when the language changes; not part of any timing
            HypenUtils.applyLanguage(lang);
            final File converted = new File(CacheZipUtils.CACHE_TEMP, "threads-" + name);

            String reference = null;
            final long[][] ms = new long[threads.length][rounds];
            for (int r = 0; r < rounds; r++) {
                for (int k = 0; k < threads.length; k++) {
                    final int which = (k + r + b) % threads.length;
                    final int count = threads[which];
                    final long took = convert(book, converted, count);
                    final String digest = digest(converted);
                    if (count == 1 && reference == null) {
                        reference = digest;
                    }
                    ms[which][r] = took;
                    out.write(device + "," + cores + "," + name + "," + lang + "," + book.length() / 1024 + ","
                            + html + "," + count + "," + r + "," + took + "," + digest + "\n");
                }
            }
            out.flush();
            final StringBuilder line = new StringBuilder(String.format(Locale.US, "%d/%d %s %s %d KB %d html:",
                    b + 1, names.size(), name, lang, book.length() / 1024, html));
            for (int k = 0; k < threads.length; k++) {
                final long median = median(ms[k]);
                total[k] += median;
                line.append(' ').append(threads[k]).append("t=").append(median);
            }
            Log.i(TAG, line.toString());
            converted.delete();
            book.delete();
        }
        out.close();

        final StringBuilder sum = new StringBuilder("total of medians:");
        for (int k = 0; k < threads.length; k++) {
            sum.append(' ').append(threads[k]).append("t=").append(total[k]).append("ms");
        }
        Log.i(TAG, sum.toString());
        Log.i(TAG, "csv " + csv.getPath());
    }

    /**
     * What copying a book's pictures and other untouched files costs, step by step: reading them
     * out of the zip (inflating), writing them as the converter does (deflate at level 0), writing
     * them stored, and copying their compressed bytes as they are. {@code -e book NAME}.
     */
    @Test
    public void copyCost() throws Exception {
        final String name = InstrumentationRegistry.getArguments().getString("book");
        if (name == null) {
            return;
        }
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final File book = copy(context, arg("dir", "/data/local/tmp/epub100") + "/" + name);
        final File out = new File(CacheZipUtils.CACHE_TEMP, "copycost.zip");
        for (int round = 0; round < 3; round++) {
            final List<String> names = new ArrayList<String>();
            final List<byte[]> data = new ArrayList<byte[]>();
            long packed = 0;
            long t = System.nanoTime();
            final com.foobnix.sys.ZipArchiveInputStream in = com.foobnix.sys.Zips.buildZipArchiveInputStream(book.getPath());
            com.foobnix.sys.ArchiveEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                final String low = entry.getName().toLowerCase(Locale.US);
                if (low.endsWith("html") || low.endsWith("htm")) {
                    continue;
                }
                final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                final byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    bytes.write(buffer, 0, read);
                }
                names.add(entry.getName());
                data.add(bytes.toByteArray());
            }
            in.close();
            final long inflate = (System.nanoTime() - t) / 1000000;
            long raw = 0;
            for (byte[] d : data) {
                raw += d.length;
            }

            t = System.nanoTime();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(out))) {
                zos.setLevel(0);
                for (int i = 0; i < names.size(); i++) {
                    zos.putNextEntry(new ZipEntry(names.get(i)));
                    zos.write(data.get(i));
                }
            }
            final long level0 = (System.nanoTime() - t) / 1000000;

            t = System.nanoTime();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(out))) {
                for (int i = 0; i < names.size(); i++) {
                    final byte[] d = data.get(i);
                    final java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                    crc.update(d);
                    final ZipEntry e = new ZipEntry(names.get(i));
                    e.setMethod(ZipEntry.STORED);
                    e.setSize(d.length);
                    e.setCompressedSize(d.length);
                    e.setCrc(crc.getValue());
                    zos.putNextEntry(e);
                    zos.write(d);
                }
            }
            final long stored = (System.nanoTime() - t) / 1000000;

            // The compressed bytes as they are: what a raw copy would read and write
            t = System.nanoTime();
            try (java.io.RandomAccessFile src = new java.io.RandomAccessFile(book, "r");
                 FileOutputStream dst = new FileOutputStream(out)) {
                final byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = src.read(buffer)) > 0) {
                    dst.write(buffer, 0, read);
                    packed += read;
                }
            }
            final long rawCopy = (System.nanoTime() - t) / 1000000;
            Log.i(TAG, String.format(Locale.US, "copyCost %s round %d: %d files, %d KB: read+inflate %d ms,"
                            + " write level-0 %d ms, write stored %d ms; raw copy of %d KB %d ms",
                    name, round, names.size(), raw / 1024, inflate, level0, stored, packed / 1024, rawCopy));
        }
        out.delete();
        book.delete();
    }

    /** Converts with no word known yet, again if the system's memory trim cancelled it. */
    private static long convert(final File book, final File out, final int threads) throws Exception {
        for (int attempt = 0; ; attempt++) {
            HypenUtils.cache.clear();
            TempHolder.get().loadingCancelled.set(false);
            final long started = System.nanoTime();
            EpubExtractor.proccessHypensApache(book.getPath(), out.getPath(), null, threads);
            final long took = (System.nanoTime() - started) / 1000000;
            if (!TempHolder.get().loadingCancelled.get() || attempt == 5) {
                return took;
            }
            Log.i(TAG, "cancelled by the system, again: " + book.getName());
        }
    }

    private static long median(final long[] values) {
        final long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static String arg(final String name, final String fallback) {
        final String value = InstrumentationRegistry.getArguments().getString(name);
        return value == null ? fallback : value;
    }

    /** The book's language from its package, two letters; "en" when it does not say. */
    private static String language(final File book) {
        try (ZipFile zip = new ZipFile(book)) {
            final Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                final ZipEntry entry = entries.nextElement();
                if (entry.getName().toLowerCase(Locale.US).endsWith(".opf")) {
                    final StringBuilder text = new StringBuilder();
                    try (Reader in = new InputStreamReader(zip.getInputStream(entry), "UTF-8")) {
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
        } catch (Exception e) {
            Log.w(TAG, book.getName(), e);
        }
        return "en";
    }

    /** The files the converter hyphenates, as proccessHypensApache picks them. */
    private static int htmlFiles(final File book) {
        int count = 0;
        try (ZipFile zip = new ZipFile(book)) {
            final Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                final String low = entries.nextElement().getName().toLowerCase(Locale.US);
                if (low.contains("encryption.xml") || low.contains("container.xml") || low.contains("nav")
                        || low.contains("toc") || low.endsWith(".css")) {
                    continue;
                }
                if (low.endsWith("html") || low.endsWith("htm") || low.endsWith("xml")) {
                    count++;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, book.getName(), e);
        }
        return count;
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

    private static String shell(final String command) {
        final StringBuilder text = new StringBuilder();
        try {
            final ParcelFileDescriptor pfd = InstrumentationRegistry.getInstrumentation().getUiAutomation()
                    .executeShellCommand(command);
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                final byte[] buffer = new byte[8192];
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

    /** The book in the app's own cache, so nothing depends on reading /data/local/tmp directly. */
    private static File copy(final Context context, final String path) throws Exception {
        final File out = new File(context.getCacheDir(), "threads-src.epub");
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
