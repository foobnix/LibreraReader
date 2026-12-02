package com.foobnix.ext;

import net.lingala.zip4j.model.AbstractFileHeader;
import net.lingala.zip4j.model.FileHeader;
import net.lingala.zip4j.model.enums.CompressionMethod;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Writes the converted copy of an EPUB.
 *
 * java.util.zip can only write an entry by compressing it itself, and the converter used it for
 * every file of the book - pictures and fonts too, which it had first inflated out of the original
 * only to deflate them again (at level 0, but through zlib all the same). On a Galaxy A13 that was
 * 4.6 s of a 105 MB illustrated book: 1.7 s inflating, 2.9 s writing. Here a file the converter
 * does not change is copied with its compressed bytes as they are, and one it rewrites is written
 * stored: the copy is read from the cache once and never unpacked again by anyone but the engine.
 *
 * Plain zip only: no zip64, which a book never needs - past 4 GB or 65535 files it refuses, and
 * the book is opened as it is (EpubExtractor.proccessHypens fails over to the original).
 */
final class EpubZipWriter implements Closeable {

    private static final int LOCAL = 0x04034b50;
    private static final int CENTRAL = 0x02014b50;
    private static final int END = 0x06054b50;
    /** General purpose flag bit 11: the name is UTF-8. */
    private static final int UTF8 = 0x0800;
    private static final long MAX = 0xFFFFFFFFL;

    private final OutputStream out;
    private final ByteArrayOutputStream central = new ByteArrayOutputStream();
    private final byte[] header = new byte[46];
    private final byte[] buffer = new byte[64 * 1024];
    private long offset;
    private int count;

    EpubZipWriter(File file) throws IOException {
        out = new BufferedOutputStream(new FileOutputStream(file), 64 * 1024);
    }

    /** Writes a file stored, uncompressed. */
    void stored(String name, byte[] data, int dosTime) throws IOException {
        final CRC32 crc = new CRC32();
        crc.update(data);
        entry(name, 0, dosTime, crc.getValue(), data.length, data.length);
        out.write(data);
        offset += data.length;
    }

    /**
     * Whether a file of {@code source} can be copied as it is: stored or deflated, not encrypted,
     * and its local header where the central directory says it is.
     */
    static boolean canCopy(AbstractFileHeader header) {
        if (!(header instanceof FileHeader) || header.isEncrypted()) {
            return false;
        }
        final CompressionMethod method = header.getCompressionMethod();
        return (method == CompressionMethod.STORE || method == CompressionMethod.DEFLATE)
                && header.getCompressedSize() >= 0 && header.getUncompressedSize() >= 0;
    }

    /**
     * Copies a file of the source zip with its compressed bytes as they are.
     *
     * @return false, having written nothing, when it cannot be: the caller then writes it the
     *         usual way
     */
    boolean copy(String name, AbstractFileHeader source, RandomAccessFile from) throws IOException {
        if (!canCopy(source)) {
            return false;
        }
        final FileHeader h = (FileHeader) source;
        // The data follows the local header, whose name and extra field need not be the lengths
        // the central directory gives
        from.seek(h.getOffsetLocalHeader());
        from.readFully(header, 0, 30);
        if (int32(header, 0) != LOCAL) {
            return false;
        }
        final long data = h.getOffsetLocalHeader() + 30 + int16(header, 26) + int16(header, 28);
        final long size = h.getCompressedSize();
        if (data + size > from.length()) {
            return false;
        }
        final int method = h.getCompressionMethod() == CompressionMethod.STORE ? 0 : 8;
        entry(name, method, (int) h.getLastModifiedTime(), h.getCrc(), size, h.getUncompressedSize());
        from.seek(data);
        long left = size;
        while (left > 0) {
            final int read = from.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (read < 0) {
                throw new IOException("the book ends inside " + name);
            }
            out.write(buffer, 0, read);
            left -= read;
        }
        offset += size;
        return true;
    }

    private void entry(String name, int method, int dosTime, long crc, long compressed, long size)
            throws IOException {
        if (offset > MAX || compressed > MAX || size > MAX || count >= 0xFFFF) {
            throw new IOException("too large for a plain zip");
        }
        final byte[] bytes = name.getBytes(StandardCharsets.UTF_8);
        final int version = method == 0 ? 10 : 20;

        put32(header, 0, LOCAL);
        put16(header, 4, version);
        put16(header, 6, UTF8);
        put16(header, 8, method);
        put32(header, 10, dosTime);
        put32(header, 14, (int) crc);
        put32(header, 18, (int) compressed);
        put32(header, 22, (int) size);
        put16(header, 26, bytes.length);
        put16(header, 28, 0);
        out.write(header, 0, 30);
        out.write(bytes);

        put32(header, 0, CENTRAL);
        put16(header, 4, 20);
        put16(header, 6, version);
        put16(header, 8, UTF8);
        put16(header, 10, method);
        put32(header, 12, dosTime);
        put32(header, 16, (int) crc);
        put32(header, 20, (int) compressed);
        put32(header, 24, (int) size);
        put16(header, 28, bytes.length);
        put16(header, 30, 0); // extra
        put16(header, 32, 0); // comment
        put16(header, 34, 0); // disk
        put16(header, 36, 0); // internal attributes
        put32(header, 38, 0); // external attributes
        put32(header, 42, (int) offset);
        central.write(header, 0, 46);
        central.write(bytes);

        offset += 30 + bytes.length;
        count++;
    }

    @Override
    public void close() throws IOException {
        try {
            if (offset > MAX) {
                throw new IOException("too large for a plain zip");
            }
            central.writeTo(out);
            final byte[] end = new byte[22];
            put32(end, 0, END);
            put16(end, 8, count);
            put16(end, 10, count);
            put32(end, 12, central.size());
            put32(end, 16, (int) offset);
            out.write(end);
        } finally {
            out.close();
        }
    }

    /** A time as a zip records it: MS-DOS date in the high half, time in the low, local time. */
    static int dosTime(long millis) {
        final java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(millis);
        final int year = Math.max(1980, c.get(java.util.Calendar.YEAR));
        return (year - 1980) << 25 | (c.get(java.util.Calendar.MONTH) + 1) << 21
                | c.get(java.util.Calendar.DAY_OF_MONTH) << 16 | c.get(java.util.Calendar.HOUR_OF_DAY) << 11
                | c.get(java.util.Calendar.MINUTE) << 5 | c.get(java.util.Calendar.SECOND) >> 1;
    }

    private static void put16(byte[] b, int at, int value) {
        b[at] = (byte) value;
        b[at + 1] = (byte) (value >>> 8);
    }

    private static void put32(byte[] b, int at, int value) {
        put16(b, at, value);
        put16(b, at + 2, value >>> 16);
    }

    private static int int16(byte[] b, int at) {
        return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8;
    }

    private static int int32(byte[] b, int at) {
        return int16(b, at) | int16(b, at + 2) << 16;
    }
}
