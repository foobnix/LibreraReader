package com.foobnix.work;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.work.ExistingWorkPolicy;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.foobnix.android.utils.LOG;
import com.foobnix.pdf.info.Prefs;
import com.foobnix.pdf.search.activity.msg.MessageSyncFinish;
import com.foobnix.ui2.BooksService;

import org.greenrobot.eventbus.EventBus;

import java.io.IOException;
import java.util.Collection;

abstract class MessageWorker extends Worker {

    public MessageWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    public static void sendFinishMessage(Context c) {
        Intent intent =
                new Intent(BooksService.INTENT_NAME).putExtra(Intent.EXTRA_TEXT, BooksService.RESULT_SEARCH_FINISH);
        LocalBroadcastManager.getInstance(c)
                             .sendBroadcast(intent);
    }

    @NonNull @Override public Result doWork() {
        boolean notifyResult = false;
        try {
            Prefs.get().init(getApplicationContext());
            LOG.d("MessageWorker-Status", "Status: #1 Started", this.getClass(), Thread.currentThread());
            BooksService.isRunning = true;
            notifyResult = doWorkInner();
            return Result.success();
        } catch (Exception e) {
            LOG.e(e);
            return Result.failure();
        } catch (OutOfMemoryError e) {
            System.gc();
            return Result.failure();
        } catch (Throwable e) {
            return Result.failure();
        } finally {
            if (notifyResult) {
                sendFinishMessage();
            } else {
                LOG.d("MessageWorker-Status", "Status: #0 Cancelled", this.getClass(), Thread.currentThread());
            }
            BooksService.isRunning = false;
            LOG.d("MessageWorker-Status", "Status: #2 Finished", this.getClass(), Thread.currentThread());
        }

    }

    abstract boolean doWorkInner() throws IOException;

    protected void sendFinishMessage() {
        try {
            //AppDB.get().getDao().detachAll();
        } catch (Exception e) {
            LOG.e(e);
        }

        sendFinishMessage(getApplicationContext());
        EventBus.getDefault()
                .post(new MessageSyncFinish());
    }

    protected void sendTextMessage(String text) {
        Intent itent =
                new Intent(BooksService.INTENT_NAME).putExtra(Intent.EXTRA_TEXT, BooksService.RESULT_SEARCH_MESSAGE_TXT)
                                                    .putExtra("TEXT", text);
        LocalBroadcastManager.getInstance(getApplicationContext())
                             .sendBroadcast(itent);
    }

    protected void sendNotifyAll() {
        Intent itent = new Intent(BooksService.INTENT_NAME).putExtra(Intent.EXTRA_TEXT, BooksService.RESULT_NOTIFY_ALL);
        LocalBroadcastManager.getInstance(getApplicationContext())
                             .sendBroadcast(itent);
    }

    protected void sendProggressMessage(Collection<?> itemsMeta) {
        Intent itent =
                new Intent(BooksService.INTENT_NAME).putExtra(Intent.EXTRA_TEXT, BooksService.RESULT_SEARCH_COUNT)
                                                    .putExtra("android.intent.extra.INDEX", itemsMeta.size());
        LocalBroadcastManager.getInstance(getApplicationContext())
                             .sendBroadcast(itent);
    }

    protected void sendBooksSaved() {
        Intent itent = new Intent(BooksService.INTENT_NAME).putExtra(Intent.EXTRA_TEXT, BooksService.RESULT_BOOKS_SAVED);
        LocalBroadcastManager.getInstance(getApplicationContext())
                             .sendBroadcast(itent);
    }

    protected void sendBuildingLibrary() {
        sendBuildingLibrary(-1);
    }

    protected void sendBuildingLibrary(int percent) {
        Intent itent =
                new Intent(BooksService.INTENT_NAME).putExtra(Intent.EXTRA_TEXT, BooksService.RESULT_BUILD_LIBRARY)
                                                    .putExtra(BooksService.EXTRA_PERCENT, percent);
        LocalBroadcastManager.getInstance(getApplicationContext())
                             .sendBroadcast(itent);
    }

}
