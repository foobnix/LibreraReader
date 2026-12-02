package com.foobnix.ext;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import net.lingala.zip4j.model.FileHeader;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class EpubZipWriterTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static byte[] bytes(int size, int seed) {
        final byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        // half of it compressible, so deflate has something to do
        for (int i = 0; i < size / 2; i++) {
            b[i] = (byte) ('a' + i % 7);
        }
        return b;
    }

    /** A zip as epub tools write them: stored mimetype, deflated rest with data descriptors. */
    private File source(Map<String, byte[]> files) throws Exception {
        final File file = folder.newFile("source.epub");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                final ZipEntry entry = new ZipEntry(f.getKey());
                if (f.getKey().equals("mimetype")) {
                    final CRC32 crc = new CRC32();
                    crc.update(f.getValue());
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(f.getValue().length);
                    entry.setCompressedSize(f.getValue().length);
                    entry.setCrc(crc.getValue());
                }
                // a long extra field in the local header only, as some tools write
                if (f.getKey().endsWith(".png")) {
                    entry.setExtra(new byte[]{(byte) 0xCA, (byte) 0xFE, 4, 0, 1, 2, 3, 4});
                }
                zip.putNextEntry(entry);
                zip.write(f.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }

    private static byte[] read(InputStream in) throws Exception {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    @Test
    public void copiedAndStoredFilesReadBackWithEveryReader() throws Exception {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII));
        files.put("OEBPS/images/cover.png", bytes(300000, 1));
        files.put("OEBPS/fonts/Літера.ttf", bytes(70000, 2));
        files.put("OEBPS/empty.txt", new byte[0]);
        files.put("OEBPS/dir/", new byte[0]);
        files.put("OEBPS/ch1.xhtml", "<p>old</p>".getBytes(StandardCharsets.UTF_8));
        final File src = source(files);

        final Map<String, byte[]> expected = new LinkedHashMap<>(files);
        expected.put("OEBPS/ch1.xhtml", "<p>new, rewritten</p>".getBytes(StandardCharsets.UTF_8));

        final File out = folder.newFile("out.epub");
        final net.lingala.zip4j.ZipFile zip4j = new net.lingala.zip4j.ZipFile(src);
        try (EpubZipWriter writer = new EpubZipWriter(out); RandomAccessFile from = new RandomAccessFile(src, "r")) {
            for (FileHeader h : zip4j.getFileHeaders()) {
                if (h.getFileName().endsWith(".xhtml")) {
                    writer.stored(h.getFileName(), expected.get(h.getFileName()), (int) h.getLastModifiedTime());
                } else {
                    assertTrue(h.getFileName(), writer.copy(h.getFileName(), h, from));
                }
            }
        }

        // java.util.zip.ZipFile: the central directory
        try (ZipFile zip = new ZipFile(out)) {
            final List<String> names = new ArrayList<>();
            final Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                final ZipEntry e = entries.nextElement();
                names.add(e.getName());
                assertArrayEquals(e.getName(), expected.get(e.getName()), read(zip.getInputStream(e)));
            }
            assertEquals(new ArrayList<>(expected.keySet()), names);
            assertEquals(ZipEntry.STORED, zip.getEntry("mimetype").getMethod());
            assertEquals(ZipEntry.DEFLATED, zip.getEntry("OEBPS/images/cover.png").getMethod());
            assertEquals(ZipEntry.STORED, zip.getEntry("OEBPS/ch1.xhtml").getMethod());
        }
        // java.util.zip.ZipInputStream: the local headers, in order, checking each CRC
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(out))) {
            ZipEntry e;
            int count = 0;
            while ((e = in.getNextEntry()) != null) {
                assertArrayEquals(e.getName(), expected.get(e.getName()), read(in));
                count++;
            }
            assertEquals(expected.size(), count);
        }
        // zip4j, which the reader's own checks use
        final net.lingala.zip4j.ZipFile check = new net.lingala.zip4j.ZipFile(out);
        assertTrue(check.isValidZipFile());
        for (FileHeader h : check.getFileHeaders()) {
            try (InputStream in = check.getInputStream(h)) {
                assertArrayEquals(h.getFileName(), expected.get(h.getFileName()), read(in));
            }
        }
    }

    @Test
    public void aFileNotWhereTheDirectorySaysIsNotCopied() throws Exception {
        final Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("a.png", bytes(1000, 3));
        final File src = source(files);
        final FileHeader h = new net.lingala.zip4j.ZipFile(src).getFileHeaders().get(0);
        h.setOffsetLocalHeader(5);
        final File out = folder.newFile("out.epub");
        try (EpubZipWriter writer = new EpubZipWriter(out); RandomAccessFile from = new RandomAccessFile(src, "r")) {
            assertEquals(false, writer.copy("a.png", h, from));
            writer.stored("a.png", files.get("a.png"), 0);
        }
        try (ZipFile zip = new ZipFile(out)) {
            assertArrayEquals(files.get("a.png"), read(zip.getInputStream(zip.getEntry("a.png"))));
        }
    }
}
