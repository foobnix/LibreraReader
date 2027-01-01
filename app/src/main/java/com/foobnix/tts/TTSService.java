package com.foobnix.tts;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.PendingIntent.CanceledException;
import android.app.Service;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioManager.OnAudioFocusChangeListener;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.PowerManager.WakeLock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeech.OnUtteranceCompletedListener;
import android.speech.tts.UtteranceProgressListener;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.view.KeyEvent;

import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;
import androidx.media.session.MediaButtonReceiver;

import com.foobnix.LibreraApp;
import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.ui2.AppDB;
import com.foobnix.pdf.info.IMG;
import com.foobnix.dao2.FileMeta;
import com.foobnix.android.utils.Vibro;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppData;
import org.ebookdroid.droids.mupdf.codec.TextWord;
import org.ebookdroid.common.settings.SettingsManager;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.sys.ImageExtractor;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.common.settings.books.SharedBooks;
import org.ebookdroid.core.codec.AbstractCodecContext;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.droids.foliate.codec.FoliateDocument;
import org.greenrobot.eventbus.EventBus;

import java.io.IOException;
import java.util.Arrays;
import androidx.media.MediaBrowserServiceCompat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@TargetApi(Build.VERSION_CODES.O) public class TTSService extends MediaBrowserServiceCompat {
    public static final String EXTRA_PATH = "EXTRA_PATH";
    public static final String EXTRA_ANCHOR = "EXTRA_ANCHOR";
    public static final String EXTRA_ANCHOR_OCCURRENCE = "EXTRA_ANCHOR_OCCURRENCE";
    public static final String EXTRA_INT = "INT";
    private static final String TAG = "TTSService";
    public static String ACTION_PLAY_CURRENT_PAGE = "ACTION_PLAY_CURRENT_PAGE";
    private final BroadcastReceiver blueToothReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            LOG.d("blueToothReceiver", intent);
            stopMediaSesstionAndReleaweWakeLock();
            TTSNotification.showLast();
        }
    };
    int width;
    int height;
    AudioManager mAudioManager;
    MediaSessionCompat mMediaSessionCompat;

    private static volatile MediaSessionCompat sessionRef;
    private static volatile TTSService serviceRef;

    public static void abandonAudioFocusCompat() {
        final TTSService service = serviceRef;
        if (service == null || service.mAudioManager == null) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (service.audioFocusRequest != null) {
                    service.mAudioManager.abandonAudioFocusRequest(
                            (AudioFocusRequest) service.audioFocusRequest);
                }
            } else {
                service.mAudioManager.abandonAudioFocus(service.listener);
            }
            LOG.d(TAG, "audio focus abandoned");
        } catch (Exception e) {
            LOG.e(e);
        }
    }


    private static final double CHARS_PER_SECOND = 15.0;

    private static final long MIN_PAGE_MS = 1_500L;
    private static final long MAX_PAGE_MS = 30 * 60 * 1_000L;

    private static volatile long pageStartMs = 0;
    private static volatile long avgPageMs = 0;
    private static volatile int lastPageChars = 0;

    static void onPageSpeechStarted(String text) {
        pageStartMs = System.currentTimeMillis();
        lastPageChars = text != null ? text.length() : 0;
    }

    static void onPageSpeechFinished() {
        final long start = pageStartMs;
        if (start <= 0) {
            return;
        }
        final long elapsed = System.currentTimeMillis() - start;
        if (elapsed < MIN_PAGE_MS || elapsed > MAX_PAGE_MS) {
            return;
        }
        // Exponential moving average so the estimate settles quickly but still adapts when the
        // speech rate changes mid-book.
        avgPageMs = avgPageMs <= 0 ? elapsed : (avgPageMs * 3 + elapsed) / 4;
        LOG.d(TAG, "page spoken in", elapsed, "avg", avgPageMs);
    }

    private static long estimatedPageMs() {
        if (avgPageMs > 0) {
            return avgPageMs;
        }
        if (lastPageChars > 0) {
            float speed = AppState.get().ttsSpeed;
            if (speed <= 0) {
                speed = 1f;
            }
            return (long) (lastPageChars / (CHARS_PER_SECOND * speed) * 1000);
        }
        return 0;
    }

    static long bookDurationMs() {
        final long perPage = estimatedPageMs();
        final int pages = AppSP.get().lastBookPageCount;
        if (perPage <= 0 || pages <= 0) {
            return 0;
        }
        return perPage * pages;
    }
    boolean isActivated;
    boolean isPlaying;
    Object audioFocusRequest;
    volatile boolean isStartForeground = false;
    CodecDocument cache;
    String path;
    String layout;
    // Only the page asked for last is spoken, when a page's text comes back from another thread
    volatile int playRequest;
    // Opening a book lays all of it out, which on a big one takes long enough for Android to call
    // the app not responding. Not the shared single executor: the reader renders its pages there.
    final ExecutorService bookExecutor = Executors.newSingleThreadExecutor();
    final Handler mainHandler = new Handler(Looper.getMainLooper());
    int emptyPageCount = 0;
    final OnAudioFocusChangeListener listener = new OnAudioFocusChangeListener() {
        @Override public void onAudioFocusChange(int focusChange) {
            LOG.d("onAudioFocusChange", focusChange);
            if (AppState.get().isEnableAccessibility) {
                return;
            }

            // Reading pauses for a call or another app's sound, as a music player does: the focus
            // is only taken when the voice is not to mix with other apps (requestAudioFocus).
            if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                LOG.d("Ingore Duck");
                return;
            }

            if (focusChange < 0) {
                isPlaying = TTSEngine.get()
                                     .isPlaying();
                LOG.d("onAudioFocusChange", "Is playing", isPlaying);
                stopMediaSesstionAndReleaweWakeLock();
                TTSNotification.showLast();
            } else {
                if (isPlaying) {
                    playPage("", AppSP.get().lastBookPage, null);
                }
            }
        }
    };
    private WakeLock wakeLock;
    private static final long WAKE_LOCK_TIMEOUT = 2 * 60 * 1000L; // 2 min timeout per page

    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(
                                                                                                   new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                                                                                                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                                                                                                                .setLegacyStreamType(AudioManager.STREAM_MUSIC)
                                                                                                                                .build())
                                                                                           .setAcceptsDelayedFocusGain(
                                                                                                   true)
                                                                                           .setWillPauseWhenDucked(
                                                                                                   false)
                                                                                           .setOnAudioFocusChangeListener(
                                                                                                   listener)
                                                                                           .build();
        }
    }

    public TTSService() {
        LOG.d(TAG, "Create constructor");
    }

    /**
     * A button on the home screen. The app is in the background there, where Android refuses to
     * start a plain service, so it has to be a foreground one - which onStartCommand makes it on
     * its first line, whatever the action.
     */
    public static PendingIntent widgetIntent(Context context, String action) {
        final Intent intent = new Intent(action, null, context, TTSService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return PendingIntent.getForegroundService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        }
        return PendingIntent.getService(context, 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    public static void playLastBook() {
        playBookPage(AppSP.get().lastBookPage, AppSP.get().lastBookPageCount, AppSP.get().lastBookPath, "",
                AppSP.get().lastBookWidth, AppSP.get().lastBookHeight, AppSP.get().lastFontSize, AppSP.get().lastBookTitle);
    }

    public static void updateTimer() {
        TempHolder.get().timerFinishTime = System.currentTimeMillis() + AppState.get().ttsTimer * 60 * 1000;
        LOG.d("Update-timer", TempHolder.get().timerFinishTime, AppState.get().ttsTimer);
    }

    public static void openSettingsIntent(Context a) {
        TTSEngine.get()
                 .stop();
        TTSEngine.get()
                 .stopDestroy();

        Intent intent = new Intent();
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setAction("com.android.settings.TTS_SETTINGS");
        a.startActivity(intent);
    }

    /** Whether the notification permission was asked for in this run of the app. */
    private static boolean notificationsAsked;

    public static boolean isTTSGranted(Context context) {
        // Reading aloud does not need the notification permission: the player's notification is
        // a media one, which Android 13+ shows without it. Waiting for it left a play press -
        // a headset key above all - doing nothing at all. It is asked for once, on a screen,
        // and reading starts whatever the answer.
        if (Build.VERSION.SDK_INT >= 33 && !notificationsAsked && context instanceof Activity
                && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            notificationsAsked = true;
            ActivityCompat.requestPermissions((Activity) context,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 11);
        }
        if (TTSEngine.get()
                     .hasUnknownLanguage()) {
            openSettingsIntent(context);
            return false;
        }
        return true;
    }

    public static void playPause(Context context, DocumentController controller) {

        if (!isTTSGranted(context)) {
            return;
        }

        if (TTSEngine.get()
                     .isPlaying()) {
            PendingIntent next = PendingIntent.getService(context, 0,
                    new Intent(TTSNotification.TTS_PAUSE, null, context, TTSService.class),
                    PendingIntent.FLAG_IMMUTABLE);
            try {
                next.send();
            } catch (CanceledException e) {
                LOG.d(e);
            }
        } else {
            if (controller != null) {
                TTSService.playBookPage(controller.getCurentPageFirst1() - 1, controller.getPageCount(),
                        controller.getCurrentBook().getPath(), "",
                        controller.getBookWidth(), controller.getBookHeight(), BookCSS.get().fontSizeSp,
                        controller.getTitle());
            }
        }
    }

    @TargetApi(26)
    public static void playBookPage(int page, int pageCount, String path, String anchor, int width, int height,
                                    int fontSize, String title) {
        playBookPage(page, pageCount, path, anchor, 0, width, height, fontSize, title);
    }

    /**
     * @param pageCount  pages in the layout {@code page} is from; TTS remaps the page by it when its own
     *                   layout differs, so it must come with the page, not from the saved copy
     * @param occurrence which of the places on the page that have the anchor's words, from 0
     */
    @TargetApi(26)
    public static void playBookPage(int page, int pageCount, String path, String anchor, int occurrence, int width,
                                    int height, int fontSize, String title) {
        LOG.d(TAG, "playBookPage1", page, path, width, height);

        TTSEngine.get()
                 .stop(null);

        AppSP.get().lastBookWidth = width;
        AppSP.get().lastBookHeight = height;
        AppSP.get().lastFontSize = fontSize;
        AppSP.get().lastBookTitle = title;
        AppSP.get().lastBookPage = page;
        AppSP.get().lastBookPageCount = pageCount;
        // A service not running yet reloads these from the saved copy as it starts
        AppSP.get().save();

        Intent intent = playBookIntent(page, path, anchor);
        intent.putExtra(EXTRA_ANCHOR_OCCURRENCE, occurrence);

        try {
            if (Build.VERSION.SDK_INT >= 26) {
                LibreraApp.context.startForegroundService(intent);
            } else {
                LibreraApp.context.startService(intent);
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * Sent with ACTION_PLAY_CURRENT_PAGE. The service is exported, for the media buttons and the
     * car, so any app can start it; this value is known in this process only, and shows that the
     * path to open comes from the app itself.
     */
    private static final String EXTRA_TOKEN = "EXTRA_TOKEN";
    private static final String TOKEN = java.util.UUID.randomUUID().toString();

    private static Intent playBookIntent(int page, String path, String anchor) {
        Intent intent = new Intent(LibreraApp.context, TTSService.class);
        intent.setAction(TTSService.ACTION_PLAY_CURRENT_PAGE);
        intent.putExtra(EXTRA_INT, page);
        intent.putExtra(EXTRA_PATH, path);
        intent.putExtra(EXTRA_TOKEN, TOKEN);
        intent.putExtra(EXTRA_ANCHOR, anchor);
        return intent;
    }

    @Override public void onCreate() {
        super.onCreate();
        serviceRef = this;
        LOG.d(TAG, "onCreate:TTS playBookPage1");
        //startMyForeground();
        //

        //try without wakeLock
        PowerManager myPowerManager = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = myPowerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Librera:TTSServiceLock");
        wakeLock.setReferenceCounted(false);

        AppProfile.init(getApplicationContext());

        mAudioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        //mAudioManager.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);

        Intent mediaButtonIntent = new Intent(Intent.ACTION_MEDIA_BUTTON);
        PendingIntent pendingIntent1 =
                PendingIntent.getBroadcast(getApplicationContext(), 0, mediaButtonIntent, PendingIntent.FLAG_IMMUTABLE);

        mMediaSessionCompat = new MediaSessionCompat(getApplicationContext(), "Tag", null, pendingIntent1);
        mMediaSessionCompat.setFlags(
                MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mMediaSessionCompat.setCallback(new MediaSessionCompat.Callback() {
            @Override public boolean onMediaButtonEvent(Intent intent) {
                KeyEvent event = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT,
                        KeyEvent.class);

                boolean isPlaying = TTSEngine.get()
                                             .isPlaying();

                LOG.d(TAG, "onMediaButtonEvent", "isActivated", isActivated, "isPlaying", isPlaying, "event", event);

                final List<Integer> list =
                        Arrays.asList(KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                                KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE);

                // Play and pause keys mean what they say - a pause never starts reading, a
                // play never stops it; only the toggle keys turn it either way. Headphones
                // send play or pause by the state the phone reports, so this is a no-op then.
                // Only when the engine and the state the headphones were told agree: where they
                // differ - the state lags while the engine starts up - the key turns it either way.
                final boolean wrongWay = event != null && (
                        (isPlaying && reportedPlaying && event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY)
                                || (!isPlaying && !reportedPlaying
                                && (event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PAUSE
                                || event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_STOP)));

                if (event != null && KeyEvent.ACTION_DOWN == event.getAction() && !wrongWay) {
                    if (list.contains(event.getKeyCode())) {
                        LOG.d(TAG, "onMediaButtonEvent", "isPlaying", isPlaying, "isFastBookmarkByTTS",
                                AppState.get().isFastBookmarkByTTS);

                        if (AppState.get().isFastBookmarkByTTS) {
                            if (isPlaying) {
                                TTSEngine.get()
                                         .fastTTSBookmakr(getBaseContext(), AppSP.get().lastBookPath,
                                                 AppSP.get().lastBookPage + 1, AppSP.get().lastBookPageCount);
                            } else {
                                playPage("", AppSP.get().lastBookPage, null);
                            }
                        } else {
                            if (isPlaying) {
                                stopMediaSesstionAndReleaweWakeLock();
                            } else {
                                playPage("", AppSP.get().lastBookPage, null);
                            }
                        }
                    } else if (KeyEvent.KEYCODE_MEDIA_NEXT == event.getKeyCode()) {
                        playPage("", AppSP.get().lastBookPage + 1, null);
                    } else if (KeyEvent.KEYCODE_MEDIA_PREVIOUS == event.getKeyCode()) {
                        playPage("", AppSP.get().lastBookPage - 1, null);
                    }
                }

                EventBus.getDefault()
                        .post(new TtsStatus());
                TTSNotification.showLast();
                //  }
                return true;
            }

            @Override public void onPlayFromMediaId(String mediaId, Bundle extras) {
                LOG.d(TAG, "onPlayFromMediaId", mediaId);
                if (TxtUtils.isNotEmpty(mediaId) && !isKnownBook(mediaId)) {
                    LOG.d(TAG, "onPlayFromMediaId", "not a book of the library or of recent");
                    return;
                }
                if (TxtUtils.isNotEmpty(mediaId) && !mediaId.equals(AppSP.get().lastBookPath)) {
                    // Switching books: start the newly chosen one from its saved position.
                    AppSP.get().lastBookPath = mediaId;
                    // Resume where the book was left off. The position is stored in AppBook as a
                    // fraction, so it needs the page count from the library metadata to resolve.
                    int page = 0;
                    try {
                        final FileMeta meta = AppDB.get().getOrCreate(mediaId);
                        final AppBook bs = SettingsManager.getBookSettings(mediaId);
                        final Integer pages = meta != null ? meta.getPages() : null;
                        if (bs != null && pages != null && pages > 0) {
                            page = bs.getCurrentPage(pages).viewIndex;
                        }
                    } catch (Exception e) {
                        LOG.e(e);
                    }
                    // The new path makes getDC() recycle the old book's copy and open this one
                    AppSP.get().lastBookPage = page;
                }
                playPage("", AppSP.get().lastBookPage, null);
                EventBus.getDefault()
                        .post(new TtsStatus());
                TTSNotification.showLast();
            }

            @Override public void onPlay() {
                dispatchAction(TTSNotification.TTS_PLAY);
            }

            @Override public void onPause() {
                dispatchAction(TTSNotification.TTS_PAUSE);
            }

            @Override public void onStop() {
                dispatchAction(TTSNotification.TTS_STOP_DESTROY);
            }

            @Override public void onCustomAction(String action, Bundle extras) {
                if (TTSNotification.TTS_STOP_DESTROY.equals(action)) {
                    dispatchAction(TTSNotification.TTS_STOP_DESTROY);
                }
            }

            @Override public void onSkipToNext() {
                dispatchAction(TTSNotification.TTS_NEXT);
            }

            @Override public void onSkipToPrevious() {
                dispatchAction(TTSNotification.TTS_PREV);
            }

            @Override public void onSeekTo(long pos) {
                // The bar is in estimated listening time; convert it back into a page.
                final int maxPages = AppSP.get().lastBookPageCount;
                final long perPage = estimatedPageMs();
                int page = perPage > 0 ? (int) (pos / perPage) : 0;
                if (page < 0) {
                    page = 0;
                }
                if (maxPages > 0 && page > maxPages - 1) {
                    page = maxPages - 1;
                }
                LOG.d(TAG, "onSeekTo", pos, "page", page);
                playPage("", page, null);
                EventBus.getDefault()
                        .post(new TtsStatus());
                TTSNotification.showLast();
            }
        });

        Intent intent = new Intent(Intent.ACTION_MEDIA_BUTTON);
        mediaButtonIntent.setClass(this, MediaButtonReceiver.class);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        try {
            mMediaSessionCompat.setMediaButtonReceiver(pendingIntent);
        } catch (Exception e) {
            LOG.e(e);
        }

        // Publishing the token is what lets Android Auto (and the Assistant) attach to this
        // session once they have connected to the browser service.
        setSessionToken(mMediaSessionCompat.getSessionToken());
        sessionRef = mMediaSessionCompat;
        updatePlaybackState();

        // mMediaSessionCompat.setPlaybackState(new
        // PlaybackStateCompat.Builder().setActions(PlaybackStateCompat.ACTION_PLAY_PAUSE).setState(PlaybackStateCompat.STATE_CONNECTING,
        // 0, 0f).build());

        // Binding to an engine asks the system about every engine installed, and a phone slow to
        // answer kept the main thread here (ANR, 10.2.51). A track's player is made at once: the
        // key that started the service is about to use it
        if (TTSEngine.get().isMp3()) {
            TTSEngine.get().getTTS();
        } else {
            new Thread(() -> TTSEngine.get().getTTS(), "@T TTS bind").start();
        }

        if (Build.VERSION.SDK_INT >= 24) {
            MediaPlayer mp = new MediaPlayer();
            try {
                final AssetFileDescriptor afd = getAssets().openFd("silence.mp3");
                mp.setDataSource(afd);
                // started once it is ready: started at once, it went to its error state instead
                mp.setOnPreparedListener(MediaPlayer::start);
                mp.prepareAsync();
                // Released when done: left to the garbage collector, its finalizer releases it,
                // and that can take over 10 s and kill the app (TimeoutException in
                // MediaPlayer.finalize)
                mp.setOnCompletionListener(player -> {
                    try {
                        afd.close();
                    } catch (IOException e) {
                        LOG.e(e);
                    }
                    player.release();
                });
                mp.setOnErrorListener((player, what, extra) -> {
                    try {
                        afd.close();
                    } catch (IOException e) {
                        LOG.e(e);
                    }
                    player.release();
                    return true;
                });

                LOG.d("silence");
            } catch (IOException e) {
                LOG.d("silence error");
                LOG.e(e);
                mp.release();
            }
        }

        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECT_REQUESTED);
        filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        registerReceiver(blueToothReceiver, filter);
    }

    @Override public IBinder onBind(Intent intent) {
        // MediaBrowserServiceCompat handles the browser-service binding itself; returning null
        // here would stop Android Auto from ever connecting.
        return super.onBind(intent);
    }

    private static final String MEDIA_ROOT_ID = "librera_tts_root";
    /**
     * Browse items travel to Android Auto over a Binder transaction with a ~1MB ceiling, and each
     * item carries a cover bitmap, so the recent list is capped and the covers kept small.
     */
    private static final int MAX_BROWSE_ITEMS = 20;
    private static final int BROWSE_COVER_PX = 128;

    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        LOG.d(TAG, "onGetRoot", clientPackageName, clientUid);
        if (!MediaBrowserCallers.isAllowed(this, clientPackageName, clientUid)) {
            LOG.d(TAG, "onGetRoot", "refused");
            return null;
        }
        return new BrowserRoot(MEDIA_ROOT_ID, null);
    }

    /** A book of the library or of recent, by the path the browse list gives it, and no file of the app's own. */
    private boolean isKnownBook(String path) {
        try {
            if (!path.startsWith("content:") && ExtUtils.isInAppDataDir(this, new java.io.File(path))) {
                return false;
            }
            final FileMeta book = AppDB.get().load(path);
            if (book != null && Boolean.TRUE.equals(book.getIsSearchBook())) {
                return true;
            }
            for (FileMeta recent : AppData.get().getAllRecent(true)) {
                if (path.equals(recent.getPath())) {
                    return true;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return false;
    }

    @Override public void onLoadChildren(String parentId,
            Result<List<MediaBrowserCompat.MediaItem>> result) {
        if (!MEDIA_ROOT_ID.equals(parentId)) {
            result.sendResult(new ArrayList<MediaBrowserCompat.MediaItem>());
            return;
        }
        // Reading the database and decoding covers is far too slow for the main thread, so the
        // result is detached and delivered once the list is built.
        result.detach();
        new Thread(new Runnable() {
            @Override public void run() {
                result.sendResult(loadRecentBooks());
            }
        }, "tts-browse").start();
    }

    private List<MediaBrowserCompat.MediaItem> loadRecentBooks() {
        final List<MediaBrowserCompat.MediaItem> items = new ArrayList<>();
        try {
            final List<FileMeta> recent = AppData.get().getAllRecent(true);
            if (recent == null) {
                return items;
            }
            for (FileMeta meta : recent) {
                if (items.size() >= MAX_BROWSE_ITEMS) {
                    break;
                }
                if (meta == null || TxtUtils.isEmpty(meta.getPath())) {
                    continue;
                }
                final String path = meta.getPath();

                String title = meta.getTitle();
                if (TxtUtils.isEmpty(title)) {
                    title = ExtUtils.getFileName(path);
                }

                final MediaDescriptionCompat.Builder description = new MediaDescriptionCompat.Builder()
                        .setMediaId(path)
                        .setTitle(title)
                        .setSubtitle(meta.getAuthor());

                final Bitmap cover = loadCover(path);
                if (cover != null) {
                    description.setIconBitmap(cover);
                }

                items.add(new MediaBrowserCompat.MediaItem(description.build(),
                        MediaBrowserCompat.MediaItem.FLAG_PLAYABLE));
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        LOG.d(TAG, "loadRecentBooks", items.size());
        return items;
    }

    private Bitmap loadCover(String path) {
        try {
            return IMG.getCoverPageWithEffect(getApplicationContext(), path, null)
                      .submit(BROWSE_COVER_PX, BROWSE_COVER_PX)
                      .get();
        } catch (Throwable e) {
            LOG.d(TAG, "loadCover failed", path);
            return null;
        }
    }

    public boolean startMyForeground() {
        // Every startForegroundService() needs its startForeground(), and the service can have
        // stopped being one without being destroyed - closing it stops the foreground first, and
        // a play pressed straight after reaches the same instance before it is gone. Android then
        // kills the app for a service that never started.
        if (!isStartForeground || (Build.VERSION.SDK_INT >= 29
                && getForegroundServiceType() == ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE)) {
            startServiceWithNotification();
            isStartForeground = true;
        }
        return isStartForeground;
    }

    private String placeholderText() {
        try {
            final String path = AppSP.get().lastBookPath;
            if (TxtUtils.isNotEmpty(path)) {
                return ExtUtils.getFileName(path);
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return getString(R.string.please_wait);
    }

    private void startServiceWithNotification() {
        PendingIntent stopDestroy = PendingIntent.getService(this, 0,
                new Intent(TTSNotification.TTS_STOP_DESTROY, null, this, TTSService.class),
                PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, TTSNotification.CHANNEL_PLAYBACK) //
                                                                                                  .setSmallIcon(
                                                                                                          R.drawable.ic_notification_librera) //
                                                                                                  .setContentTitle(
                                                                                                          Apps.getApplicationName(
                                                                                                                  this)) //
                                                                                                  .setContentText(
                                                                                                          placeholderText())
                                                                                                  .addAction(
                                                                                                          R.drawable.glyphicons_599_menu_close,
                                                                                                          getString(
                                                                                                                  R.string.stop),
                                                                                                          stopDestroy)//
                                                                                                  .setPriority(
                                                                                                          NotificationCompat.PRIORITY_DEFAULT)//
                                                                                                  .build();

//        if (Build.VERSION.SDK_INT >= 29) {
//            startForeground(TTSNotification.NOT_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
//        } else {
//            startForeground(TTSNotification.NOT_ID, notification);
//
//        }
        ServiceCompat.startForeground(this, TTSNotification.NOT_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    }

    public static boolean isServiceRunning(Class<?> serviceClass, Context context) {
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
            if (serviceClass.getName()
                            .equals(service.service.getClassName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The start the service has seen last. It stops with that one, never with a plain stopSelf():
     * that also drops a play pressed a moment ago whose start is still on its way, and Android
     * then kills the app for a foreground service that never came to the foreground
     * (ForegroundServiceDidNotStartInTimeException from TTSService.playBookPage).
     */
    private volatile int lastStartId;

    @TargetApi(Build.VERSION_CODES.ICE_CREAM_SANDWICH_MR1) @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;

        // No intent: the system starting the service again after its process was gone. There is
        // nothing to read then, and from Android 12 a service may not come to the foreground from
        // the background - trying crashed the app - so it stops instead, not to be started again.
        if (intent == null && !TTSEngine.get().isPlaying()) {
            LOG.d(TAG, "onStartCommand", "restarted without an intent: stop");
            stopSelf(lastStartId);
            return START_NOT_STICKY;
        }

        try {
            startMyForeground();
        } catch (Exception e) {
            // The system refused the foreground (ForegroundServiceStartNotAllowedException): the
            // service goes on as an ordinary one rather than taking the app down
            LOG.e(e);
            isStartForeground = false;
        }

        LOG.d(TAG, "onStartCommand", intent);
        if (intent == null) {
            return START_STICKY;
        }

        updateTimer();
        MediaButtonReceiver.handleIntent(mMediaSessionCompat, intent);

        LOG.d(TAG, "onStartCommand", intent.getAction());
        if (intent.getExtras() != null) {
            LOG.d(TAG, "onStartCommand", intent.getAction(), intent.getExtras());
            for (String key : intent.getExtras()
                                    .keySet()) {
                LOG.d(TAG, key, "=>", intent.getExtras()
                                            .get(key));
            }
        }

        if (TTSNotification.TTS_STOP_DESTROY.equals(intent.getAction())) {
            TTSEngine.get()
                     .mp3Destroy();
            BookCSS.get()
                   .mp3BookPath(null);
            AppState.get().mp3seek = 0;
            stopMediaSesstionAndReleaweWakeLock();

            TTSEngine.get()
                     .stopDestroy();

            // stopMediaSesstionAndReleaweWakeLock() keeps the session active for a paused
            // player; closing has to end it, or the system keeps showing the media controls.
            try {
                mMediaSessionCompat.setPlaybackState(new PlaybackStateCompat.Builder()
                        .setState(PlaybackStateCompat.STATE_STOPPED, 0, 0f)
                        .build());
                mMediaSessionCompat.setActive(false);
            } catch (Exception e) {
                LOG.e(e);
            }

            EventBus.getDefault()
                    .post(new TtsStatus());

            TTSNotification.hideNotification();
            stopForeground(true);
            isStartForeground = false;
            stopSelf(lastStartId);

            return START_STICKY;
        }

        if (TTSNotification.TTS_PLAY_PAUSE.equals(intent.getAction())) {

            if (TTSEngine.get()
                         .isMp3PlayPause()) {
                return START_STICKY;
            }

            if (TTSEngine.get()
                         .isPlaying()) {
                stopMediaSesstionAndReleaweWakeLock();
            } else {
                playPage("", AppSP.get().lastBookPage, null);
            }
            TTSNotification.showLast();
        }
        if (TTSNotification.TTS_PAUSE.equals(intent.getAction())) {

            // pause pauses and play plays: sent twice, or late, neither turns into the other
            if (TTSEngine.get()
                         .isMp3Pause()) {
                return START_STICKY;
            }

            stopMediaSesstionAndReleaweWakeLock();
            TTSNotification.showLast();
        }

        if (TTSNotification.TTS_PLAY.equals(intent.getAction())) {

            if (TTSEngine.get()
                         .isMp3Play()) {

                return START_STICKY;
            }

            playPage("", AppSP.get().lastBookPage, null);
            TTSNotification.showLast();
        }
        if (TTSNotification.TTS_NEXT.equals(intent.getAction())) {

            if (TTSEngine.get()
                         .isMp3()) {
                TTSEngine.get()
                         .mp3Next();
                return START_STICKY;
            }

            AppSP.get().lastBookParagraph = 0;
            playPage("", AppSP.get().lastBookPage + 1, null);
        }
        if (TTSNotification.TTS_PREV.equals(intent.getAction())) {

            if (TTSEngine.get()
                         .isMp3()) {
                TTSEngine.get()
                         .mp3Prev();
                return START_STICKY;
            }

            AppSP.get().lastBookParagraph = 0;
            //stopMediaSesstionAndReleaweWakeLock();
            playPage("", AppSP.get().lastBookPage - 1, null);
        }

        if (ACTION_PLAY_CURRENT_PAGE.equals(intent.getAction())
                && !TOKEN.equals(intent.getStringExtra(EXTRA_TOKEN))) {
            LOG.d(TAG, "onStartCommand", "not from the app itself: ignored");
            if (!TTSEngine.get().isPlaying()) {
                stopForeground(true);
                isStartForeground = false;
                stopSelf(lastStartId);
            }
            return START_NOT_STICKY;
        }

        if (ACTION_PLAY_CURRENT_PAGE.equals(intent.getAction())) {
            if (TTSEngine.get()
                         .isMp3Play()) {
                TTSNotification.show(AppSP.get().lastBookPath, -1, -1);
                return START_STICKY;
            }

            int pageNumber = intent.getIntExtra(EXTRA_INT, -1);
            AppSP.get().lastBookPath = intent.getStringExtra(EXTRA_PATH);
            String anchor = intent.getStringExtra(EXTRA_ANCHOR);
            anchorOccurrence = intent.getIntExtra(EXTRA_ANCHOR_OCCURRENCE, 0);

            if (pageNumber != -1) {
                playPage("", pageNumber, anchor);
            }
        }

        EventBus.getDefault()
                .post(new TtsStatus());

        return START_STICKY;
    }

    private void stopMediaSesstionAndReleaweWakeLock() {
        // A page still being prepared must not start speaking after this
        playRequest++;
        ReadingHighlight.clear();
        TTSEngine.get()
                 .stop(mMediaSessionCompat);
        releaseWakeLock();
        updatePlaybackState();
        EventBus.getDefault()
                .post(new TtsStatus());
    }

    public CodecDocument getDC() {
        try {
            final FoliateDocument reader = FoliateDocument.current();
            if (reader != null) {
                return reader;
            }

            final String currentLayout = layoutKey(AppSP.get().lastBookPath);
            if (AppSP.get().lastBookPath != null && AppSP.get().lastBookPath.equals(
                    path) && cache != null && currentLayout.equals(layout)) {
                LOG.d(TAG, "CodecDocument from cache", AppSP.get().lastBookPath);
                return cache;
            }
            if (cache != null) {
                cache.recycle();
                cache = null;
            }
            path = AppSP.get().lastBookPath;
            LOG.d(TAG, "CodecDocument", "loadingCancelled", TempHolder.get().loadingCancelled);
            // The reader's cancel is not this copy's: it is set each time the app goes to the
            // background, and a conversion it stops leaves a book of one page to read from
            cache = TempHolder.get().loadingCancelled.ignoredWhile(() -> {
                final CodecDocument dc = ImageExtractor.singleCodecContext(AppSP.get().lastBookPath, "");
                if (dc != null) {
                    dc.getPageCount(AppSP.get().lastBookWidth, AppSP.get().lastBookHeight, BookCSS.get().fontSizeSp);
                }
                return dc;
            });
            if (cache == null) {
                TTSNotification.hideNotification();
                return null;
            }
            layout = currentLayout;
            LOG.d(TAG, "CodecDocument new", AppSP.get().lastBookPath, AppSP.get().lastBookWidth,
                    AppSP.get().lastBookHeight);
            return cache;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    /**
     * Whatever makes this copy's pages differ from the reader's: the page it is laid out on, the
     * book file itself, and the settings the converters make the book with - the same ones the
     * reader's copy was made with, so a change to any of them makes the copy again.
     */
    private static String layoutKey(String path) {
        final AppState state = AppState.get();
        final BookCSS css = BookCSS.get();
        // a sum of the sides would not see the screen turned
        return AppSP.get().lastBookWidth + "x" + AppSP.get().lastBookHeight + "|" + css.fontSizeSp + "|"
                + css.toCssString(path).hashCode() + "|" + AbstractCodecContext.getFileNameSalt(path) + "|"
                + state.isShowFooterNotesInText + state.isReferenceMode + state.isShowPageNumbers
                + state.isBionicMode + state.enableImageScale + state.textReplacementHash + state.isPreText
                + state.isCharacterEncoding + state.characterEncoding + css.isAutoHypens + css.documentStyle
                + css.isEnableBBCode + css.isCapitalLetter + AppSP.get().hypenLang + AppSP.get().isDouble;
    }

    /**
     * Token of the running session, or null when the service is not up. Used by TTSNotification.
     */
    public static MediaSessionCompat.Token getMediaSessionToken() {
        final MediaSessionCompat session = sessionRef;
        return session != null ? session.getSessionToken() : null;
    }

    /**
     * Publishes the play/pause state to the media session. Without a PlaybackState the system
     * media controls (lock screen, quick settings, Bluetooth, Android Auto) have no actions to
     * show, so the session token on its own would not be enough.
     */
    /** Elapsed listening time: whole pages already read plus progress through the current one. */
    private static long currentPositionMs() {
        final long perPage = estimatedPageMs();
        if (perPage <= 0) {
            return 0L;
        }
        long position = Math.max(0, AppSP.get().lastBookPage) * perPage;
        final long start = pageStartMs;
        if (start > 0 && TTSEngine.get().isPlaying()) {
            position += Math.min(System.currentTimeMillis() - start, perPage);
        }
        final long duration = bookDurationMs();
        return duration > 0 ? Math.min(position, duration) : position;
    }

    /** Whether the media session last told the system - and the headphones - it was playing. */
    private static volatile boolean reportedPlaying;

    static void updatePlaybackState() {
        try {
            final MediaSessionCompat session = sessionRef;
            if (session == null) {
                return;
            }
            final boolean playing = TTSEngine.get().isPlaying();
            reportedPlaying = playing;
            // Keep the session active even while paused. Android 13+ renders a MediaStyle
            // notification only through the media controls, and hides it completely when the
            // session is inactive - TTSEngine.stop() deactivates it on pause, which would
            // otherwise make the notification vanish instead of showing a paused player.
            session.setActive(true);
            session.setPlaybackState(new PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_PLAY
                            | PlaybackStateCompat.ACTION_PAUSE
                            | PlaybackStateCompat.ACTION_PLAY_PAUSE
                            | PlaybackStateCompat.ACTION_STOP
                            | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                            | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackStateCompat.ACTION_SEEK_TO)
                    // The timeline is now real time, so let the system extrapolate while playing -
                    // that keeps the bar moving smoothly between page updates.
                    .setState(playing ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED,
                            currentPositionMs(), playing ? 1f : 0f)
                    // Android 13+ draws the media notification's buttons from this state and
                    // ignores the notification's own actions, so the close button has to be here.
                    .addCustomAction(new PlaybackStateCompat.CustomAction.Builder(
                            TTSNotification.TTS_STOP_DESTROY,
                            LibreraApp.context.getString(R.string.close),
                            R.drawable.ic_tts_close).build())
                    .build());
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * Routes a media-session transport callback through the same intent handling that the
     * notification buttons use, so both paths behave identically (mp3 mode included).
     */
    void dispatchAction(String action) {
        try {
            startService(new Intent(action, null, this, TTSService.class));
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * Publishes what the system media view shows: cover, title and - through DURATION - the length
     * of the seek bar. Without a duration Android draws no seek bar at all.
     */
    public static void updateMediaMetadata(String title, String subTitle, Bitmap cover) {
        try {
            final MediaSessionCompat session = sessionRef;
            if (session == null) {
                return;
            }
            final MediaMetadataCompat.Builder b = new MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subTitle)
                    .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, subTitle)
                    .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, bookDurationMs());
            if (cover != null) {
                b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, cover);
            }
            session.setMetadata(b.build());
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * Takes the headphone buttons back for this app's media session. Android gives them to the
     * app that played audio last, and the spoken book is played by the TTS engine's process,
     * not this one: once another app had them (a music or audiobook app, played or paused),
     * reading on from the screen left a headphone pause going to that app, until a restart
     * made a new session. A fifth of a second of silence played from here settles it.
     */
    private static void claimMediaButtons() {
        new Thread(() -> {
            AudioTrack track = null;
            try {
                final int rate = 8000;
                final int bytes = rate / 5 * 2; // 200 ms of 16-bit mono
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(rate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(bytes)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build();
                track.write(new byte[bytes], 0, bytes);
                track.play();
                Thread.sleep(300);
                track.stop();
            } catch (Throwable e) {
                LOG.e(e);
            } finally {
                if (track != null) {
                    track.release();
                }
            }
        }, "ClaimMediaButtons").start();
    }

    @TargetApi(Build.VERSION_CODES.ICE_CREAM_SANDWICH_MR1)
    private void playPage(String preText, int pageNumber, String anchor) {
        if (bookExecutor.isShutdown()) {
            // A headset key, or the engine's last word, that came after the service was stopped:
            // there is nothing left to read with (RejectedExecutionException, 10.2.51)
            LOG.d(TAG, "playPage", "the service is gone");
            return;
        }
        //releaseWakeLock();
        acquireWakeLock();
        mMediaSessionCompat.setActive(true);
        updatePlaybackState();
        // Only when reading starts or resumes, not on every page it turns to by itself
        if (!TTSEngine.get().isPlaying()) {
            claimMediaButtons();
        }

        if (!AppState.get().mixWithOtherApps) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mAudioManager.requestAudioFocus((AudioFocusRequest) audioFocusRequest);
            } else {
                mAudioManager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        }

        LOG.d("playPage", preText, pageNumber, anchor);
        if (pageNumber != -1) {
            isActivated = true;
            AppSP.get().lastBookPage = pageNumber;
            final int request = ++playRequest;
            // This copy of the book and every engine's pages are only touched here. FoliateDocument
            // answers on the main thread and makes its callers wait, so it cannot be asked from
            // there either; its page is the reader's own and stays unrecycled.
            bookExecutor.execute(() -> {
                final CodecDocument dc = getDC();
                if (dc == null) {
                    LOG.d(TAG, "CodecDocument", "is NULL");
                    mainHandler.post(() -> {
                        if (request == playRequest) {
                            TTSNotification.hideNotification();
                            stopMediaSesstionAndReleaweWakeLock();
                        }
                    });
                    return;
                }
                final int pageCount = dc.getPageCount();
                final int number = pageInLayout(dc, pageNumber, pageCount);
                final CodecPage page = number < pageCount ? dc.getPage(number) : null;
                String pageHTML = null;
                TextWord[][] words = null;
                if (page != null) {
                    pageHTML = page.getPageHTML();
                    // This copy is laid out at the reader's size, so its words fall where the reader's do
                    words = page.getText();
                    if (!(dc instanceof FoliateDocument)) {
                        page.recycle();
                    }
                }
                if (dc instanceof FoliateDocument) {
                    // Its WebView stops answering in the background; the next pages are read
                    // out of it now, while it still does
                    ((FoliateDocument) dc).readAhead(number);
                }
                // The page's text made speakable here, not on the main thread: its many regular
                // expressions over a long page took long enough there to freeze the app (ANR)
                final String html = pageHTML == null ? null : TxtUtils.replaceHTMLforTTS(pageHTML,
                        AppState.get().ttsPauseAfterParagraph && ExtUtils.isTextFomat(AppSP.get().lastBookPath));
                final TextWord[][] pageWords = words;
                mainHandler.post(() -> {
                    if (request == playRequest) {
                        readingWords = pageWords;
                        String start = placeText(pageNumber, number, anchor);
                        // Play after pause: the page is read from the words it was started from, or
                        // the saved paragraph counts from the top of the page and reading goes back
                        final AppSP sp = AppSP.get();
                        if (TxtUtils.isEmpty(start) && TxtUtils.isEmpty(preText)
                                && number == sp.lastBookParagraphAnchorPage
                                && TxtUtils.isNotEmpty(sp.lastBookParagraphAnchor)) {
                            start = sp.lastBookParagraphAnchor;
                            anchorOccurrence = sp.lastBookParagraphAnchorOccurrence;
                            LOG.d(TAG, "resume from", start, anchorOccurrence, "par", sp.lastBookParagraph);
                        }
                        speakPage(preText, number, start, pageCount, html);
                    }
                });
            });
        }
    }

    /**
     * The same place in the layout TTS has now. With the book closed that is a layout of its own -
     * this engine's copy, not the pages the reader left off on - and a page number means nothing
     * in another layout. The book's saved page text finds the page; failing that, the percentage.
     */
    private int pageInLayout(CodecDocument dc, int page, int pageCount) {
        final int from = AppSP.get().lastBookPageCount;
        if (from <= 0 || from == pageCount) {
            return page;
        }
        final int estimate = Math.min(pageCount - 1, Math.round((float) page / from * pageCount));
        AppSP.get().lastBookParagraph = 0;
        try {
            final String text = savedPageText();
            if (TxtUtils.isNotEmpty(text)) {
                final int found = dc.findBookmarkPage(estimate + 1, null, text);
                if (found > 0) {
                    LOG.d(TAG, "pageInLayout", page, from, "found", found - 1, pageCount);
                    return found - 1;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        LOG.d(TAG, "pageInLayout", page, from, "estimate", estimate, pageCount);
        return estimate;
    }

    private String savedPageText() {
        final AppBook book = SharedBooks.load(AppSP.get().lastBookPath);
        return book == null ? null : book.pt;
    }

    /** Where to start on a page that was moved to another layout: the words the reader left at. */
    private String placeText(int asked, int number, String anchor) {
        if (asked == number && TxtUtils.isEmpty(anchor) || TxtUtils.isNotEmpty(anchor)) {
            return anchor;
        }
        final String text = savedPageText();
        if (TxtUtils.isEmpty(text)) {
            return anchor;
        }
        final String words = text.trim();
        return words.substring(0, Math.min(24, words.length()));
    }

    /** The words of the page being read, where the engine lays them out to be marked. */
    private volatile TextWord[][] readingWords;

    /** Which of the places with the anchor's words the next page read starts from. */
    private volatile int anchorOccurrence;

    /**
     * @return {what is read on a page, with what the page before left over in front of it; what
     *         this one leaves for the next}
     */
    private static String[] readingOf(String preText, int pageNumber, int pageCount, String pageHTML) {
        final boolean whole = pageNumber + 1 >= pageCount || AppState.get().ttsTunnOnLastWord;
        final String[] parts = TxtUtils.getParts(pageHTML);
        String firstPart = whole ? pageHTML : parts[0];
        if (TxtUtils.isNotEmpty(preText)) {
            if (preText.charAt(preText.length() - 1) == '-') {
                firstPart = TxtUtils.replaceLast(preText, "-", "") + firstPart;
            } else {
                firstPart = preText + " " + firstPart;
            }
        }
        return new String[]{firstPart, whole ? "" : parts[1]};
    }

    /** Where sentences are made ahead, the next page's first ones too, or each turn is a gap. */
    private void prepareNextPage(final String preText, final int next, final int pageCount) {
        if (!TTSEngine.get().isAhead() || next >= pageCount || bookExecutor.isShutdown()) {
            return;
        }
        final int request = playRequest;
        bookExecutor.execute(() -> {
            if (request != playRequest) {
                return;
            }
            try {
                final CodecDocument dc = getDC();
                // The WebView's pages are its own affair, and it reads them ahead by itself
                if (dc == null || dc instanceof FoliateDocument || dc.getPageCount() != pageCount) {
                    return;
                }
                final CodecPage page = dc.getPage(next);
                final String pageHTML = page.getPageHTML();
                page.recycle();
                if (TxtUtils.isEmpty(pageHTML)) {
                    return;
                }
                final String html = TxtUtils.replaceHTMLforTTS(pageHTML,
                        AppState.get().ttsPauseAfterParagraph && ExtUtils.isTextFomat(AppSP.get().lastBookPath));
                if (TxtUtils.isNotEmpty(html) && request == playRequest) {
                    TTSEngine.get().readAhead(readingOf(preText, next, pageCount, html)[0]);
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        });
    }

    private void speakPage(String preText, final int pageNumber, String anchor, int pageCount, String pageHTML) {
        AppSP.get().lastBookPage = pageNumber;
        EventBus.getDefault()
                .post(new MessagePageNumber(pageNumber));
        AppSP.get().lastBookPageCount = pageCount;
        LOG.d(TAG, "CodecDocument PageCount", pageNumber, AppSP.get().lastBookPageCount);
        if (pageNumber >= AppSP.get().lastBookPageCount) {
            Vibro.vibrateFinish();
            LOG.d(TAG, "CodecDocument Book is Finished");
            EventBus.getDefault()
                    .post(new TtsStatus());

            stopMediaSesstionAndReleaweWakeLock();
            stopSelf(lastStartId);
            return;
        }

        if (pageHTML == null) {
            EventBus.getDefault()
                    .post(new TtsStatus());

            stopMediaSesstionAndReleaweWakeLock();
            stopSelf(lastStartId);
            return;
        }
        boolean cut = false;
        if (TxtUtils.isNotEmpty(anchor)) {
            final int occurrence = anchorOccurrence;
            int indexOf = TxtUtils.indexOfLetters(pageHTML, anchor, occurrence);
            anchorOccurrence = 0;
            if (indexOf > 0) {
                pageHTML = pageHTML.substring(indexOf);
                LOG.d("find anchor new text", pageHTML);
                AppSP.get().lastBookParagraphAnchor = anchor;
                AppSP.get().lastBookParagraphAnchorOccurrence = occurrence;
                AppSP.get().lastBookParagraphAnchorPage = pageNumber;
                cut = true;
            }
        }
        if (!cut) {
            AppSP.get().lastBookParagraphAnchor = null;
            AppSP.get().lastBookParagraphAnchorPage = -1;
        }

        LOG.d(TAG, pageHTML);

        if (TxtUtils.isEmpty(pageHTML)) {
            LOG.d("empty page play next one", emptyPageCount);
            emptyPageCount++;
            if (emptyPageCount < 3) {
                playPage("", AppSP.get().lastBookPage + 1, null);
            }
            return;
        }
        emptyPageCount = 0;

        final String[] reading = readingOf(preText, pageNumber, pageCount, pageHTML);
        final String firstPart = reading[0];
        final String secondPart = reading[1];
        final String preText1 = preText;
        ReadingHighlight.prepare(pageNumber, readingWords, firstPart);

        if (Build.VERSION.SDK_INT >= 15) {
            if (TTSEngine.get().getTTS() == null) {
                LOG.d(TAG, "speakPage", "no engine to read with");
                stopMediaSesstionAndReleaweWakeLock();
                EventBus.getDefault().post(new TtsStatus());
                return;
            }
            TTSEngine.get().setProgressListener(new UtteranceProgressListener() {
                         @Override public void onStart(String utteranceId) {
                             LOG.d(TAG, "onUtteranceCompleted onStart", utteranceId);
                             // Reading was asked for before the engine was ready, and the state
                             // went out as paused: headphones would send play to pause it
                             if (!reportedPlaying) {
                                 new Handler(Looper.getMainLooper()).post(TTSService::updatePlaybackState);
                             }
                             if (utteranceId.startsWith(TTSEngine.FINISHED_SIGNAL)) {
                                 ReadingHighlight.show(Integer.parseInt(
                                         utteranceId.replace(TTSEngine.FINISHED_SIGNAL, "")));
                             }
                         }

                         @Override public void onError(String utteranceId) {
                             LOG.d(TAG, "onUtteranceCompleted onError", utteranceId);
                             if (!utteranceId.equals(TTSEngine.UTTERANCE_ID_DONE)) {
                                 return;
                             }
                             stopMediaSesstionAndReleaweWakeLock();
                             EventBus.getDefault()
                                     .post(new TtsStatus());
                         }

                         @Override public void onDone(String utteranceId) {

                             LOG.d(TAG, "onUtteranceCompleted", utteranceId);
                             if (utteranceId.startsWith(TTSEngine.STOP_SIGNAL)) {
                                 stopMediaSesstionAndReleaweWakeLock();

                                 return;
                             }
                             if (utteranceId.startsWith(TTSEngine.FINISHED_SIGNAL)) {
                                 if (TxtUtils.isNotEmpty(preText1)) {
                                     AppSP.get().lastBookParagraph =
                                             Integer.parseInt(utteranceId.replace(TTSEngine.FINISHED_SIGNAL, ""));
                                 } else {
                                     AppSP.get().lastBookParagraph = Integer.parseInt(
                                             utteranceId.replace(TTSEngine.FINISHED_SIGNAL, "")) + 1;
                                 }
                                 return;
                             }

                             if (!utteranceId.equals(TTSEngine.UTTERANCE_ID_DONE)) {
                                 LOG.d(TAG, "onUtteranceCompleted skip", utteranceId);
                                 return;
                             }

                             if (System.currentTimeMillis() > TempHolder.get().timerFinishTime) {
                                 LOG.d(TAG, "Update-timer-Stop1");
                                 stopMediaSesstionAndReleaweWakeLock();
                                 stopSelf(lastStartId);
                                 return;
                             }

                             onPageSpeechFinished();
                             AppSP.get().lastBookParagraph = 0;
                             playPage(secondPart, AppSP.get().lastBookPage + 1, null);
                         }
                     });
        } else {
            TTSEngine.get()
                     .getTTS()
                     .setOnUtteranceCompletedListener(new OnUtteranceCompletedListener() {
                         @Override public void onUtteranceCompleted(String utteranceId) {
                             if (utteranceId.startsWith(TTSEngine.STOP_SIGNAL)) {
                                 stopMediaSesstionAndReleaweWakeLock();

                                 return;
                             }
                             if (utteranceId.startsWith(TTSEngine.FINISHED_SIGNAL)) {
                                 if (TxtUtils.isNotEmpty(preText1)) {
                                     AppSP.get().lastBookParagraph =
                                             Integer.parseInt(utteranceId.replace(TTSEngine.FINISHED_SIGNAL, ""));
                                 } else {
                                     AppSP.get().lastBookParagraph = Integer.parseInt(
                                             utteranceId.replace(TTSEngine.FINISHED_SIGNAL, "")) + 1;
                                 }
                                 return;
                             }

                             if (!utteranceId.equals(TTSEngine.UTTERANCE_ID_DONE)) {
                                 LOG.d(TAG, "onUtteranceCompleted skip", "");
                                 return;
                             }

                             LOG.d(TAG, "onUtteranceCompleted", utteranceId);
                             if (System.currentTimeMillis() > TempHolder.get().timerFinishTime) {
                                 LOG.d(TAG, "Update-timer-Stop2");
                                 stopMediaSesstionAndReleaweWakeLock();
                                 stopSelf(lastStartId);
                                 return;
                             }

                             onPageSpeechFinished();
                             AppSP.get().lastBookParagraph = 0;
                             playPage(secondPart, AppSP.get().lastBookPage + 1, null);
                         }
                     });
        }

        onPageSpeechStarted(firstPart);

        TTSEngine.get()
                 .speek(firstPart);
        prepareNextPage(secondPart, pageNumber + 1, pageCount);

        TTSNotification.show(AppSP.get().lastBookPath, pageNumber + 1, pageCount);
        LOG.d("TtsStatus send");
        EventBus.getDefault()
                .post(new TtsStatus());

        TTSNotification.showLast();

        new Thread(() -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
            }
            AppBook load = SharedBooks.load(AppSP.get().lastBookPath);
            load.currentPageChanged(pageNumber + 1, AppSP.get().lastBookPageCount);

            SharedBooks.saveNow(load);
            AppProfile.save(this);
        }, "@T TTS Save").start();
    }

    @Override public void onDestroy() {
        super.onDestroy();

        isStartForeground = false;
        try {
            unregisterReceiver(blueToothReceiver);
        } catch (Exception e) {
            LOG.e(e);
        }

        stopMediaSesstionAndReleaweWakeLock();
        TTSEngine.get()
                 .shutdown();

        TTSNotification.hideNotification();

        isActivated = false;

        //mAudioManager.abandonAudioFocus(listener);

        abandonAudioFocusCompat();

        //mMediaSessionCompat.setCallback(null);
        sessionRef = null;
        serviceRef = null;
        mMediaSessionCompat.release();

        // After any page still being read out of it
        bookExecutor.execute(() -> {
            if (cache != null) {
                cache.recycle();
                cache = null;
            }
            path = null;
        });
        bookExecutor.shutdown();
        LOG.d(TAG, "onDestroy:TTS playBookPage1");
    }

    Object lock = new Object();

    private void acquireWakeLock() {
        try {

            if (wakeLock != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    wakeLock.acquire(WAKE_LOCK_TIMEOUT);
                } else {
                    wakeLock.acquire();
                }
                LOG.d(TAG, "WakeLock acquired");
            }

        } catch (Exception e) {
            LOG.e(e);
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null) {
                wakeLock.release();
                LOG.d(TAG, "WakeLock released");
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }
}
