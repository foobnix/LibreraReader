package com.foobnix.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** A voice that takes its time and a speaker that plays in real time, some tenths of a second a sentence. */
public class SpeechAheadTest {

    private static final int RATE = 8000;
    private static final int SENTENCE_MS = 300;

    private File dir;
    private SpeechAhead ahead;
    private SlowVoice voice;
    private Speaker speaker;
    private final List<String> events = Collections.synchronizedList(new ArrayList<String>());

    private final class SlowVoice implements SpeechAhead.Voice {
        final ExecutorService engine = Executors.newSingleThreadExecutor();
        final List<String> made = Collections.synchronizedList(new ArrayList<String>());
        final List<String> aloud = Collections.synchronizedList(new ArrayList<String>());
        volatile int workMs = 150;
        volatile String broken = "?";
        volatile Future<?> work;

        @Override public boolean toFile(final String text, final File file, final String id) {
            if (text.contains("refused")) {
                return false;
            }
            work = engine.submit(() -> {
                try {
                    Thread.sleep(workMs);
                    if (text.contains(broken)) {
                        ahead.failed(id);
                        return;
                    }
                    wav(file, text.contains("silent") ? 0 : SENTENCE_MS);
                    made.add(text);
                    ahead.made(id);
                } catch (InterruptedException e) {
                    ahead.failed(id);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
            return true;
        }

        @Override public boolean aloud(final String text, final String id) {
            aloud.add(text);
            engine.submit(() -> ahead.made(id));
            return true;
        }

        @Override public void stop() {
            final Future<?> now = work;
            if (now != null) {
                now.cancel(true);
            }
        }
    }

    /** Takes what fits in a tenth of a second; what is heard, and the silences forced on it, are counted. */
    private static final class Speaker implements SpeechAhead.Sound {
        private long until;
        long gaps;
        long longest;
        long heardMs;
        boolean cut;
        int opened;

        @Override public void open(final int rate, final int channels, final int bits, final boolean isFloat) {
            assertEquals(RATE, rate);
            opened++;
        }

        @Override public synchronized int write(final byte[] data, final int offset, final int length) {
            final long ms = length * 1000L / 2 / RATE;
            long now = System.nanoTime() / 1_000_000;
            if (until != 0 && now > until) {
                gaps += now - until;
                longest = Math.max(longest, now - until);
            }
            until = Math.max(until, now) + ms;
            heardMs += ms;
            while (!cut && until - now > 100) {
                try {
                    wait(until - now - 100);
                } catch (InterruptedException e) {
                    return 0;
                }
                now = System.nanoTime() / 1_000_000;
            }
            return cut ? 0 : length;
        }

        @Override public synchronized void cut() {
            cut = true;
            notifyAll();
        }

        @Override public synchronized void restart() {
            cut = false;
            until = 0;
        }

        @Override public void drain() {
        }

        @Override public void release() {
        }
    }

    private static void wav(final File file, final int ms) throws IOException {
        final int size = RATE * ms / 1000 * 2;
        try (DataOutputStream out = new DataOutputStream(new FileOutputStream(file))) {
            out.writeBytes("RIFF");
            out.writeInt(Integer.reverseBytes(size + 36));
            out.writeBytes("WAVEfmt ");
            out.writeInt(Integer.reverseBytes(16));
            out.writeShort(Short.reverseBytes((short) 1));
            out.writeShort(Short.reverseBytes((short) 1));
            out.writeInt(Integer.reverseBytes(RATE));
            out.writeInt(Integer.reverseBytes(RATE * 2));
            out.writeShort(Short.reverseBytes((short) 2));
            out.writeShort(Short.reverseBytes((short) 16));
            out.writeBytes("data");
            out.writeInt(Integer.reverseBytes(size));
            out.write(new byte[size]);
        }
    }

    @Before
    public void setUp() throws IOException {
        dir = Files.createTempDirectory("ahead").toFile();
        voice = new SlowVoice();
        speaker = new Speaker();
        ahead = new SpeechAhead(dir, voice, speaker);
    }

    @After
    public void tearDown() {
        ahead.stop();
        voice.engine.shutdownNow();
    }

    private final SpeechAhead.Listener listener = new SpeechAhead.Listener() {
        @Override public void onStart(final String id) {
            events.add("+" + id);
        }

        @Override public void onDone(final String id) {
            events.add("-" + id);
        }
    };

    private static List<SpeechAhead.Item> page(final String... texts) {
        final List<SpeechAhead.Item> items = new ArrayList<SpeechAhead.Item>();
        for (int i = 0; i < texts.length; i++) {
            items.add(SpeechAhead.Item.speech("" + i, texts[i]));
        }
        items.add(SpeechAhead.Item.silence("end", 0));
        return items;
    }

    private void waitFor(final String event) throws InterruptedException {
        final long until = System.currentTimeMillis() + 10_000;
        while (!events.contains(event)) {
            assertTrue("never came: " + event + " in " + events, System.currentTimeMillis() < until);
            Thread.sleep(2);
        }
    }

    @Test
    public void sentencesFollowEachOtherWithoutAGapOverAPageTurnToo() throws InterruptedException {
        ahead.play("v", page("a", "b", "c", "d"), listener);
        ahead.readAhead(Arrays.asList("e", "f"));
        waitFor("-end");
        assertEquals("[+0, -0, +1, -1, +2, -2, +3, -3, -end]", events.toString());
        events.clear();
        Thread.sleep(30); // the next page is fetched
        ahead.play("v", page("e", "f", "g"), listener);
        waitFor("-end");
        assertEquals("each made once", "[a, b, c, d, e, f, g]", voice.made.toString());
        assertEquals(7 * SENTENCE_MS, speaker.heardMs);
        assertTrue("longest gap " + speaker.longest + " ms", speaker.longest < 60);
        assertFalse(ahead.isBusy());
    }

    @Test
    public void stoppedAndResumedItGoesOnFromTheSameSentenceAtOnce() throws InterruptedException {
        ahead.play("v", page("a", "b", "c"), listener);
        waitFor("+1");
        Thread.sleep(50);
        ahead.stop();
        assertFalse(ahead.isBusy());
        final int before = events.size();
        Thread.sleep(400);
        assertEquals("nothing after it was stopped", before, events.size());
        final int made = voice.made.size();
        final long start = System.nanoTime();
        ahead.play("v", page("b", "c"), listener);
        events.clear();
        waitFor("+0");
        assertTrue("b was not made again", (System.nanoTime() - start) / 1_000_000 < 100);
        waitFor("-end");
        assertTrue(voice.made.size() <= made + 1);
    }

    @Test
    public void aJumpWaitsForNothingOfTheOldPage() throws InterruptedException {
        voice.workMs = 200;
        ahead.play("v", page("a", "b", "c", "d", "e"), listener);
        waitFor("+0");
        events.clear();
        ahead.play("v", page("x", "y"), listener);
        waitFor("-end");
        assertEquals("[+0, -0, +1, -1, -end]", events.toString());
        assertTrue(voice.made.containsAll(Arrays.asList("x", "y")));
        assertFalse(voice.made.contains("e"));
    }

    @Test
    public void whatCannotBeMadeIsSpokenTheOrdinaryWay() throws InterruptedException {
        voice.broken = "broken";
        ahead.play("v", page("a", "broken", "refused", "silent", "b"), listener);
        waitFor("-end");
        assertEquals("[broken, refused]", voice.aloud.toString());
        assertEquals("[+0, -0, +1, -1, +2, -2, +3, -3, +4, -4, -end]", events.toString());
    }

    @Test
    public void anotherVoiceMakesItsOwnAndFilesDoNotPileUp() throws InterruptedException {
        ahead.play("v", page("a", "b"), listener);
        waitFor("-end");
        events.clear();
        ahead.play("w", page("a", "b"), listener);
        waitFor("-end");
        assertEquals("[a, b, a, b]", voice.made.toString());
        assertTrue("files left " + dir.list().length, dir.list().length <= 4);
    }
}
