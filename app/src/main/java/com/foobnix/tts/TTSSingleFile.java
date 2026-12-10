package com.foobnix.tts;

import com.foobnix.model.AppState;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

/**
 * The one file all the pages of a book are recorded into ({@link AppState#ttsRecordSingle}), MP3 or
 * WAV: each page recorded is added to its end, so a book recorded in several goes is still one
 * file. A page is added whole or not at all; a page spoken at another sample rate than the file's,
 * by another voice, is resampled to it.
 */
abstract class TTSSingleFile {

    final File file;

    TTSSingleFile(File file) {
        this.file = file;
    }

    /** The book's one file in the folder: its name without its extension, then .mp3 or .wav. */
    static File file(File folder, String bookName, boolean wav) {
        String base = bookName == null ? "" : bookName;
        final int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        if (base.trim().isEmpty()) {
            base = "book";
        }
        return new File(folder, base + (wav ? TTSEngine.WAV : TTSEngine.MP3));
    }

    static TTSSingleFile of(File folder, String bookName, boolean wav) {
        final File file = file(folder, bookName, wav);
        return wav ? new Wav(file) : new Mp3(file);
    }

    /** Adds the page, its parts' WAV files, to the end of the file; tmp is a scratch file. */
    abstract void append(List<File> wavs, File tmp) throws IOException;

    // ---------------------------------------------------------------- samples

    /** Takes 16-bit samples, n of them. */
    interface Samples {
        void write(short[] samples, int n) throws IOException;
    }

