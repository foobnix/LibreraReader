package com.foobnix.tts;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import com.foobnix.android.utils.LOG;
import com.foobnix.sys.TempHolder;

import org.junit.Test;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.List;

public class TTSRecorderTest {

    @Test public void splitsLongTextAtSentencesWithinLimit() {
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < 400; i++) {
            text.append("Sentence number ").append(i).append(" is here. ");
        }
        final List<String> parts = TTSRecorder.split(text.toString(), 3900);
        assertTrue(parts.size() > 1);
        final StringBuilder joined = new StringBuilder();
        for (String part : parts) {
            assertTrue(part.length() <= 3900);
            assertTrue(part, part.endsWith("."));
            joined.append(part).append(' ');
        }
        assertEquals(text.toString().trim(), joined.toString().trim());
    }

    @Test public void splitsTextWithoutSpacesHard() {
        final String text = new String(new char[9000]).replace('\0', 'a');
        final List<String> parts = TTSRecorder.split(text, 4000);
        assertEquals(3, parts.size());
        assertEquals(4000, parts.get(0).length());
    }

    @Test public void shortTextIsOnePart() {
        assertEquals(1, TTSRecorder.split("Hello world.", 4000).size());
    }

    @Test public void readsWavWithExtraChunkAndUnsetDataSize() throws Exception {
        final TTSRecorder.WavInfo info = new TTSRecorder.WavInfo();
        info.channels = 1;
        info.sampleRate = 24000;
        info.bits = 16;
        final byte[] header = TTSRecorder.wavHeader(info, 0); // the size an engine may leave unset
        final File file = File.createTempFile("tts", ".wav");
        try (FileOutputStream out = new FileOutputStream(file)) {
            // RIFF, WAVE, fmt chunk, then a LIST chunk before the data
            out.write(header, 0, 36);
            out.write(new byte[]{'L', 'I', 'S', 'T', 3, 0, 0, 0, 1, 2, 3, 0});
            out.write(header, 36, 8);
            out.write(new byte[1000]);
        }
        final TTSRecorder.WavInfo read = TTSRecorder.readWav(file);
        assertEquals(24000, read.sampleRate);
        assertEquals(1, read.channels);
        assertEquals(16, read.bits);
        assertEquals(36 + 12 + 8, read.dataStart);
        assertEquals(1000, read.dataLength);
        Files.delete(file.toPath());
    }

    // ---------------------------------------------------------------- a page in parts, issue 1706

    /** Three sentences of 400 characters each: three parts at the recorder's 500-character floor. */
    private static String threePartPage() {
        final StringBuilder text = new StringBuilder();
        for (char c = 'A'; c <= 'C'; c++) {
            text.append(new String(new char[398]).replace('\0', c)).append(". ");
        }
        return text.toString().trim();
    }

    /**
     * A fake engine: each part is written as an 8-bit WAV whose samples are the part's first
     * letter (8-bit, so the page is joined as WAV, without the native MP3 encoder); the part
     * starting with failLetter is answered with an error instead, the one starting with
     * silentLetter with done and a WAV of no samples.
     */
    private static TextToSpeech engine(final char failLetter) {
        return engine(failLetter, '\0');
    }

    private static TextToSpeech engine(final char failLetter, final char silentLetter) {
        final TextToSpeech tts = mock(TextToSpeech.class);
        final UtteranceProgressListener[] listener = new UtteranceProgressListener[1];
        doAnswer(inv -> {
            listener[0] = inv.getArgument(0);
            return TextToSpeech.SUCCESS;
        }).when(tts).setOnUtteranceProgressListener(any());
        when(tts.synthesizeToFile(any(CharSequence.class), any(Bundle.class), any(File.class), anyString())).thenAnswer(inv -> {
            final char letter = inv.getArgument(0, CharSequence.class).charAt(0);
            final File file = inv.getArgument(2);
            final String id = inv.getArgument(3);
            if (letter == failLetter) {
                listener[0].onError(id);
                return TextToSpeech.SUCCESS;
            }
            final byte[] samples = new byte[letter == silentLetter ? 0 : 100];
            java.util.Arrays.fill(samples, (byte) letter);
            writeWav8(file, samples);
            listener[0].onDone(id);
            return TextToSpeech.SUCCESS;
        });
        return tts;
    }

    private static void writeWav8(File file, byte[] samples) throws Exception {
        final TTSRecorder.WavInfo info = new TTSRecorder.WavInfo();
        info.bits = 8;
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(TTSRecorder.wavHeader(info, samples.length));
            out.write(samples);
        }
    }

    /** The letters of the parts in a joined page, in order. */
    private static String parts(File wav) throws Exception {
        final TTSRecorder.WavInfo info = TTSRecorder.readWav(wav);
        final byte[] all = Files.readAllBytes(wav.toPath());
        final StringBuilder letters = new StringBuilder();
        for (long i = info.dataStart; i < info.dataStart + info.dataLength; i += 100) {
            letters.append((char) all[(int) i]);
        }
        return letters.toString();
    }

    @Test public void failedPartKeepsTheEarlierRecordingAndIsReported() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        final File mp3 = new File(folder, "page-0001" + TTSEngine.MP3);
        final File wav = new File(folder, "page-0001" + TTSEngine.WAV);
        assertEquals(3, TTSRecorder.split(threePartPage(), 500).size());
        TempHolder.isRecordTTS = true;
        // the real LOG loads AppsConfig, which loads the native libraries
        try (MockedStatic<LOG> log = mockStatic(LOG.class)) {
            assertTrue(TTSRecorder.recordPage(engine('\0'), threePartPage(), folder, "page-0001", mp3));
            assertEquals("ABC", parts(wav));
            final byte[] complete = Files.readAllBytes(wav.toPath());

            try {
                TTSRecorder.recordPage(engine('B'), threePartPage(), folder, "page-0001", mp3);
                fail("a page with a failed part was reported as recorded, now holding parts " + parts(wav));
            } catch (TTSRecorder.PartFailed expected) {
            }
            assertArrayEquals("the complete recording was replaced", complete, Files.readAllBytes(wav.toPath()));
            final String[] left = folder.list();
            assertEquals(java.util.Arrays.toString(left), 1, left.length);
        } finally {
            TempHolder.isRecordTTS = false;
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }

    @Test public void stoppedPageKeepsTheEarlierRecording() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        final File mp3 = new File(folder, "page-0001" + TTSEngine.MP3);
        final File wav = new File(folder, "page-0001" + TTSEngine.WAV);
        TempHolder.isRecordTTS = true;
        // the real LOG loads AppsConfig, which loads the native libraries
        try (MockedStatic<LOG> log = mockStatic(LOG.class)) {
            assertTrue(TTSRecorder.recordPage(engine('\0'), threePartPage(), folder, "page-0001", mp3));
            final byte[] complete = Files.readAllBytes(wav.toPath());
            TempHolder.isRecordTTS = false;
            assertFalse(TTSRecorder.recordPage(engine('\0'), threePartPage(), folder, "page-0001", mp3));
            assertArrayEquals(complete, Files.readAllBytes(wav.toPath()));
        } finally {
            TempHolder.isRecordTTS = false;
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }

    @Test public void partWithNothingToSayIsLeftOut() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        final File mp3 = new File(folder, "page-0001" + TTSEngine.MP3);
        final File wav = new File(folder, "page-0001" + TTSEngine.WAV);
        TempHolder.isRecordTTS = true;
        try (MockedStatic<LOG> log = mockStatic(LOG.class)) {
            assertTrue(TTSRecorder.recordPage(engine('\0', 'B'), threePartPage(), folder, "page-0001", mp3));
            assertEquals("AC", parts(wav));
            assertEquals(1, folder.list().length);
        } finally {
            TempHolder.isRecordTTS = false;
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }

    @Test public void wavChosenJoinsPartsIntoOneWavWithItsSizesAndReplacesTheMp3() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        final File mp3 = new File(folder, "page-0001" + TTSEngine.MP3);
        final File wav = new File(folder, "page-0001" + TTSEngine.WAV);
        TempHolder.isRecordTTS = true;
        try (MockedStatic<LOG> log = mockStatic(LOG.class)) {
            Files.write(mp3.toPath(), new byte[]{1, 2, 3}); // an earlier recording of the page
            assertTrue(TTSRecorder.recordPage(engine('\0'), threePartPage(), folder, "page-0001", wav));
            assertEquals("ABC", parts(wav));
            final byte[] all = Files.readAllBytes(wav.toPath());
            final java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(all).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            assertEquals(all.length - 8, b.getInt(4));
            assertEquals(300, b.getInt(40));
            assertEquals(44 + 300, all.length);
            assertFalse("the MP3 of the page is not this recording", mp3.exists());
            assertEquals(java.util.Arrays.toString(folder.list()), 1, folder.list().length);
        } finally {
            TempHolder.isRecordTTS = false;
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }

    // ---------------------------------------------------------------- all pages in one file

    @Test public void singleWavAddsEachPageToTheEndWithItsSizes() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        TempHolder.isRecordTTS = true;
        try (MockedStatic<LOG> log = mockStatic(LOG.class)) {
            final TTSSingleFile one = TTSSingleFile.of(folder, "book.pdf", true);
            assertEquals("book.wav", one.file.getName());
            final File page = new File(folder, "page-0001" + TTSEngine.WAV);
            assertTrue(TTSRecorder.recordPage(engine('\0'), threePartPage(), folder, "page-0001", page, one));
            assertTrue(TTSRecorder.recordPage(engine('\0'), threePartPage(), folder, "page-0002", page, one));
            // a new recording, another day: still the end of the same file
            final TTSSingleFile again = TTSSingleFile.of(folder, "book.pdf", true);
            assertTrue(TTSRecorder.recordPage(engine('\0'), threePartPage(), folder, "page-0003", page, again));
            assertEquals("ABCABCABC", parts(one.file));
            final byte[] all = Files.readAllBytes(one.file.toPath());
            final java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(all).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            assertEquals(all.length - 8, b.getInt(4));
            assertEquals(900, b.getInt(40));
            // a failed page is not added
            try {
                TTSRecorder.recordPage(engine('B'), threePartPage(), folder, "page-0004", page, again);
                fail();
            } catch (TTSRecorder.PartFailed expected) {
            }
            assertArrayEquals(all, Files.readAllBytes(one.file.toPath()));
            assertEquals(java.util.Arrays.toString(folder.list()), 1, folder.list().length);
        } finally {
            TempHolder.isRecordTTS = false;
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }

    private static File wav16(File folder, String name, int rate, int samples) throws Exception {
        final TTSRecorder.WavInfo info = new TTSRecorder.WavInfo();
        info.sampleRate = rate;
        final File file = new File(folder, name);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(TTSRecorder.wavHeader(info, samples * 2L));
            final java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(samples * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < samples; i++) {
                b.putShort((short) (i * 10));
            }
            out.write(b.array());
        }
        return file;
    }

    @Test public void singleWavResamplesAPageOfAnotherVoice() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        try {
            final TTSSingleFile one = TTSSingleFile.of(folder, "book", true);
            final File tmp = new File(folder, "tmp");
            one.append(java.util.Collections.singletonList(wav16(folder, "a.wav", 24000, 2400)), tmp);
            one.append(java.util.Collections.singletonList(wav16(folder, "b.wav", 12000, 1200)), tmp);
            final TTSRecorder.WavInfo info = TTSRecorder.readWav(one.file);
            assertEquals(24000, info.sampleRate);
            assertEquals(16, info.bits);
            // 0.1 s and 0.1 s
            assertEquals(4800 * 2, info.dataLength, 4);
            final java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(Files.readAllBytes(one.file.toPath())).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            // the second page, twice as many samples, a straight line between its own
            assertEquals(0, b.getShort(44 + 4800));
            assertEquals(5, b.getShort(44 + 4800 + 2));
            assertEquals(10, b.getShort(44 + 4800 + 4));
        } finally {
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }

    /** MPEG-2 Layer III, 64 kbps, mono, 192 bytes; rateIndex 1 is 24 kHz, 2 is 16 kHz. */
    private static byte[] frames(int count, int rateIndex, boolean tagFirst) {
        final int length = 72000 * 64 / (rateIndex == 1 ? 24000 : 16000);
        final java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(length * (count + (tagFirst ? 1 : 0)));
        for (int i = 0; i < count + (tagFirst ? 1 : 0); i++) {
            final int start = b.position();
            b.putInt(0xFFE00000 | 2 << 19 | 1 << 17 | 1 << 16 | 8 << 12 | rateIndex << 10 | 3 << 6);
            while (b.position() < start + length) {
                b.put((byte) (i == 0 && tagFirst ? 0 : 0x55));
            }
        }
        return b.array();
    }

    private static int xingFrames(File mp3) throws Exception {
        final byte[] all = Files.readAllBytes(mp3.toPath());
        final TTSSingleFile.Frame f = TTSSingleFile.Frame.parse(all, 0, all.length);
        final java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(all);
        final int at = 4 + f.sideInfo();
        assertEquals("Xing", new String(all, at, 4, "US-ASCII"));
        assertEquals(7, b.getInt(at + 4));
        assertEquals(all.length, b.getInt(at + 12));
        return b.getInt(at + 8);
    }

    @Test public void singleMp3AddsFramesWithoutLameTagsAndKeepsTheXingFrameTrue() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        try {
            final TTSSingleFile.Mp3 one = (TTSSingleFile.Mp3) TTSSingleFile.of(folder, "book.epub", false);
            assertEquals("book.mp3", one.file.getName());
            one.appendMp3(frames(10, 1, true));
            assertEquals(10, xingFrames(one.file));
            final int xing = (int) one.file.length() - 10 * 192;
            one.appendMp3(frames(5, 1, true));
            assertEquals(15, xingFrames(one.file));
            assertEquals(xing + 15 * 192, one.file.length());

            // another sample rate cannot go in, and leaves the file as it was
            final byte[] before = Files.readAllBytes(one.file.toPath());
            try {
                one.appendMp3(frames(3, 2, true));
                fail();
            } catch (java.io.IOException expected) {
            }
            assertArrayEquals(before, Files.readAllBytes(one.file.toPath()));

            // a recording that did not end left half a frame: the next one reads the file and goes on
            try (FileOutputStream out = new FileOutputStream(one.file, true)) {
                out.write(frames(1, 1, false), 0, 100);
            }
            final TTSSingleFile.Mp3 again = (TTSSingleFile.Mp3) TTSSingleFile.of(folder, "book.epub", false);
            again.appendMp3(frames(4, 1, true));
            assertEquals(19, xingFrames(again.file));
            assertEquals(xing + 19 * 192, again.file.length());
            final byte[] all = Files.readAllBytes(again.file.toPath());
            // the table: a tenth of the time is a tenth of the frames in
            final int toc = 4 + 9 + 16;
            assertEquals(0, all[toc] & 0xFF);
            assertEquals((19 * 50 / 100 / 8 * 8 * 192) * 256L / (all.length - xing), all[toc + 50] & 0xFF);
        } finally {
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }

    @Test public void singleMp3WillNotAddToAFileOfAnotherKind() throws Exception {
        final File folder = Files.createTempDirectory("tts-record").toFile();
        try {
            final TTSSingleFile.Mp3 one = (TTSSingleFile.Mp3) TTSSingleFile.of(folder, "book", false);
            final byte[] other = new byte[5000];
            other[0] = 'I';
            other[1] = 'D';
            other[2] = '3';
            Files.write(one.file.toPath(), other);
            try {
                one.appendMp3(frames(2, 1, true));
                fail();
            } catch (java.io.IOException expected) {
            }
            assertArrayEquals(other, Files.readAllBytes(one.file.toPath()));
        } finally {
            for (File f : folder.listFiles()) {
                f.delete();
            }
            folder.delete();
        }
    }
}
