package com.foobnix.tts;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reads sentences aloud with the next ones made while the current one plays.
 *
 * Handing the engine a whole page at once does not do that. Android lets an engine be half a second
 * ahead of what is heard and holds it there, so it begins a sentence only as the one before it ends:
 * a neural voice that takes two seconds over a sentence leaves a second and a half of silence. Into
 * a file it may work as fast as it can. So the sentences are made as files, several ahead, and
 * played here one after another. A sentence that cannot be made a file is spoken the ordinary way.
 *
 * It helps a voice faster than speech. One slower than that falls behind whatever is done.
 *
 * No Android in here, so it is tested on the JVM; see TTSEngine for the voice and the sound.
 */
final class SpeechAhead {

    /** One thing to do, reported by its id: a text to speak, or a silence where text is null. */
    static final class Item {
        final String id;
        final String text;
        final long silence;
        /** Everything before it has to be heard, not only handed over, when it is reported. */
        final boolean heard;

        private Item(final String id, final String text, final long silence, final boolean heard) {
            this.id = id;
            this.text = text;
            this.silence = silence;
            this.heard = heard;
        }

        static Item speech(final String id, final String text) {
            return new Item(id, text, 0, false);
        }

        static Item silence(final String id, final long ms) {
            return new Item(id, null, ms, false);
        }

        static Item stop(final String id) {
            return new Item(id, null, 0, true);
        }
    }

    interface Voice {
        /** @return false when refused; otherwise the id comes back in made or failed */
        boolean toFile(String text, File file, String id);

        /** The ordinary way; the id comes back too. */
        boolean aloud(String text, String id);

        void stop();
    }

    interface Sound {
        /** Ready for sound of this kind, what was written of another heard first. */
        void open(int rate, int channels, int bits, boolean isFloat);

        /** Waits for room. @return how much was taken, less than asked when cut off, below 0 for an error */
        int write(byte[] data, int offset, int length);

        /** Silent at once; called from any thread. */
        void cut();

        /** Drops what was cut off and goes on. */
        void restart();

        /** Returns when all that was written has been heard. */
        void drain();

        void release();
    }

    interface Listener {
        void onStart(String id);

        void onDone(String id);
    }

    private static final int WAITING = 0;
    private static final int READY = 1;
    private static final int FAILED = 2;

    private static final class Clip {
        final File file;
        int state = WAITING;

        Clip(final File file) {
            this.file = file;
        }
    }

    /** How many sentences are kept ready. */
    static final int AHEAD = 8;

    /** An engine that has not answered for this long is not going to. */
    private static final long NO_ANSWER_MS = 90_000;
    private static final long IDLE_MS = 5_000;
    private static final int HEARD_KEPT = 2;

    private final Object lock = new Object();
    private final File dir;
    private final Voice voice;
    private final Sound sound;

    private Thread player;
    private Listener listener;
    private List<Item> items = Collections.emptyList();
    private int at;
    /** Read without the lock: it is asked all the time on the main thread. */
    private volatile boolean busy;
    /** Goes up whenever what is played is no longer what was asked for. */
    private volatile int run;
    private boolean wasCut;

    private String voiceKey = "";
    private List<String> nextPage = Collections.emptyList();
    private final Map<String, Clip> clips = new HashMap<String, Clip>();
    private final List<String> heard = new ArrayList<String>();

    /** The one sentence the engine is working on: one at a time, so a jump waits for no queue. */
    private Clip asked;
    private String askedId;
    private String aloudId;
    private long count;

    SpeechAhead(final File dir, final Voice voice, final Sound sound) {
        this.dir = dir;
        this.voice = voice;
        this.sound = sound;
    }

    /** @param voiceKey what the sound of a text depends on besides it: engine, voice, speed, pitch */
    void play(final String voiceKey, final List<Item> list, final Listener listener) {
        synchronized (lock) {
            run++;
            if (busy) {
                sound.cut();
                wasCut = true;
            }
            this.voiceKey = voiceKey;
            this.listener = listener;
            items = new ArrayList<Item>(list);
            at = 0;
            busy = true;
            nextPage = Collections.emptyList();
            if (asked != null && !wanted().contains(keyOf(asked))) {
                voice.stop();
                forgetAsked();
            }
            evict();
            if (player == null) {
                dir.mkdirs();
                final File[] old = dir.listFiles();
                if (old != null) {
                    for (File file : old) {
                        file.delete();
                    }
                }
                player = new Thread(this::loop, "SpeechAhead");
                player.setDaemon(true);
                player.start();
            }
            pump();
            lock.notifyAll();
        }
    }

    /** What the next page begins with, made once the rest of this one is. */
    void readAhead(final List<String> texts) {
        synchronized (lock) {
            if (busy) {
                nextPage = new ArrayList<String>(texts);
                pump();
            }
        }
    }

