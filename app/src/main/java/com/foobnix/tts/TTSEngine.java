package com.foobnix.tts;

import android.annotation.TargetApi;
import android.content.Context;
import android.icu.util.ULocale;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.media.MediaPlayer.OnCompletionListener;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeech.EngineInfo;
import android.speech.tts.TextToSpeech.OnInitListener;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.TextToSpeech.OnUtteranceCompletedListener;
import android.speech.tts.Voice;
import android.support.v4.media.session.MediaSessionCompat;
import android.widget.Toast;

import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.MyMath;
import com.foobnix.android.utils.ResultResponse;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.android.utils.Vibro;
import com.foobnix.mobi.parser.IOUtils;
import com.foobnix.mobi.parser.MobiParserIS;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.BookmarksData;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.sys.TempHolder;
import com.github.axet.lamejni.Lame;

import com.foobnix.LibreraApp;

import org.greenrobot.eventbus.EventBus;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.Map;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;

public class TTSEngine {

    public static final String FINISHED_SIGNAL = "Finished";
    public static final String STOP_SIGNAL = "Stoped";
    public static final String UTTERANCE_ID_DONE = "LirbiReader";
    private static final String UTTERANCE_ID_PAUSE = "Temp";
    public static final String UNKNOWN = "---";
    public static final String WAV = ".wav";
    public static final String MP3 = ".mp3";
    private static final String TAG = "TTSEngine";
    private static TTSEngine INSTANCE = new TTSEngine();
    volatile TextToSpeech ttsEngine;
    // The engine Librera asked for by name, or null when it left the choice to the system.
    private volatile String enginePackage;
    private volatile boolean initialized;
    private boolean initializationFailed;
    private String pendingText;
    private int generation;
    private final List<OnInitListener> lateInitListeners = new ArrayList<OnInitListener>();
    volatile MediaPlayer mp;
    /**
     * Whether the player is ready to play. A file is prepared at once; a stream from the network
     * prepares in the background, and until then the player may not be started, paused, asked
     * its position or moved - each of those would put it into its error state.
     */
    private volatile boolean mpPrepared;
    /** A play asked for while the stream still prepares: it starts when it is ready. */
    private volatile boolean mpStartWhenPrepared;
    /**
     * Whether the player was started and not paused since. MediaPlayer.isPlaying() is false for a
     * while each time a stream fills its buffer again, after a pause too: asked then, a second tap
     * on play/pause took the radio for stopped and started it once more instead of pausing it.
     */
    private volatile boolean mp3Started;
    Timer mTimer;
    /**
     * Never waited for by a thread the engine calls back on: TextToSpeech holds a lock of its own
     * around onInit, and takes the same one for every request. See {@link #callbacks}.
     */
    Object helpObject = new Object();
    /**
     * Where an engine's onInit is answered. Not in the call itself: it may come on a thread of
     * the engine's, holding TextToSpeech's lock, and wait there for helpObject, while the main
     * thread holds helpObject and waits for that lock - neither ever went on (ANR, 10.2.51).
     */
    Executor callbacks = task -> new Handler(Looper.getMainLooper()).post(task);
    /**
     * Where an engine is let go of. While it is still connecting, TextToSpeech holds its lock
     * through calls to the engine, and a slow one kept the main thread waiting.
     */
    Executor releases = task -> new Thread(task, "@T TTS release").start();
    HashMap<String, String> map = new HashMap<String, String>();
    HashMap<String, String> mapTemp = new HashMap<String, String>();

    public boolean isInit() {
        return ttsEngine != null;
    }

    /**
     * @return true once the engine reported a successful onInit - before that nothing can be
     *         asked about the voice or the language.
     */
    public boolean isInitialized() {
        return ttsEngine != null && initialized;
    }

    /**
     * @return true when an initialized engine has no language it can actually speak, which is
     *         what the system TTS settings are offered for. Only an initialized engine can
     *         answer this: while it is still connecting the language is not known yet.
     */
    public boolean hasUnknownLanguage() {
        return isInitialized() && UNKNOWN.equals(getCurrentLang());
    }

    OnInitListener listener = new OnInitListener() {

        @Override public void onInit(int status) {
            LOG.d(TAG, "onInit", "SUCCESS", status == TextToSpeech.SUCCESS);
            if (status == TextToSpeech.ERROR) {
                Toast.makeText(LibreraApp.context, R.string.msg_unexpected_error, Toast.LENGTH_LONG)
                     .show();
            }

        }
    };
    private String text = "";

