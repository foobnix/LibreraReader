package org.ebookdroid.droids;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.RectF;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.LOG;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.Engines;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.BookType;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.droids.foliate.FoliateHostActivity;
import org.ebookdroid.droids.foliate.codec.FoliateDocument;
import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Reading settings > Text alignment, in both engines, on a book that sets an alignment of its own.
 *
 * Most books justify their paragraphs by a class or a style attribute, which the setting's own
 * rule - on body, div, p and span - does not outweigh. "Left" has to reach those paragraphs, and
 * has to leave the ones the book centres alone.
 */
@RunWith(AndroidJUnit4.class)
public class TextAlignDeviceTest {

    private static final int WIDTH = 1080;
    private static final int HEIGHT = 1800;

    /** The first word of each chapter's only paragraph, with the paragraph's attributes. */
    private static final String[][] CHAPTERS = {
            {"Plainpar", ""},
            {"Classpar", " class=\"calibre1\""},
            {"Inlinepar", " style=\"color:#111111; text-align: justify\""},
            {"Blockpar", " class=\"inhead\""},
            {"Centrepar", " class=\"middle\""},
    };

    private ActivityScenario<FoliateHostActivity> host;
    private File file;
    private int engineBefore;
    private int alignBefore;
    private int styleBefore;
    private boolean hyphensBefore;

    @Before
    public void setUp() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppsConfig.IS_LOG = true;
        assertNotNull(AppsConfig.MUPDF_FZ_VERSION);
        CacheZipUtils.init(context);
        CacheZipUtils.createAllCacheDirs();
        AppProfile.init(context);
        TempHolder.get().loadingCancelled.set(false);
        host = ActivityScenario.launch(FoliateHostActivity.class);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();

        engineBefore = AppState.get().epubEngine;
        alignBefore = BookCSS.get().textAlign;
        styleBefore = BookCSS.get().documentStyle;
        hyphensBefore = BookCSS.get().isAutoHypens;
        BookCSS.get().isAutoHypens = false;
        BookCSS.get().documentStyle = BookCSS.STYLES_DOC_AND_USER;

