package org.ebookdroid.common.settings.books;

import androidx.test.platform.app.InstrumentationRegistry;
import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.ui2.AppDB;
import java.io.File;
import java.util.Collections;
import java.util.UUID;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

public class ProgressSaveRaceTest {
    @Before public void openLibrary() {
        AppProfile.init(InstrumentationRegistry.getInstrumentation().getTargetContext());
    }

    @Test public void listRefreshKeepsAReaderSaveBeforeItsDatabaseSync() throws Exception {
        saveDuringRefresh(false);
    }

    @Test public void listRefreshKeepsAReaderSaveAfterItsDatabaseSync() throws Exception {
        saveDuringRefresh(true);
    }

    private void saveDuringRefresh(boolean syncToDb) throws Exception {
        String path = "/books/" + UUID.randomUUID() + ".epub";
        String key = ExtUtils.getFileName(path);
        AppDB db = AppDB.get();
        File oldFile = AppProfile.syncProgress;
        File profile = File.createTempFile("reader-save-", ".json",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        try {
            AppProfile.syncProgress = profile;
            FileMeta row = db.getOrCreate(path);
            row.setIsRecentProgress(0.6f);
            db.save(row);
            SharedBooks.preloadAll();
            SharedBooks.cache.put(key, position(path, 0.6f, 100));
            FileMeta shelf = new FileMeta(path) {
                boolean saved;
                @Override public Float getIsRecentProgress() {
                    if (!saved) {
                        saved = true;
                        // The refresh has looked up the old position. The reader moves back.
                        SharedBooks.saveNow(position(path, 0.2f, 200));
                        if (syncToDb) SharedBooks.syncToDb(path);
                    }
                    return super.getIsRecentProgress();
                }
            };
            shelf.setIsRecentProgress(0.6f);
            SharedBooks.updateProgress(Collections.singletonList(shelf), false, -1);
            assertEquals(0.2f, shelf.getIsRecentProgress(), 0.0001f);
            db.getDao().detachAll();
            assertEquals(0.2f, db.load(path).getIsRecentProgress(), 0.0001f);
        } finally {
            AppProfile.syncProgress = oldFile;
            profile.delete();
            SharedBooks.cache.remove(key);
            SharedBooks.written.remove(key);
            db.deleteBy(path);
        }
    }

    @Test public void scanKeepsProgressSavedBeforeTheRecentTimeChanges() {
        String path = "/books/" + UUID.randomUUID() + ".epub";
        String key = ExtUtils.getFileName(path);
        AppDB db = AppDB.get();
        try {
            FileMeta shelf = db.getOrCreate(path);
            shelf.setIsRecentProgress(0.2f);
            shelf.setIsRecentTime(100L);
            db.save(shelf);
            db.getDao().detach(shelf);
            FileMeta reader = db.load(path);
            reader.setIsRecentProgress(0.7f);
            db.save(reader);
            SharedBooks.preloadAll();
            SharedBooks.cache.put(key, position(path, 0.4f, 200));
            SharedBooks.updateProgress(Collections.singletonList(shelf), true, -1);
            assertEquals(0.7f, shelf.getIsRecentProgress(), 0.0001f);
            db.getDao().detachAll();
            assertEquals(0.7f, db.load(path).getIsRecentProgress(), 0.0001f);
        } finally {
            SharedBooks.cache.remove(key);
            db.deleteBy(path);
        }
    }

    private static AppBook position(String path, float fraction, long time) {
        AppBook book = new AppBook(path);
        book.p = fraction;
        book.t = time;
        return book;
    }
}
