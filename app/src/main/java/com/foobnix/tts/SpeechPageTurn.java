package com.foobnix.tts;

import android.speech.tts.TextToSpeech;

import com.foobnix.android.utils.TxtUtils;

import java.text.BreakIterator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Relates the carried text's length to the range offsets reported for one utterance. */
final class SpeechPageTurn {
    private static final AtomicLong nextId = new AtomicLong();

    private final String id = "page-turn-" + nextId.incrementAndGet();
    private final int boundary;
    private final Runnable turn;
    private final Map<String, Integer> speechStarts = new ConcurrentHashMap<>();
    private volatile String originalId;
    private volatile int offset;
    private volatile boolean split;
    private boolean turned;

    SpeechPageTurn(int boundary, Runnable turn) {
        this.boundary = boundary;
        this.turn = turn;
    }

    void speak(TextToSpeech voice, String text, int mode, HashMap<String, String> params, int start) {
        speak(voice, text, mode, params, start, -1);
    }

    void speakWithoutPauses(TextToSpeech voice, String markedText, HashMap<String, String> params) {
        StringBuilder spoken = new StringBuilder(markedText.length());
        int sentenceEnd = -1;
        for (String part : markedText.split(TxtUtils.TTS_PAUSE, -1)) {
            // Removing a pause marker can also remove the only separator between sentences.
            if (sentenceEnd < 0 && spoken.length() > boundary) sentenceEnd = spoken.length();
            spoken.append(part);
        }
        speak(voice, spoken.toString(), TextToSpeech.QUEUE_FLUSH, params, 0, sentenceEnd);
    }

    private void speak(TextToSpeech voice, String text, int mode, HashMap<String, String> params,
                       int start, int sentenceEnd) {
        if (originalId != null || start + text.length() <= boundary) {
            submit(voice, text, mode, params, start);
            return;
        }
        offset = Math.max(0, boundary - start);
        int end = text.length();
        if (offset > 0 && sentenceEnd > 0) {
            end = sentenceEnd;
        } else if (offset > 0) {
            // Voices without range callbacks can report completion at the end of this sentence.
            BreakIterator sentences = BreakIterator.getSentenceInstance();
            sentences.setText(text);
            int next = sentences.following(offset);
            if (next != BreakIterator.DONE) end = next;
        }
        split = end < text.length();
        originalId = params.get(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID);
        HashMap<String, String> tagged = new HashMap<>(params);
        tagged.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id);
        speechStarts.put(id, start);
        voice.speak(text.substring(0, end), mode, tagged);
        if (split) submit(voice, text.substring(end), TextToSpeech.QUEUE_ADD, params, start + end);
    }

    private void submit(TextToSpeech voice, String text, int mode, HashMap<String, String> params, int start) {
        String utterance = id + "/" + params.get(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID);
        speechStarts.put(utterance, start);
        HashMap<String, String> tagged = new HashMap<>(params);
        tagged.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utterance);
        voice.speak(text, mode, tagged);
    }

    Integer speechStart(String utterance) {
        return utterance == null ? null : speechStarts.get(utterance);
    }

    synchronized void progress(String utterance, int rangeEnd) {
        if (!turned && id.equals(utterance) && rangeEnd > offset) {
            turned = true;
            turn.run();
        }
    }

    String signal(String utterance, boolean completed) {
        if (utterance.startsWith(id + "/")) return utterance.substring(id.length() + 1);
        if (!id.equals(utterance)) return utterance;
        // Only the final chunk should advance the paragraph or complete the page.
        return completed && split ? "Temp" : originalId;
    }
}
