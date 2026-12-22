package com.foobnix.pdf.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.IO;
import com.foobnix.model.AppAnnotation;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppProfile;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;

/** A mark that another device's file of the profile holds too is one mark, and deleted for good. */
public class MarksOfTwoDevicesTest {

    private static final String BOOK = "/sdcard/Books/marks-of-two-devices.epub";
    private static final String OTHER = "/sdcard/Books/marks-of-two-devices-other.epub";
    private File other;

    @Before
    public void setUp() {
        final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        other = new File(AppProfile.SYNC_FOLDER_PROFILE, "device.OtherTest");
        clean();
    }

    @After
    public void tearDown() {
        clean();
        ExtUtils.deleteRecursive(other);
    }

    private static void clean() {
        for (String book : new String[]{BOOK, OTHER}) {
            for (AppBookmark b : BookmarksData.get().getBookmarksByBook(book)) {
                BookmarksData.get().remove(b);
            }
            AnnotationsData.get().removeAll(book);
        }
    }

    @Test
    public void aDeletedMarkStaysDeleted() {
        final AppBookmark bookmark = new AppBookmark(BOOK, "a bookmark", 0.5f);
        BookmarksData.get().add(bookmark);
        final AppAnnotation mark = new AppAnnotation(BOOK);
        mark.text = "a highlight";
        AnnotationsData.get().add(mark);
        assertTrue(IO.copyFile(AppProfile.syncBookmarks, new File(other, AppProfile.APP_BOOKMARKS_JSON)));
        assertTrue(IO.copyFile(AppProfile.syncAnnotations, new File(other, AppProfile.APP_ANNOTATIONS_JSON)));

        assertEquals(1, BookmarksData.get().getBookmarksByBook(BOOK).size());
        BookmarksData.get().remove(BookmarksData.get().getBookmarksByBook(BOOK).get(0));
        AnnotationsData.get().remove(AnnotationsData.get().byBook(BOOK).get(0));
        assertEquals(0, BookmarksData.get().getBookmarksByBook(BOOK).size());
        assertEquals(0, AnnotationsData.get().byBook(BOOK).size());
        for (AppBookmark b : BookmarksData.get().getAll()) {
            assertTrue(b.path, !b.path.endsWith("marks-of-two-devices.epub"));
        }
    }

    @Test
    public void anotherBooksMarkOfTheSameMomentStays() {
        final AppBookmark mine = new AppBookmark(BOOK, "mine", 0.5f);
        BookmarksData.get().add(mine);
        final AppBookmark theirs = new AppBookmark(OTHER, "theirs", 0.5f);
        theirs.t = mine.t;
        IO.writeString(new File(other, AppProfile.APP_BOOKMARKS_JSON),
                "{\"" + mine.t + "\": " + com.foobnix.android.utils.Objects.toJSONString(theirs) + "}");
        BookmarksData.get().remove(BookmarksData.get().getBookmarksByBook(BOOK).get(0));
        assertEquals(0, BookmarksData.get().getBookmarksByBook(BOOK).size());
        assertEquals(1, BookmarksData.get().getBookmarksByBook(OTHER).size());
    }
}
