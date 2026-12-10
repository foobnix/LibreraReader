package com.foobnix.tts;

import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.sys.ImageExtractor;
import com.foobnix.sys.TempHolder;
import com.github.axet.lamejni.Lame;

import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.droids.foliate.codec.FoliateDocument;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Records the pages of a book, read by the voice, into an MP3 file per page, or a WAV file when
 * that is the format chosen ({@link AppState#ttsRecordWav}); or, all pages in one file
 * ({@link AppState#ttsRecordSingle}), into the book's one MP3 or WAV file, each page added to its
 * end ({@link TTSSingleFile}).
 *
 * The pages come from where TTS reading takes them, never from the reader's own pages on the
 * main thread: the WebView book (foliate) answers on the main thread and makes its callers wait,
 * so it is asked from this thread; a MuPDF or PDFium book is opened again, a copy of its own laid
 * out as the reader's, so the pages on screen are neither touched nor recycled. A page longer than
 * the engine takes at once is spoken in parts, joined into the one file.
 */
public final class TTSRecorder {

    private static final String TAG = "TTSRecorder";

    private static final ExecutorService executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "@T record"));

    /** The longest a part may take to synthesize before the engine is taken for stuck. */
    private static final long PART_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(5);

    private TTSRecorder() {
    }

    /** What a recording tells its window, on the recording's own thread. */
    public interface Listener {
        /** The engine and the book are being made ready. */
        void onPreparing();

        /** The 1-based page being recorded, of the pages first..last. */
        void onPage(int page, int first, int last);

        /** Ended: all done, or stopped; saved is the files written. */
        void onFinished(int saved, boolean stopped);

        void onFailed(String message);
    }

    /** The format the recordings are made in, as the window and the button name it: MP3 or WAV. */
    public static String formatName() {
        return AppState.get().ttsRecordWav ? "WAV" : "MP3";
    }

    /** The folder a book's recordings go to. */
    public static File folder(String bookName) {
        return new File(BookCSS.get().ttsSpeakPath, "TTS_" + bookName);
    }

    /** The recordings of a book already in its folder. */
    public static File[] recordings(String bookName) {
        final File[] files = folder(bookName).listFiles(f -> f.getName().endsWith(TTSEngine.MP3)
                || f.getName().endsWith(TTSEngine.WAV));
        return files == null ? new File[0] : files;
    }

    /** Records the 1-based pages from..to, while {@link TempHolder#isRecordTTS} stays set. */
    public static void record(final DocumentController controller, final Listener listener, final int from,
                              final int to) {
        final String path = controller.getCurrentBook().getPath();
        final String bookName = controller.getCurrentBook().getName();
        final String fail = controller.getString(R.string.msg_unexpected_error);
        final String noFolder = controller.getString(R.string.file_not_found);
        final String progress = controller.getString(R.string.record_progress);
        final boolean single = AppState.get().ttsRecordSingle;
        final String stoppedSaved = controller.getString(single ? R.string.record_single_stopped : R.string.record_stopped);
        final int width = AppSP.get().lastBookWidth > 0 ? AppSP.get().lastBookWidth : controller.getBookWidth();
        final int height = AppSP.get().lastBookHeight > 0 ? AppSP.get().lastBookHeight : controller.getBookHeight();
        final String extension = AppState.get().ttsRecordWav ? TTSEngine.WAV : TTSEngine.MP3;
        // reading aloud and recording share the one engine and its listener
        TTSEngine.get().stop();

        executor.execute(() -> {
            CodecDocument own = null;
            try {
                listener.onPreparing();
                final File folder = folder(bookName);
                folder.mkdirs();
                if (!folder.isDirectory()) {
                    listener.onFailed(noFolder + " " + folder.getPath());
                    return;
                }
                final TTSSingleFile one = single ? TTSSingleFile.of(folder, bookName, AppState.get().ttsRecordWav) : null;
                final TextToSpeech tts = engine();
                if (tts == null) {
                    listener.onFailed(fail);
                    return;
                }
                CodecDocument dc = FoliateDocument.current();
                if (dc == null) {
                    own = TempHolder.get().loadingCancelled.ignoredWhile(() -> {
                        final CodecDocument copy = ImageExtractor.singleCodecContext(path, "");
                        if (copy != null) {
                            copy.getPageCount(width, height, BookCSS.get().fontSizeSp);
                        }
                        return copy;
                    });
                    dc = own;
                }
                if (dc == null) {
                    listener.onFailed(fail);
                    return;
                }
                final int last = Math.min(to, dc.getPageCount());
                final DecimalFormat df = new DecimalFormat("0000");
                int saved = 0;
                for (int page = from - 1; page < last && TempHolder.isRecordTTS; page++) {
                    listener.onPage(page + 1, from, last);
                    final String text = pageText(dc, page);
                    if (TxtUtils.isEmpty(text)) {
                        continue;
                    }
                    final String name = "page-" + df.format(page + 1);
                    try {
                        if (recordPage(tts, text, folder, name, new File(folder, name + extension), one)) {
                            saved++;
                        }
                    } catch (IOException e) {
                        // a page with a gap is not a recording; the engine is stopped here, not skipped past
                        LOG.e(e);
                        listener.onFailed(fail + "\n" + String.format(progress, page + 1, last) + "\n"
                                + String.format(stoppedSaved, saved));
                        return;
                    }
                }
                listener.onFinished(saved, !TempHolder.isRecordTTS);
            } catch (Throwable e) {
                LOG.e(e);
                listener.onFailed(fail);
            } finally {
                if (own != null) {
                    own.recycle();
                }
                TempHolder.isRecordTTS = false;
            }
        });
    }

    /** The engine, once it is ready to speak; null when it does not get there. */
    private static TextToSpeech engine() throws InterruptedException {
        final TTSEngine engine = TTSEngine.get();
        final CountDownLatch ready = new CountDownLatch(1);
        final TextToSpeech tts = engine.getTTS(status -> ready.countDown());
        if (tts == null) {
            return null;
        }
        for (int i = 0; i < 100 && !engine.isInitialized(); i++) {
            ready.await(100, TimeUnit.MILLISECONDS);
        }
        if (!engine.isInitialized()) {
            return null;
        }
        tts.setPitch(AppState.get().ttsPitch);
        tts.setSpeechRate(AppState.get().ttsSpeed);
        return tts;
    }

    private static String pageText(CodecDocument dc, int number) {
        final CodecPage page = dc.getPage(number);
        if (page == null) {
            return null;
        }
        try {
            String html = page.getPageHTML();
            if (html == null) {
                return null;
            }
            html = TxtUtils.replaceHTMLforTTS(html);
            html = html.replace(TxtUtils.TTS_PAUSE, " ");
            html = html.replace(TxtUtils.NON_BREAKE_SPACE, " ");
            return html.trim();
        } finally {
            // the WebView book's pages are the reader's own
            if (!(dc instanceof FoliateDocument)) {
                page.recycle();
            }
        }
    }

    /** The engine did not speak a part of a page, while the recording was still on. */
    static final class PartFailed extends IOException {
        PartFailed(String message) {
            super(message);
        }
    }

    /**
     * Speaks a page part by part into WAV files, then joins them into the page's file, out: an MP3
     * file, or a WAV file when out is named so. The page's file is replaced only when every part was
     * spoken: false when stopped, {@link PartFailed} when the engine failed a part; either way an
     * earlier recording of the page stays as it was. A page has one recording: the page's file in
     * the other format, from an earlier recording, goes once this one is saved.
     */
    static boolean recordPage(TextToSpeech tts, String text, File folder, String name, File out)
            throws Exception {
        return recordPage(tts, text, folder, name, out, null);
    }

    /** As {@link #recordPage(TextToSpeech, String, File, String, File)}; or, single not null, the page is added to its end instead. */
    static boolean recordPage(TextToSpeech tts, String text, File folder, String name, File out, TTSSingleFile single)
            throws Exception {
        final List<String> parts = split(text, Math.max(500, TextToSpeech.getMaxSpeechInputLength() - 100));
        final List<File> wavs = new ArrayList<File>();
        final File tmp = new File(folder, name + ".tmp");
        try {
            for (int i = 0; i < parts.size() && TempHolder.isRecordTTS; i++) {
                final File wav = new File(folder, name + "-" + i + ".part" + TTSEngine.WAV);
                if (!synthesize(tts, parts.get(i), wav)) {
                    wav.delete();
                    if (!TempHolder.isRecordTTS) {
                        return false;
                    }
                    throw new PartFailed(name + " part " + (i + 1) + " of " + parts.size());
                }
                if (wav.length() > 44) {
                    wavs.add(wav);
                } else {
                    // done, with nothing to say: a part of only marks
                    wav.delete();
                }
            }
            if (wavs.isEmpty() || !TempHolder.isRecordTTS) {
                return false;
            }
            if (single != null) {
                single.append(wavs, tmp);
                LOG.d(TAG, "page added", name, single.file.getName(), single.file.length());
                return true;
            }
            final File wavOut = sibling(out, TTSEngine.WAV);
            final File mp3Out = sibling(out, TTSEngine.MP3);
            final File done;
            if (out.equals(wavOut)) {
                toWav(wavs, tmp);
                done = wavOut;
            } else {
                done = toMp3(wavs, tmp) ? mp3Out : wavOut;
            }
            if (!tmp.renameTo(done)) {
                done.delete();
                if (!tmp.renameTo(done)) {
                    throw new IOException("cannot rename to " + done.getName());
                }
            }
            // the other format of the page, from an earlier recording, is not this recording
            (done.equals(wavOut) ? mp3Out : wavOut).delete();
            LOG.d(TAG, "page", done.getName(), done.length());
            return true;
        } finally {
            tmp.delete();
            for (File wav : wavs) {
                wav.delete();
            }
        }
    }

    /** The page's file with the given extension in place of its own. */
    private static File sibling(File file, String extension) {
        final String name = file.getName();
        final int dot = name.lastIndexOf('.');
        return new File(file.getParentFile(), (dot > 0 ? name.substring(0, dot) : name) + extension);
    }

    /** One part into a WAV file; false when the engine fails, refuses, times out or is stopped. */
    private static boolean synthesize(final TextToSpeech tts, String text, File wav) throws InterruptedException {
        final String id = "record-" + wav.getName();
        final CountDownLatch done = new CountDownLatch(1);
        final boolean[] ok = new boolean[1];
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) {
            }

            @Override public void onDone(String utteranceId) {
                if (id.equals(utteranceId)) {
                    ok[0] = true;
                    done.countDown();
                }
            }

            @Override public void onError(String utteranceId) {
                if (id.equals(utteranceId)) {
                    done.countDown();
                }
            }

            @Override public void onStop(String utteranceId, boolean interrupted) {
                if (id.equals(utteranceId)) {
                    done.countDown();
                }
            }
        });
        wav.delete();
        if (tts.synthesizeToFile(text, new Bundle(), wav, id) != TextToSpeech.SUCCESS) {
            LOG.d(TAG, "synthesizeToFile refused", wav.getName());
            return false;
        }
        final long until = System.currentTimeMillis() + PART_TIMEOUT_MS;
        while (!done.await(300, TimeUnit.MILLISECONDS)) {
            if (!TempHolder.isRecordTTS || System.currentTimeMillis() > until) {
                tts.stop();
                return false;
            }
        }
        return ok[0];
    }

    /** Text cut into parts no longer than max, at the end of a sentence where one is near. */
    static List<String> split(String text, int max) {
        final List<String> parts = new ArrayList<String>();
        String rest = text.trim();
        while (rest.length() > max) {
            int cut = -1;
            for (int i = max; i > max / 2; i--) {
                final char c = rest.charAt(i - 1);
                if (c == '.' || c == '!' || c == '?' || c == '…' || c == '\n') {
                    cut = i;
                    break;
                }
            }
            if (cut < 0) {
                cut = rest.lastIndexOf(' ', max);
            }
            if (cut <= 0) {
                cut = max;
            }
            parts.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (rest.length() > 0) {
            parts.add(rest);
        }
        return parts;
    }

    // ---------------------------------------------------------------- WAV and MP3

    /** Where the samples of a WAV file are and what they are. */
    static final class WavInfo {
        /** 1 is PCM, 3 floating point. */
        int format = 1;
        int channels = 1;
        int sampleRate = 22050;
        int bits = 16;
        long dataStart = -1;
        long dataLength;
    }

    /** Reads the chunks of a WAV file; an engine may leave the data size unset, then it runs to the end. */
    static WavInfo readWav(File file) throws IOException {
        final WavInfo info = new WavInfo();
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            final byte[] head = new byte[12];
            in.readFully(head);
            if (!"RIFF".equals(new String(head, 0, 4, "US-ASCII")) || !"WAVE".equals(new String(head, 8, 4, "US-ASCII"))) {
                throw new IOException("not a WAV file " + file.getName());
            }
            final byte[] chunk = new byte[8];
            while (in.getFilePointer() + 8 <= in.length()) {
                in.readFully(chunk);
                final String id = new String(chunk, 0, 4, "US-ASCII");
                final long size = ByteBuffer.wrap(chunk, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt() & 0xFFFFFFFFL;
                final long start = in.getFilePointer();
                if ("fmt ".equals(id)) {
                    final byte[] fmt = new byte[16];
                    in.readFully(fmt);
                    final ByteBuffer b = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN);
                    info.format = b.getShort();
                    info.channels = b.getShort();
                    info.sampleRate = b.getInt();
                    b.getInt();
                    b.getShort();
                    info.bits = b.getShort();
                } else if ("data".equals(id)) {
                    info.dataStart = start;
                    final long rest = in.length() - start;
                    info.dataLength = size == 0 || size > rest ? rest : size;
                    break;
                }
                in.seek(start + size + (size & 1));
            }
        }
        if (info.dataStart < 0) {
            throw new IOException("no data in " + file.getName());
        }
        return info;
    }

    /** Joins the parts into out: MP3, true; or WAV, false, when the samples are not 16-bit. */
    private static boolean toMp3(List<File> wavs, File out) throws IOException {
        final WavInfo first = readWav(wavs.get(0));
        if (first.bits != 16 || first.format != 1) {
            // the encoder takes 16-bit PCM samples only
            toWav(wavs, out);
            return false;
        }
        encodeMp3(wavs, first.channels, first.sampleRate, out);
        return true;
    }

    /** The 16-bit parts into one MP3 file of the channels and rate given, a part at another rate resampled. */
    static void encodeMp3(List<File> wavs, int channels, int rate, File out) throws IOException {
        final Lame lame = new Lame();
        lame.open(channels, rate, 128, 4);
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
            TTSSingleFile.readPcm16(wavs, channels, rate, (samples, n) -> {
                if (n > 0) {
                    os.write(lame.encode(samples, 0, n));
                }
            });
            // what the encoder still holds, else the last of the page is cut off
            os.write(lame.encode(new short[0], 0, 0));
        } finally {
            lame.close();
        }
    }

    /** Joins the parts into one WAV file, with the sizes in its header those of the samples in it. */
    static void toWav(List<File> wavs, File out) throws IOException {
        final WavInfo first = readWav(wavs.get(0));
        final int block = Math.max(1, first.channels * first.bits / 8);
        long total = 0;
        for (File file : wavs) {
            total += wholeSamples(readWav(file), block);
        }
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(out))) {
            os.write(wavHeader(first, total));
            copySamples(wavs, first, os);
            if ((total & 1) == 1) {
                os.write(0); // a chunk ends on an even byte
            }
        }
    }

    /** The samples of the parts, as they are, into os; a part in another format than like's is an IOException. */
    static void copySamples(List<File> wavs, WavInfo like, OutputStream os) throws IOException {
        final int block = Math.max(1, like.channels * like.bits / 8);
        final byte[] buffer = new byte[32768];
        for (File file : wavs) {
            final WavInfo wav = readWav(file);
            if (wav.format != like.format || wav.bits != like.bits || wav.channels != like.channels
                    || wav.sampleRate != like.sampleRate) {
                throw new IOException("cannot join a part of another format " + file.getName());
            }
            try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
                skip(in, wav.dataStart);
                // a part cut short mid-sample would shift the samples of the parts after it
                long left = wholeSamples(wav, block);
                int n;
                while (left > 0 && (n = in.read(buffer, 0, (int) Math.min(buffer.length, left))) > 0) {
                    os.write(buffer, 0, n);
                    left -= n;
                }
            }
        }
    }

    private static long wholeSamples(WavInfo wav, int block) {
        return wav.dataLength - wav.dataLength % block;
    }

    static byte[] wavHeader(WavInfo info, long dataLength) {
        final ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        final int blockAlign = info.channels * info.bits / 8;
        b.put(new byte[]{'R', 'I', 'F', 'F'});
        b.putInt((int) (36 + dataLength + (dataLength & 1)));
        b.put(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
        b.putInt(16);
        b.putShort((short) info.format);
        b.putShort((short) info.channels);
        b.putInt(info.sampleRate);
        b.putInt(info.sampleRate * blockAlign);
        b.putShort((short) blockAlign);
        b.putShort((short) info.bits);
        b.put(new byte[]{'d', 'a', 't', 'a'});
        b.putInt((int) dataLength);
        return b.array();
    }

    static void skip(InputStream in, long count) throws IOException {
        long left = count;
        while (left > 0) {
            final long n = in.skip(left);
            if (n <= 0) {
                if (in.read() < 0) {
                    throw new IOException("short WAV file");
                }
                left--;
            } else {
                left -= n;
            }
        }
    }
}
