package com.foobnix.pdf.info;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;

import androidx.annotation.NonNull;

import com.foobnix.LibreraApp;
import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.android.utils.Views;
import com.foobnix.model.AppSP;
import com.foobnix.ui2.MainTabs2;
import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.appopen.AppOpenAd;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The ad shown as the app is opened, from the second time in a day on. The app is opened when the
 * library comes up - started, or come back to after a while - and when another app hands it a book.
 * <p>
 * AdMob wants this ad over a loading screen, before there is anything to tap, and never over
 * another ad. So a screen of our own is put up while the ad is on its way, for a few seconds at
 * most, and the banner is kept back meanwhile. A book from another app waits for its reader: a
 * reader covered by the ad would stop, and with it the book it is opening.
 * <p>
 * Everything here is on the main thread. A build with no ad unit for it has none of this.
 */
public class AppOpenAds {

    /** The opening of the day the ad is first shown at. */
    private static final int FIRST_SHOWN = 2;
    /**
     * Not shown more often than this, the frequency cap the ad units have in AdMob: asked sooner,
     * AdMob only refuses, and the loading screen would have been put up for nothing.
     */
    private static final long EVERY_MS = 10 * 60 * 1000;
    /** Away for less, the library is come back to rather than opened. */
    private static final long AWAY_MS = 5 * 60 * 1000;
    /** How long the opening waits for the ad. */
    private static final long WAIT_MS = 5000;
    /** An ad is good for four hours. */
    private static final long LIVE_MS = 4 * 60 * 60 * 1000 - 60 * 1000;
    /** A request nothing has been heard of for so long is given up. */
    private static final long LOADING_MS = 60 * 1000;
    private static final int AFTER_INTERSTITIAL_SEC = 60;

    private static int started;
    private static long stoppedAt;
    private static boolean fresh;

    private static AppOpenAd ad;
    private static boolean adIsTest;
    private static long loadedAt;
    private static long loadingSince;

    /** The activity being opened while it waits for the ad or is under it, and what follows. */
    private static Activity host;
    private static Runnable next;
    private static View cover;
    private static long deadline;
    private static boolean showing;
    private static boolean leftByAd;

    private AppOpenAds() {
    }

    public static void onActivityCreated(final Activity a, final boolean restored) {
        if (started == 0 && !restored && a instanceof MainTabs2) {
            fresh = true;
        }
    }

    public static void onActivityStarted(final Activity a) {
        final boolean toFront = started++ == 0;
        if (!toFront || !(a instanceof MainTabs2)) {
            return;
        }
        final boolean opened = fresh || SystemClock.elapsedRealtime() - stoppedAt >= AWAY_MS;
        fresh = false;
        // No pager: the password is asked, or the library is on its way out
        if (opened && !a.isFinishing() && a.findViewById(R.id.pager) != null) {
            open(a, null);
        }
    }

    public static void onActivityStopped() {
        started = Math.max(0, started - 1);
        if (started == 0) {
            stoppedAt = SystemClock.elapsedRealtime();
        }
    }

    public static void onActivityResumed(final Activity a) {
        if (showing && a == host) {
            // The ad says itself that it was closed; if it was taken down without a word, go on
            Views.handler.postDelayed(() -> {
                if (showing && host == a && LibreraApp.getResumedActivity() == a) {
                    end(true);
                }
            }, 500);
        }
    }

    /** Whether the ad stands over this activity, which only looks as if it was left. */
    public static boolean isOver(final Activity a) {
        return showing && host == a;
    }

