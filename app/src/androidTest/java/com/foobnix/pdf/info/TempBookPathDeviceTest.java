package com.foobnix.pdf.info;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.SystemClock;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.model.AppProfile;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;

/**
 * PR 1753: a book another app hands over is read from a copy in TempBook's folder, and that copy
 * is deleted when the reader closes. The path comes with the intent, and was taken as a copy when
 * it only started with the folder: through ".." it could name any file the app may write.
 */
public class TempBookPathDeviceTest {

    private File dir;

    @Before
    public void setUp() {
        final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        dir = TempBook.dir(c);
    }

    @Test
    public void aCopyInTheFolderIsTemporary() throws Exception {
        final File copy = new File(dir, "copy-" + UUID.randomUUID() + ".txt");
        write(copy);
        try {
            assertTrue(TempBook.is(copy.getPath()));
        } finally {
            copy.delete();
        }
    }

    @Test
    public void aPathOutOfTheFolderIsNotTemporary() {
        assertFalse(TempBook.is(dir.getPath() + "/../outside.txt"));
        assertFalse(TempBook.is(dir.getPath() + "/../../../../../../../../sdcard/Download/book.pdf"));
        assertFalse(TempBook.is(dir.getPath() + "/.."));
        assertFalse(TempBook.is(dir.getPath() + "/a/../../outside.txt"));
    }

    /** What the reader does with the path of the book it showed, when it closes. */
    @Test
    public void closingTheReaderLeavesAFileOutsideTheFolder() throws Exception {
        final File kept = new File(dir.getParentFile(), "kept-" + UUID.randomUUID() + ".txt");
        write(kept);
        final String path = dir.getPath() + "/../" + kept.getName();
        try {
            TempBook.readerOpened(path);
            TempBook.readerClosed(path);
            // The copy goes 3 s after the reader closes, on the executor
            SystemClock.sleep(6000);
            assertTrue("deleted as a copy: " + path, kept.isFile());
        } finally {
            kept.delete();
        }
    }

    private static void write(File file) throws Exception {
        file.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write("text".getBytes("UTF-8"));
        }
    }
}
