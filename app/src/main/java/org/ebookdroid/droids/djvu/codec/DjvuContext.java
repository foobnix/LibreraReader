package org.ebookdroid.droids.djvu.codec;

import com.foobnix.sys.TempHolder;

import org.ebookdroid.core.codec.AbstractCodecContext;

public class DjvuContext extends AbstractCodecContext {

    public DjvuContext() {
        super(createT());
    }

    /**
     * Not under TempHolder.lock: a new context shares nothing with the documents being drawn, and
     * the reader makes one on the main thread as it opens, where it waited for whatever page was
     * being drawn then (ANR, 10.2.51).
     */
    public static long createT() {
        return create();
    }


    private static native long create();

    private static native void free(long contextHandle);

    @Override
    public DjvuDocument openDocumentInner(String fileName, final String password) {
        return new DjvuDocument(this, fileName);
    }

    @Override
    protected void freeContext() {
        TempHolder.lock.lock();
        try {
            free(getContextHandle());
        } catch (Throwable th) {
        } finally {
            TempHolder.lock.unlock();
        }
    }
}
