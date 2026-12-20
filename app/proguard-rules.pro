# R8 rules for release builds.
# Only code reached by reflection or from native code is kept here;
# everything else is shrunk, optimized and obfuscated.

# Readable crash reports in Play Console (the mapping file is uploaded inside the AAB).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Settings, reading progress and bookmarks: com.foobnix.android.utils.Objects saves and loads
# these classes field by field, using the field name as the JSON / SharedPreferences key.
# Instance fields are kept as declared (private ones too, so access modification can't
# turn them into saved fields); static fields are never saved and stay optimizable.
-keepclassmembers class com.foobnix.model.AppState,
                        com.foobnix.model.AppSP,
                        com.foobnix.model.AppBook,
                        com.foobnix.model.AppBookmark,
                        com.foobnix.model.AppAnnotation,
                        com.foobnix.pdf.info.model.BookCSS,
                        com.foobnix.pdf.info.wrapper.PasswordState,
                        com.foobnix.pdf.info.Clouds {
    !static <fields>;
}
-keep,allowobfuscation @interface com.foobnix.android.utils.Objects$*

# The table of contents is cached on disk with Java serialization (CacheZipUtils.loadJavaCache), which
# stores the class name and derives serialVersionUID from the members; keep them so older caches still load.
-keep class com.foobnix.pdf.info.model.OutlineLinkWrapper {
    *;
}

# libmupdf.so creates these objects and sets their fields by name (Builder/jni).
-keep class org.ebookdroid.core.codec.CodecPageInfo {
    int width;
    int height;
    int dpi;
    int rotation;
    int version;
}
-keep class org.ebookdroid.core.codec.PageTextBox {
    <init>();
    java.lang.String text;
}
-keep class org.ebookdroid.core.codec.PageLink {
    <init>(java.lang.String, int[]);
}
-keep class org.ebookdroid.core.codec.Annotation {
    <init>(float, float, float, float, int, byte[]);
}
-keep class org.ebookdroid.droids.mupdf.codec.TextChar {
    <init>(float, float, float, float, int);
}
-keep class org.ebookdroid.droids.mupdf.codec.exceptions.** {
    <init>(java.lang.String);
}
# liblame.so keeps its encoder pointer in this field.
-keepclassmembers class com.github.axet.lamejni.Lame {
    long handle;
}

# greenDAO (DaoConfig) reads TABLENAME and loads <Dao>$Properties by class name.
-keepnames class com.foobnix.dao2.*Dao
-keepclassmembers class com.foobnix.dao2.*Dao {
    public static java.lang.String TABLENAME;
}
-keep class com.foobnix.dao2.*Dao$Properties {
    public static <fields>;
}

# Created with Class.newInstance(): document codecs (org.ebookdroid.BookType).
-keepclassmembers class * implements org.ebookdroid.core.codec.CodecContext {
    <init>();
}

# SettingsManager wraps this interface in a java.lang.reflect.Proxy (org.emdev.utils.listeners.ListenerProxy),
# so it must stay an interface even though nothing implements it.
-keep,allowobfuscation interface org.ebookdroid.common.settings.listeners.IBookSettingsChangeListener {
    *;
}

# VerticalViewPager replaces these private ViewPager fields by reflection.
-keepclassmembers class androidx.viewpager.widget.ViewPager {
    private android.widget.Scroller mScroller;
    private int mFlingDistance;
    private int mMinimumVelocity;
}

# EventBus finds @Subscribe methods by reflection over a subscriber and its superclasses,
# stopping at java./android./androidx. names. Renamed, the androidx activities get walked
# too, and their Android 12 picture-in-picture override (PictureInPictureUiState) fails to
# resolve on older systems: NoClassDefFoundError at register() and a crash on launch.
-keepnames class androidx.** extends android.app.Activity
-keepnames class androidx.fragment.app.Fragment

# A saved instance state is a Parcel that names each Parcelable by its class name, and the
# system keeps it across an app update. Renamed (FragmentManagerState -> pl0), the new build
# cannot find the old name: BadParcelableException in MainTabs2/HorizontalViewActivity.onCreate.
-keepnames class * implements android.os.Parcelable

# PdfiumAndroidKt (the second PDF engine) ships no consumer rules of its own. Its native code
# constructs Size, PageAttributes, Link, Bookmark, Meta and WordRangeRect by name and calls back
# into the JNI holders, so none of the package may be renamed or stripped.
-keep class io.legere.pdfiumandroid.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class io.legere.pdfiumandroid.** {
    native <methods>;
}

# The foliate-js engine's bridge is reached from JavaScript by name: the page calls
# librera.reply/fail/ready/log on the injected interface, so those methods may not be renamed or
# stripped. AGP's default rules already keep @JavascriptInterface members; this says it outright
# because the whole engine stops working silently without it.
-keepclassmembers class org.ebookdroid.droids.foliate.codec.FoliateRenderer$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
