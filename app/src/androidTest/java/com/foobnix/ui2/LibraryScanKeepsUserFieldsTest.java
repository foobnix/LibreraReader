package com.foobnix.ui2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppProfile;

import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.UUID;

/**
 * The library scan keeps its books for minutes and saves them whole as it reads them: a star
 * set or a tag added meanwhile was undone by its next save.
 */
public class LibraryScanKeepsUserFieldsTest {

    private AppDB db;

    @Before
    public void setUp() {
        AppProfile.init(InstrumentationRegistry.getInstrumentation().getTargetContext());
        db = AppDB.get();
    }

    /** The scan's copy of a book, and the row starred and tagged since through another copy. */
    private FileMeta scannedThenStarred(String path) {
        FileMeta scanned = new FileMeta(path);
        scanned.setTitle("Old");
        db.saveAll(Collections.singletonList(scanned));
        db.getDao().detach(scanned);

        FileMeta edited = db.load(path);
        edited.setIsStar(true);
        edited.setIsStarTime(123L);
        edited.setTag("#fun,");
        edited.setIsRecentProgress(0.5f);
        db.save(edited);

        scanned.setTitle("New");
        return scanned;
    }

    private void assertKept(FileMeta row) {
        assertEquals("New", row.getTitle());
        assertEquals(Boolean.TRUE, row.getIsStar());
        assertEquals(123L, row.getIsStarTime().longValue());
        assertEquals("#fun,", row.getTag());
        assertEquals(0.5f, row.getIsRecentProgress(), 0.0001f);
    }

    @Test
    public void updateScannedKeepsAStarSetMeanwhile() {
        String path = newPath();
        try {
            FileMeta scanned = scannedThenStarred(path);
            db.updateScanned(Collections.singletonList(scanned));
            assertKept(scanned);
            db.getDao().detachAll();
            assertKept(db.load(path));
        } finally {
            db.deleteBy(path);
        }
    }

    @Test
    public void saveScannedKeepsAStarSetMeanwhile() {
        String path = newPath();
        try {
            FileMeta scanned = scannedThenStarred(path);
            db.saveScanned(Collections.singletonList(scanned));
            db.getDao().detachAll();
            assertKept(db.load(path));
        } finally {
            db.deleteBy(path);
        }
    }

    @Test
    public void saveScannedAddsANewBookAsItIs() {
        String path = newPath();
        try {
            FileMeta found = new FileMeta(path);
            found.setTitle("Found");
            db.saveScanned(Collections.singletonList(found));
            db.getDao().detachAll();
            FileMeta row = db.load(path);
            assertEquals("Found", row.getTitle());
            assertNull(row.getIsStar());
            assertNull(row.getTag());
        } finally {
            db.deleteBy(path);
        }
    }

    private static String newPath() {
        return "/books/" + UUID.randomUUID() + ".epub";
    }
}
