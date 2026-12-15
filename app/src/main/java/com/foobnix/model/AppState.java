package com.foobnix.model;


import static com.foobnix.pdf.info.Playlists.L_PLAYLIST_RECENT;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.os.Build;
import android.view.KeyEvent;

import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.MemoryUtils;
import com.foobnix.android.utils.Objects;
import com.foobnix.android.utils.Objects.IgnoreHashCode;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.opds.SamlibOPDS;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.Engines;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.Urls;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.wrapper.MagicHelper;
import com.foobnix.pdf.info.wrapper.UITab;
import com.foobnix.ui2.AppDB;

import org.librera.LinkedJSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class AppState {
    public static final String PROXY_HTTP = "HTTP";
    public static final String PROXY_SOCKS = "SOCKS";
    public static final String TEXT_COLOR_DAY = "#888888";
    public static final String TEXT_COLOR_NIGHT = "#888888";
    public static final long APP_CLOSE_AUTOMATIC = TimeUnit.HOURS.toMillis(5);// HOURS
    public static final long APP_UPDATE_TIME_IN_UI = TimeUnit.SECONDS.toMillis(30);
    // public static final long APP_CLOSE_AUTOMATIC =
    // TimeUnit.SECONDS.toMillis(5);
    public static final int DAY_TRANSPARENCY = 200;
    public static final int NIGHT_TRANSPARENCY = 160;
    public static final String PNG = "PNG";
    public static final String JPG = "JPG";
    public static final String[] LIBRE_EXT = ".odp, .pptx, .ppt" .split(", ");
    public static final String[] OTHER_BOOK_EXT =
            ".abw, .docm, .lwp, .n, .rst, .sdw, .tex, .wpd, .wps, .zabw, .cbc, .lrf, .oeb, .pml, .rb, .snb, .tcr, .txtz, .azw1, .tpz" .split(
                    ", ");
    public static final String[] OTHER_ARCH_EXT =
            ".img, .rar, .7z, .arj, .bz2, .bzip2, .tbz2, .tbz, .txz, .cab, .gz, .gzip, .tgz, .iso, .lzh, .lha, .lzma, .tar, .xar, .z, .taz, .xz, .dmg" .split(
                    ", ");
    public static final String PREF_SCROLL_MODE = "pdf, djvu";
    public static final String PREF_BOOK_MODE = "epub, mobi, fb2, azw, azw3";
    public static final String PREF_MUSIC_MODE = "";
    public static final int THEME_LIGHT = 0;
    public static final int THEME_DARK = 1;
    public static final int THEME_DARK_OLED = 2;
    public static final int THEME_INK = 3;
    public static final int FULL_SCREEN_NORMAL = 0;
    public static final int FULL_SCREEN_FULLSCREEN = 1;
    public static final int FULL_SCREEN_FULLSCREEN_CUTOUT = 2;
    // The pen's colours for drawing on a PDF: few, and each one reads on a white page
    public static final List<String> DRAW_COLORS = Arrays.asList("#E53935", "#FB8C00", "#FDD835", "#43A047", "#1E88E5", "#8E24AA",
            "#D81B60", "#000000");
    // The pen's widths, thinnest first; each solid or dotted (editLineDashed)
    public static final List<Float> DRAW_WIDTHS = Arrays.asList(1f, 2f, 3f);

    public static final List<String> COLORS = Arrays.asList(//
            "#000001", //
            "#000002", //
            "#0000FF", //
            "#00FF00", //
            "#808000", //
            "#FFFF00", //
            "#FF0000", //
            "#00FFFF", //
            "#000000", //
            "#FF00FF", //
            "#808080", //
            "#008000", //
            "#800000", //
            "#000080", //
            "#800080", //
            "#008080", //
            "#C0C0C0", //
            "#FFFFFF", //
            "#CDDC39"//
                                                           );
    /**
     * The trim the chrome is drawn in. Deep and quiet rather than bright: the bars are
     * translucent and the covers show through them, so a colour that competes with the
     * books reads as noise. Each of these clears 7:1 against the white the labels are set
     * in, with room to spare once the page lightens them.
     */
    /** The theme colour a fresh install starts with: the indigo, second in STYLE_COLORS. */
    public static final int DEFAULT_STYLE_COLOR = 1;
    /**
     * The colours a highlight, an underline or a strike-through is made in: the handful readers
     * reach for, rather than every colour the app knows, so the row fits without scrolling. Black
     * is for a line; a highlight in it would hide the words.
     */
    public static final List<String> ANNOTATION_COLORS = Arrays.asList(//
            "#FFEB3B", // yellow
            "#76FF03", // green
            "#40C4FF", // blue
            "#FF4081", // pink
            "#FF9100", // orange
            "#E53935", // red
            "#AA00FF", // purple
            "#000000" // black
                                                                      );

    public static final List<String> STYLE_COLORS = Arrays.asList(//
            "#1B2A4A", // Oxford navy - the leather-bound blue
            "#3949AB", // indigo - the blue Librera wore before the redesign
            "#6B2131", // oxblood
            "#7A5230", // bronze
            "#000000" //

                                                                 );
    public static final List<String> ACCENT_COLORS = Arrays.asList(//
            "#E3C800", //
            "#EA5964", //
            "#00897B", //
            "#FFFFFF", //
            "#000000");
    /**
     * The catalogs a first start has, the same ones LibreraX offers: url, name, description,
     * icon and the language of its books (empty for every language). Those in the language of
     * the phone come first.
     */
    private static final String[][] OPDS_CATALOGS = {
            {"https://www.gutenberg.org/ebooks.opds/", "Project Gutenberg", "Free eBooks since 1971", ""},
            {"https://unglue.it/api/opds/", "Unglue.it", "Free Creative Commons eBooks", "en"},
            {"https://firesidefolio.com/opds/catalog", "Fireside Folio", "Free public-domain books, comics and magazines", "en"},
            {"https://gallica.bnf.fr/opds", "Gallica", "Bibliothèque nationale de France", "fr"},
            {"https://www.ebooksgratuits.com/opds/", "Ebooks libres et gratuits", "Livres numériques gratuits", "fr"},
            {"https://ebooks-bnr.com/opds/", "Bibliothèque numérique romande", "Ebooks gratuits", "fr"},
            {"https://www.textos.info/catalogo.atom", "textos.info", "Biblioteca virtual abierta y gratuita", "es"},
    };

    /** The catalogs the app had before, as they were kept: taken away from the list once. */
    private static final List<String> OPDS_OLD_DEFAULTS = Arrays.asList(
            "https://m.gutenberg.org/ebooks.opds/,Project Gutenberg,Free ebooks since 1971,assets://opds/opds.png;",
            "https://bookserver.archive.org/catalog/,Internet Archive,Internet Archive,assets://opds/opds.png;",
            SamlibOPDS.ROOT_AWARDS + ",Top Books to Read, Complete award winners listing,assets://opds/rating.png;");

    public static String opdsDefaults() {
        final String language = Locale.getDefault().getLanguage();
        final StringBuilder first = new StringBuilder();
        final StringBuilder rest = new StringBuilder();
        for (String[] c : OPDS_CATALOGS) {
            final String line = c[0] + "," + c[1] + "," + c[2] + ",assets://opds/opds.png;";
            (c[3].isEmpty() || c[3].equals(language) ? first : rest).append(line);
        }
        return first.toString() + rest;
    }

    /**
     * The built-in catalogs back, all of them and in their order, after the catalogs added by
     * hand, which stay: a restore must not lose a catalog of one's own and its login.
     */
    public static String opdsRestored(String links) {
        final String defaults = opdsDefaults();
        final StringBuilder own = new StringBuilder();
        if (links != null) {
            for (String line : links.split(";")) {
                if (line.trim().isEmpty() || line.indexOf(',') < 0) {
                    continue;
                }
                final String url = line.substring(0, line.indexOf(','));
                boolean builtIn = false;
                for (String[] c : OPDS_CATALOGS) {
                    builtIn |= c[0].equals(url);
                }
                if (!builtIn) {
                    own.append(line).append(';');
                }
            }
        }
        return own + defaults;
    }

    /**
     * The list kept from before, with the old built-in catalogs swapped for the new ones: the
     * catalogs added by hand stay where they are, the new ones after them. The same list when
     * there is nothing to swap.
     */
    public static String opdsMigrated(String links) {
        if (links == null) {
            return opdsDefaults();
        }
        boolean old = false;
        for (String line : OPDS_OLD_DEFAULTS) {
            if (links.contains(line)) {
                links = links.replace(line, "");
                old = true;
            }
        }
        if (!old) {
            return links;
        }
        final StringBuilder res = new StringBuilder(links);
        for (String line : opdsDefaults().split(";")) {
            if (!links.contains(line.substring(0, line.indexOf(',')))) {
                res.append(line).append(';');
            }
        }
        return res.toString();
    }

    public final static String READ_COLORS_DEAFAUL =
            // (name),(bg),(text),(0-day 1-nigth)
            "" + //
                    "1,#ffffff,#000000,0;" + //
                    "2,#f2f0e9,#383226,0;" + //
                    "3,#f9f5e8,#333333,0;" + //
                    //
                    "A,#3a3a3a,#c8c8c8,1;" + //
                    // A warm dark sepia: softer than black at night, and told apart from it on a
                    // PDF too, where only the page colour is taken
                    "B,#2b2620,#d8c7a3,1;" + //
                    "C,#000000,#ffffff,1;"; //
    public static final String TTS_REPLACEMENTS =

            "{'*[()\"«»*”“/\\\\[\\\\]]':' ' , " +//
                    "'*[?!:;–|—|―]':'. ' , " +//
                    "'it’s':'it is' , " +//
                    "'#bla':'bla disabled' , " +//
                    "'*(L|l)ibre.':'$1ibréra'}";//
    public static final String TTS_PUNCUATIONS = ".;:!?";
    public final static String DEFAULTS_TABS_ORDER = "0#1,1#1,2#1,3#1,4#1,5#0,6#0,7#0";
    final public static List<Integer> WIDGET_SIZE = Arrays.asList(0, 70, 100, 150, 200, 250);
    public final static int MAX_SPEED = 149;
    public final static int MODE_GRID = 1;
    public final static int MODE_LIST = 2;
    public final static int MODE_COVERS = 3;
    public final static int MODE_AUTHORS = 4;
    public final static int MODE_GENRE = 5;
    public final static int MODE_SERIES = 6;
    public final static int MODE_LIST_COMPACT = 7;
    public final static int MODE_USER_TAGS = 8;
    public final static int MODE_KEYWORDS = 9;
    public final static int MODE_LANGUAGES = 10;
    public final static int MODE_PUBLICATION_DATE = 11;
    public final static int MODE_PUBLISHER = 12;
    public final static int SYNC_SORT_DATE = 0;
    public final static int SYNC_SORT_TITLE = 1;
    public final static int SYNC_SORT_AUTHOR = 2;
    public final static int SYNC_SORT_PROGRESS = 3;
    public final static int BOOKMARK_MODE_BY_DATE = 1;
    public final static int BOOKMARK_MODE_BY_BOOK = 2;
    // end
    public final static int DOUBLE_CLICK_AUTOSCROLL = 0;
    public final static int DOUBLE_CLICK_ADJUST_PAGE = 1;
    public final static int DOUBLE_CLICK_NOTHING = 2;
    public final static int DOUBLE_CLICK_ZOOM_IN_OUT = 3;
    public final static int DOUBLE_CLICK_CENTER_HORIZONTAL = 4;
    public final static int DOUBLE_CLICK_CLOSE_BOOK = 5;
    public final static int DOUBLE_CLICK_CLOSE_BOOK_AND_APP = 6;
    public final static int DOUBLE_CLICK_CLOSE_HIDE_APP = 7;
    public final static int DOUBLE_CLICK_START_STOP_TTS = 8;
    public final static int DOUBLE_CLICK_SHARE_PAGE = 9;
    public final static int BR_SORT_BY_PATH = 0;
    public final static int BR_SORT_BY_DATE = 1;
    public final static int BR_SORT_BY_SIZE = 2;
    public final static int BR_SORT_BY_TITLE = 3;// not possible
    public final static int BR_SORT_BY_NUMBER = 4;// not possible
    public final static int BR_SORT_BY_PAGES = 5;// not possible
    public final static int BR_SORT_BY_EXT = 6;// not possible
    public final static int BR_SORT_BY_AUTHOR = 7;// not possible
    public final static int BR_SORT_BY_STAR_TIME = 8;
    public final static int BR_SORT_BY_YEAR = 9;
    public final static int NEXT_SCREEN_SCROLL_BY_PAGES = 0;
    public final static int OUTLINE_HEADERS_AND_SUBHEADERES = 0;
    public final static int OUTLINE_ONLY_HEADERS = 1;
    /** Which engine renders a PDF: see {@link #pdfEngine}. */
    public final static int PDF_ENGINE_MUPDF = 0;
    public final static int PDF_ENGINE_PDFIUM = 1;
    /** Which engine lays out a reflowable book: see {@link #epubEngine}. */
    /** What becomes of the annotations drawn on a PDF as it closes: see {@link #annotationsSaveMode}. */
    public final static int ANNOTATIONS_DONT_SAVE = 0;
    public final static int ANNOTATIONS_ASK = 1;
    public final static int ANNOTATIONS_SAVE_AUTO = 2;
    public final static int EPUB_ENGINE_MUPDF = 0;
    public final static int EPUB_ENGINE_FOLIATE = 1;
    public final static int PAGE_NUMBER_FORMAT_NUMBER = 0;
    public final static int PAGE_NUMBER_FORMAT_PERCENT = 1;
    public final static int CHAPTER_FORMAT_1 = 0;
    public final static int CHAPTER_FORMAT_2 = 1;
    public final static int CHAPTER_FORMAT_3 = 2;
    public final static int CHAPTER_FORMAT_4 = 4;
    public final static int AUTO_BRIGTNESS = -1000;
    public final static int READING_MODE_SCROLL = 1;
    public final static int READING_MODE_BOOK = 2;
    public final static int READING_MODE_MUSICIAN = 3;

    public final static int MUSIC_BUTTON_SMALL = 0;
    public final static int MUSIC_BUTTON_NORMAL = 1;
    public final static int MUSIC_BUTTON_LARGE = 2;
    public final static int READING_MODE_TAG_MANAGER = 4;
    public final static int READING_MODE_OPEN_WITH = 5;
    public final static int READING_MODE_SELECT_MODE = 6;
    public final static int READING_MODE_LIBRERAX = 7;
    public final static List<String> appDictionariesKeys = Arrays.asList(//
            "search", //
            "lingvo", //
            "linguee", //
            "dic", //
            "livio", //
            "tran", //
            "promt", //
            "fora", //
            "aard", //
            "web", //
            "encyc", // encyclopedias
            "oxford", //
            "mobifusion", //
            "cambridge", //
            "longman", //
            "oup",//
            "engl"//

            //
                                                                        );
    public static final List<String> langCodes =
            Arrays.asList("ar", "be", "bg", "ca", "cs", "de", "el", "en", "es", "eu", "fa", "fi", "fr", "ga", "he","iw",
                    "hi", "hu", "id", "it", "ja", "kk", "ko", "la", "lt", "ml", "nl", "no", "pl", "pt", "ro", "ru",
                    "sc", "sk", "sv", "sw", "ta", "th", "tr", "uk", "vi", "zh-rCN", "zh-rTW","gl");
    public static final int BOOKMARK_SORT_PAGE_ASC = 0;
    public static final int BOOKMARK_SORT_PAGE_DESC = 1;
    public static final int BOOKMARK_SORT_DATE_ASC = 2;
    public static final int BOOKMARK_SORT_DATE_DESC = 3;
    public static Map<String, String[]> CONVERTERS = new LinkedHashMap<>();
    public static Map<String, String> TTS_ENGINES = new LinkedHashMap<>();
    public static int COLOR_WHITE = Color.WHITE;
    public static int COLOR_WHITE_2 = Color.parseColor("#c8c8c8");
    // public static int COLOR_BLACK = Color.parseColor("#030303");
    public static int COLOR_BLACK = Color.BLACK;
    public static int COLOR_BLACK_2 = Color.parseColor("#3a3a3a");
    public static int COLOR_DAY_FG = Color.parseColor("#F2F2F2");
    public static int COLOR_NIGHT_FG = Color.parseColor("#0B0B0B");
    public static int WIDGET_LIST = 1;
    public static int WIDGET_GRID = 2;
    public static int EDIT_NONE = 0;
    public static int EDIT_PEN = 1;
    public static int EDIT_DELETE = 2;
    public static int TAP_NEXT_PAGE = 0;
    public static int TAP_PREV_PAGE = 1;
    public static int TAP_DO_NOTHING = 2;
    public static int STATUSBAR_POSITION_TOP = 1;
    public static int STATUSBAR_POSITION_BOTTOM = 2;
    public static int BLUE_FILTER_DEFAULT_COLOR = Color.BLACK;
    public static String MY_SYSTEM_LANG = "my";
    public static List<Integer> NEXT_KEYS = Arrays.asList(//
            KeyEvent.KEYCODE_VOLUME_UP, //
            KeyEvent.KEYCODE_PAGE_UP, //
            // KeyEvent.KEYCODE_DPAD_UP,//
            KeyEvent.KEYCODE_DPAD_RIGHT, //
            KeyEvent.KEYCODE_MEDIA_NEXT, //
            94, //
            105 //
            // KeyEvent.KEYCODE_DEL//
                                                         );
    public static List<Integer> PREV_KEYS = Arrays.asList(//
            KeyEvent.KEYCODE_VOLUME_DOWN, //
            KeyEvent.KEYCODE_PAGE_DOWN, //
            // KeyEvent.KEYCODE_DPAD_DOWN, //
            KeyEvent.KEYCODE_DPAD_LEFT, //
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, //
            95, //
            106 //
            // KeyEvent.KEYCODE_ENTER //

                                                         );
    public static int ACTION_BOOK_MODE = 1;
    public static int ACTION_SCROLL_MODE = 2;
    public static int ACTION_MUSIC_MODE = 3;
    public static int ACTION_SELECT_VIEW_MODE = 4;
    public static int ACTION_TAG_MANGER = 5;
    public static int ACTION_OPEN_WITH = 6;
    public static int ACTION_BOOK_INFORMATION = 7;
    public static int ACTION_BOOK_MENU = 8;

    public int defaultViewMode = ACTION_BOOK_MODE;
    public int defaultSingleClick = ACTION_SELECT_VIEW_MODE;
    public int defaultLongClick = ACTION_BOOK_MENU;

    private static AppState instance = new AppState();

    static {
        CONVERTERS.put("PDF",
                "https://cloudconvert.com/anything-to-pdf, https://topdf.com, https://www.zamzar.com" .split(", "));
        CONVERTERS.put("PDF Rotate",
                "https://www.pdfrotate.com, https://smaltilpdf.com/rotate-pdf, https://www.rotatepdf.net" .split(", "));
        CONVERTERS.put("EPUB", "https://cloudconvert.com/anything-to-epub, https://toepub.com" .split(", "));
        CONVERTERS.put("MOBI", "https://cloudconvert.com/anything-to-mobi, https://toepub.com" .split(", "));
        CONVERTERS.put("AZW3", "https://cloudconvert.com/anything-to-azw3, https://toepub.com" .split(", "));
        CONVERTERS.put("DOCX",
                "https://cloudconvert.com/anything-to-docx, https://document.online-convert.com/convert-to-docx, https://pdf2docx.com/" .split(
                        ", "));
        CONVERTERS.put("FB2",
                "https://cloudconvert.com/anything-to-fb2, https://ebook.online-convert.com/convert-to-fb2" .split(
                        ", "));
    }

    static {
        TTS_ENGINES.put("Google Text-to-Speech",
                "https://play.google.com/store/apps/details?id=com.google.android.tts");
        TTS_ENGINES.put("Acapela TTS Voices",
                "https://play.google.com/store/apps/details?id=com.acapelagroup.android.tts");
        TTS_ENGINES.put("Vocalizer TTS Voice",
                "https://play.google.com/store/apps/details?id=es.codefactory.vocalizertts");
        TTS_ENGINES.put("RHVoice",
                "https://play.google.com/store/apps/details?id=com.github.olga_yakovleva.rhvoice.android");
        TTS_ENGINES.put("SherpaTTS (F-Droid)", "https://f-droid.org/packages/org.woheller69.ttsengine");
    }

    /** Reading aloud and the MP3 and radio player play along with other apps instead of taking the sound from them. */
    public boolean mixWithOtherApps = false;
    /** Old: the same, one for the voice and one for the player. Read once into mixWithOtherApps. */
    public boolean allowOtherMusic = false;
    public boolean mp3MixWithOtherApps = false;
    /** Internet radio added to the built-in list: stream or .m3u addresses, one a line. See StreamPlaylist. */
    public String streamSources = "";
    /** The name of the stream played last, for the player line after a restart. */
    public String streamTitle;
    /** The names of the stations played lately, the last first, a "title\turl" line each. See StreamPlaylist. */
    @IgnoreHashCode public String streamRecent = "";
    public boolean isSystemThemeColor = false;
    public String allOPDSLinks = opdsDefaults();
    // The Sync tab was turned on for the account signed in now (UITab.showSyncTabOnce)
    @IgnoreHashCode public boolean isSyncTabShownForSignIn = false;
    public boolean opdsLargeCovers = true;
    public boolean createBookNameFolder = false;
    public String readColors = READ_COLORS_DEAFAUL;
    // public static String DEFAULTS_TABS_ORDER =
    // "0#1,1#1,2#1,3#1,4#1,5#1,6#0,7#1";BETA
    public String tabsOrder9 = DEFAULTS_TABS_ORDER;
    public int tintThemeColor = Color.parseColor(STYLE_COLORS.get(DEFAULT_STYLE_COLOR));
    public boolean isUiTextColor = false;
    public int uiTextColor = Color.BLUE;
    public int uiTextColorUser = Color.MAGENTA;
    public int statusBarColorDay = Color.parseColor(TEXT_COLOR_DAY);
    public int statusBarColorNight = Color.parseColor(TEXT_COLOR_NIGHT);
    @IgnoreHashCode public String statusBarColorDays = "#888888, #000000";
    @IgnoreHashCode public String statusBarColorNights = "#888888, #e2e2e2";
    // Musician's mode: one colour for the tap zone lines, the speed bar and the bookmarks, for
    // day and for night; 0 is the colour of the book's text, which they wore before
    public int musicColorDay = 0;
    public int musicColorNight = 0;
    @IgnoreHashCode public String musicColorDays = "#000000, #888888, #1976D2";
    @IgnoreHashCode public String musicColorNights = "#e2e2e2, #888888, #64B5F6";
    // public int tintColor =
    // Color.parseColor(STYLE_COLORS.get(STYLE_COLORS.size() - 2));
    public int userColor = Color.MAGENTA;
    public int helpHash = 0;
    @IgnoreHashCode public int doubleClickAction1 = DOUBLE_CLICK_ADJUST_PAGE;
    @IgnoreHashCode public int inactivityTime = 5;
    @IgnoreHashCode public int remindRestTime = -1;
    public int flippingInterval = 10;
    public int ttsTimer = 240;
    public int ttsPauseDuration = 50;
    public int transparencyUI = 250;
    @IgnoreHashCode public int pageNumberFormat = PAGE_NUMBER_FORMAT_NUMBER;
    @IgnoreHashCode public int chapterFormat = CHAPTER_FORMAT_3;
    public int outlineMode = OUTLINE_ONLY_HEADERS;
    @IgnoreHashCode public boolean isAllowTextSelection = true;
    //public boolean isFullScreen = true;
    //public boolean isFullScreenMain = false;
    public boolean isAccurateFontSize = false;
    public boolean isShowFooterNotesInText = false;
    // EPUB footnotes: java.util.zip opens entries faster, zip4j works better on some old Android versions
    @IgnoreHashCode public boolean isJavaZip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    public boolean isCharacterEncoding = false;
    public String characterEncoding = "UTF-8";
    @IgnoreHashCode public boolean isEditMode = true;
    public int fullScreenMode = FULL_SCREEN_NORMAL;
    public int fullScreenMainMode = FULL_SCREEN_NORMAL;
    public boolean isShowImages = true;
    public boolean isShowToolBar = true;

    public boolean isPlayListVisible = true;
    public String playlistDefault = L_PLAYLIST_RECENT;
    public boolean isShowPanelBookNameScrollMode = true;
    public boolean isShowPanelBookNameBookMode = false;
    public boolean isShowReadingProgress = true;
    public boolean isShowBottomSeekBar = true;
    public boolean isShowChaptersOnProgress = true;
    public boolean isShowSubChaptersOnProgress = true;
    // MuPDF is built with its 8-bit rasteriser alone (AA_BITS=8): any other level is not drawn
    public int antiAliasLevel = 8;
    /**
     * The engine a PDF is rendered, searched and read with: {@link #PDF_ENGINE_PDFIUM}, the
     * default, or {@link #PDF_ENGINE_MUPDF}. A default only reaches a fresh install: this is saved
     * with the rest of the state, so whoever was on MuPDF stays there. It applies to
     * .pdf files only - every other format is MuPDF's - and is read by
     * {@link org.ebookdroid.BookType#getCodecContextByPath(String)} each time a document is
     * opened, so the covers and the books follow the setting from the next open on.
     */
    public int pdfEngine = PDF_ENGINE_PDFIUM;
    /**
     * The engine a reflowable book is laid out, rendered and read with: {@link #EPUB_ENGINE_MUPDF}
     * (the default) or {@link #EPUB_ENGINE_FOLIATE}, which paginates it in a WebView with
     * foliate-js. It applies to every format Librera converts to an .epub - epub, fb2, mobi, docx,
     * odt, md, rtf - and is read by
     * {@link org.ebookdroid.droids.mupdf.codec.PdfContext#openReflowable(String, String)} each time
     * a book is opened, so a book already on screen keeps the engine it was opened with.
     */
    public int epubEngine = EPUB_ENGINE_MUPDF;
    /**
     * Whether foliate-js is also given the base stylesheet asset ({@link
     * com.foobnix.pdf.info.model.BookCSS#userStyleCss}) on top of the rules BookCSS generates.
     * Off by default: that asset is a replacement UA stylesheet written for MuPDF, which has none
     * of its own, and its table and display resets fight a browser's own layout. On, so the two
     * can be compared on the device.
     */
    public boolean epubFoliateBaseCss = false;

    /**
     * Which engine a PDF is to be rendered with, which in a build without MuPDF is PDFium however
     * {@link #pdfEngine} was left. A JS flavour is installed over the flavour it replaces and
     * reads its settings, so the stored value cannot be trusted to name an engine that is there.
     */
    public int getPdfEngine() {
        if (!Engines.IS_MUPDF) {
            return PDF_ENGINE_PDFIUM;
        }
        final int[] test = Engines.TEST_ENGINES.get();
        if (test != null && test[0] >= 0) {
            return test[0];
        }
        return pdfEngine;
    }

    /**
     * Which engine a reflowable book is to be laid out with; foliate-js in a build without MuPDF.
     * See {@link #getPdfEngine()}.
     */
    public int getEpubEngine() {
        if (!Engines.IS_MUPDF) {
            return EPUB_ENGINE_FOLIATE;
        }
        final int[] test = Engines.TEST_ENGINES.get();
        if (test != null && test[1] >= 0) {
            return test[1];
        }
        return epubEngine;
    }
    // n,
    // 25 - 25%
    // persent
    public int tabPositionInRecentDialog = 0;
    public boolean tapPositionTop = false;
    public boolean tabWithNames = true;
    public long fontExtractTime = 0;
    public int nextScreenScrollBy = NEXT_SCREEN_SCROLL_BY_PAGES;// 0 by
    public int nextScreenScrollMyValue = 15;
    public int statusBarPosition = STATUSBAR_POSITION_BOTTOM;
    public boolean isReplaceWhite = false;
    public int appTheme = THEME_LIGHT;
    public boolean isOpenLastBook = false;
    // sort by
    public boolean isSortAsc = false;
    public int sortBy = AppDB.SORT_BY.DATA.getIndex();
    public int sortByBrowse = BR_SORT_BY_PATH;
    public boolean sortByReverse = false;
    public int sortByFavorite = BR_SORT_BY_STAR_TIME;
    public boolean sortByFavoriteReverse = false;
    @IgnoreHashCode public boolean isBrightnessEnable = false;
    @IgnoreHashCode public boolean isAllowMinBrigthness = false;
    public boolean isShowRateUsOnExit = true;
    @IgnoreHashCode public boolean isRewindEnable = true;
    // The reader's own clock and battery are already up there; a second pair along the foot of
    // the page is the reader's to ask for rather than something to start with.
    @IgnoreHashCode public boolean isShowTime = false;
    @IgnoreHashCode public boolean isShowBattery = false;
    public int contrastImage = 0;
    public int brigtnessImage = 0;
    public boolean bolderTextOnImage = false;
    public boolean isEnableBCOptional1 = false;

    @IgnoreHashCode public boolean isShowContrastButton = false;
    @IgnoreHashCode public int appBrightness = AUTO_BRIGTNESS;
    @IgnoreHashCode public int appBrightnessNight = AUTO_BRIGTNESS;
    public volatile int fastReadSpeed = 200;
    public volatile int fastReadFontSize = 32;
    public volatile int fastManyWords = 2;
    public volatile float ttsSpeed = 1.0f;
    public volatile float ttsPitch = 1.0f;
    /** The TTS engine's package, or empty for the system default. See TTSEngine.getTTS. */
    public String ttsEngine = "";
    /** The language tag read in ("en-US"), or empty for the engine's default. */
    public String ttsLanguage = "";
    /** The engine's name for the voice read in, or empty for the language's default voice. */
    public String ttsVoice = "";
    @IgnoreHashCode public boolean ttsReadBySentences = true;
    @IgnoreHashCode public boolean ttsPauseAfterParagraph = false;
    @IgnoreHashCode public boolean isTTSHighlightReading = true;
    @IgnoreHashCode public String ttsSentecesDivs = TTS_PUNCUATIONS;
    @IgnoreHashCode public boolean ttsTunnOnLastWord = false;
    /** The book read aloud is recorded into WAV files instead of MP3. See TTSRecorder. */
    @IgnoreHashCode public boolean ttsRecordWav = false;
    /** The book read aloud is recorded into one file, each page added to its end, instead of a file per page. See TTSSingleFile. */
    @IgnoreHashCode public boolean ttsRecordSingle = false;
    @IgnoreHashCode public boolean isEnalbeTTSReplacements = true;
    public boolean isReferenceMode = false;
    public boolean isShowPageNumbers = false;
    public boolean isEnableAccessibility = false;
    @IgnoreHashCode @Deprecated public String lineTTSReplacements;
    @IgnoreHashCode public String lineTTSReplacements3 = TTS_REPLACEMENTS;
    public List<Integer> nextKeys = NEXT_KEYS;
    public List<Integer> prevKeys = PREV_KEYS;
    @IgnoreHashCode public boolean isUseVolumeKeys = true;
    @IgnoreHashCode public boolean isFastBookmarkByTTS = false;
    @IgnoreHashCode public boolean isShowTtsPageControls = true;
    @IgnoreHashCode public boolean isReverseKeys = Dips.isSmallScreen();
    @IgnoreHashCode public boolean isVisibleSorting = true;
    @IgnoreHashCode public boolean isShowBookmarsPanelInMusicMode = true;
    @IgnoreHashCode public boolean isShowBookmarsPanelInScrollMode = false;
    @IgnoreHashCode public boolean isShowBookmarsPanelInBookMode = false;
    @IgnoreHashCode public boolean isShowRectangularTapZones = true;
    // Musician's tap zones where the user put them: the left one, then the right one, each as x, y,
    // width and height in fractions of the space under the title bar; empty for where they start
    @IgnoreHashCode public String musicTapZones = "";
    // The same, kept apart for the screen turned on its side
    @IgnoreHashCode public String musicTapZonesLandscape = "";
    // Musician's own settings, behind the round button on its title row with the panels up:
    // the size of its name button (and of the close button and page slider that take its
    // height), one of MUSIC_BUTTON_*; whether the page slider stands beside it with the panels
    // away; when the speed bar and tap zones are seen; how a tap zone is drawn
    @IgnoreHashCode public int musicButtonSize = MUSIC_BUTTON_NORMAL;
    @IgnoreHashCode public boolean isShowMusicSeekBar = true;
    @IgnoreHashCode public boolean isShowMusicClose = true;
    // A round "1" beside its name, with the panels away, that goes to page 1
    @IgnoreHashCode public boolean isShowMusicPage1 = true;
    // Whether the speed bar and the tap zones are seen while the music scrolls and while it is
    // paused; tap zones seen in neither still turn the page
    @IgnoreHashCode public boolean isShowMusicSpeedScrolling = true;
    @IgnoreHashCode public boolean isShowMusicSpeedPaused = true;
    @IgnoreHashCode public boolean isShowMusicTapZonesScrolling = true;
    @IgnoreHashCode public boolean isShowMusicTapZonesPaused = true;
    // Musician's button with the panels away while the music scrolls; out of sight it still
    // brings the panels back. Paused it is always seen.
    @IgnoreHashCode public boolean isShowMusicButtonScrolling = true;
    @IgnoreHashCode public boolean isMusicTapZonesDotted = true;
    // The width, in dp, of the dotted line round a tap zone and of the speed bar's lines
    @IgnoreHashCode public int musicTapZoneLineWidth = 2;
    @IgnoreHashCode public int musicSpeedLineWidth = 2;
    @IgnoreHashCode public boolean isShowLastPageRed = false;
    @IgnoreHashCode public boolean isShowLineDividing = false;
    @IgnoreHashCode public boolean isShowBookmarsPanelText = true;
    public String musicText = "Musician";
    public int cropTop = 0;
    public int cropBottom = 0;
    public int cropLeft = 0;
    public int cropRigth = 0;

    @IgnoreHashCode public boolean isCropNotification = true;

    public boolean isDayNotInvert = true;
    public boolean isShowSearchBar = true;
    public boolean isShowFastScroll = true;
    public boolean isUseBGImageDay = false;
    public boolean isUseBGImageNight = false;
    public String bgImageDayPath = MagicHelper.IMAGE_BG_1;
    public String bgImageNightPath = MagicHelper.IMAGE_BG_1;
    public int bgImageDayTransparency = DAY_TRANSPARENCY;
    public int bgImageNightTransparency = NIGHT_TRANSPARENCY;
    public String appLang = AppState.MY_SYSTEM_LANG;
    public boolean isPrefFormatMode = false;
    public String prefScrollMode = PREF_SCROLL_MODE;
    public String prefBookMode = PREF_BOOK_MODE;
    public String prefMusicianMode = PREF_MUSIC_MODE;
    @IgnoreHashCode public volatile boolean isLoopAutoplay = false;
    public boolean isBookCoverEffect = false;
    public int editWith = EDIT_NONE;
    public String annotationDrawColor = "";
    public String annotationTextColor = ANNOTATION_COLORS.get(0);
    public int editAlphaColor = 100;

    public String displayPath = AppProfile.DOWNLOADS_DIR.getPath();

    public float editLineWidth = 3;
    // The pen draws a dotted line, in dashes of its own (StrokeDash)
    public boolean editLineDashed = false;
    // What the pen draws, one of DrawView.SHAPE_* or DrawPanel.NO_TOOL, and the colour it drew with last
    public int editShape = 0;
    // The tool stays picked after each drawing instead of being put down: a long press on it
    public boolean isEditShapeLocked = false;
    public String drawColor = DRAW_COLORS.get(0);
    // The drawing panel docked at the foot of the book instead of standing in a window
    public boolean isDrawPanelPinned = false;
    // A single tap opens the book in the mode it is set to - paged, as AppSP starts out -
    // rather than stopping to ask which mode to use. E-ink still starts on the chooser below.
    @IgnoreHashCode public boolean isRememberMode = true;
    public volatile boolean isAutoScroll = false;
    public int autoScrollSpeed = 120;
    @IgnoreHashCode public boolean isScrollSpeedByVolumeKeys = false;
    @IgnoreHashCode public int mouseWheelSpeed = 70;
    @IgnoreHashCode public String selectedText;
    // public int widgetHeigth = 100;
    public int widgetType = WIDGET_LIST;
    public int widgetItemsCount = 4;
    @IgnoreHashCode public String rememberDict1 = "web:Google Translate";
    @IgnoreHashCode public int rememberDict1Hash = 0;
    @IgnoreHashCode public int rememberDictHash2 = 0;
    @IgnoreHashCode public boolean isRememberDictionary;
    public String fromLang = "en";
    public String toLang = Urls.getLangCode();
    @IgnoreHashCode public int orientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR;
    public int previousLibraryMode = MODE_GRID;
    public int libraryMode = MODE_GRID;
    public int broseMode = MODE_LIST;
    public int recentMode = MODE_LIST;
    // The Sync tab: how its books are shown, and in which order
    public int syncMode = MODE_LIST;
    public int syncSortBy = SYNC_SORT_DATE;
    public boolean isSyncSortAsc = false;
    public int cloudMode = MODE_LIST_COMPACT;
    public int bookmarksMode = BOOKMARK_MODE_BY_DATE;
    public int starsMode = MODE_LIST_COMPACT;
    public boolean isBrowseGrid = false;
    public boolean isShowCloudsLine = true;
    public String fileToDelete;
    public int mp3seek = 0;
    public int colorDayText = COLOR_BLACK;
    public int colorDayBg = COLOR_WHITE;
    public int colorNigthText = COLOR_WHITE_2;
    public int colorNigthBg = COLOR_BLACK_2;
    public int colorDayForeground = COLOR_DAY_FG;
    public int colorNigthForeground = COLOR_NIGHT_FG;
    public boolean supportPDF = true;
    public boolean supportXPS = false;
    public boolean supportDJVU = true;
    public boolean supportEPUB = true;
    public boolean supportFB2 = true;
    public boolean supportRTF = true;
    public boolean supportODT = true;
    public boolean supportDOCX = true;
    public boolean supportMOBI = true;
    public boolean supportCBZ = false;
    public boolean supportZIP = true;
    public boolean supportArch = false;
    public boolean supportOther = false;
    public boolean supportTXT = false;
    public boolean isPreText = false;
    public boolean isLineBreaksText = false;
    public boolean isLineTitleBoldText = false;
    public boolean isIgnoreAnnotatations = false;
    /** Read only to carry an old choice over to {@link #annotationsSaveMode}. */
    @IgnoreHashCode public boolean isSaveAnnotatationsAutomatically = false;
    /** Whether annotations drawn on a PDF are written into it on closing, asked about, or dropped. */
    @IgnoreHashCode public int annotationsSaveMode = ANNOTATIONS_ASK;
    public boolean isShowWhatIsNewDialog = true;
    public boolean isShowCloseAppDialog = true;
    public boolean isFirstSurname = false;
    public boolean isScanOnLaunch = false;
    public boolean isAuthorTitleFromMetaPDF = false;
    public boolean isShowOnlyOriginalFileNames = false;
    public boolean isSkipFolderWithNOMEDIA = true;
    public boolean isOLED = false;
    public int cutP = 50;
    public volatile int statusBarTextSizeAdv = Dips.isXLargeScreen() ? 16 : 14;
    public volatile int statusBarTextSizeEasy = Dips.isXLargeScreen() ? 16 : 14;
    // Musician's mode has a title of its own size, bigger than scroll mode's
    public volatile int statusBarTextSizeMusician = Dips.isXLargeScreen() ? 18 : 16;
    public volatile int progressLineHeight = Dips.isXLargeScreen() ? 8 : 4;
    public String versionNew = "";
    public boolean isCutRTL = Urls.isRtl();
    public boolean isRTLByDefault = Urls.isRtl();
    // perofrmance
    public int pagesInMemory = 3;
    // How large the paged view made its pages, once a setting; read now only for the zooms kept
    // for books then - pages are made as large as the screen, and a zoom draws its part sharp
    public float pageQuality = 1.0f;
    // pageQuality brought down to the screen's size once, from the larger sizes it had before
    public boolean isPageQualityScreen = false;
    // The size pages were made at before that, for the zooms kept for books then
    public float pageQualityBefore = 0;
    public int rotate = 0;
    public int rotateViewPager = 0;
    @IgnoreHashCode public int tapzoneSize = Dips.isXLargeScreen() ? 15 : 25;
    public transient int allocatedMemorySize = (int) MemoryUtils.RECOMENDED_MEMORY_SIZE;
    @IgnoreHashCode public boolean isScrollAnimation = true;
    // Pages turned in the paged view as in a paper book: folded over by the corner. The default
    // effect (across the page); not on e-ink, nor with accessibility, as the slide is not
    @IgnoreHashCode public boolean isBookPageCurl = true;
    @IgnoreHashCode public boolean isEnableVerticalSwipe = true;
    @IgnoreHashCode public boolean isEnableHorizontalSwipe = true;
    @IgnoreHashCode public boolean isSwipeGestureReverse = false;
    public boolean isCustomizeBgAndColors = false;
    @IgnoreHashCode public boolean isVibration = true;
    @IgnoreHashCode public boolean isLockPDF = false;
    @IgnoreHashCode public boolean isCropPDF = false;
    public boolean selectingByLetters = Arrays.asList("ja", "zh", "ko", "vi")
                                              .contains(Urls.getLangCode());
    @IgnoreHashCode public long installationDate = System.currentTimeMillis();

    @IgnoreHashCode public boolean isShowLongBackDialog = false;
    @IgnoreHashCode public boolean isZoomInOutWithVolueKeys = false;
    @IgnoreHashCode public boolean isZoomInOutWithLock = true;
    public String customConfigColors = "";
    public boolean isStarsInWidget = false;
    public boolean isShowFastBookmarks = true;
    public boolean isShowOnlyAvailabeBooks = false;
    public boolean isCropBookCovers = true;
    public boolean isBorderAndShadow = true;
    public int coverBigSize =
            (int) (((Dips.screenWidthDP() / (Dips.screenWidthDP() / 110)) - 8) * (Dips.isXLargeScreen() ? 1.5f : 1));
    public int coverSmallSize = 80;
    /** How round book covers are cut, 0 (square) to 4; each step is TintUtil.COVER_RADIUS_STEP_DP. */
    public int coverRadius = 0;
    @IgnoreHashCode public int tapZoneTop = TAP_PREV_PAGE;
    @IgnoreHashCode public int tapZoneBottom = TAP_NEXT_PAGE;
    @IgnoreHashCode public int tapZoneLeft = TAP_PREV_PAGE;
    @IgnoreHashCode public int tapZoneRight = TAP_NEXT_PAGE;
    @IgnoreHashCode public int blueLightColor = BLUE_FILTER_DEFAULT_COLOR;
    @IgnoreHashCode public int blueLightAlpha = 30;
    @IgnoreHashCode public int blueLightAlphaNight = 30;
    @IgnoreHashCode public boolean isEnableBlueFilter = false;
    @IgnoreHashCode public boolean isEnableBlueFilterNight = false;
    public boolean proxyEnable = false;
    public String proxyServer = "";
    public int proxyPort = 0;
    public String proxyUser = "";
    public String proxyPassword = "";
    public String proxyType = PROXY_HTTP;
    public String nameVerticalMode = "";
    public String nameHorizontalMode = "";
    public String nameMusicianMode = "";
    public boolean isDisplayAllFilesInFolder = false;
    public boolean isAlwaysOpenOnPage1 = false;
    public boolean isHideReadBook = false;
    public boolean isFolderPreview = false;
    // A book on added storage has to be copied out of the document provider before its cover can
    // be read. It is worth it: a shelf of blank books is worse than the wait.
    public boolean isSafBookCovers = true;
    public String myAutoCompleteDb = "";
    public String bookTags = "";
    public String recentTag = "";
    public boolean isRestoreSearchQuery = false;
    public boolean lockBooksByDefault = false;
    public String searchQuery = "";
    @IgnoreHashCode public int hashCode = 0;
    @IgnoreHashCode public boolean isSelectTexByTouch = false;
    public boolean isAppPassword;
    public boolean isLoaded = false;
    public boolean isUseCalibreOpf = true;
    public boolean isDisplayAnnotation = false;
    public boolean isMirrorImage = false;
    public boolean isBionicMode = false;
    public boolean alwaysTwoPages = false;
    public boolean isDefaultHyphenLanguage = false;
    public String defaultHyphenLanguageCode = "en";
    public boolean isMenuIntegration = false;
    public boolean isShowFavTags = true;
    public boolean isShowFavPlaylist = true;
    public boolean isShowFavFolders = true;
    public boolean isShowFavBooks = true;
    public boolean isShowSyncBooks = false; // The Sync tab shows them now
    public boolean isShowTestBooks = false;
    public boolean isShowDiscardedBooks = true;
    @IgnoreHashCode public int sortBookmarksOrder = BOOKMARK_SORT_PAGE_ASC;
    public boolean isEnableTextReplacement = false;
    @IgnoreHashCode public boolean isSearchPageRange = false;
    public long textReplacementHash = 0;
    public boolean isShowSeriesNumberInTitle = true;
    public boolean enableImageScale = true;

    public static synchronized AppState get() {
        return instance;
    }

    public String getAppLang() {
        return AppState.get().appLang.equals(com.foobnix.model.AppState.MY_SYSTEM_LANG) ? Urls.getLangCode() :
                com.foobnix.model.AppState.get().appLang;
    }

    public static String keyToString(final List<Integer> list) {
        Collections.sort(list);
        final StringBuilder line = new StringBuilder();
        for (final int value : list) {
            line.append(value);
            line.append(",");
        }
        return line.toString();
    }

    public static List<Integer> stringToKyes(final String list) {
        final List<Integer> res = new ArrayList<>();

        for (final String value : list.split(",")) {
            if (value != null && !value.trim()
                                       .equals("")) {
                res.add(Integer.valueOf(value.trim()));
            }
        }
        Collections.sort(res);
        return res;
    }

    public List<Integer> getNextKeys() {
        return isReverseKeys ? prevKeys : nextKeys;
    }

    public List<Integer> getPrevKeys() {
        return isReverseKeys ? nextKeys : prevKeys;
    }

    public void defaults(Context a) {
        nameVerticalMode = a.getString(R.string.mode_vertical);
        nameHorizontalMode = a.getString(R.string.mode_horizontally);
        nameMusicianMode = a.getString(R.string.mode_musician);
        musicText = a.getString(R.string.musician);

        displayPath = AppProfile.DOWNLOADS_DIR.getPath();

        appTheme = Dips.isDarkThemeOn() ? AppState.THEME_DARK : com.foobnix.model.AppState.THEME_LIGHT;
        if (Dips.isEInk()) {
            appTheme = AppState.THEME_INK;
            isDayNotInvert = true;
            isEditMode = true;
            isRememberMode = false;
            isReverseKeys = true;
            isScrollAnimation = false;
            isBookPageCurl = false;
            tintThemeColor = Color.BLACK;
            transparencyUI = 255;
            bolderTextOnImage = true;
            isEnableBCOptional1 = true;
            brigtnessImage = -50;
            isZoomInOutWithLock = false;
        }
        if (Apps.isAccessibilityEnable(a)) {
            accessibilityDefaults();
        }

        if (!AppsConfig.LIBRERA_READER.equals(Apps.getPackageName(a)) && !AppsConfig.PRO_LIBRERA_READER.equals(
                Apps.getPackageName(a))) {
            isShowWhatIsNewDialog = false;
        }

        //if(!Android6.canWrite(a)){
        //Nice BG
            colorDayText = AppState.COLOR_BLACK;
            isUseBGImageDay = true;
            colorDayBg = AppState.COLOR_WHITE;
            colorDayForeground = AppState.COLOR_DAY_FG;

            isUseBGImageNight = true;
            colorNigthText = AppState.COLOR_WHITE;
            colorNigthBg = AppState.COLOR_BLACK;
            colorNigthForeground = AppState.COLOR_NIGHT_FG;
       // }
        // E-paper: plain white pages, no paper picture
        if (Dips.isEInk()) {
            isUseBGImageDay = false;
            colorDayBg = AppState.COLOR_WHITE;
            colorDayText = AppState.COLOR_BLACK;
        }
    }

    /** Every setting in musician's mode's own settings back as it is on a first start. */
    public void musicianDefaults(Context a) {
        musicText = a.getString(R.string.musician);
        musicButtonSize = MUSIC_BUTTON_NORMAL;
        isShowMusicSeekBar = true;
        isShowMusicClose = true;
        isShowMusicPage1 = true;
        isShowBookmarsPanelInMusicMode = true;
        musicColorDay = 0;
        musicColorNight = 0;
        isMusicTapZonesDotted = true;
        isShowMusicSpeedScrolling = true;
        isShowMusicSpeedPaused = true;
        isShowMusicTapZonesScrolling = true;
        isShowMusicTapZonesPaused = true;
        isShowMusicButtonScrolling = true;
        isShowRectangularTapZones = true;
        musicSpeedLineWidth = 2;
        musicTapZoneLineWidth = 2;
        musicTapZones = "";
        musicTapZonesLandscape = "";
        isShowLastPageRed = false;
        isShowLineDividing = false;
    }

    public void accessibilityDefaults() {
        AppState.get().isEnableAccessibility = true;
        AppState.get().tabWithNames = false;
        AppState.get().tapPositionTop = true;
        BookCSS.get().appFontScale = 1.1f;
        AppState.get().isScrollAnimation = false;
        AppState.get().isBookPageCurl = false;
        AppSP.get().isFirstTimeVertical = false;
        AppSP.get().isFirstTimeHorizontal = false;
        AppState.get().tabsOrder9 = com.foobnix.model.AppState.get().tabsOrder9.replace(UITab.PrefFragment.index + "#0",
                UITab.PrefFragment.index + "#1");
    }

    public boolean loadInit(final Context a) {
        boolean init = isLoaded;

        if (!isLoaded) {
            defaults(a);

            load(a);
            if (AppState.get().isShowPanelBookNameBookMode && AppState.get().statusBarPosition == com.foobnix.model.AppState.STATUSBAR_POSITION_TOP) {
                AppState.get().isShowPanelBookNameBookMode = false;
            }

            try {
                if (TxtUtils.isNotEmpty(AppState.get().lineTTSReplacements)) {
                    LinkedJSONObject o1 = new LinkedJSONObject(AppState.get().lineTTSReplacements);
                    LinkedJSONObject o3 = new LinkedJSONObject(AppState.get().lineTTSReplacements3);
                    Iterator<String> keys = o1.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        if (!key.startsWith("[")) {
                            String value = o1.getString(key);
                            o3.put(key, value);
                            LOG.d("migration", key, value);
                        }
                    }
                    AppState.get().lineTTSReplacements3 = o3.toString();
                    AppState.get().lineTTSReplacements = "";
                }
            } catch (Exception e) {
                LOG.e(e);
            }

            isLoaded = true;
        }

        return init;
    }

    public void load(final Context a) {
        if (a == null) {
            return;
        }

        IO.readObj(AppProfile.syncState, instance);
        // The night colour that was green on black looked the same as the black one on a PDF,
        // where only the page colour is taken: it gives way to the sepia one
        if (instance.readColors != null && instance.readColors.contains(OLD_NIGHT_GREEN)) {
            instance.readColors = instance.readColors.replace(OLD_NIGHT_GREEN, "B,#2b2620,#d8c7a3,1;");
        }
        migrateAnnotationsSave(instance);
        migrateMixWithOtherApps(instance);
    }

    /** Two settings, for the voice and for the player, now one for both: on if either was. */
    private static void migrateMixWithOtherApps(AppState state) {
        if (state.allowOtherMusic || state.mp3MixWithOtherApps) {
            state.mixWithOtherApps = true;
            state.allowOtherMusic = false;
            state.mp3MixWithOtherApps = false;
        }
    }

    /** The yes or no of saving annotations automatically, now one of three choices. */
    private static void migrateAnnotationsSave(AppState state) {
        if (state.isSaveAnnotatationsAutomatically) {
            state.annotationsSaveMode = ANNOTATIONS_SAVE_AUTO;
            state.isSaveAnnotatationsAutomatically = false;
        }
    }

    private static final String OLD_NIGHT_GREEN = "B,#000000,#8cffb5,1;";

    public void save(final Context a) {
        LOG.d("AppState-save");
        if (a == null) {
            return;
        }

        int currentHash = Objects.hashCode(instance, false);
        if (currentHash != instance.hashCode) {
            hashCode = currentHash;
            IO.writeObj(AppProfile.syncState, instance);
        }
    }
}