    /** Silent at once. What was made is kept: reading usually goes on from the same sentence. */
    void stop() {
        synchronized (lock) {
            run++;
            // With the list done its last moment is still sounding, and is let finish
            if (busy) {
                sound.cut();
                wasCut = true;
            }
            busy = false;
            items = Collections.emptyList();
            at = 0;
            nextPage = Collections.emptyList();
            if (asked != null) {
                voice.stop();
                forgetAsked();
            }
            aloudId = null;
            lock.notifyAll();
        }
    }

    boolean isBusy() {
        return busy;
    }

    /** The engine finished something. */
    void made(final String id) {
        answered(id, READY);
    }

    /** The engine could not do it, or was stopped by someone else. */
    void failed(final String id) {
        answered(id, FAILED);
    }

    private void answered(final String id, final int state) {
        synchronized (lock) {
            if (asked != null && id != null && id.equals(askedId)) {
                asked.state = state;
                asked = null;
                askedId = null;
                pump();
                lock.notifyAll();
            } else if (id != null && id.equals(aloudId)) {
                aloudId = null;
                lock.notifyAll();
            }
        }
    }

    // Below here, down to loop(), the lock is held

    private String key(final String text) {
        return voiceKey + "\n" + text;
    }

    private String keyOf(final Clip clip) {
        for (Map.Entry<String, Clip> entry : clips.entrySet()) {
            if (entry.getValue() == clip) {
                return entry.getKey();
            }
        }
        return null;
    }

    private void forgetAsked() {
        clips.remove(keyOf(asked));
        asked.file.delete();
        asked = null;
        askedId = null;
    }

    /** The sentences to have ready, in the order they are needed. */
    private List<String> wanted() {
        final List<String> result = new ArrayList<String>();
        for (int i = at; i < items.size() && result.size() < AHEAD; i++) {
            if (items.get(i).text != null) {
                result.add(key(items.get(i).text));
            }
        }
        for (int i = 0; i < nextPage.size() && result.size() < AHEAD; i++) {
            result.add(key(nextPage.get(i)));
        }
        return result;
    }

    private void pump() {
        if (asked != null || !busy) {
            return;
        }
        for (String key : wanted()) {
            if (clips.containsKey(key)) {
                continue;
            }
            final String id = "ahead-" + ++count;
            // A name of its own: an engine that was stopped may still be writing the last one
            final Clip clip = new Clip(new File(dir, id + ".wav"));
            clips.put(key, clip);
            asked = clip;
            askedId = id;
            if (voice.toFile(key.substring(voiceKey.length() + 1), clip.file, id)) {
                return;
            }
            clip.state = FAILED;
            asked = null;
            askedId = null;
        }
    }

    private void evict() {
        final Set<String> keep = new HashSet<String>(wanted());
        keep.addAll(heard);
        final Iterator<Map.Entry<String, Clip>> all = clips.entrySet().iterator();
        while (all.hasNext()) {
            final Map.Entry<String, Clip> entry = all.next();
            if (entry.getValue() != asked && !keep.contains(entry.getKey())) {
                entry.getValue().file.delete();
                all.remove();
            }
        }
    }

    private void loop() {
        while (true) {
            try {
                step();
            } catch (InterruptedException e) {
                return;
            } catch (RuntimeException e) {
                // One sentence is lost, not the reading
                e.printStackTrace();
            }
        }
    }

    private void step() throws InterruptedException {
        final Item item;
        final int mine;
        final Listener to;
        synchronized (lock) {
            if (!busy) {
                lock.wait(IDLE_MS);
                if (!busy) {
                    sound.release();
                    while (!busy) {
                        lock.wait();
                    }
                }
            }
            if (at >= items.size()) {
                busy = false;
                return;
            }
            item = items.get(at);
            mine = run;
            to = listener;
            if (wasCut) {
                sound.restart();
                wasCut = false;
            }
        }
        try {
            if (item.text == null) {
                if (item.heard) {
                    sound.drain();
                }
                silence(item.silence, mine);
            } else {
                final Clip clip = await(item, mine);
                if (clip == null) {
                    return;
                }
                to.onStart(item.id);
                if (clip.state != READY || !play(clip.file, mine)) {
                    aloud(item.text, mine);
                }
            }
        } finally {
            boolean done = false;
            synchronized (lock) {
                if (mine == run) {
                    at++;
                    if (item.text != null) {
                        heard.add(key(item.text));
                        if (heard.size() > HEARD_KEPT) {
                            heard.remove(0);
                        }
                    }
                    // Before it is reported: the report of the last one brings the next page
                    busy = at < items.size();
                    evict();
                    pump();
                    done = true;
                }
            }
            if (done) {
                to.onDone(item.id);
            }
        }
    }

