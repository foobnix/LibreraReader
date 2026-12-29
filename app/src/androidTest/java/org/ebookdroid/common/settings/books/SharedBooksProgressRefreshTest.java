package org.ebookdroid.common.settings.books;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.ui2.AppDB;

import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * PR 1705: a progress refresh wrote back the whole row the list was loaded with, so a star set
 * since - while the library was being scanned - was cleared again.
 */
public class SharedBooksProgressRefreshTest {

    private AppDB db;

    @Before
    public void setUp() {
        AppProfile.init(InstrumentationRegistry.getInstrumentation().getTargetContext());
        db = AppDB.get();
    }

    @Test
    public void listRefreshKeepsTheNewFavoriteAndRecentTime() {
        checkRefresh(false);
    }

    @Test
    public void scanRefreshUpdatesTheTimeAndKeepsTheNewFavorite() {
        checkRefresh(true);
    }

    private void checkRefresh(boolean updateTime) {
        String path = newPath();
        try {
            FileMeta listRow = new FileMeta(path);
            listRow.setIsStar(false);
            listRow.setIsRecentProgress(0.2f);
            listRow.setIsRecentTime(100L);
            db.saveAll(Collections.singletonList(listRow));

            // The list keeps its copy while the row is starred through another one
            db.getDao().detach(listRow);
            FileMeta edited = db.load(path);
            edited.setIsStar(true);
            edited.setIsRecentTime(200L);
            db.save(edited);

            putProgress(path, 0.8f, 300L);
            SharedBooks.updateProgress(Collections.singletonList(listRow), updateTime, -1);

            long expectedTime = updateTime ? 300L : 200L;
            assertEquals(0.8f, listRow.getIsRecentProgress(), 0.0001f);
            // The copy greenDAO hands out, then the row itself
            assertProgressAndFavorite(db.load(path), expectedTime);
            db.getDao().detachAll();
            assertProgressAndFavorite(db.load(path), expectedTime);
        } finally {
            cleanUp(path);
        }
    }

    @Test
    public void scanRefreshKeepsANewerReaderPosition() {
        String path = newPath();
        try {
            FileMeta snapshot = new FileMeta(path);
            snapshot.setIsRecentProgress(0.2f);
            snapshot.setIsRecentTime(100L);
            db.saveAll(Collections.singletonList(snapshot));
            db.getDao().detach(snapshot);
            FileMeta latest = db.load(path);
            latest.setIsRecentProgress(0.9f);
            latest.setIsRecentTime(400L);
            db.save(latest);

            putProgress(path, 0.8f, 300L);
            SharedBooks.updateProgress(Collections.singletonList(snapshot), true, -1);

            assertEquals(0.9f, snapshot.getIsRecentProgress(), 0.0001f);
            assertEquals(400L, snapshot.getIsRecentTime().longValue());
            db.getDao().detachAll();
            assertEquals(0.9f, db.load(path).getIsRecentProgress(), 0.0001f);
            assertEquals(400L, db.load(path).getIsRecentTime().longValue());
        } finally {
            cleanUp(path);
        }
    }

    @Test
    public void bookWithoutARowShowsTheFilePosition() {
        String path = newPath();
        try {
            FileMeta notInLibrary = new FileMeta(path);
            putProgress(path, 0.6f, 500L);
            SharedBooks.updateProgress(Collections.singletonList(notInLibrary), false, -1);

            assertEquals(0.6f, notInLibrary.getIsRecentProgress(), 0.0001f);
            assertNull(db.getDao().load(path));
        } finally {
            cleanUp(path);
        }
    }

    /** The reader saves on the main thread, and a scan may hold the database then (ANR, 10.2.51). */
    @Test
    public void theReadersSaveDoesNotWaitForABusyDatabase() throws Exception {
        String path = newPath();
        SQLiteDatabase raw = (SQLiteDatabase) db.getDao().getDatabase().getRawDatabase();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread scan = new Thread(() -> {
            raw.beginTransaction();
            try {
                held.countDown();
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                raw.endTransaction();
            }
        });
        try {
            db.getOrCreate(path);
            scan.start();
            assertTrue(held.await(5, TimeUnit.SECONDS));

            AppBook book = new AppBook(path);
            book.p = 0.4f;
            long[] took = new long[1];
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                long start = SystemClock.uptimeMillis();
                SharedBooks.syncToDbInBackground(book);
                took[0] = SystemClock.uptimeMillis() - start;
            });
            // Turned on since: what was asked for is what is written
            book.p = 0.9f;
            assertTrue("took " + took[0], took[0] < 500);

            release.countDown();
            scan.join(5000);
            SharedBooks.awaitRows();
            db.getDao().detachAll();
            assertEquals(0.4f, db.load(path).getIsRecentProgress(), 0.0001f);
        } finally {
            release.countDown();
            cleanUp(path);
        }
    }

    private static String newPath() {
        return "/books/" + UUID.randomUUID() + ".epub";
    }

    private static void putProgress(String path, float p, long t) {
        SharedBooks.preloadAll();
        AppBook progress = new AppBook(path);
        progress.p = p;
        progress.t = t;
        SharedBooks.cache.put(ExtUtils.getFileName(path), progress);
    }

    private void cleanUp(String path) {
        SharedBooks.cache.remove(ExtUtils.getFileName(path));
        db.deleteBy(path);
    }

    private static void assertProgressAndFavorite(FileMeta row, long expectedTime) {
        assertEquals(0.8f, row.getIsRecentProgress(), 0.0001f);
        assertEquals(Boolean.TRUE, row.getIsStar());
        assertEquals(expectedTime, row.getIsRecentTime().longValue());
    }
}
