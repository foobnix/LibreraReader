package com.foobnix.model;

import com.foobnix.android.utils.LOG;

import java.io.File;
import java.util.List;

public class AppBookmark implements MyPath.RelativePath {
    public String path;
    public String text;
    public String pt; // page text, to find the bookmark page when the book is re-laid out (font size change)

    public float p;
    public long t;
    public boolean isF = false;

    transient public File file;

    /** The Library books of the same name, when the book is not where the bookmark was made. */
    transient public List<String> movedTo;

    public AppBookmark() {

    }

    public AppBookmark(String path, String text, float percent) {
        super();
        this.path = MyPath.toRelative(path);
        this.text = text;
        this.p = percent;
        t = System.currentTimeMillis();

    }

    public int getPage(int pages) {
        LOG.d("MyMath getPage",p, pages);
        return Math.max(1,Math.round(p * pages));
    }

    public String getText() {
        return text;
    }

    /** Made on another device the book may be elsewhere there: here it is the synced copy. */
    public String getPath() {
        return MyPath.getSyncPath(MyPath.toAbsolute(path));
    }

    public void setPath(String path) {
        this.path = MyPath.toRelative(path);
    }

    /** The exact place in the book, where there is one: only a mark knows it. */
    public String getLocation() {
        return null;
    }

    public float getPercent() {
        return p;
    }

    public long getTime() {
        return t;
    }

    @Override
    public int hashCode() {
        return (path + text + p).hashCode();
    }

    @Override
    public boolean equals(Object obj) {
        AppBookmark a = (AppBookmark) obj;
        return a.t == t;
    }


}