        file = new File(context.getCacheDir(), "text-align-test.epub");
        writeBook(file);
    }

    @After
    public void tearDown() {
        AppState.get().epubEngine = engineBefore;
        BookCSS.get().textAlign = alignBefore;
        BookCSS.get().documentStyle = styleBefore;
        BookCSS.get().isAutoHypens = hyphensBefore;
        file.delete();
        host.close();
    }

    @Test
    public void mupdf() {
        Assume.assumeTrue(Engines.IS_MUPDF);
        check(AppState.EPUB_ENGINE_MUPDF);
    }

    @Test
    public void foliate() {
        check(AppState.EPUB_ENGINE_FOLIATE);
    }

    private void check(final int engine) {
        // One after the other, as the setting is changed in the reader: nothing kept from the
        // first open may be shown in the second
        final Map<String, String> justify = alignments(engine, BookCSS.TEXT_ALIGN_JUSTIFY);
        final Map<String, String> left = alignments(engine, BookCSS.TEXT_ALIGN_LEFT);
        final Map<String, String> right = alignments(engine, BookCSS.TEXT_ALIGN_RIGHT);
        final Map<String, String> again = alignments(engine, BookCSS.TEXT_ALIGN_JUSTIFY);
        LOG.d("TextAlignDeviceTest", engine, "justify", justify, "left", left, "right", right);

        assertEquals("justify", expected("justify"), justify);
        assertEquals("left", expected("left"), left);
        assertEquals("right", expected("right"), right);
        assertEquals("and back to justify", expected("justify"), again);
    }

    /** Every paragraph as the setting has it, but the centred one. */
    private static Map<String, String> expected(final String align) {
        final Map<String, String> out = new LinkedHashMap<>();
        for (String[] chapter : CHAPTERS) {
            out.put(chapter[0], "Centrepar".equals(chapter[0]) ? "center" : align);
        }
        return out;
    }

    /** How each chapter's paragraph is really set on its page, by its first word. */
    private Map<String, String> alignments(final int engine, final int align) {
        AppState.get().epubEngine = engine;
        BookCSS.get().textAlign = align;
        final CodecDocument document = BookType.getCodecContextByPath(file.getPath())
                .openDocument(file.getPath(), "");
        assertNotNull("the book was opened", document);
        try {
            assertEquals("the engine asked for", engine == AppState.EPUB_ENGINE_FOLIATE,
                    document instanceof FoliateDocument);
            final int pages = document.getPageCount(WIDTH, HEIGHT, BookCSS.get().fontSizeSp);
            final Map<String, String> found = new LinkedHashMap<>();
            for (int i = 0; i < pages; i++) {
                final CodecPage page = document.getPageInner(i);
                try {
                    final List<RectF> lines = lines(page);
                    for (String[] chapter : CHAPTERS) {
                        if (String.valueOf(page.getPageHTML()).contains(chapter[0])) {
                            found.put(chapter[0], alignment(lines));
                        }
                    }
                } finally {
                    page.recycle();
                }
            }
            return found;
        } finally {
            document.recycle();
        }
    }

    /** The page's lines, top to bottom, each from the left of its first word to the right of its last. */
    private static List<RectF> lines(final CodecPage page) {
        final TreeMap<Integer, RectF> byBottom = new TreeMap<>();
        for (TextWord[] line : page.getText()) {
            for (TextWord word : line) {
                if (word.w.trim().isEmpty()) {
                    continue;
                }
                final RectF box = new RectF(word.getOriginal());
                // words of a line share a bottom, give or take a rounding
                final Integer near = byBottom.floorKey(Math.round(box.bottom * 1000) + 4);
                if (near != null && near >= Math.round(box.bottom * 1000) - 4) {
                    byBottom.get(near).union(box);
                } else {
                    byBottom.put(Math.round(box.bottom * 1000), box);
                }
            }
        }
        return new ArrayList<>(byBottom.values());
    }

    private static String alignment(final List<RectF> lines) {
        assertTrue("enough lines to tell, got " + lines, lines.size() >= 6);
        // Not the first, which has the indent, nor the last, which no alignment stretches
        final List<RectF> body = lines.subList(1, lines.size() - 1);
        float minLeft = Float.MAX_VALUE, maxLeft = -Float.MAX_VALUE;
        float minRight = Float.MAX_VALUE, maxRight = -Float.MAX_VALUE;
        for (RectF line : body) {
            minLeft = Math.min(minLeft, line.left);
            maxLeft = Math.max(maxLeft, line.left);
            minRight = Math.min(minRight, line.right);
            maxRight = Math.max(maxRight, line.right);
        }
        final float slack = (maxRight - minLeft) * 0.02f;
        final boolean evenLeft = maxLeft - minLeft < slack;
        final boolean evenRight = maxRight - minRight < slack;
        return evenLeft ? evenRight ? "justify" : "left" : evenRight ? "right" : "center";
    }

    private static void writeBook(final File file) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            write(zip, "mimetype", "application/epub+zip");
            write(zip, "META-INF/container.xml", "<?xml version=\"1.0\"?>"
                    + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                    + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\""
                    + " media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
            write(zip, "OEBPS/book.css", ".calibre1{display:block;text-align:justify;margin:0}\n"
                    + ".middle{text-align:center}\n");

            final StringBuilder manifest = new StringBuilder();
            final StringBuilder spine = new StringBuilder();
            for (int i = 0; i < CHAPTERS.length; i++) {
                final StringBuilder text = new StringBuilder(CHAPTERS[i][0]);
                for (int n = 0; n < 12; n++) {
                    text.append(" extraordinarily long and short words of different measure make")
                            .append(" uneven lines wherever nothing stretches them");
                }
                write(zip, "OEBPS/c" + i + ".xhtml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                        + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>c" + i + "</title>"
                        + "<link rel=\"stylesheet\" type=\"text/css\" href=\"book.css\"/>"
                        + "<style>p.inhead{text-align:justify}</style></head>"
                        + "<body><p" + CHAPTERS[i][1] + ">" + text + "</p></body></html>");
                manifest.append("<item id=\"c").append(i).append("\" href=\"c").append(i)
                        .append(".xhtml\" media-type=\"application/xhtml+xml\"/>");
                spine.append("<itemref idref=\"c").append(i).append("\"/>");
            }
            write(zip, "OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"id\">"
                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                    + "<dc:identifier id=\"id\">text-align-test</dc:identifier>"
                    + "<dc:title>Text align</dc:title><dc:language>en</dc:language></metadata>"
                    + "<manifest>" + manifest
                    + "<item id=\"css\" href=\"book.css\" media-type=\"text/css\"/></manifest>"
                    + "<spine>" + spine + "</spine></package>");
        }
    }

    private static void write(final ZipOutputStream zip, final String name, final String content)
            throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
