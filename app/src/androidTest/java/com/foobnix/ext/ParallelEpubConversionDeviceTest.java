package com.foobnix.ext;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.hypen.HypenUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.TempHolder;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * An EPUB converted on several threads is byte for byte the one converted on one: same files, in
 * the same order, with the same content.
 *
 * On a device because the conversion reads BookCSS, whose defaults need the screen.
 */
@RunWith(AndroidJUnit4.class)
public class ParallelEpubConversionDeviceTest {

    private static final String[] WORDS = {
            "extraordinary", "hyphenation", "understanding", "communication", "responsibility",
            "international", "characteristic", "photographers", "unbelievable", "environmental",
            "the", "and", "of", "a", "was", "remarkable", "independence", "investigation",
    };

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private boolean hyphens;
    private String lang;
    private boolean pageNumbers;

    @Before
    public void setUp() {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppsConfig.IS_LOG = false;
        CacheZipUtils.init(context);
        AppProfile.init(context);
        TempHolder.get().loadingCancelled.set(false);
        hyphens = BookCSS.get().isAutoHypens;
        lang = AppSP.get().hypenLang;
        pageNumbers = AppState.get().isShowPageNumbers;
        BookCSS.get().isAutoHypens = true;
        AppSP.get().hypenLang = "en";
        AppState.get().isShowPageNumbers = true;
    }

    @After
    public void tearDown() {
        BookCSS.get().isAutoHypens = hyphens;
        AppSP.get().hypenLang = lang;
        AppState.get().isShowPageNumbers = pageNumbers;
        HypenUtils.cache.clear();
        Fb2Extractor.epub3Pages.clear();
        TempHolder.get().loadingCancelled.set(false);
    }

    /**
     * A chapter whose lines leave the tokenizer inside a tag and inside a stylesheet, so a thread
     * that read another's place in the markup would hyphenate differently.
     */
    private static String chapter(int number) {
        final StringBuilder body = new StringBuilder();
        body.append("<style type=\"text/css\">\n.extraordinary { text-anchor: middle; }\n</style>\n");
        body.append("<a id=\"page").append(number).append("\"></a>\n");
        for (int p = 0; p < 30; p++) {
            body.append("<p class=\"understanding\"\n   title=\"communication responsibility\">");
            for (int w = 0; w < 40; w++) {
                body.append(WORDS[(number * 7 + p * 3 + w) % WORDS.length]).append(' ');
            }
            body.append("&amp; independence</p>\n");
        }
        return body.toString();
    }

    private File book() throws Exception {
        final List<Object> parts = new ArrayList<>();
        parts.add("META-INF/container.xml");
        parts.add("<container/>".getBytes(StandardCharsets.UTF_8));
        parts.add("OEBPS/style.css");
        parts.add(".chapter { margin: 0; }\n".getBytes(StandardCharsets.UTF_8));
        for (int i = 1; i <= 40; i++) {
            parts.add("OEBPS/ch" + i + ".xhtml");
            parts.add(chapter(i));
            if (i % 3 == 0) {
                // A picture between chapters - the zip is read in name order - is copied as it is,
                // in its place, while the chapters before it may still be converting
                final byte[] image = new byte[50000 + i];
                for (int b = 0; b < image.length; b++) {
                    image[b] = (byte) (b * 31 + i);
                }
                parts.add("OEBPS/ch" + i + "-picture.png");
                parts.add(image);
            }
        }
        parts.add("OEBPS/nav.xhtml");
        parts.add("<nav>contents</nav>");
        return epub(folder.newFile("book.epub"), parts.toArray());
    }

    /** Name and content pairs; a String is the body of an XHTML file, byte[] is written as it is. */
    private static File epub(File file, Object... nameAndContent) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("mimetype"));
            zip.write("application/epub+zip".getBytes(StandardCharsets.US_ASCII));
            for (int i = 0; i < nameAndContent.length; i += 2) {
                final Object content = nameAndContent[i + 1];
                final byte[] data = content instanceof byte[] ? (byte[]) content
                        : ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                        + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head><body>\n"
                        + content + "\n</body></html>").getBytes(StandardCharsets.UTF_8);
                zip.putNextEntry(new ZipEntry((String) nameAndContent[i]));
                zip.write(data);
                zip.closeEntry();
            }
        }
        return file;
    }

    /**
     * Converts the book, again if it was cancelled: the system trims every app's memory now and
     * then, and LibreraApp.onTrimMemory sets the one global loadingCancelled flag, which stops a
     * conversion half way. The emulator did that mid-test and the book came out empty.
     */
    private File convert(File book, int threads) throws Exception {
        for (int attempt = 0; ; attempt++) {
            HypenUtils.cache.clear();
            TempHolder.get().loadingCancelled.set(false);
            final File out = folder.newFile("converted-" + threads + "-" + System.nanoTime() + ".epub");
            EpubExtractor.proccessHypensApache(book.getPath(), out.getPath(), null, threads);
            if (!TempHolder.get().loadingCancelled.get() || attempt == 5) {
                return out;
            }
        }
    }

    private static Map<String, byte[]> entries(File zip) throws Exception {
        final Map<String, byte[]> out = new LinkedHashMap<>();
        try (InputStream file = new FileInputStream(zip); ZipInputStream in = new ZipInputStream(file)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                final byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    bytes.write(buffer, 0, read);
                }
                out.put(entry.getName(), bytes.toByteArray());
            }
        }
        return out;
    }

    @Test
    public void severalThreadsMakeTheSameBookAsOne() throws Exception {
        final File book = book();
        final Map<String, byte[]> one = entries(convert(book, 1));
        final String first = new String(one.get("OEBPS/ch1.xhtml"), StandardCharsets.UTF_8);
        assertTrue("hyphenated: " + first.substring(0, Math.min(600, first.length())),
                first.contains("hy" + HypenUtils.SHY + "phen"));
        assertTrue("the stylesheet is left alone", new String(one.get("OEBPS/ch1.xhtml"), StandardCharsets.UTF_8)
                .contains(".extraordinary { text-anchor: middle; }"));
        // Many rounds: a race shows up only now and then
        for (int round = 0; round < 10; round++) {
            final Map<String, byte[]> many = entries(convert(book, 6));
            assertEquals(new ArrayList<>(one.keySet()), new ArrayList<>(many.keySet()));
            for (Map.Entry<String, byte[]> entry : one.entrySet()) {
                assertArrayEquals(entry.getKey() + " in round " + round, entry.getValue(), many.get(entry.getKey()));
            }
        }
    }

    @Test
    public void pageNumbersOfEveryFileAreCollected() throws Exception {
        Fb2Extractor.epub3Pages.clear();
        File converted = convert(book(), 6);
        String chapter = new String(entries(converted).get("OEBPS/ch40.xhtml"), StandardCharsets.UTF_8);
        assertTrue(chapter.contains("<br/><pn>page 40</pn><br/><a id=\"page40\"></a>"));
        assertEquals(40, Fb2Extractor.epub3Pages.size());
        // In page order, as the contents list them
        assertEquals(Integer.valueOf(1), Fb2Extractor.epub3Pages.keySet().iterator().next());
        assertEquals("OEBPS/ch40.xhtml#page40", Fb2Extractor.epub3Pages.get(40));
    }
}
