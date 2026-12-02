package com.foobnix.ext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.foobnix.android.utils.LOG;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.Arrays;

public class ConvertedBooksTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private MockedStatic<LOG> log;
    private File dir;

    @Before
    public void setUp() throws Exception {
        log = TestBooks.setUp();
        dir = folder.newFolder("Book");
    }

    @After
    public void tearDown() {
        log.close();
    }

    private File file(String name, long size) throws Exception {
        final File file = new File(dir, name);
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.setLength(size);
        }
        return file;
    }

    private File open(String name) throws Exception {
        final File book = new File(dir, name);
        ConvertedBooks.keep(dir, book);
        // The context converts it after the cache is cleared
        if (!book.exists()) {
            file(name, 1000);
        }
        return book;
    }

    private boolean has(String name) {
        return new File(dir, name).exists();
    }

    @Test
    public void theBookReadBeforeIsStillConverted() throws Exception {
        open("1.epub");
        file("1.epub.json", 10);
        open("2.epub");
        assertTrue(has("1.epub"));
        assertTrue("its footnotes go with it", has("1.epub.json"));
        assertTrue(has("2.epub"));
        assertEquals(Arrays.asList("2.epub", "1.epub"), ConvertedBooks.read(dir));
    }

    @Test
    public void theLeastRecentGoesFirst() throws Exception {
        for (int i = 1; i <= ConvertedBooks.KEEP_BOOKS; i++) {
            open(i + ".epub");
        }
        // Back to the first: it becomes the most recent
        open("1.epub");
        open("6.epub");
        assertFalse("2 is now the oldest", has("2.epub"));
        assertTrue(has("1.epub"));
        assertTrue(has("3.epub"));
        assertTrue(has("6.epub"));
        assertEquals(Arrays.asList("6.epub", "1.epub", "5.epub", "4.epub", "3.epub"), ConvertedBooks.read(dir));
    }

    @Test
    public void tooBigBooksAreNotKept() throws Exception {
        file("big.epub", ConvertedBooks.KEEP_BYTES + 1);
        open("big.epub");
        open("small.epub");
        assertFalse(has("big.epub"));
        assertTrue(has("small.epub"));
    }

    @Test
    public void theBookBeingOpenedIsKeptWhateverItsSize() throws Exception {
        file("big.epub", ConvertedBooks.KEEP_BYTES + 1);
        open("big.epub");
        assertTrue(has("big.epub"));
    }

    @Test
    public void aLooseHtmlIsNotKeptForLater() throws Exception {
        open("1.epub");
        open("5-0.html");
        file("image.png", 10);
        open("2.epub");
        assertTrue(has("1.epub"));
        assertFalse(has("5-0.html"));
        assertFalse("pictures of the html under other names", has("image.png"));
    }

    @Test
    public void theOutlineAndOtherBooksFilesAreHandledAsBefore() throws Exception {
        file("outline", 10);
        file("stray.tmp", 10);
        new File(dir, "old-source").mkdirs();
        new File(dir, "2.epub-source").mkdirs();
        open("2.epub");
        assertTrue(has("outline"));
        assertFalse(has("stray.tmp"));
        assertFalse(has("old-source"));
        assertTrue(has("2.epub-source"));
    }

    @Test
    public void noCacheFileLeavesTheCacheAlone() throws Exception {
        file("stray.tmp", 10);
        ConvertedBooks.keep(dir, null);
        assertTrue(has("stray.tmp"));
    }
}
