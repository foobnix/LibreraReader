package com.foobnix.ext;

import android.content.Context;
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
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Converts every FB2 of a folder the way Fb2Context does, with hyphenation on, and records how
 * long it took and a digest of the EPUB it wrote - every file's name and content, not how the zip
 * stores them - so two versions of the converter can be shown to write the same books.
 *
 * Push the books to {@code /data/local/tmp/fb2} (or {@code -e dir}), under names without spaces.
 * {@code -e threads 1,4} converts each book once per thread count, where the converter has a
 * {@code convertThreads} to set; {@code -e rounds 1}. One row per conversion goes to
 * {@code Android/data/<package>/files/fb2.csv}: book, kb, lang, threads, round, ms, digest, ok.
 */
@RunWith(AndroidJUnit4.class)
public class Fb2ConversionDeviceTest {

    private static final String TAG = "FB2_CONVERT";

    private static final Pattern LANG = Pattern.compile("<lang>\\s*([A-Za-z]{2})");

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
        setThreads(0);
        TempHolder.get().loadingCancelled.set(false);
    }

    @Test
    public void books() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final String dir = arg("dir", "/data/local/tmp/fb2");
        final int rounds = Integer.parseInt(arg("rounds", "1"));
        final String[] threadArg = arg("threads", "0").split(",");

        final List<String> names = new ArrayList<String>();
        for (String line : shell("ls " + dir).split("\n")) {
            if (line.trim().toLowerCase(Locale.US).endsWith(".fb2")) {
                names.add(line.trim());
            }
        }
        Collections.sort(names);
        final File csv = new File(context.getExternalFilesDir(null), "fb2.csv");
        final FileWriter out = new FileWriter(csv);
        out.write("book,kb,lang,threads,round,ms,digest,ok\n");
        Log.i(TAG, "start " + names.size() + " books");
        int index = 0;
        for (String name : names) {
            index++;
            final File book = copy(context, dir + "/" + name);
            final String lang = language(book);
            AppSP.get().hypenLang = lang;
            HypenUtils.applyLanguage(lang);
            final File epub = new File(CacheZipUtils.CACHE_TEMP, "fb2-convert.epub");
            final StringBuilder line = new StringBuilder(index + "/" + names.size() + " " + name);
            for (int round = 0; round < rounds; round++) {
                for (String t : threadArg) {
                    final int threads = Integer.parseInt(t.trim());
                    setThreads(threads);
                    String digest = "";
                    boolean ok = false;
                    long ms = 0;
                    for (int attempt = 0; attempt < 5; attempt++) {
                        HypenUtils.cache.clear();
                        TempHolder.get().loadingCancelled.set(false);
                        epub.delete();
                        final long started = System.nanoTime();
                        try {
                            ok = Fb2Extractor.get().convert(book.getPath(), epub.getPath(), false, null);
                        } catch (Throwable e) {
                            Log.w(TAG, name, e);
                            ok = false;
                        }
                        ms = (System.nanoTime() - started) / 1000000;
                        if (!TempHolder.get().loadingCancelled.get()) {
                            break;
                        }
                    }
                    try {
                        digest = epub.isFile() ? digest(epub) : "none";
                    } catch (Throwable e) {
                        digest = "unreadable";
                    }
                    out.write(name + "," + book.length() / 1024 + "," + lang + "," + threads + "," + round + ","
                            + ms + "," + digest + "," + ok + "\n");
                    line.append(' ').append(threads).append("t=").append(ms);
                }
            }
            out.flush();
            Log.i(TAG, line.toString());
            epub.delete();
            book.delete();
        }
        out.close();
        Log.i(TAG, "finished " + csv.getPath());
    }

    /** Sets Fb2Extractor's thread count when it has one; 0 leaves its own default. */
    private static void setThreads(final int threads) {
        try {
            final Field field = Fb2Extractor.class.getDeclaredField("convertThreads");
            field.setAccessible(true);
            field.setInt(null, threads);
        } catch (NoSuchFieldException e) {
            // a converter with no threads of its own
        } catch (Throwable e) {
            Log.w(TAG, "threads", e);
        }
    }

    private static String arg(final String name, final String fallback) {
        final String value = InstrumentationRegistry.getArguments().getString(name);
        return value == null ? fallback : value;
    }

    private static String language(final File book) {
        try (InputStream in = new FileInputStream(book)) {
            final byte[] head = new byte[64 * 1024];
            final int read = in.read(head);
            final Matcher m = LANG.matcher(new String(head, 0, Math.max(0, read), "ISO-8859-1"));
            if (m.find()) {
                return m.group(1).toLowerCase(Locale.US);
            }
        } catch (Throwable e) {
            // the default below
        }
        return "ru";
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

    private static File copy(final Context context, final String path) throws Exception {
        final File out = new File(context.getCacheDir(), "fb2-" + path.substring(path.lastIndexOf('/') + 1));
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
