package com.foobnix;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.MyMath;
import com.foobnix.model.AppBook;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The page text saved beside the percentage is read on a thread of their own while the reader
 * may turn the page (issue 1710): it must never be written beside another page's percentage.
 */
public class TestPlaceAnchor {

    private static final int PAGES = 12;

    /** LOG asks AppsConfig, which reads the device name, and the JVM has none - not logged here. */
    private MockedStatic<LOG> log;

    @Before
    public void noLog() {
        log = Mockito.mockStatic(LOG.class);
    }

    @After
    public void log() {
        log.close();
    }

    /**
     * Without its field initialisers, one of which reads AppState - which needs the screen, and
     * the JVM has none. Nothing tested here depends on it.
     */
    private static AppBook newBook() {
        return Mockito.mock(AppBook.class, Mockito.CALLS_REAL_METHODS);
    }

    private static String textOf(float p) {
        return "text of " + p;
    }

    @Test
    public void aReadFinishingAfterThePageTurnedIsDropped() {
        AppBook bs = newBook();
        bs.currentPageChanged(9, PAGES);
        final float p9 = bs.p;
        // the read for page 9 is under way when the reader goes back to page 3
        bs.currentPageChanged(3, PAGES);

        assertFalse(bs.setPlaceIfStillAt(p9, bs.y, textOf(p9), "cfi9"));
        assertEquals(MyMath.percent(3, PAGES), bs.p, 0f);
        // left empty, so the place of page 3 is read again
        assertNull(bs.pt);
        assertNull(bs.cfi);
    }

    @Test
    public void aReadForThePageStillOpenIsWritten() {
        AppBook bs = newBook();
        bs.currentPageChanged(3, PAGES);
        final float p3 = bs.p;

        assertTrue(bs.setPlaceIfStillAt(p3, bs.y, textOf(p3), "cfi3"));
        assertEquals(textOf(p3), bs.pt);
        assertEquals("cfi3", bs.cfi);
    }

    @Test
    public void aReadTakenHigherUpThePageIsDropped() {
        AppBook bs = newBook();
        bs.currentPageChanged(3, PAGES);
        final float y = bs.y;
        bs.y = y - 0.4f;

        assertFalse(bs.setPlaceIfStillAt(bs.p, y, "text", null));
        assertNull(bs.pt);
    }

    @Test
    public void pageTurnsRacingReadsNeverMixTwoPages() throws Exception {
        final AppBook bs = newBook();
        bs.currentPageChanged(1, PAGES);
        final AtomicReference<String> mixed = new AtomicReference<>();
        final int turns = 200_000;
        final AtomicBoolean done = new AtomicBoolean();

        Thread reader = new Thread(() -> {
            while (!done.get()) {
                final float p = bs.p;
                bs.setPlaceIfStillAt(p, bs.y, textOf(p), null);
            }
        });
        reader.start();
        try {
            for (int i = 0; i < turns && mixed.get() == null; i++) {
                // never the last page, which touches TempHolder
                bs.currentPageChanged(1 + i % (PAGES - 1), PAGES);
                synchronized (bs) {
                    if (bs.pt != null && !bs.pt.equals(textOf(bs.p))) {
                        mixed.set("p=" + bs.p + " pt=" + bs.pt);
                    }
                }
            }
        } finally {
            done.set(true);
            reader.join();
        }
        assertNull(mixed.get());
    }
}
