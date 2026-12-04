package com.foobnix.pdf.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.IO;
import com.foobnix.model.AppProfile;
import com.foobnix.model.Tags2;
import com.foobnix.ui2.AppDB;

import org.junit.Test;
import org.librera.JSONArray;
import org.librera.LinkedJSONObject;

import java.io.File;
import java.util.UUID;

/**
 * Issue 1707: a legacy JSON backup's tags were read and thrown away. A backup with nothing but
 * tags is imported too: a missing part stopped the whole import.
 */
public class ExportConverterLegacyTagsTest {

    @Test
    public void legacyBackupTagsReachTheStoreAndTheLibrary() throws Exception {
        Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        String tag = "#t" + UUID.randomUUID().toString().substring(0, 8);
        File dir = new File(c.getCacheDir(), "legacy1707");
        dir.mkdirs();
        File book = new File(dir, "tagged.epub");
        IO.writeString(book, "x");
        File backup = new File(dir, "export_all.json");
        try {
            LinkedJSONObject entry = new LinkedJSONObject();
            entry.put("path", book.getPath());
            entry.put("tag", tag + ",");
            LinkedJSONObject root = new LinkedJSONObject();
            root.put("TAGS", new JSONArray().put(entry));
            IO.writeString(backup, root.toString());

            ExportConverter.covertJSONtoNew(c, backup);

            assertTrue(Tags2.getAllTagsByFile(book).contains(tag));
            AppDB.get().getDao().detachAll();
            assertEquals(tag + ",", AppDB.get().load(book.getPath()).getTag());
        } finally {
            Tags2.deleteTag(tag);
            AppDB.get().deleteBy(book.getPath());
            book.delete();
            backup.delete();
            dir.delete();
        }
    }
}