    {
        map.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, UTTERANCE_ID_DONE);
    }

    {
        mapTemp.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "Temp");
    }

    public static TTSEngine get() {
        return INSTANCE;
    }

    public static AppBookmark fastTTSBookmakr(DocumentController dc) {
        AppBookmark bookmark = fastTTSBookmakr(dc.getActivity(), dc.getCurrentBook()
                                                                   .getPath(), dc.getCurentPageFirst1(), dc.getPageCount());
        if (bookmark != null) {
            bookmark.pt = dc.getBookmarkText();
            BookmarksData.get().add(bookmark);
        }
        return bookmark;
    }

    public static AppBookmark fastTTSBookmakr(Context c, String bookPath, int page, int pages) {
        LOG.d("fastTTSBookmakr", page, pages);

        if (pages == 0) {
            LOG.d("fastTTSBookmakr skip");
            return null;
        }
        boolean hasBookmark = BookmarksData.get()
                                           .hasBookmark(bookPath, page, pages);

        if (!hasBookmark) {
            final AppBookmark bookmark =
                    new AppBookmark(bookPath, c.getString(R.string.fast_bookmark), MyMath.percent(page, pages));
            BookmarksData.get()
                         .add(bookmark);

            String TEXT = c.getString(R.string.fast_bookmark) + " " + TxtUtils.LONG_DASH1 + " " + c.getString(
                    R.string.page) + " " + page + "";
            Toast.makeText(c, TEXT, Toast.LENGTH_SHORT)
                 .show();
            return bookmark;
        }
        Vibro.vibrate();
        return null;

    }

    public static final String GOOGLE_TTS = "com.google.android.tts";

    /**
     * @return the engine's name as it is shown. Google's engine calls itself "Speech Recognition
     *         and Synthesis from Google" in the phone's language, too long for its row: it is
     *         known by its package and shown by the name it goes by.
     */
    public static String engineToString(EngineInfo info) {
        if (GOOGLE_TTS.equals(info.name)) {
            return "Google TTS";
        }
        return info.label;
    }

    public void shutdown() {
        LOG.d(TAG, "shutdown");

        synchronized (helpObject) {
            generation++;
            initialized = false;
            initializationFailed = false;
            pendingText = null;
            lateInitListeners.clear();
            stopAhead();
            final TextToSpeech old = ttsEngine;
            ttsEngine = null;
            if (old != null) {
                releases.execute(() -> {
                    try {
                        old.shutdown();
                    } catch (Exception e) {
                        LOG.e(e);
                    }
                });
            }
            enginePackage = null;
        }

    }

    public TextToSpeech getTTS() {
        return getTTS(null);
    }

    public TextToSpeech getTTS(OnInitListener onLisnter) {
        if (LibreraApp.context == null) {
            return null;
        }

        synchronized (helpObject) {

            if (TTSEngine.get()
                         .isMp3() && mp == null) {
                TTSEngine.get()
                         .loadMP3(BookCSS.get()
                                         .mp3BookPathGet());
            }

            if (initializationFailed) {
                shutdown();
            }
            if (ttsEngine != null) {
                // The engine is shared, so a caller that arrives while it is still connecting
                // would never hear about initialization: it owns no OnInitListener of its own.
                if (!initialized && onLisnter != null) {
                    lateInitListeners.add(onLisnter);
                }
                return ttsEngine;
            }
            final OnInitListener callback = onLisnter == null ? listener : onLisnter;
            // The system default engine can point at a package that is no longer installed
            // (Android then logs "is not allowed to bind to private engine" and stays silent).
            // In that case pick an engine that is actually present instead of inheriting the
            // broken default.
            // An engine the reader picked in the TTS dialog comes first, as long as it is still
            // installed; otherwise the system default, or the fallback for a broken one.
            final String chosen = chosenEngine(LibreraApp.context);
            final String fallback = chosen != null ? chosen : resolveUsableEngine(LibreraApp.context);
            enginePackage = fallback;
            final int currentGeneration = ++generation;
            initialized = false;
            OnInitListener init = status -> callbacks.execute(() -> {
                final List<OnInitListener> waiting = new ArrayList<OnInitListener>();
                synchronized (helpObject) {
                    if (generation != currentGeneration) {
                        return;
                    }
                    initializationFailed = status != TextToSpeech.SUCCESS;
                    if (initializationFailed) {
                        pendingText = null;
                    } else {
                        // Before anyone hears of it, so the first sentence is already read in
                        // the language and the voice that were picked
                        applyVoiceSettings(ttsEngine);
                        initialized = true;
                    }
                    waiting.add(callback);
                    waiting.addAll(lateInitListeners);
                    lateInitListeners.clear();
                }
                try {
                    for (OnInitListener waiter : waiting) {
                        notifyInit(waiter, status);
                    }
                } finally {
                    synchronized (helpObject) {
                        if (generation == currentGeneration && initialized && pendingText != null) {
                            String queued = pendingText;
                            pendingText = null;
                            speekLocked(queued);
                        }
                    }
                }
            });
            try {
                if (fallback != null) {
                    LOG.d(TAG, chosen != null ? "TTS engine chosen" : "default TTS engine unusable, falling back to", fallback);
                }
                ttsEngine = bind(init, fallback);
            } catch (SecurityException e) {
                // An engine that lets no other app bind to it (crash in getTTS, 10.2.51): there
                // is no speech then, as with no engine at all
                LOG.e(e);
                ttsEngine = null;
                enginePackage = null;
                lateInitListeners.clear();
                callbacks.execute(() -> notifyInit(callback, TextToSpeech.ERROR));
            }
        }

        return ttsEngine;

    }

    /** @param engine the engine's package, or null for the system's default */
    TextToSpeech bind(OnInitListener init, String engine) {
        return engine != null ? new TextToSpeech(LibreraApp.context, init, engine)
                : new TextToSpeech(LibreraApp.context, init);
    }

    private static void notifyInit(OnInitListener waiter, int status) {
        try {
            waiter.onInit(status);
        } catch (Exception e) {
            // onInit arrives on the main thread: one broken listener must not take down the
            // others, nor the queued speech that is drained afterwards.
            LOG.e(e);
        }
    }

    /**
     * @return package of an installed engine to use, or null when the system default is fine.
     */
    static String resolveUsableEngine(Context c) {
        try {
            final List<ResolveInfo> installed = installedEngines(c);
            if (installed.isEmpty()) {
                return null;
            }

            String defaultEngine = null;
            try {
                defaultEngine = Settings.Secure.getString(c.getContentResolver(),
                        Settings.Secure.TTS_DEFAULT_SYNTH);
            } catch (Exception e) {
                LOG.e(e);
            }

            String google = null;
            String first = null;
            for (ResolveInfo info : installed) {
                if (info == null || info.serviceInfo == null) {
                    continue;
                }
                final String pkg = info.serviceInfo.packageName;
                if (first == null) {
                    first = pkg;
                }
                if (GOOGLE_TTS.equals(pkg)) {
                    google = pkg;
                }
                if (pkg.equals(defaultEngine)) {
                    // The configured default is installed - leave the system to use it.
                    return null;
                }
            }
            return google != null ? google : first;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    /**
     * @return the package of the engine picked in the TTS dialog, or null for the system default -
     *         also when the one picked has since been uninstalled.
     */
    static String chosenEngine(Context c) {
        final String chosen = AppState.get().ttsEngine;
        if (TxtUtils.isEmpty(chosen)) {
            return null;
        }
        try {
            for (ResolveInfo info : installedEngines(c)) {
                if (info != null && info.serviceInfo != null && chosen.equals(info.serviceInfo.packageName)) {
                    return chosen;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    /**
     * Sets the voice, or else the language, picked in the TTS dialog. Neither picked leaves the
     * engine's own default, which a freshly bound engine already speaks in.
     */
    private static void applyVoiceSettings(TextToSpeech tts) {
        if (tts == null || Build.VERSION.SDK_INT < 21) {
            return;
        }
        final AppState state = AppState.get();
        try {
            if (TxtUtils.isNotEmpty(state.ttsVoice)) {
                final Set<Voice> voices = tts.getVoices();
                if (voices != null) {
                    for (Voice voice : voices) {
                        if (voice != null && state.ttsVoice.equals(voice.getName())) {
                            if (tts.setVoice(voice) == TextToSpeech.SUCCESS) {
                                LOG.d(TAG, "voice", voice.getName());
                                return;
                            }
                            break;
                        }
                    }
                }
                LOG.d(TAG, "voice not available", state.ttsVoice);
            }
            if (TxtUtils.isNotEmpty(state.ttsLanguage)) {
                final Locale locale = Locale.forLanguageTag(state.ttsLanguage);
                if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) {
                    tts.setLanguage(locale);
                    LOG.d(TAG, "language", state.ttsLanguage);
                    // Some engines (Edge TTS) answer every language with their one default voice:
                    // then the language's first voice is taken instead
                    final Locale wanted = normalize(locale);
                    final Voice current = tts.getVoice();
                    final Locale got = current != null ? normalize(current.getLocale()) : null;
                    if (wanted != null && !wanted.equals(got)) {
                        final List<Voice> voices = voicesOf(installedVoices(tts), wanted);
                        if (!voices.isEmpty() && tts.setVoice(voices.get(0)) == TextToSpeech.SUCCESS) {
                            LOG.d(TAG, "voice of the language", voices.get(0).getName(), "not", current);
                        }
                    }
                } else {
                    LOG.d(TAG, "language not available", state.ttsLanguage);
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * Binds the engine again, for an engine, language or voice picked in the TTS dialog: a fresh
     * binding is also the only way back to the engine's own default language and voice.
     */
    public void rebind(OnInitListener onInit) {
        stop();
        shutdown();
        getTTS(onInit);
    }

    /** @return the engines installed, as the bound engine reports them; empty before it is bound. */
    public List<EngineInfo> getEngines() {
        try {
            final TextToSpeech engine = ttsEngine;
            if (engine != null) {
                final List<EngineInfo> engines = engine.getEngines();
                if (engines != null) {
                    return engines;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return new ArrayList<EngineInfo>();
    }

    /** @return the package of the engine bound to, or null when it cannot be told. */
    public String getCurrentEnginePackage() {
        try {
            final TextToSpeech engine = ttsEngine;
            if (engine != null) {
                return enginePackage != null ? enginePackage : engine.getDefaultEngine();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    /**
     * @return the voices of the bound engine that can be spoken in now, by name, those that need
     *         no network first. A voice still to be downloaded is left out, as speech in it never
     *         comes. Asks the engine over Binder for the whole list - not on the main thread.
     */
    public List<Voice> getInstalledVoices() {
        final TextToSpeech engine = ttsEngine;
        if (engine == null || !isInitialized()) {
            return new ArrayList<Voice>();
        }
        return installedVoices(engine);
    }

    /** The voices of an engine, as {@link #getInstalledVoices} gives them. */
    static List<Voice> installedVoices(TextToSpeech engine) {
        final List<Voice> result = new ArrayList<Voice>();
        if (Build.VERSION.SDK_INT < 21 || engine == null) {
            return result;
        }
        try {
            final Set<Voice> voices = engine.getVoices();
            if (voices != null) {
                for (Voice voice : voices) {
                    if (voice == null || voice.getLocale() == null || voice.getName() == null) {
                        continue;
                    }
                    final Set<String> features = voice.getFeatures();
                    if (features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
                        continue;
                    }
                    result.add(voice);
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        Collections.sort(result, (a, b) -> {
            if (a.isNetworkConnectionRequired() != b.isNetworkConnectionRequired()) {
                return a.isNetworkConnectionRequired() ? 1 : -1;
            }
            return a.getName().compareToIgnoreCase(b.getName());
        });
        return result;
    }

    /**
     * @return the languages the bound engine can speak in now, as language tags ("en-US") mapped
     *         to their names, sorted by name. Not on the main thread, see {@link #getInstalledVoices}.
     */
    public Map<String, String> getInstalledLanguages() {
        final List<Locale> locales = new ArrayList<Locale>();
        for (Voice voice : getInstalledVoices()) {
            locales.add(voice.getLocale());
        }
        if (locales.isEmpty() && Build.VERSION.SDK_INT >= 21) {
            // An engine that lists no voices may still name its languages
            try {
                final TextToSpeech engine = ttsEngine;
                final Set<Locale> available = engine != null && isInitialized() ? engine.getAvailableLanguages() : null;
                if (available != null) {
                    locales.addAll(available);
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        }
        final List<String[]> named = new ArrayList<String[]>();
        final Set<String> seen = new java.util.HashSet<String>();
        for (Locale locale : locales) {
            final Locale normal = normalize(locale);
            if (normal == null) {
                continue;
            }
            final String tag = normal.toLanguageTag();
            if (seen.add(tag)) {
                named.add(new String[] { tag, displayName(normal) });
            }
        }
        Collections.sort(named, (a, b) -> a[1].compareToIgnoreCase(b[1]));
        final Map<String, String> result = new LinkedHashMap<String, String>();
        for (String[] pair : named) {
            result.put(pair[0], pair[1]);
        }
        return result;
    }

    /**
     * @return the language the bound engine speaks in, with its country ("en-US"), or null when
     *         it is not bound or has none. Not on the main thread, see {@link #getInstalledVoices}.
     */
    @SuppressWarnings("deprecation") public Locale getCurrentLocale() {
        try {
            final TextToSpeech engine = ttsEngine;
            if (engine == null || !isInitialized()) {
                return null;
            }
            if (Build.VERSION.SDK_INT >= 21) {
                final Voice voice = engine.getVoice();
                if (voice != null && voice.getLocale() != null) {
                    return normalize(voice.getLocale());
                }
            }
            return normalize(engine.getLanguage());
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    /** @return the voice the bound engine speaks in, or null when it cannot be told. Not on the main thread. */
    public Voice getCurrentVoice() {
        try {
            final TextToSpeech engine = ttsEngine;
            if (engine != null && isInitialized() && Build.VERSION.SDK_INT >= 21) {
                final Voice voice = engine.getVoice();
                return voice != null ? voice : engine.getDefaultVoice();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    /**
     * @return a voice's name as a reader would say it, without what the language row already
     *         tells: "en-US-AndrewMultilingualNeural" reads "Andrew Multilingual",
     *         "en-us-x-tpf-local" reads "TPF". A voice that needs the network is marked so; one of
     *         another country than {@code shown} keeps the country.
     */
    public static String voiceName(Context c, Voice voice, Locale shown) {
        if (voice == null || voice.getName() == null) {
            return UNKNOWN;
        }
        final String full = voice.getName();
        final Locale locale = normalize(voice.getLocale());
        String name = full;

        // The locale in front: "en-us-x-", "en-US-", "eng_USA_", "en_"
        name = name.replaceFirst("(?i)^[a-z]{2,3}([-_][a-z]{2,3})?([-_][a-z0-9]{1,8})?[-_]x[-_]", "");
        name = name.replaceFirst("(?i)^[a-z]{2,3}[-_][a-z]{2,3}[-_]", "");
        if (locale != null) {
            name = name.replaceFirst("(?i)^" + locale.getLanguage() + "[-_]", "");
        }
        // How it is reached and what it is made with: "-local", "-network", "Neural"
        name = name.replaceFirst("(?i)[-_](local|network|embedded|online|offline)$", "");
        name = name.replaceFirst("Neural$", "");
        // "AndrewMultilingual" reads as two words, "tpf" as a code
        name = name.replaceAll("([a-z])([A-Z])", "$1 $2").replace('_', ' ').replace('-', ' ').trim();
        if (name.matches("[a-z0-9]{1,4}")) {
            name = name.toUpperCase(Locale.US);
        }
        if (name.isEmpty()) {
            name = full;
        }
        name = Character.toUpperCase(name.charAt(0)) + name.substring(1);

        if (locale != null && shown != null && !locale.getCountry().isEmpty() &&
            !locale.getCountry().equals(shown.getCountry())) {
            name += " · " + new Locale("", locale.getCountry()).getDisplayCountry();
        }
        try {
            if (voice.isNetworkConnectionRequired()) {
                name += " (" + c.getString(R.string.tts_voice_online) + ")";
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return name;
    }

    /** @return the voices of the given language, those of its country first if it names one. */
    public static List<Voice> voicesOf(List<Voice> voices, Locale locale) {
        final List<Voice> country = new ArrayList<Voice>();
        final List<Voice> language = new ArrayList<Voice>();
        if (locale == null) {
            return country;
        }
        for (Voice voice : voices) {
            final Locale l = normalize(voice.getLocale());
            if (l == null || !l.getLanguage().equals(locale.getLanguage())) {
                continue;
            }
            if (l.getCountry().equals(locale.getCountry())) {
                country.add(voice);
            } else {
                language.add(voice);
            }
        }
        return country.isEmpty() ? language : country;
    }

    /** @return a language's name in the reader's language, as "English (United States)". */
    public static String displayName(Locale locale) {
        if (locale == null) {
            return UNKNOWN;
        }
        final String name = locale.getDisplayName();
        if (TxtUtils.isEmpty(name)) {
            return locale.toLanguageTag();
        }
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static Map<String, String> iso3Languages;
    private static Map<String, String> iso3Countries;

    /**
     * Engines report a language in the legacy three-letter codes ("deu", "DEU") as often as in two:
     * in two, the same language reads as the same, and java.util.Locale can name it.
     */
    static Locale normalize(Locale locale) {
        if (locale == null || TxtUtils.isEmpty(locale.getLanguage())) {
            return null;
        }
        synchronized (TTSEngine.class) {
            if (iso3Languages == null) {
                iso3Languages = new HashMap<String, String>();
                for (String code : Locale.getISOLanguages()) {
                    try {
                        iso3Languages.put(new Locale(code).getISO3Language(), code);
                    } catch (Exception ignored) {
                    }
                }
                iso3Countries = new HashMap<String, String>();
                for (String code : Locale.getISOCountries()) {
                    try {
                        iso3Countries.put(new Locale("", code).getISO3Country(), code);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        String language = locale.getLanguage();
        if (language.length() == 3 && iso3Languages.containsKey(language)) {
            language = iso3Languages.get(language);
        }
        String country = locale.getCountry();
        if (country.length() == 3 && iso3Countries.containsKey(country)) {
            country = iso3Countries.get(country);
        }
        return new Locale(language, country);
    }

    private static List<ResolveInfo> installedEngines(Context c) {
        final List<ResolveInfo> installed = c.getPackageManager()
                .queryIntentServices(new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0);
        return installed == null ? new ArrayList<ResolveInfo>() : installed;
    }

    public synchronized boolean isShutdown() {
        return ttsEngine == null;
    }

    public void stop() {
        stop(null);
    }

    @TargetApi(Build.VERSION_CODES.ICE_CREAM_SANDWICH_MR1) public void stop(MediaSessionCompat mediaSessionCompat) {
        // Every way of stopping comes here - the reader stops it when it restarts for a setting -
        // and a sentence left marked would look as if it were still being read
        ReadingHighlight.clear();
        // The media session is left active: a paused player keeps it, and switching it off
        // even for a moment may hand the headphone buttons to another app's session
        if (!AppState.get().mixWithOtherApps) {
            try {

                TTSService.abandonAudioFocusCompat();
            } catch (Exception e) {
                LOG.e(e);
            }
        }

        LOG.d(TAG, "stop");
        synchronized (helpObject) {
            pendingText = null;

            progress = null;
            stopAhead();
            if (ttsEngine != null) {
                if (Build.VERSION.SDK_INT >= 15) {
                    ttsEngine.setOnUtteranceProgressListener(null);
                } else {
                    ttsEngine.setOnUtteranceCompletedListener(null);
                }
                // An engine still connecting has been given nothing to say, and asking it to stop
                // waits until it is connected
                if (initialized) {
                    ttsEngine.stop();
                }
                EventBus.getDefault()
                        .post(new TtsStatus());
            }
        }
    }

    public void stopDestroy() {
        LOG.d(TAG, "stop");
        TxtUtils.dictHash = "";
        shutdown();
        AppSP.get().lastBookParagraph = 0;
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP) public void speek(final String text) {
        synchronized (helpObject) {
            speekLocked(text);
        }
    }

    /** Told of what is read, whichever way it is; see {@link #setProgressListener}. */
    private UtteranceProgressListener progress;

    /** Set instead of asking the engine itself: while sentences are made ahead it reports files. */
    public void setProgressListener(final UtteranceProgressListener listener) {
        synchronized (helpObject) {
            progress = listener;
            final TextToSpeech engine = getTTS();
            if (engine != null && !isAhead()) {
                engine.setOnUtteranceProgressListener(listener);
            }
        }
    }

    public boolean isAhead() {
        return AppState.get().ttsAhead && AppState.get().ttsPauseDuration > 0 && !isMp3();
    }

    /** Made when it is first needed: this class is there before the app is. */
    private volatile SpeechAhead ahead;

    private SpeechAhead ahead() {
        if (ahead == null) {
            ahead = new SpeechAhead(new File(LibreraApp.context.getCacheDir(), "speech-ahead"), voice, new SpeechTrack());
        }
        return ahead;
    }

    private void stopAhead() {
        final SpeechAhead now = ahead;
        if (now != null) {
            now.stop();
        }
    }

    private final SpeechAhead.Voice voice = new SpeechAhead.Voice() {
        @Override public boolean toFile(final String text, final File file, final String id) {
            final TextToSpeech engine = ttsEngine;
            return engine != null
                    && engine.synthesizeToFile(text, new Bundle(), file, id) == TextToSpeech.SUCCESS;
        }

        @Override public boolean aloud(final String text, final String id) {
            LOG.d(TAG, "ahead: spoken the ordinary way", text);
            final TextToSpeech engine = ttsEngine;
            return engine != null
                    && engine.speak(text, TextToSpeech.QUEUE_ADD, new Bundle(), id) == TextToSpeech.SUCCESS;
        }

        @Override public void stop() {
            final TextToSpeech engine = ttsEngine;
            if (engine != null) {
                engine.stop();
            }
        }
    };

    private final UtteranceProgressListener aheadAnswers = new UtteranceProgressListener() {
        @Override public void onStart(String utteranceId) {
        }

        @Override public void onDone(String utteranceId) {
            ahead.made(utteranceId);
        }

        @Override public void onError(String utteranceId) {
            ahead.failed(utteranceId);
        }

        @Override public void onStop(String utteranceId, boolean interrupted) {
            ahead.failed(utteranceId);
        }
    };

    /** The text of a part as it is spoken, or null when it is passed over. */
    private static String spokenPart(final String part) {
        final String big = part.trim();
        if (TxtUtils.isEmpty(big) || big.length() == 1 && !Character.isLetterOrDigit(big.charAt(0))
                || big.contains(TxtUtils.TTS_SKIP)) {
            return null;
        }
        return big;
    }

    /** The page as {@link #speekLocked} hands it to the engine, given to {@link SpeechAhead} instead. */
    private void speakAhead(final String[] parts) {
        final List<SpeechAhead.Item> items = new ArrayList<SpeechAhead.Item>();
        for (int i = AppSP.get().lastBookParagraph; i < parts.length; i++) {
            final String big = spokenPart(parts[i]);
            if (big == null) {
                continue;
            }
            if (big.contains(TxtUtils.TTS_STOP)) {
                items.add(SpeechAhead.Item.stop(STOP_SIGNAL));
            }
            if (big.contains(TxtUtils.TTS_NEXT)) {
                break;
            }
            items.add(SpeechAhead.Item.speech(FINISHED_SIGNAL + i, big));
            items.add(SpeechAhead.Item.silence(UTTERANCE_ID_PAUSE, AppState.get().ttsPauseDuration));
        }
        items.add(SpeechAhead.Item.silence(UTTERANCE_ID_DONE, 0));

        final AppState state = AppState.get();
        final UtteranceProgressListener to = progress;
        ttsEngine.setOnUtteranceProgressListener(aheadAnswers);
        ahead().play(enginePackage + "|" + state.ttsVoice + "|" + state.ttsLanguage + "|" + state.ttsSpeed + "|" + state.ttsPitch,
                items, new SpeechAhead.Listener() {
                    @Override public void onStart(String id) {
                        if (to != null) {
                            to.onStart(id);
                        }
                    }

                    @Override public void onDone(String id) {
                        if (to != null) {
                            to.onDone(id);
                        }
                    }
                });
    }

    /** What the next page will be read from, so its first sentences are there when it is turned to. */
    void readAhead(final String text) {
        if (!isAhead() || TxtUtils.isEmpty(text)) {
            return;
        }
        final List<String> next = new ArrayList<String>();
        for (String part : text.split(TxtUtils.TTS_PAUSE)) {
            final String big = spokenPart(part);
            if (big != null) {
                if (big.contains(TxtUtils.TTS_NEXT) || next.size() == SpeechAhead.AHEAD) {
                    break;
                }
                next.add(big);
            }
        }
        ahead().readAhead(next);
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP) private void speekLocked(final String text) {
        this.text = text;

        if (AppSP.get().tempBookPage != AppSP.get().lastBookPage) {
            AppSP.get().tempBookPage = AppSP.get().lastBookPage;
            AppSP.get().lastBookParagraph = 0;
        }

        LOG.d(TAG, "speek", AppSP.get().lastBookPage, "par", AppSP.get().lastBookParagraph);

        if (TxtUtils.isEmpty(text)) {
            return;
        }
        if (ttsEngine == null) {
            LOG.d("getTTS-status was null");
        } else {
            LOG.d("getTTS-status not null");
        }

        ttsEngine = getTTS();

        if (ttsEngine == null) {
            LOG.d(TAG, "speek: no TTS engine available");
            return;
        }
        if (!initialized) {
            LOG.d(TAG, "speek: waiting for TTS initialization");
            pendingText = text;
            return;
        }
        pendingText = null;

        ttsEngine.setPitch(AppState.get().ttsPitch);
        if (AppState.get().ttsSpeed == 0.0f) {
            AppState.get().ttsSpeed = 0.01f;
        }
        ttsEngine.setSpeechRate(AppState.get().ttsSpeed);
        LOG.d(TAG, "Speek s", AppState.get().ttsSpeed);
        LOG.d(TAG, "Speek AppSP.get().lastBookParagraph", AppSP.get().lastBookParagraph);

        if (AppState.get().ttsPauseDuration > 0 && text.contains(TxtUtils.TTS_PAUSE)) {
            String[] parts = text.split(TxtUtils.TTS_PAUSE);
            if (isAhead()) {
                speakAhead(parts);
                return;
            }
            if (progress != null) {
                ttsEngine.setOnUtteranceProgressListener(progress);
            }
            ttsEngine.playSilence(0l, TextToSpeech.QUEUE_FLUSH, mapTemp);
            for (int i = AppSP.get().lastBookParagraph; i < parts.length; i++) {

                String big = parts[i];
                big = big.trim();

                if (TxtUtils.isNotEmpty(big)) {
                    if (big.length() == 1 && !Character.isLetterOrDigit(big.charAt(0))) {
                        LOG.d("Skip: " + big);
                        continue;

                    }
                    if (big.contains(TxtUtils.TTS_SKIP)) {
                        continue;
                    }

                    if (big.contains(TxtUtils.TTS_STOP)) {
                        HashMap<String, String> mapStop = new HashMap<String, String>();
                        mapStop.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, STOP_SIGNAL);
                        ttsEngine.playSilence(AppState.get().ttsPauseDuration, TextToSpeech.QUEUE_ADD, mapStop);
                        LOG.d("Add stop signal");
                    }
                    if (big.contains(TxtUtils.TTS_NEXT)) {
                        ttsEngine.playSilence(0L, TextToSpeech.QUEUE_ADD, map);
                        LOG.d("next-page signal");
                        break;
                    }

                    HashMap<String, String> mapTemp1 = new HashMap<String, String>();
                    mapTemp1.put(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, FINISHED_SIGNAL + i);

                    ttsEngine.speak(big, TextToSpeech.QUEUE_ADD, mapTemp1);
                    ttsEngine.playSilence(AppState.get().ttsPauseDuration, TextToSpeech.QUEUE_ADD, mapTemp);
                    LOG.d("pageHTML-parts", i, big);
                }
            }
            ttsEngine.playSilence(0L, TextToSpeech.QUEUE_ADD, map);
        } else {
            String textToPlay = text.replace(TxtUtils.TTS_PAUSE, "");
            LOG.d("pageHTML-parts-single", text);
            stopAhead();
            if (progress != null) {
                ttsEngine.setOnUtteranceProgressListener(progress);
            }
            ttsEngine.speak(textToPlay, TextToSpeech.QUEUE_FLUSH, map);
        }

    }

    public boolean isTempPausing() {
        if (AppState.get().isEnableAccessibility) {
            return true;
        }
        return mp != null || ttsEngine != null;
    }

    public boolean isPlaying() {
        if (TempHolder.isRecordTTS) {
            return false;
        }
        if (isMp3()) {
            final MediaPlayer player = mp;
            return player != null && (mpPrepared ? mp3Started && !mp3PausedForFocus : mpStartWhenPrepared);
        }

        // Sentences made ahead are played here, not by the engine
        final SpeechAhead playing = ahead;
        if (playing != null && playing.isBusy()) {
            return true;
        }
        // Asked all the time on the main thread. An engine still connecting speaks nothing yet,
        // and asking it would wait until it is connected (ANR, 10.2.51)
        final TextToSpeech engine = ttsEngine;
        return engine != null && initialized && engine.isSpeaking();
    }

    public boolean hasNoEngines() {
        return getEngineCount() == 0;
    }

    /**
     * @return the display name of the language the engine speaks, or {@link #UNKNOWN} when it
     *         has none it can speak: an engine without voice data accepts a speech request and
     *         then never answers it, so an unusable language has to read as no language.
     */
    @SuppressWarnings("deprecation") public String getCurrentLang() {
        try {
            TextToSpeech engine = ttsEngine;
            // Both answers come from the engine's own settings - the client caches the language
            // it was handed before onInit, and availability is a single query. getDefaultVoice()
            // would instead fetch the whole voice list over Binder on every call.
            Locale language = engine != null ? engine.getLanguage() : null;
            if (language != null && !language.getLanguage()
                                             .isEmpty() &&
                engine.isLanguageAvailable(language) >= TextToSpeech.LANG_AVAILABLE) {
                // The language arrives as a legacy three-letter code ("deu"), which ICU - unlike
                // java.util.Locale - resolves to a display name.
                return new ULocale(language.getLanguage()).getDisplayLanguage();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return UNKNOWN;
    }

    /**
     * @return how many engines are installed, or -1 when that cannot be told. Asked of the
     *         package manager rather than of a TextToSpeech, which may not have been created yet.
     */
    public int getEngineCount() {
        try {
            return LibreraApp.context == null ? -1 : installedEngines(LibreraApp.context).size();
        } catch (Exception e) {
            LOG.e(e);
        }
        return -1;
    }

    public String getCurrentEngineName() {
        try {
            if (ttsEngine != null) {
                // The engine Librera named is the one it is bound to. Otherwise it is the system
                // default - which Android only reports when one is set or is part of the system
                // image, so without Google's engine it is often null.
                String enginePackage = this.enginePackage != null ? this.enginePackage : ttsEngine.getDefaultEngine();
                List<EngineInfo> engines = ttsEngine.getEngines();
                for (final EngineInfo eInfo : engines) {
                    if (eInfo.name.equals(enginePackage)) {
                        return engineToString(eInfo);
                    }
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return UNKNOWN;
    }

    public void loadMP3(String ttsPlayMp3Path) {
        loadMP3(ttsPlayMp3Path, false);
    }

    public void loadMP3(String ttsPlayMp3Path, final boolean play) {
        LOG.d("loadMP3-", ttsPlayMp3Path);
        final boolean stream = StreamPlaylist.isStream(ttsPlayMp3Path);
        if (TxtUtils.isEmpty(ttsPlayMp3Path) || (!stream && !new File(ttsPlayMp3Path).isFile())) {
            LOG.d("loadMP3-skip mp3");
            return;
        }
        try {
            mp3Destroy();
            final MediaPlayer player = new MediaPlayer();
            mp = player;
            mpPrepared = false;
            mpStartWhenPrepared = play;
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                                               .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                                               .build());
            player.setDataSource(ttsPlayMp3Path);
            player.setOnCompletionListener(new OnCompletionListener() {

                @Override public void onCompletion(MediaPlayer mp) {
                    mp3Started = false;
                    mp.pause();
                    abandonMp3Focus();
                }
            });
            if (stream) {
                // the screen may go off while it plays: the player keeps the device awake for it
                player.setWakeMode(LibreraApp.context, PowerManager.PARTIAL_WAKE_LOCK);
                player.setOnPreparedListener(prepared -> {
                    if (prepared != mp) {
                        return; // another stream was chosen meanwhile
                    }
                    mpPrepared = true;
                    LOG.d("stream prepared", ttsPlayMp3Path, mpStartWhenPrepared);
                    if (mpStartWhenPrepared) {
                        mpStartWhenPrepared = false;
                        startMp3();
                    }
                    EventBus.getDefault().post(new TtsStatus());
                    TTSNotification.showLast();
                });
                player.setOnErrorListener((failed, what, extra) -> {
                    LOG.d("stream error", what, extra, ttsPlayMp3Path);
                    if (failed == mp) {
                        mpStartWhenPrepared = false;
                        mp3Started = false;
                        abandonMp3Focus();
                        EventBus.getDefault().post(new TtsStatus());
                    }
                    return true;
                });
                player.prepareAsync();
            } else {
                player.prepare();
                mpPrepared = true;
                mpStartWhenPrepared = false;
                if (play) {
                    startMp3();
                }
            }

            mTimer = new Timer();

            mTimer.schedule(new TimerTask() {

                @Override public void run() {
                    final MediaPlayer current = mp;
                    if (current != null && mpPrepared && !isStream()) {
                        AppState.get().mp3seek = current.getCurrentPosition();
                    }
                    //LOG.d("Run timer-task");
                    EventBus.getDefault()
                            .post(new TtsStatus());
                }

                ;
            }, 1000, 1000);

        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public MediaPlayer getMP() {
        return mp;
    }

    /** Whether the player can be asked its position and length: loaded, and not a stream. */
    public boolean isMp3Seekable() {
        return mp != null && mpPrepared && !isStream();
    }

    public void mp3Destroy() {
        abandonMp3Focus();
        final MediaPlayer player = mp;
        mpStartWhenPrepared = false;
        mp3Started = false;
        if (player != null) {
            mp = null;
            try {
                if (mpPrepared) {
                    player.stop();
                }
            } catch (IllegalStateException e) {
                LOG.e(e);
            }
            mpPrepared = false;
            player.reset();
            player.release();
            if (mTimer != null) {
                mTimer.purge();
                mTimer.cancel();
                mTimer = null;
            }
        }
        LOG.d("mp3Desproy");
    }

    public void mp3Next() {
        mp3Step(1);
    }

    public void mp3Prev() {
        mp3Step(-1);
    }

    /** Five seconds on or back in a file; the next or the previous station of a stream. */
    private void mp3Step(int step) {
        if (isStream()) {
            final StreamPlaylist.Entry entry = StreamPlaylist.neighbour(BookCSS.get().mp3BookPathGet(), step);
            if (entry != null) {
                playStream(entry);
            }
            return;
        }
        final MediaPlayer player = mp;
        if (player != null && mpPrepared) {
            player.seekTo(player.getCurrentPosition() + step * 5 * 1000);
        }
    }

    /** Plays a station of the internet radio in the audio player. */
    public void playStream(StreamPlaylist.Entry entry) {
        StreamPlaylist.playing(entry);
        BookCSS.get().mp3BookPath(entry.url);
        AppState.get().mp3seek = 0;
        loadMP3(entry.url, true);
        EventBus.getDefault().post(new TtsStatus());
        TTSNotification.showLast();
    }

    /** Whether the audio player plays a stream from the network rather than a file. */
    public boolean isStream() {
        return StreamPlaylist.isStream(BookCSS.get().mp3BookPathGet());
    }

    /** Plays the audio file or the radio, never pauses it; false when TTS speaks instead. */
    public boolean isMp3Play() {
        if (!isMp3()) {
            return false;
        }
        if (mp == null) {
            loadMP3(BookCSS.get().mp3BookPathGet());
        }
        if (mp == null) {
            return false;
        }
        if (!isPlaying()) {
            startMp3();
        }
        TTSNotification.showLast();
        return true;
    }

    /** Pauses the audio file or the radio, never plays it; false when TTS speaks instead. */
    public boolean isMp3Pause() {
        if (!isMp3()) {
            return false;
        }
        pauseMp3();
        TTSNotification.showLast();
        return true;
    }

    public boolean isMp3PlayPause() {
        if (isMp3()) {
            if (mp == null) {
                loadMP3(BookCSS.get()
                               .mp3BookPathGet());
            }
            if (mp == null) {
                return false;
            }
            if (isPlaying()) {
                pauseMp3();
            } else {
                startMp3();
            }
            TTSNotification.showLast();
            return true;
        }
        return false;
    }

    public void playMp3() {
        if (mp != null) {
            startMp3();
        }
    }

    public void pauseMp3() {
        mpStartWhenPrepared = false;
        mp3Started = false;
        if (mp != null && mpPrepared) {
            mp.pause();
        }
        abandonMp3Focus();
    }

    // Unless it is to mix with other apps, the audio file player takes the sound the way a music
    // player does: other apps pause while it plays, and it pauses for a call or for music another
    // app starts - and plays on after a call, or quietly under a notification.
    private Object mp3FocusRequest;
    private boolean mp3HasFocus;
    private boolean mp3PausedForFocus;

    private final AudioManager.OnAudioFocusChangeListener mp3FocusListener = focusChange -> {
        LOG.d("mp3 onAudioFocusChange", focusChange);
        if (mp == null) {
            return;
        }
        try {
            if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                mp.setVolume(1f, 1f);
                if (mp3PausedForFocus) {
                    mp3PausedForFocus = false;
                    mp.start();
                }
            } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                mp.setVolume(0.2f, 0.2f);
            } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                if (mp3Started) {
                    mp3PausedForFocus = true;
                    mp.pause();
                }
            } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                // Another player has it for good: stop, and leave it to the reader to start again
                mp3PausedForFocus = false;
                pauseMp3();
            }
            EventBus.getDefault().post(new TtsStatus());
            TTSNotification.showLast();
        } catch (Exception e) {
            LOG.e(e);
        }
    };

    private void startMp3() {
        if (mp == null) {
            return;
        }
        if (!mpPrepared) {
            mpStartWhenPrepared = true; // starts once the stream is ready
            return;
        }
        mp3PausedForFocus = false;
        if (!AppState.get().mixWithOtherApps && !requestMp3Focus()) {
            LOG.d("mp3 audio focus refused");
            return;
        }
        mp.setVolume(1f, 1f);
        mp.start();
        mp3Started = true;
    }

    private boolean requestMp3Focus() {
        if (mp3HasFocus) {
            return true;
        }
        try {
            final AudioManager am = (AudioManager) LibreraApp.context.getSystemService(Context.AUDIO_SERVICE);
            final int result;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (mp3FocusRequest == null) {
                    mp3FocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                                                             .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                                                             .build())
                            .setOnAudioFocusChangeListener(mp3FocusListener)
                            .build();
                }
                result = am.requestAudioFocus((AudioFocusRequest) mp3FocusRequest);
            } else {
                result = am.requestAudioFocus(mp3FocusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
            mp3HasFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception e) {
            LOG.e(e);
            // Better to play along with the others than not to play at all
            return true;
        }
        return mp3HasFocus;
    }

    private void abandonMp3Focus() {
        mp3PausedForFocus = false;
        if (!mp3HasFocus) {
            return;
        }
        mp3HasFocus = false;
        try {
            final AudioManager am = (AudioManager) LibreraApp.context.getSystemService(Context.AUDIO_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                am.abandonAudioFocusRequest((AudioFocusRequest) mp3FocusRequest);
            } else {
                am.abandonAudioFocus(mp3FocusListener);
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /** The mix setting changed: give the sound back now, or take it for a file playing. */
    public void mixChanged() {
        if (AppState.get().mixWithOtherApps) {
            // the voice too: it takes the sound again only when reading starts with this off
            try {
                TTSService.abandonAudioFocusCompat();
            } catch (Exception e) {
                LOG.e(e);
            }
            abandonMp3Focus();
            if (mp != null) {
                mp.setVolume(1f, 1f);
            }
        } else if (mp != null && mpPrepared && mp3Started) {
            requestMp3Focus();
        }
    }

    public boolean isMp3() {
        return TxtUtils.isNotEmpty(BookCSS.get()
                                          .mp3BookPathGet());
    }

    public void seekTo(int i) {
        if (mp != null && mpPrepared && !isStream()) {
            mp.seekTo(i);
        }

    }

}