    /**
     * The app is opened by this activity. The ad is shown first if it is time for one, and then,
     * or at once if there is none, comes what the activity goes on with.
     */
    public static void open(final Activity a, final Runnable then) {
        boolean wait = false;
        try {
            wait = isAdDue(a);
        } catch (Exception e) {
            LOG.e(e);
        }
        if (!wait) {
            if (then != null) {
                then.run();
            }
            return;
        }
        if (host != null) {
            end(false);
        }
        host = a;
        next = then;
        deadline = SystemClock.elapsedRealtime() + WAIT_MS;
        cover = cover(a);
        a.addContentView(cover, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.MATCH_PARENT));
        ADS.get().setBannerCovered(a, true);
        Views.handler.removeCallbacks(check);
        Views.handler.post(check);
    }

    private static boolean isAdDue(final Activity a) {
        if (TxtUtils.isEmpty(adUnitId()) || !AppsConfig.isShowAdsInApp(a)) {
            return false;
        }
        final int count = countOpening(a);
        LOG.d("ADS1", "AppOpen opening of the day", count);
        if (ADS.get().isRewardActivated()) {
            return false;
        }
        final boolean back = leftByAd; // from where the last such ad led
        leftByAd = false;
        final long sinceShown = System.currentTimeMillis() - prefs(a).getLong("shownAt", 0);
        if (sinceShown >= 0 && sinceShown < EVERY_MS) {
            LOG.d("ADS1", "AppOpen shown lately, seconds ago", sinceShown / 1000);
            return false;
        }
        load();
        if (back) {
            return false;
        }
        return count >= FIRST_SHOWN
                && ADS.secondsRemain(AppSP.get().interstitialAdShowTime) >= AFTER_INTERSTITIAL_SEC;
    }

    private static String adUnitId() {
        return Apps.getMetaData(LibreraApp.context, "librera.ADMOB_APP_OPEN_ID");
    }

    private static SharedPreferences prefs(final Context c) {
        return c.getSharedPreferences("AppOpenAds", Context.MODE_PRIVATE);
    }

    private static int countOpening(final Context c) {
        final SharedPreferences sp = prefs(c);
        final String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        final int count = today.equals(sp.getString("day", "")) ? sp.getInt("count", 0) + 1 : 1;
        sp.edit().putString("day", today).putInt("count", count).apply();
        return count;
    }

    private static boolean isReady() {
        return ad != null && adIsTest == ADS.isTestAds() && SystemClock.elapsedRealtime() - loadedAt < LIVE_MS;
    }

    private static boolean isLoading() {
        return loadingSince != 0 && SystemClock.elapsedRealtime() - loadingSince < LOADING_MS;
    }

    private static void load() {
        if (isReady() || isLoading()) {
            return;
        }
        loadingSince = SystemClock.elapsedRealtime();
        if (!ADS.isStarted("appOpen", () -> {
            loadingSince = 0;
            load();
        })) {
            return;
        }
        ADS.applyTestAds();
        final boolean test = ADS.isTestAds();
        LOG.d("ADS1", "AppOpen loading...");
        AppOpenAd.load(LibreraApp.context, adUnitId(), ADS.getAdRequest(LibreraApp.context),
                       new AppOpenAd.AppOpenAdLoadCallback() {
            @Override public void onAdLoaded(@NonNull AppOpenAd loaded) {
                LOG.d("ADS1", "AppOpen loaded");
                ad = loaded;
                adIsTest = test;
                loadedAt = SystemClock.elapsedRealtime();
                loadingSince = 0;
            }

            @Override public void onAdFailedToLoad(@NonNull LoadAdError error) {
                LOG.d("ADS1", "AppOpen LoadAdError", error);
                loadingSince = 0;
            }
        });
    }

    /** Looks, while the opening waits, whether the ad has come or there is no more use waiting. */
    private static final Runnable check = new Runnable() {
        @Override public void run() {
            if (host == null || showing) {
                return;
            }
            final Activity resumed = LibreraApp.getResumedActivity();
            if (host.isFinishing() || host.isDestroyed() || resumed != null && resumed != host) {
                end(false); // left, or gone on to the last book by itself
            } else if (isReady() && resumed == host && host.hasWindowFocus()) {
                show();
            } else if (SystemClock.elapsedRealtime() > deadline || !isReady() && !isLoading()) {
                end(true); // the ad, if it comes yet, is kept for the next opening
            } else {
                Views.handler.postDelayed(this, 100);
            }
        }
    };

    private static void show() {
        final AppOpenAd shown = ad;
        ad = null;
        showing = true;
        shown.setFullScreenContentCallback(new FullScreenContentCallback() {
            @Override public void onAdShowedFullScreenContent() {
                LOG.d("ADS1", "AppOpen shown");
                prefs(LibreraApp.context).edit().putLong("shownAt", System.currentTimeMillis()).apply();
                // No other full screen ad right after this one
                AppSP.get().interstitialAdShowTime = System.currentTimeMillis();
            }

            @Override public void onAdClicked() {
                leftByAd = true;
            }

            @Override public void onAdDismissedFullScreenContent() {
                LOG.d("ADS1", "AppOpen closed");
                end(true);
            }

            @Override public void onAdFailedToShowFullScreenContent(@NonNull AdError error) {
                LOG.d("ADS1", "AppOpen AdError", error);
                end(true);
            }
        });
        shown.show(host);
    }

    private static void end(final boolean goOn) {
        final Activity a = host;
        final Runnable then = next;
        final View screen = cover;
        if (a == null) {
            return;
        }
        host = null;
        next = null;
        cover = null;
        showing = false;
        Views.handler.removeCallbacks(check);
        if (screen.getParent() != null) {
            ((ViewGroup) screen.getParent()).removeView(screen);
        }
        ADS.get().setBannerCovered(a, false);
        if (goOn && then != null && !a.isFinishing() && !a.isDestroyed()) {
            then.run();
        }
    }

    /** The loading screen: the app's icon on its colour. Takes the taps meant for what is under it. */
    private static View cover(final Activity a) {
        final boolean ink = com.foobnix.model.AppState.get().appTheme == com.foobnix.model.AppState.THEME_INK;
        final FrameLayout screen = new FrameLayout(a);
        screen.setBackgroundColor(ink ? Color.WHITE : TintUtil.color);
        screen.setClickable(true);
        screen.setFocusable(true);

        final LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        final ImageView icon = new ImageView(a);
        icon.setImageDrawable(a.getApplicationInfo().loadIcon(a.getPackageManager()));
        column.addView(icon, Dips.dpToPx(96), Dips.dpToPx(96));
        final ProgressBar progress = new ProgressBar(a);
        progress.setIndeterminateTintList(ColorStateList.valueOf(ink ? Color.BLACK : Color.WHITE));
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Dips.dpToPx(32), Dips.dpToPx(32));
        lp.topMargin = Dips.dpToPx(24);
        column.addView(progress, lp);
        screen.addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                            ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return screen;
    }
}
