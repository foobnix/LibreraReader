package com.foobnix.tts;

import android.speech.tts.TextToSpeech;

import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SpeechPageTurnTest {
    private final TextToSpeech voice = mock(TextToSpeech.class);
    private final AtomicInteger turns = new AtomicInteger();
    private final HashMap<String, String> params = new HashMap<>();

    public SpeechPageTurnTest() {
        params.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "paragraph");
    }

    @SuppressWarnings("unchecked")
    private String utteranceId(String spoken) {
        ArgumentCaptor<HashMap<String, String>> capture = ArgumentCaptor.forClass(HashMap.class);
        verify(voice).speak(eq(spoken), anyInt(), capture.capture());
        return capture.getValue().get(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID);
    }

    @Test public void turnsOnceWhenTheSpokenRangeCrossesThePhysicalPageBoundary() {
        SpeechPageTurn page = new SpeechPageTurn(5, turns::incrementAndGet);
        page.speak(voice, "crossing", TextToSpeech.QUEUE_ADD, params, 0);
        String id = utteranceId("crossing");
        page.progress(id, 1);
        page.progress(id, 5);
        assertEquals(0, turns.get());
        page.progress(id, 8);
        page.progress(id, Integer.MAX_VALUE);
        assertEquals(1, turns.get());
        assertEquals("paragraph", page.signal(id, true));
    }

    @Test public void previousParagraphAndStaleCallbacksCannotTurnThePage() {
        SpeechPageTurn old = new SpeechPageTurn(0, turns::incrementAndGet);
        old.speak(voice, "obsolete", TextToSpeech.QUEUE_ADD, params, 0);
        SpeechPageTurn page = new SpeechPageTurn(4, turns::incrementAndGet);
        page.speak(voice, "old.", TextToSpeech.QUEUE_ADD, params, 0);
        page.speak(voice, "New page.", TextToSpeech.QUEUE_ADD, params, 5);
        page.progress(utteranceId("obsolete"), Integer.MAX_VALUE);
        page.progress(utteranceId("old."), Integer.MAX_VALUE);
        assertEquals(0, turns.get());
        page.progress(utteranceId("New page."), 1);
        assertEquals(1, turns.get());
    }

    @Test public void pauseMarkersCanSeparateSentencesEvenWithoutSpokenSilence() {
        SpeechPageTurn page = new SpeechPageTurn(5, turns::incrementAndGet);
        page.speakWithoutPauses(voice, "The river ends.ttsPAUSEAnother starts.", params);
        page.progress(utteranceId("The river ends."), Integer.MAX_VALUE);
        assertEquals(1, turns.get());
        assertEquals("paragraph", page.signal(utteranceId("Another starts."), true));
    }

    @Test public void voiceWithoutRangesTurnsAfterTheCrossingSentence() {
        SpeechPageTurn page = new SpeechPageTurn(8, turns::incrementAndGet);
        page.speak(voice, "Carried words end. More follows.", TextToSpeech.QUEUE_FLUSH, params, 0);
        String crossing = utteranceId("Carried words end. ");
        page.progress(crossing, 1);
        assertEquals(0, turns.get());
        page.progress(crossing, Integer.MAX_VALUE);
        assertEquals(1, turns.get());
        assertNotEquals("paragraph", page.signal(crossing, true));
        assertEquals("paragraph", page.signal(utteranceId("More follows."), true));
    }
}
