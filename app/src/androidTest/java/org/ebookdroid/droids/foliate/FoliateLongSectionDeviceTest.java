package org.ebookdroid.droids.foliate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.RectF;
import android.util.Log;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.ext.CacheZipUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AnnotationsFinder;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.BookType;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.droids.foliate.codec.FoliateDocument;
import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A book that is one section of thousands of pages, as every converted FB2 and MOBI is.
 *
 * The words are numbered, with a one-letter word between them, so a word of another page is told
 * at once: the letter is the narrow kind of word that used to slip in from the page before.
 */
@RunWith(AndroidJUnit4.class)
public class FoliateLongSectionDeviceTest {

    private static final int PAGE_WIDTH = 1080;
    private static final int PAGE_HEIGHT = 1800;
    private static final int WORDS = 54000;

    private ActivityScenario<FoliateHostActivity> host;
    private File file;
    private int engineBefore;
    private int fontBefore;
    private int marginBefore;
    private CodecDocument document;
    private int pages;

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
        fontBefore = BookCSS.get().fontSizeSpFoliate;
        AppState.get().epubEngine = AppState.EPUB_ENGINE_FOLIATE;
        BookCSS.get().fontSizeSpFoliate = 34;

        file = new File(context.getCacheDir(), "foliate-long-section-test.epub");
        writeBook(file);
        marginBefore = BookCSS.get().marginRightFoliate;
        open();
    }

    private void open() {
        document = BookType.getCodecContextByPath(file.getPath()).openDocument(file.getPath(), "");
        assertTrue("foliate reads it, got " + document, document instanceof FoliateDocument);
        pages = document.getPageCount(PAGE_WIDTH, PAGE_HEIGHT, BookCSS.get().fontSizeSpFoliate);
        Log.d("LONGSECTION", "pages " + pages);
        assertTrue("a section long enough to drift, got " + pages, pages > 2000);
    }

    @After
    public void tearDown() {
        if (document != null) {
            document.recycle();
        }
        AppState.get().epubEngine = engineBefore;
        BookCSS.get().fontSizeSpFoliate = fontBefore;
        BookCSS.get().marginRightFoliate = marginBefore;
        if (file != null) {
            file.delete();
        }
        if (host != null) {
            host.close();
        }
    }

    /**
     * The text stands at the same place on the last pages as on the first.
     *
     * At several margins: the step between two columns used to come out 1/64 of a pixel longer
     * than the page, and only at the widths that round that way.
     */
    @Test
    public void theTextDoesNotSlideAcrossThePage() {
        final StringBuilder slid = new StringBuilder();
        for (int margin = 5; margin < 11; margin++) {
            document.recycle();
            BookCSS.get().marginRightFoliate = margin;
            open();
            final float[] early = edges(words(2));
            final float[] late = edges(words(pages - 3));
            Log.d("LONGSECTION", "margin " + margin + " page " + (pages - 3) + " left " + late[0] * PAGE_WIDTH
                    + " right " + late[1] * PAGE_WIDTH + " against " + early[0] * PAGE_WIDTH + " "
                    + early[1] * PAGE_WIDTH);
            if (Math.abs(early[0] - late[0]) > 0.003f || Math.abs(early[1] - late[1]) > 0.003f) {
                slid.append(margin).append(": ").append((late[0] - early[0]) * PAGE_WIDTH).append("px ");
            }
        }
        assertEquals("margins at which the text slid", "", slid.toString());
    }

    /** A page's words are its own: they run on from the page before with none repeated. */
    @Test
    public void noWordOfThePageBeforeIsOnAPage() {
        for (int from : new int[]{2, pages - 8}) {
            final StringBuilder run = new StringBuilder();
            for (int page = from; page < from + 5; page++) {
                for (TextWord word : words(page)) {
                    run.append(word.w.trim()).append(' ');
                }
            }
            final String[] read = run.toString().trim().split(" ");
            final int start = read[0].equals("i") ? 1 : 0;
            int next = Integer.parseInt(read[start]);
            for (int i = start; i < read.length; i++) {
                final boolean number = (i - start) % 2 == 0;
                assertEquals("word " + i + " from page " + from, number ? "" + next++ : "i", read[i]);
            }
        }
    }

    /** A mark over several paragraphs covers the words it was put on, and nothing else. */
    @Test
    public void aMarkCoversItsOwnWordsOnly() {
        for (int page : new int[]{2, pages - 4}) {
            final List<TextWord> words = words(page);
            final int from = words.size() / 4;
            final int to = words.size() * 3 / 4;
            final String cfi = document.getLocation(page + 1,
                    AnnotationsFinder.mergeLines(words.subList(from, to)));
            assertNotNull("the engine named the words", cfi);

            final List<RectF> rects = rects(page, cfi);
            assertFalse("the mark is on its page", rects.isEmpty());
            final float line = words.get(0).height();
            for (RectF rect : rects) {
                assertTrue("page " + page + ": a box of one line, got " + rect, rect.height() < line * 1.5f);
            }
            for (int i = 0; i < words.size(); i++) {
                final TextWord word = words.get(i);
                int covered = 0;
                for (RectF rect : rects) {
                    if (rect.contains(word.centerX(), word.centerY())) {
                        covered++;
                    }
                }
                assertEquals("page " + page + ", boxes over word " + i + " of " + from + ".." + to + " " + word.w,
                        i >= from && i < to ? 1 : 0, covered);
            }
            assertTrue("none of it on the page after: " + rects(page + 1, cfi), rects(page + 1, cfi).isEmpty());
            assertTrue("nor on the page before: " + rects(page - 1, cfi), rects(page - 1, cfi).isEmpty());
        }
    }

    private List<RectF> rects(final int page, final String cfi) {
        final CodecPage codecPage = document.getPageInner(page);
        try {
            return codecPage.getLocationRects(cfi);
        } finally {
            codecPage.recycle();
        }
    }

    private List<TextWord> words(final int page) {
        final List<TextWord> result = new ArrayList<TextWord>();
        final CodecPage codecPage = document.getPageInner(page);
        try {
            for (TextWord[] line : codecPage.getText()) {
                for (TextWord word : line) {
                    if (word.w.trim().length() > 0) {
                        result.add(word);
                    }
                }
            }
        } finally {
            codecPage.recycle();
        }
        assertTrue("page " + page + " has words, got " + result.size(), result.size() > 8);
        return result;
    }

    private static float[] edges(final List<TextWord> words) {
        final float[] edges = {1, 0};
        for (TextWord word : words) {
            edges[0] = Math.min(edges[0], word.left);
            edges[1] = Math.max(edges[1], word.right);
        }
        return edges;
    }

    private static void writeBook(final File file) throws Exception {
        final StringBuilder body = new StringBuilder();
        for (int i = 0; i < WORDS; i++) {
            if (i % 14 == 0) {
                body.append(i == 0 ? "" : "</p>\n").append("<p style=\"text-align:justify\">");
            }
            body.append(100000 + i).append(" i ");
        }
        body.append("</p>");
        final ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file));
        try {
            write(zip, "mimetype", "application/epub+zip");
            write(zip, "META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\""
                    + " xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                    + "<rootfile full-path=\"content.opf\" media-type=\"application/oebps-package+xml\"/>"
                    + "</rootfiles></container>");
            write(zip, "one.xhtml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>One</title></head><body>"
                    + body + "</body></html>");
            write(zip, "content.opf", "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                    + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"id\">"
                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">long"
                    + "</dc:identifier><dc:title>Long</dc:title><dc:language>en</dc:language></metadata>"
                    + "<manifest><item id=\"c\" href=\"one.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                    + "<spine><itemref idref=\"c\"/></spine></package>");
        } finally {
            zip.close();
        }
    }

    private static void write(final ZipOutputStream zip, final String name, final String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
