package org.ebookdroid.common.settings.books;

import static org.junit.Assert.assertEquals;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.ui2.AppDB;

import org.junit.Test;

import java.util.Collections;
import java.util.UUID;

public class SharedBooksProgressRefreshTest {
    @Test
    public void listRefreshKeepsTheNewFavoriteAndRecentTime() {
        checkRefresh(false);
    }

    @Test
    public void scanRefreshUpdatesTheTimeAndKeepsTheNewFavorite() {
        checkRefresh(true);
    }

    private void checkRefresh(boolean updateTime) {
        AppProfile.init(InstrumentationRegistry.getInstrumentation().getTargetContext());
        AppDB db = AppDB.get();
        String path = "/books/" + UUID.randomUUID() + ".epub";
        String key = ExtUtils.getFileName(path);
        try {
            FileMeta listRow = new FileMeta(path);
            listRow.setIsStar(false);
            listRow.setIsRecentProgress(0.2f);
            listRow.setIsRecentTime(100L);
            db.saveAll(Collections.singletonList(listRow));

            // Keep the list's snapshot while another operation updates the database row.
            db.getDao().detach(listRow);
            FileMeta edited = db.load(path);
            edited.setIsStar(true);
            edited.setIsRecentTime(200L);
            db.save(edited);

            SharedBooks.preloadAll();
            AppBook progress = new AppBook(path);
            progress.p = 0.8f;
            progress.t = 300L;
            SharedBooks.cache.put(key, progress);
            SharedBooks.updateProgress(Collections.singletonList(listRow), updateTime, -1);

            long expectedTime = updateTime ? 300L : 200L;
            assertProgressAndFavorite(db.load(path), expectedTime);
            db.getDao().detachAll();
            assertProgressAndFavorite(db.load(path), expectedTime);
        } finally {
            SharedBooks.cache.remove(key);
            db.deleteBy(path);
        }
    }

    @Test
    public void scanRefreshKeepsANewerReaderPosition() {
        AppProfile.init(InstrumentationRegistry.getInstrumentation().getTargetContext());
        AppDB db = AppDB.get();
        String path = "/books/" + UUID.randomUUID() + ".epub";
        String key = ExtUtils.getFileName(path);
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

            SharedBooks.preloadAll();
            AppBook progress = new AppBook(path);
            progress.p = 0.8f;
            progress.t = 300L;
            SharedBooks.cache.put(key, progress);
            SharedBooks.updateProgress(Collections.singletonList(snapshot), true, -1);

            assertEquals(0.9f, snapshot.getIsRecentProgress(), 0.0001f);
            assertEquals(400L, snapshot.getIsRecentTime().longValue());
            db.getDao().detachAll();
            assertEquals(0.9f, db.load(path).getIsRecentProgress(), 0.0001f);
            assertEquals(400L, db.load(path).getIsRecentTime().longValue());
        } finally {
            SharedBooks.cache.remove(key);
            db.deleteBy(path);
        }
    }

    private void assertProgressAndFavorite(FileMeta row, long expectedTime) {
        assertEquals(0.8f, row.getIsRecentProgress(), 0.0001f);
        assertEquals(Boolean.TRUE, row.getIsStar());
        assertEquals(expectedTime, row.getIsRecentTime().longValue());
    }
}
