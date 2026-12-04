package com.foobnix.drive.webdav;

import com.foobnix.android.utils.LOG;

/** The app's LOG, which JVM tests cannot load (it reads the device's build); they print instead. */
final class WebDavLog {

    static boolean toStdout;

    private WebDavLog() {
    }

    static void d(Object... args) {
        if (toStdout) {
            System.out.println(java.util.Arrays.toString(args));
        } else {
            LOG.d(args);
        }
    }

    static void e(Throwable e) {
        if (toStdout) {
            e.printStackTrace(System.out);
        } else {
            LOG.e(e);
        }
    }
}
