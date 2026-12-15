package com.foobnix.tts;

import android.app.Activity;
import android.speech.tts.TextToSpeech.EngineInfo;
import android.speech.tts.Voice;
import android.widget.TextView;
import android.widget.Toast;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.view.MyPopupMenu;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The engine, language and voice rows of the TTS dialog. Each is the system default until
 * another is picked, and can be put back to it: the choices live in AppState and TTSEngine
 * applies them each time it binds an engine.
 */
public class TtsVoicePicker {

    private static final String WAIT = "…";
    private static final int LONG_LIST = 10;

    private final Activity activity;
    private final TextView engineView;
    private final TextView languageView;
    private final TextView voiceView;
    /** Answers for an older state of the engine are dropped when they come in late. */
    private int refreshGeneration;

    public TtsVoicePicker(Activity activity, TextView engineView, TextView languageView, TextView voiceView) {
        this.activity = activity;
        this.engineView = engineView;
        this.languageView = languageView;
        this.voiceView = voiceView;

        engineView.setOnClickListener(v -> showEngines());
        languageView.setOnClickListener(v -> showLanguages());
        voiceView.setOnClickListener(v -> showVoices());
    }

    /** Binds the engine if it is not yet, and shows what it reads in. */
    public void bind() {
        TTSEngine.get().getTTS(status -> refresh());
        refresh();
    }

    /** Binds the engine again, for the choices just changed, and shows them once it is bound. */
    public void rebind() {
        engineView.setText(WAIT);
        languageView.setText(WAIT);
        voiceView.setText(WAIT);
        refreshGeneration++;
        TTSEngine.get().rebind(status -> refresh());
    }

    public void refresh() {
        final TTSEngine tts = TTSEngine.get();
        final int generation = ++refreshGeneration;
        engineView.setText(tts.isInit() ? tts.getCurrentEngineName() : WAIT);
        if (!tts.isInitialized()) {
            languageView.setText(WAIT);
            voiceView.setText(WAIT);
            return;
        }
        // The voice and its language come over Binder with the engine's whole list of voices
        background(() -> {
            final Locale locale = tts.getCurrentLocale();
            final Voice current = tts.getCurrentVoice();
            final String voice = current == null ? TTSEngine.UNKNOWN : TTSEngine.voiceName(activity, current, locale);
            engineView.post(() -> {
                if (generation != refreshGeneration) {
                    return;
                }
                languageView.setText(locale == null ? TTSEngine.UNKNOWN : TTSEngine.displayName(locale));
                voiceView.setText(voice);
            });
        });
    }