    /** @return the sentence made, or failed; null when it is no longer wanted */
    private Clip await(final Item item, final int mine) throws InterruptedException {
        synchronized (lock) {
            final long until = System.currentTimeMillis() + NO_ANSWER_MS;
            while (mine == run) {
                pump();
                final Clip clip = clips.get(key(item.text));
                if (clip != null && clip.state != WAITING) {
                    return clip;
                }
                if (System.currentTimeMillis() > until) {
                    if (asked != null) {
                        voice.stop();
                        asked.state = FAILED;
                        asked = null;
                        askedId = null;
                    }
                    return clip == null ? new Clip(new File(dir, "none")) : clip;
                }
                lock.wait(1000);
            }
            return null;
        }
    }

    private void aloud(final String text, final int mine) throws InterruptedException {
        sound.drain();
        synchronized (lock) {
            if (mine != run) {
                return;
            }
            final String id = "aloud-" + ++count;
            aloudId = id;
            if (!voice.aloud(text, id)) {
                aloudId = null;
                return;
            }
            final long until = System.currentTimeMillis() + NO_ANSWER_MS + text.length() * 200L;
            while (mine == run && id.equals(aloudId) && System.currentTimeMillis() < until) {
                lock.wait(1000);
            }
        }
    }

    private int rate = 22050;
    private int frame = 2;

    private void silence(final long ms, final int mine) {
        long left = ms * rate / 1000 * frame;
        final byte[] zeros = new byte[rate / 20 * frame];
        while (left > 0 && mine == run) {
            final int n = sound.write(zeros, 0, (int) Math.min(left, zeros.length));
            if (n <= 0) {
                return;
            }
            left -= n;
        }
    }

    /** @return false when the file is no sound; one with nothing in it is a sentence of no words */
    private boolean play(final File file, final int mine) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file), 32768))) {
            final int[] format = new int[4];
            long left = header(in, format);
            if (left < 0) {
                return false;
            }
            sound.open(format[1], format[2], format[3], format[0] == 3);
            rate = format[1];
            frame = format[2] * format[3] / 8;
            final byte[] data = new byte[rate / 20 * frame];
            while (left > 0 && mine == run) {
                int size = 0;
                final int want = (int) Math.min(left, data.length);
                while (size < want) {
                    final int n = in.read(data, size, want - size);
                    if (n < 0) {
                        break;
                    }
                    size += n;
                }
                left -= size;
                size -= size % frame;
                if (size == 0) {
                    return true;
                }
                for (int from = 0; from < size && mine == run; ) {
                    final int n = sound.write(data, from, size - from);
                    if (n < 0) {
                        return false;
                    }
                    if (n == 0) {
                        return true;
                    }
                    from += n;
                }
            }
            return true;
        } catch (IOException | RuntimeException e) {
            // No file, or no way to sound it: it is spoken the ordinary way, never passed over
            e.printStackTrace();
            return false;
        }
    }

    /**
     * Reads a WAV file up to its sound.
     *
     * @param format filled in: kind (1 whole numbers, 3 floats), rate, channels, bits
     * @return how many bytes of sound follow, or -1 when it is not a WAV file that can be played
     */
    static long header(final DataInputStream in, final int[] format) throws IOException {
        final byte[] tag = new byte[4];
        in.readFully(tag);
        if (!"RIFF".equals(new String(tag, "US-ASCII"))) {
            return -1;
        }
        in.readInt();
        in.readFully(tag);
        if (!"WAVE".equals(new String(tag, "US-ASCII"))) {
            return -1;
        }
        while (true) {
            in.readFully(tag);
            final long size = Integer.reverseBytes(in.readInt()) & 0xFFFFFFFFL;
            final String name = new String(tag, "US-ASCII");
            if ("data".equals(name)) {
                final boolean playable = format[1] > 0 && (format[2] == 1 || format[2] == 2)
                        && (format[0] == 1 && (format[3] == 8 || format[3] == 16) || format[0] == 3 && format[3] == 32);
                // Some engines leave the length out; then it runs to the end of the file
                return !playable ? -1 : size == 0 && in.available() > 0 ? Long.MAX_VALUE : size;
            }
            long rest = size + (size & 1);
            if ("fmt ".equals(name) && size >= 16) {
                format[0] = Short.reverseBytes(in.readShort());
                format[2] = Short.reverseBytes(in.readShort());
                format[1] = Integer.reverseBytes(in.readInt());
                in.readInt();
                in.readShort();
                format[3] = Short.reverseBytes(in.readShort());
                rest -= 16;
            }
            while (rest > 0) {
                final long n = in.skip(rest);
                if (n <= 0) {
                    in.readByte();
                    rest--;
                } else {
                    rest -= n;
                }
            }
        }
    }
}
