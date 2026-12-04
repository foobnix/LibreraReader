package com.foobnix.drive;

import android.app.Activity;
import android.widget.Toast;

import com.foobnix.android.utils.LOG;
import com.foobnix.model.AppSP;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.search.activity.msg.MessageSync;
import com.foobnix.sys.TempHolder;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/**
 * Keeps a book that stays open in step with the other devices it is read on.
 *
 * Someone reads on a phone and a tablet and never closes the book on either: they only switch
 * the app away. Going to the background already syncs (the readers' onPause), so the place read
 * here reaches the server. Coming back, the reader looked at the progress files at once - before
 * any sync had fetched what the other device read - and stayed where it was.
 *
 * Now coming back starts a sync, and when it ends with the reader still in front, the reader
 * looks again: {@link DocumentController#onResume()} turns to the place in the progress files when
 * it is newer than the one on screen, for every engine. The reader menu's Sync does the same by
 * hand, after writing the place on screen first.
 *
 * Works for any sync account, Google Drive or WebDAV.
 */
public class OpenBookSync {

    public interface ControllerSource {
        DocumentController get();
    }

    /** A reader that keeps its open book in step; the book menu's Sync reaches it through this. */
    public interface Host {
        OpenBookSync getOpenBookSync();
    }

    private final Activity activity;
    private final ControllerSource controller;
    private boolean listening;

    public OpenBookSync(Activity activity, ControllerSource controller) {
        this.activity = activity;
        this.controller = controller;
    }

    private static boolean syncOn(Activity a) {
        return AppSP.get().isEnableSync && GFile.isSignedIn(a);
    }

    /** The reader came to the front: fetch what other devices read meanwhile. */
    public void onResume() {
        if (!syncOn(activity)) {
            return;
        }
        listen();
        GFile.runSyncService(activity);
    }

    /** The reader went away: its own sync (onPause) carries the place up; nothing to watch. */
    public void onPause() {
        if (listening) {
            EventBus.getDefault().unregister(this);
            listening = false;
        }
    }

    /** The reader menu's Sync: the place on screen goes up, another device's comes down. */
    public void syncNow() {
        if (!syncOn(activity)) {
            return;
        }
        final DocumentController dc = controller.get();
        if (dc != null) {
            try {
                dc.saveCurrentPageOnPause();
            } catch (Exception e) {
                LOG.e(e);
            }
        }
        listen();
        GFile.runSyncService(activity, true);
        Toast.makeText(activity, R.string.sync_status_syncing, Toast.LENGTH_SHORT).show();
    }

    private void listen() {
        if (!listening) {
            EventBus.getDefault().register(this);
            listening = true;
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onSync(MessageSync msg) {
        if (msg.state != MessageSync.STATE_SUCCESS || !TempHolder.isReaderOnScreen || activity.isFinishing()) {
            return;
        }
        // Only when the sync brought something: a book opened on page 1 (the setting) stays
        // there after a sync that had nothing new from another device
        if (!GFile.isNeedUpdate) {
            return;
        }
        final DocumentController dc = controller.get();
        if (dc != null) {
            LOG.d("OpenBookSync", "sync done, checking the place");
            dc.onResume();
        }
    }
}