    private void showEngines() {
        final List<EngineInfo> engines = TTSEngine.get().getEngines();
        final String chosen = AppState.get().ttsEngine;
        final MyPopupMenu menu = new MyPopupMenu(activity, engineView);

        String systemDefault = activity.getString(R.string.system_default);
        try {
            final String defaultPackage = TTSEngine.get().ttsEngine != null ? TTSEngine.get().ttsEngine.getDefaultEngine() : null;
            for (EngineInfo info : engines) {
                if (info.name.equals(defaultPackage)) {
                    systemDefault += " (" + TTSEngine.engineToString(info) + ")";
                    break;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        MyPopupMenu.Menu last = mark(menu.getMenu().add(systemDefault), TxtUtils.isEmpty(chosen));
        last.setOnMenuItemClickListener(item -> {
            pickEngine("");
            return false;
        }).lineBelow();
        for (final EngineInfo info : engines) {
            last = mark(menu.getMenu().add(TTSEngine.engineToString(info)), info.name.equals(chosen));
            last.setOnMenuItemClickListener(item -> {
                pickEngine(info.name);
                return false;
            });
        }
        // A line between the engines and the system's settings for them
        last.lineBelow();
        menu.getMenu().add(R.string.system_tts_settings).setOnMenuItemClickListener(item -> {
            try {
                TTSService.openSettingsIntent(activity);
            } catch (Exception e) {
                Toast.makeText(activity, R.string.msg_unexpected_error, Toast.LENGTH_LONG).show();
                LOG.e(e);
            }
            return false;
        });
        menu.show();
    }

    private void pickEngine(String pkg) {
        final AppState state = AppState.get();
        if (pkg.equals(state.ttsEngine)) {
            return;
        }
        state.ttsEngine = pkg;
        // Voices are named by each engine its own way; a language may be spoken by the next one
        state.ttsVoice = "";
        rebind();
    }

    private void showLanguages() {
        if (!TTSEngine.get().isInitialized()) {
            return;
        }
        background(() -> {
            final Map<String, String> languages = TTSEngine.get().getInstalledLanguages();
            engineView.post(() -> {
                if (activity.isFinishing()) {
                    return;
                }
                final String chosen = AppState.get().ttsLanguage;
                final MyPopupMenu menu = new MyPopupMenu(activity, languageView);
                mark(menu.getMenu().add(R.string.system_default), TxtUtils.isEmpty(chosen)).setOnMenuItemClickListener(item -> {
                    pickLanguage("");
                    return false;
                });
                int position = -1;
                int index = 1;
                for (final Map.Entry<String, String> language : languages.entrySet()) {
                    final boolean taken = language.getKey().equals(chosen);
                    if (taken) {
                        position = index;
                    }
                    index++;
                    mark(menu.getMenu().add(language.getValue()), taken).setOnMenuItemClickListener(item -> {
                        pickLanguage(language.getKey());
                        return false;
                    });
                }
                menu.show(position == -1 ? -1 : position + 1, languages.size() > LONG_LIST);
            });
        });
    }

    private void pickLanguage(String tag) {
        final AppState state = AppState.get();
        if (tag.equals(state.ttsLanguage) && TxtUtils.isEmpty(state.ttsVoice)) {
            return;
        }
        state.ttsLanguage = tag;
        state.ttsVoice = "";
        rebind();
    }

    private void showVoices() {
        if (!TTSEngine.get().isInitialized()) {
            return;
        }
        background(() -> {
            final Locale locale = TTSEngine.get().getCurrentLocale();
            final List<Voice> voices = TTSEngine.voicesOf(TTSEngine.get().getInstalledVoices(), locale);
            engineView.post(() -> {
                if (activity.isFinishing()) {
                    return;
                }
                final String chosen = AppState.get().ttsVoice;
                final MyPopupMenu menu = new MyPopupMenu(activity, voiceView);
                mark(menu.getMenu().add(R.string.system_default), TxtUtils.isEmpty(chosen)).setOnMenuItemClickListener(item -> {
                    pickVoice(null);
                    return false;
                });
                int position = -1;
                for (int i = 0; i < voices.size(); i++) {
                    final Voice voice = voices.get(i);
                    final boolean taken = voice.getName().equals(chosen);
                    if (taken) {
                        position = i + 1;
                    }
                    mark(menu.getMenu().add(TTSEngine.voiceName(activity, voice, locale)), taken).setOnMenuItemClickListener(item -> {
                        pickVoice(voice);
                        return false;
                    });
                }
                menu.show(position == -1 ? -1 : position + 1, voices.size() > LONG_LIST);
            });
        });
    }

    private void pickVoice(Voice voice) {
        final AppState state = AppState.get();
        if (voice == null) {
            if (TxtUtils.isEmpty(state.ttsVoice)) {
                return;
            }
            // Back to the default voice of the language read in now
            state.ttsVoice = "";
        } else {
            if (voice.getName().equals(state.ttsVoice)) {
                return;
            }
            state.ttsVoice = voice.getName();
            final Locale locale = TTSEngine.normalize(voice.getLocale());
            if (locale != null) {
                state.ttsLanguage = locale.toLanguageTag();
            }
        }
        rebind();
    }

    private static MyPopupMenu.Menu mark(MyPopupMenu.Menu row, boolean taken) {
        // In front of the name: a long name, ellipsized, would push a mark after it out of sight
        return taken ? row.setIcon(R.drawable.glyphicons_739_check) : row;
    }

    private static void background(Runnable run) {
        new Thread(() -> {
            try {
                run.run();
            } catch (Exception e) {
                LOG.e(e);
            }
        }, "@T TtsVoicePicker").start();
    }
}