    /**
     * The 16-bit samples of the parts, at the rate given: a part at another rate is resampled,
     * when it is mono. Any other difference from channels and 16-bit PCM is an IOException.
     */
    static void readPcm16(List<File> wavs, int channels, int rate, Samples out) throws IOException {
        final byte[] bytes = new byte[32768];
        final short[] shorts = new short[bytes.length / 2];
        for (File file : wavs) {
            final TTSRecorder.WavInfo wav = TTSRecorder.readWav(file);
            if (wav.format != 1 || wav.bits != 16 || wav.channels != channels) {
                throw new IOException("cannot join " + wav.bits + "-bit format " + wav.format + " x" + wav.channels
                        + " to 16-bit x" + channels);
            }
            final Resampler resampler;
            if (wav.sampleRate == rate) {
                resampler = null;
            } else if (channels == 1) {
                resampler = new Resampler(wav.sampleRate, rate);
            } else {
                throw new IOException("cannot resample " + channels + " channels");
            }
            try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
                TTSRecorder.skip(in, wav.dataStart);
                final int block = 2 * channels;
                long left = wav.dataLength - wav.dataLength % block;
                int have = 0;
                while (left > 0) {
                    final int n = in.read(bytes, have, (int) Math.min(bytes.length - have, left));
                    if (n <= 0) {
                        break;
                    }
                    left -= n;
                    have += n;
                    // whole samples only; the odd byte waits for its partner
                    final int whole = have - have % block;
                    if (whole == 0) {
                        continue;
                    }
                    ByteBuffer.wrap(bytes, 0, whole).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts, 0, whole / 2);
                    if (resampler == null) {
                        out.write(shorts, whole / 2);
                    } else {
                        resampler.feed(shorts, whole / 2, out);
                    }
                    System.arraycopy(bytes, whole, bytes, 0, have - whole);
                    have -= whole;
                }
            }
        }
    }

    /** Mono 16-bit samples from one rate to another, by straight lines between them. */
    static final class Resampler {
        private final double step;
        /** The next sample out, in samples in from the first one in. */
        private double t;
        /** The number of samples in so far. */
        private long base;
        private short previous;
        private short[] buffer = new short[4096];

        Resampler(int from, int to) {
            step = (double) from / to;
        }

        void feed(short[] in, int n, Samples out) throws IOException {
            if (n <= 0) {
                return;
            }
            int count = 0;
            final long end = base + n - 1;
            while (t <= end) {
                final long i = (long) Math.floor(t);
                final double f = t - i;
                final int a = i < base ? previous : in[(int) (i - base)];
                final int b = i + 1 > end ? a : in[(int) (i + 1 - base)];
                if (count == buffer.length) {
                    out.write(buffer, count);
                    count = 0;
                }
                buffer[count++] = (short) Math.round(a + (b - a) * f);
                t += step;
            }
            out.write(buffer, count);
            previous = in[n - 1];
            base += n;
        }
    }

    private static void copy(File from, RandomAccessFile to) throws IOException {
        final byte[] buffer = new byte[65536];
        try (InputStream in = new FileInputStream(from)) {
            int n;
            while ((n = in.read(buffer)) > 0) {
                to.write(buffer, 0, n);
            }
        }
    }

    // ---------------------------------------------------------------- WAV

    /** One WAV file: the page's samples added to its data, with the sizes in its header changed to fit. */
    static final class Wav extends TTSSingleFile {

        /** The data of a WAV file is at most 4 GB, its size a 32-bit number. */
        static final long MAX_DATA = 0xFFFFFFFFL - 64;

        Wav(File file) {
            super(file);
        }

        @Override void append(List<File> wavs, File tmp) throws IOException {
            final TTSRecorder.WavInfo page = TTSRecorder.readWav(wavs.get(0));
            final TTSRecorder.WavInfo whole;
            if (file.isFile() && file.length() > 0) {
                whole = TTSRecorder.readWav(file);
            } else {
                whole = page;
                whole.dataStart = 44;
                whole.dataLength = 0;
            }
            // the page's samples, in the file's format, into tmp
            try (final java.io.OutputStream os = new java.io.BufferedOutputStream(new java.io.FileOutputStream(tmp))) {
                if (whole.format == 1 && whole.bits == 16) {
                    readPcm16(wavs, whole.channels, whole.sampleRate, (samples, n) -> {
                        final ByteBuffer b = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN);
                        b.asShortBuffer().put(samples, 0, n);
                        os.write(b.array());
                    });
                } else {
                    TTSRecorder.copySamples(wavs, whole, os);
                }
            }
            final long data = whole.dataLength + tmp.length();
            if (data > MAX_DATA) {
                throw new IOException("WAV file over 4 GB " + file.getName());
            }
            final boolean created = !file.isFile() || file.length() == 0;
            try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                final long old = raf.length();
                try {
                    if (created) {
                        raf.setLength(0);
                        raf.write(TTSRecorder.wavHeader(whole, 0));
                    }
                    // a pad byte after odd data, or anything after the data, goes
                    raf.setLength(whole.dataStart + whole.dataLength);
                    raf.seek(raf.length());
                    copy(tmp, raf);
                    if ((data & 1) == 1) {
                        raf.write(0);
                    }
                    raf.seek(4);
                    raf.write(le(raf.length() - 8));
                    raf.seek(whole.dataStart - 4);
                    raf.write(le(data));
                } catch (IOException | RuntimeException e) {
                    raf.setLength(old);
                    throw e;
                }
            } catch (IOException | RuntimeException e) {
                if (created) {
                    file.delete();
                }
                throw e;
            }
        }

        private static byte[] le(long value) {
            return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt((int) value).array();
        }
    }

    // ---------------------------------------------------------------- MP3

    /** The header of an MPEG audio Layer III frame. */
    static final class Frame {
        private static final int[] RATE = {44100, 48000, 32000};
        private static final int[] KBPS_V1 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
        private static final int[] KBPS_V2 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};

        /** 3 MPEG-1, 2 MPEG-2, 0 MPEG-2.5. */
        int version;
        int rateIndex;
        /** 3 is mono. */
        int mode;
        int sampleRate;
        int bitrateIndex;
        int padding;
        int length;

        /** The frame whose header is at off, or null when there is none there. */
        static Frame parse(byte[] b, int off, int available) {
            if (available < 4) {
                return null;
            }
            final int h = ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16) | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
            if ((h & 0xFFE00000) != 0xFFE00000) {
                return null;
            }
            final Frame f = new Frame();
            f.version = (h >>> 19) & 3;
            final int layer = (h >>> 17) & 3;
            f.bitrateIndex = (h >>> 12) & 15;
            f.rateIndex = (h >>> 10) & 3;
            f.padding = (h >>> 9) & 1;
            f.mode = (h >>> 6) & 3;
            if (f.version == 1 || layer != 1 || f.bitrateIndex == 0 || f.bitrateIndex == 15 || f.rateIndex == 3) {
                return null;
            }
            f.sampleRate = RATE[f.rateIndex] >> (f.version == 3 ? 0 : f.version == 2 ? 1 : 2);
            f.length = length(f.version, f.bitrateIndex, f.sampleRate) + f.padding;
            return f;
        }

        static int length(int version, int bitrateIndex, int sampleRate) {
            final int kbps = (version == 3 ? KBPS_V1 : KBPS_V2)[bitrateIndex];
            return (version == 3 ? 144000 : 72000) * kbps / sampleRate;
        }

        int channels() {
            return mode == 3 ? 1 : 2;
        }

        /** The bytes of side information after the header, where a Xing tag starts. */
        int sideInfo() {
            return version == 3 ? (mode == 3 ? 17 : 32) : (mode == 3 ? 9 : 17);
        }

        boolean sameFormat(Frame other) {
            return version == other.version && rateIndex == other.rateIndex && channels() == other.channels();
        }

        /**
         * LAME's tag frame: the one before the sound with the length of the stream, or LAME's place
         * for it, left empty here: silence a player takes for a frame of the sound.
         */
        boolean isTag(byte[] b, int off) {
            final int at = off + 4 + sideInfo();
            if (at + 4 <= off + length && at + 4 <= b.length) {
                final String id = new String(b, at, 4, java.nio.charset.StandardCharsets.US_ASCII);
                if ("Xing".equals(id) || "Info".equals(id)) {
                    return true;
                }
            }
            for (int i = off + 4; i < off + length && i < b.length; i++) {
                if (b[i] != 0) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * One MP3 file: a Xing frame, the length of the whole file and where in it each tenth of the
     * time is, so a player shows its duration and seeks in it; then the frames of the pages.
     * The Xing frame is written again after each page.
     */
    static final class Mp3 extends TTSSingleFile {

        private static final int XING_BYTES = 4 + 4 + 4 + 4 + 100;
        /** The offset of every MARK-th sound frame is kept, for the Xing table. */
        private static final int MARK = 8;
        /** The longest a Layer III frame is: 320 kbps at 32 kHz. */
        private static final int MAX_FRAME = 1441;

        private boolean scanned;
        /** The format of the sound frames; null while the file has none. */
        private Frame format;
        /** The length of the Xing frame at the start; 0 when the file has none, made elsewhere. */
        private int xing;
        /** The bitrate in the Xing frame's header, which gives its length. */
        private int xingBitrate;
        private int frames;
        private long[] marks = new long[1024];

        Mp3(File file) {
            super(file);
        }

        @Override void append(List<File> wavs, File tmp) throws IOException {
            scan();
            final TTSRecorder.WavInfo page = TTSRecorder.readWav(wavs.get(0));
            if (page.format != 1 || page.bits != 16) {
                throw new IOException("the MP3 encoder takes 16-bit samples, not " + page.bits + "-bit");
            }
            final int channels = format == null ? page.channels : format.channels();
            final int rate = format == null ? page.sampleRate : format.sampleRate;
            TTSRecorder.encodeMp3(wavs, channels, rate, tmp);
            appendMp3(Files.readAllBytes(tmp.toPath()));
        }

        /** Adds the frames of a page's MP3, but LAME's tag frame, to the end of the file. */
        void appendMp3(byte[] page) throws IOException {
            scan();
            final Frame before = format;
            final int framesBefore = frames;
            final int xingBefore = xing;
            final int xingBitrateBefore = xingBitrate;
            final long old = file.isFile() ? file.length() : 0;
            try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                try {
                    raf.setLength(old);
                    raf.seek(old);
                    int off = 0;
                    boolean first = true;
                    while (off < page.length) {
                        final Frame f = Frame.parse(page, off, page.length - off);
                        if (f == null || off + f.length > page.length) {
                            break; // a frame cut short at the end
                        }
                        if (first && f.isTag(page, off)) {
                            off += f.length;
                            first = false;
                            continue;
                        }
                        first = false;
                        if (format == null) {
                            format = f;
                            xingBitrate = xingBitrate(f);
                            xing = Frame.length(f.version, xingBitrate, f.sampleRate);
                            raf.write(new byte[xing]);
                        } else if (!format.sameFormat(f)) {
                            throw new IOException("the page's MP3 is " + f.sampleRate + " Hz x" + f.channels()
                                    + ", the file's " + format.sampleRate + " Hz x" + format.channels());
                        }
                        mark(raf.getFilePointer());
                        raf.write(page, off, f.length);
                        off += f.length;
                    }
                    if (xing > 0) {
                        writeXing(raf);
                    }
                } catch (IOException | RuntimeException e) {
                    raf.setLength(old);
                    format = before;
                    frames = framesBefore;
                    xing = xingBefore;
                    xingBitrate = xingBitrateBefore;
                    if (old == 0) {
                        raf.close();
                        file.delete();
                    }
                    throw e;
                }
            }
            if (old == 0 && format == null) {
                file.delete(); // nothing in the page: no file of nothing
            }
        }

        private void mark(long offset) {
            if (frames % MARK == 0) {
                final int i = frames / MARK;
                if (i == marks.length) {
                    marks = Arrays.copyOf(marks, marks.length * 2);
                }
                marks[i] = offset;
            }
            frames++;
        }

        /**
         * Reads the frames of the file there is, once. A frame cut short at its end, by a recording
         * that did not end, goes; anything else that is not a frame of its format is an IOException.
         */
        private void scan() throws IOException {
            if (scanned) {
                return;
            }
            if (!file.isFile() || file.length() == 0) {
                scanned = true;
                return;
            }
            final long length = file.length();
            long offset = 0;
            try (InputStream in = new BufferedInputStream(new FileInputStream(file), 65536)) {
                final byte[] head = new byte[4];
                while (offset + 4 <= length) {
                    readFully(in, head, 4);
                    final Frame f = Frame.parse(head, 0, 4);
                    if (f == null || offset + f.length > length) {
                        break;
                    }
                    if (offset == 0) {
                        final byte[] frame = Arrays.copyOf(head, f.length);
                        readFully(in, frame, 4, f.length - 4);
                        if (f.isTag(frame, 0) && f.padding == 0 && f.length >= 4 + f.sideInfo() + XING_BYTES) {
                            xing = f.length;
                            xingBitrate = f.bitrateIndex;
                            offset = f.length;
                            continue;
                        }
                    } else {
                        TTSRecorder.skip(in, f.length - 4);
                    }
                    if (format == null) {
                        format = f;
                    } else if (!format.sameFormat(f)) {
                        break;
                    }
                    mark(offset);
                    offset += f.length;
                }
            }
            // more than the end of a frame left: not a file of the recorder's, or a tag after the sound
            if (format == null || length - offset > MAX_FRAME) {
                xing = 0;
                format = null;
                frames = 0;
                throw new IOException("not an MP3 file to add to " + file.getName());
            }
            if (offset < length) {
                try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
                    raf.setLength(offset);
                }
            }
            scanned = true;
        }

        private static void readFully(InputStream in, byte[] b, int n) throws IOException {
            readFully(in, b, 0, n);
        }

        private static void readFully(InputStream in, byte[] b, int off, int n) throws IOException {
            while (n > 0) {
                final int r = in.read(b, off, n);
                if (r < 0) {
                    throw new EOFException();
                }
                off += r;
                n -= r;
            }
        }

        /** The bitrate of the shortest frame of the format that holds the Xing tag. */
        private static int xingBitrate(Frame f) {
            for (int i = 1; i < 15; i++) {
                if (Frame.length(f.version, i, f.sampleRate) >= 4 + f.sideInfo() + XING_BYTES) {
                    return i;
                }
            }
            throw new IllegalStateException("no frame for the Xing tag");
        }

        private void writeXing(RandomAccessFile raf) throws IOException {
            final long length = raf.length();
            final ByteBuffer b = ByteBuffer.allocate(xing); // big-endian, as MP3 headers are
            b.putInt(0xFFE00000 | (format.version << 19) | (1 << 17) | (1 << 16) | (xingBitrate << 12)
                    | (format.rateIndex << 10) | (format.mode << 6));
            b.position(4 + format.sideInfo());
            b.put(new byte[]{'X', 'i', 'n', 'g'});
            b.putInt(1 | 2 | 4); // frames, bytes, table
            b.putInt(frames);
            b.putInt((int) length);
            // the table is of the sound, after the Xing frame, as LAME and the players have it
            final long sound = Math.max(1, length - xing);
            for (int i = 0; i < 100; i++) {
                final long frame = (long) frames * i / 100;
                final long at = marks[(int) (frame / MARK)] - xing;
                b.put((byte) Math.min(255, at * 256 / sound));
            }
            raf.seek(0);
            raf.write(b.array());
        }
    }
}
