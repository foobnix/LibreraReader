package com.foobnix.pdf.info.widget;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.IO;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.ui2.AppDB;
import com.foobnix.ui2.FileMetaCore;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;

/** A book taken out of the cloud is never deleted for another one of its name and size. */
public class RemoveFromCloudTest {

    private static final String NAME = "remove-from-cloud-test";
    private static final String CLOUD = "The synced garden notes: roses by the wall.";
    private static final String LOCAL = "Some other garden notes: tulips by a gate..";

    private File synced;
    private File download;
    private File downloadCopy;
    private File elsewhere;

    @Before
    public void setUp() {
        final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        CacheZipUtils.init(c);
        CacheZipUtils.createAllCacheDirs();
        AppProfile.init(c);
        assertEquals(CLOUD.length(), LOCAL.length());
        synced = new File(AppProfile.SYNC_FOLDER_BOOKS, NAME + ".txt");
        download = new File(AppProfile.DOWNLOADS_DIR, NAME + ".txt");
        downloadCopy = new File(AppProfile.DOWNLOADS_DIR, NAME + " (1).txt");
        elsewhere = new File(c.getExternalFilesDir(null), "elsewhere/" + NAME + ".txt");
        tearDown();
        IO.writeString(synced, CLOUD);
        FileMetaCore.createMetaIfNeed(synced.getPath(), true);
    }

    @After
    public void tearDown() {
        for (File f : new File[]{synced, download, downloadCopy, elsewhere}) {
            f.delete();
            AppDB.get().deleteBy(f.getPath());
        }
    }

    @Test
    public void aNamesakeInDownloads() throws Exception {
        IO.writeString(download, LOCAL);
        assertTrue(ShareDialog.unsync(synced));
        assertFalse(synced.exists());
        assertEquals(LOCAL, IO.readString(download));
        assertEquals(CLOUD, IO.readString(downloadCopy));
    }

    @Test
    public void aNamesakeInTheLibrary() throws Exception {
        IO.writeString(elsewhere, LOCAL);
        FileMetaCore.createMetaIfNeed(elsewhere.getPath(), true);
        assertTrue(ShareDialog.unsync(synced));
        assertEquals(LOCAL, IO.readString(elsewhere));
        assertEquals(CLOUD, IO.readString(download));
    }

    @Test
    public void theFileItCameFromIsUsedAgain() throws Exception {
        IO.writeString(elsewhere, CLOUD);
        FileMetaCore.createMetaIfNeed(elsewhere.getPath(), true);
        assertTrue(ShareDialog.unsync(synced));
        assertFalse(synced.exists());
        assertFalse(download.exists());
        assertEquals(CLOUD, IO.readString(elsewhere));
    }

    @Test
    public void aBookWithoutANamesake() throws Exception {
        assertTrue(ShareDialog.unsync(synced));
        assertFalse(synced.exists());
        assertEquals(CLOUD, IO.readString(download));
        assertFalse(downloadCopy.exists());
    }
}
