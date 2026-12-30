package com.foobnix.tts;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;

import com.foobnix.android.utils.LOG;

/** The phone's side of {@link SpeechAhead}: one track, left running from sentence to sentence. */
final class SpeechTrack implements SpeechAhead.Sound {

    /** How much is handed over before it is heard; a pause is still at once, it drops it. */
    private static final int BUFFER_MS = 300;

    private volatile AudioTrack track;
    private int rate;
    private int channels;
    private int encoding;
    private int frame;
    private long written;

    @Override public void open(final int rate, final int channels, final int bits, final boolean isFloat) {
        final int encoding = isFloat ? AudioFormat.ENCODING_PCM_FLOAT
                : bits == 8 ? AudioFormat.ENCODING_PCM_8BIT : AudioFormat.ENCODING_PCM_16BIT;
        if (track != null && this.rate == rate && this.channels == channels && this.encoding == encoding) {
            return;
        }
        drain();
        release();
        final int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        frame = channels * bits / 8;
        final int size = Math.max(AudioTrack.getMinBufferSize(rate, mask, encoding), rate * BUFFER_MS / 1000 * frame);
        final AudioTrack made = new AudioTrack(
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                             .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                             .build(),
                new AudioFormat.Builder().setSampleRate(rate)
                                         .setChannelMask(mask)
                                         .setEncoding(encoding)
                                         .build(), size, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
        if (made.getState() != AudioTrack.STATE_INITIALIZED) {
            made.release();
            throw new IllegalStateException("no audio track " + rate + " " + channels + " " + encoding);
        }
        this.rate = rate;
        this.channels = channels;
        this.encoding = encoding;
        written = 0;
        made.play();
        track = made;
    }

    @Override public int write(final byte[] data, final int offset, final int length) {
        final AudioTrack now = track;
        if (now == null) {
            return 0;
        }
        final int n;
        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
            final float[] floats = new float[length / 4];
            java.nio.ByteBuffer.wrap(data, offset, length).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats);
            final int taken = now.write(floats, 0, floats.length, AudioTrack.WRITE_BLOCKING);
            n = taken < 0 ? taken : taken * 4;
        } else {
            n = now.write(data, offset, length);
        }
        if (n > 0) {
            written += n / frame;
        } else if (n < 0) {
            // The output went away under it; the next sentence opens another
            LOG.d("SpeechTrack", "write", n);
            release();
        }
        return n;
    }

    @Override public void cut() {
        final AudioTrack now = track;
        if (now != null) {
            try {
                now.pause();
            } catch (IllegalStateException e) {
                LOG.e(e);
            }
        }
    }

    @Override public void restart() {
        final AudioTrack now = track;
        if (now != null) {
            now.flush();
            written = 0;
            now.play();
        }
    }

    @Override public void drain() {
        final AudioTrack now = track;
        if (now == null || written == 0 || now.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
            return;
        }
        // Stopped, it plays what it has to the end, less than a bufferful too. The number of
        // frames played stands still when that is over
        now.stop();
        final long until = SystemClock.elapsedRealtime() + BUFFER_MS * 3;
        while (SystemClock.elapsedRealtime() < until
                && (now.getPlaybackHeadPosition() & 0xFFFFFFFFL) < written) {
            SystemClock.sleep(10);
        }
        written = 0;
        now.play();
    }

    @Override public void release() {
        final AudioTrack now = track;
        track = null;
        if (now != null) {
            now.release();
        }
    }
}
