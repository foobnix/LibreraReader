package com.foobnix.model;

import android.os.Environment;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;

public class MyPathDeviceTest {
    @Test
    public void metadataRestoresTheExternalStoragePathAndTimestamp() {
        String path = new File(Environment.getExternalStorageDirectory(), "Books/book.epub").getPath();
        SimpleMeta meta = new SimpleMeta(path, 42);

        assertEquals("internal-storage:/Books/book.epub", meta.path);
        assertEquals(path, meta.getPath());
        assertEquals(42, meta.time);
    }

    @Test
    public void aPathWithoutAStoragePrefixIsUnchanged() {
        assertEquals("book.epub", MyPath.toAbsolute("book.epub"));
    }
}
