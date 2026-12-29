package com.foobnix.ext;

import org.ebookdroid.BookType;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import com.BaseExtractor;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.pdf.info.ExtUtils;

import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.librera.JSONArray;
import org.librera.JSONException;
import org.librera.LinkedJSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

public class CalirbeExtractor {

    public static boolean isCalibre(String path) {
        return getCalibreOPF(path) != null;
    }

    /**
     * The .opf file Calibre wrote for the book: the one with the book's own name, or the folder's
     * metadata.opf. Calibre gives each book a folder, so that one is about the book in it, in
     * however many formats; in a folder of several books it is about one of them, and only that one
     * may have its title.
     */
    public static File getCalibreOPF(String path) {
        final File book = new File(path);
        final File folder = book.getParentFile();
        final File own = new File(folder, ExtUtils.getFileNameWithoutExt(book.getName()) + ".opf");
        if (own.isFile() && !own.getName().equals(METADATA)) {
            return own;
        }
        final File metadata = new File(folder, METADATA);
        if (!metadata.isFile()) {
            return null;
        }
        return isOnlyBook(folder) || isAbout(metadata, path) ? metadata : null;
    }

    private static final String METADATA = "metadata.opf";

    /** The folder looked at last, when it was, and whether it holds one book: a scan asks for every book in it. */
    private static final class Folder {
        final String path;
        final long modified;
        final boolean onlyBook;

        Folder(String path, long modified, boolean onlyBook) {
            this.path = path;
            this.modified = modified;
            this.onlyBook = onlyBook;
        }
    }

    private static volatile Folder last;

    private static boolean isOnlyBook(File folder) {
        final long modified = folder.lastModified();
        final Folder known = last;
        if (known != null && known.path.equals(folder.getPath()) && known.modified == modified) {
            return known.onlyBook;
        }
        final Set<String> books = new HashSet<>();
        final String[] names = folder.list();
        if (names != null) {
            for (String name : names) {
                if (BookType.isSupportedExtByPath(name) && !ExtUtils.isImagePath(name)) {
                    books.add(nameOf(name));
                }
            }
        }
        last = new Folder(folder.getPath(), modified, books.size() <= 1);
        return books.size() <= 1;
    }

    /** "Book" for Book.epub, Book.fb2 and Book.fb2.zip: one book in three formats. */
    private static String nameOf(String file) {
        String name = ExtUtils.getFileNameWithoutExt(file).toLowerCase(Locale.US);
        if (file.toLowerCase(Locale.US).endsWith(".zip")) {
            name = ExtUtils.getFileNameWithoutExt(name);
        }
        return name;
    }

    /** Whether the title in metadata.opf is that of the book: Calibre calls the file "Title - Author", and an EPUB says its own. */
    private static boolean isAbout(File metadata, String path) {
        final String title = letters(getTitle(metadata));
        if (title.isEmpty()) {
            return false;
        }
        final String name = new File(path).getName();
        final int dash = name.lastIndexOf(" - ");
        if (title.equals(letters(ExtUtils.getFileNameWithoutExt(name)))
                || (dash > 0 && title.equals(letters(name.substring(0, dash))))) {
            return true;
        }
        return BookType.EPUB.is(path) && title.equals(letters(EpubExtractor.get().getBookMetaInformation(path).getTitle()));
    }

    /** The letters and digits alone: a file name has other marks than a title. */
    private static String letters(String text) {
        final StringBuilder b = new StringBuilder();
        for (char c : Normalizer.normalize(TxtUtils.nullToEmpty(text), Normalizer.Form.NFD).toLowerCase(Locale.US).toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static String getTitle(File metadata) {
        try (FileInputStream in = new FileInputStream(metadata)) {
            final XmlPullParser xpp = XmlParser.buildPullParser();
            xpp.setInput(in, "UTF-8");
            for (int event = xpp.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xpp.next()) {
                if (event == XmlPullParser.START_TAG && ("dc:title".equals(xpp.getName()) || "dcns:title".equals(xpp.getName()))) {
                    return xpp.nextText();
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    public static String getBookOverview(String path) {
        try {

            File metadata = getCalibreOPF(path);
            if (metadata==null || !metadata.isFile()) {
                return null;
            }

            XmlPullParser xpp = XmlParser.buildPullParser();
            xpp.setInput(new FileInputStream(metadata), "UTF-8");

            int eventType = xpp.getEventType();

            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    if ("dc:description".equals(xpp.getName()) || "dcns:description".equals(xpp.getName())) {
                        return Jsoup.clean(xpp.nextText(), Safelist.simpleText());
                    }
                }
                eventType = xpp.next();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return "";
    }

    public static String add(String value, String div, String value2) {
        if(TxtUtils.isNotEmpty(value) && value.contains(div+value2)){
            return value;
        }
        return TxtUtils.isEmpty(value) ? value2 : value + div + value2;
    }

    public static EbookMeta getBookMetaInformation(String path) {
        EbookMeta meta = EbookMeta.Empty();
        try {


            File metadata = getCalibreOPF(path);

            if (metadata ==null || !metadata.isFile()) {
                return null;
            }

            XmlPullParser xpp = XmlParser.buildPullParser();
            final FileInputStream inputStream = new FileInputStream(metadata);
            xpp.setInput(inputStream, "UTF-8");

            List<String[]> dates = new ArrayList<>();
            int eventType = xpp.getEventType();

            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    if ("dc:title".equals(xpp.getName()) || "dcns:title".equals(xpp.getName())) {
                        meta.setTitle(add(meta.getTitle(), " - ", xpp.nextText()));
                    }

                    if ("dc:creator".equals(xpp.getName()) || "dcns:creator".equals(xpp.getName())) {
                        String author =  xpp.nextText();
                        meta.setAuthor(add(meta.getAuthor(), ", ",author));
                    }

                    if ("dc:date".equals(xpp.getName()) || "dcns:date".equals(xpp.getName())) {
                        String event = PubDate.event(xpp);
                        dates.add(new String[]{event, xpp.nextText()});
                    }

                    if ("dc:subject".equals(xpp.getName()) || "dcns:subject".equals(xpp.getName())) {
                        meta.setGenre(add(meta.getGenre(), ", ", xpp.nextText()));

                    }

                    if ("dc:publisher".equals(xpp.getName()) || "dcns:publisher".equals(xpp.getName())) {
                        meta.setPublisher(xpp.nextText());
                    }

                    if ("dc:identifier".equals(xpp.getName()) || "dcns:identifier".equals(xpp.getName())) {
                        String id = xpp.getAttributeValue(null,"opf:scheme");
                        if(TxtUtils.isNotEmpty(id)){
                            meta.setIsbn(add(meta.getIsbn(), ", ",id +": " +xpp.nextText()));
                        }else {
                            meta.setIsbn(add(meta.getIsbn(), ", ",xpp.nextText()));
                        }

                    }

                    if (meta.getLang() == null && ("dc:language".equals(xpp.getName()) || "dcns:language".equals(xpp.getName()))) {
                        meta.setLang(xpp.nextText());
                    }

                    if ("meta".equals(xpp.getName())) {
                        String attrName = xpp.getAttributeValue(null, "name");
                        String attrContent = xpp.getAttributeValue(null, "content");

                        if(TxtUtils.isNotEmpty(attrContent)) {
                            if ("calibre:series".equals(attrName)) {
                                meta.setSequence(attrContent.replace(",", ""));
                            }

                            if ("calibre:series_index".equals(attrName)) {
                                try {
                                    if (attrContent.contains(".")) {
                                        meta.setsIndex((int) Float.parseFloat(attrContent));
                                    } else {
                                        meta.setsIndex(Integer.parseInt(attrContent));
                                    }
                                } catch (Exception e) {
                                    LOG.e(e);
                                }
                            }
                        }

                        if ("calibre:user_metadata:#genre".equals(attrName)) {
                            LOG.d("userGenre", attrContent);
                            try {
                                LinkedJSONObject obj = new LinkedJSONObject(attrContent);
                                try {
                                    String ge = obj.getString("#value#");

                                    meta.setGenre(add(meta.getGenre(), ", ", ge));

                                } catch (JSONException e) {
                                    JSONArray jsonArray = obj.getJSONArray("#value#");
                                    String res = "";
                                    for (int i = 0; i < jsonArray.length(); i++) {
                                        res = res + "," + jsonArray.getString(i);
                                    }
                                    String ge1 = TxtUtils.replaceFirst(res, ",", "");

                                    meta.setGenre(add(meta.getGenre(), ", ", ge1));
                                }
                            } catch (Exception e) {
                                LOG.e(e);
                            }
                        }
                        if ("calibre:user_metadata:#keywords".equals(attrName) || "calibre:user_metadata:#keyword".equals(attrName)) {
                            LOG.d("user keywords", attrContent);
                            try {
                                LinkedJSONObject obj = new LinkedJSONObject(attrContent);
                                try {
                                    String ge = obj.getString("#value#");

                                    meta.setKeywords(add(meta.getKeywords(), ", ", ge));

                                } catch (JSONException e) {
                                    JSONArray jsonArray = obj.getJSONArray("#value#");
                                    String res = "";
                                    for (int i = 0; i < jsonArray.length(); i++) {
                                        res = res + "," + jsonArray.getString(i);
                                    }
                                    String ge1 = TxtUtils.replaceFirst(res, ",", "");

                                    meta.setKeywords(add(meta.getKeywords(), ", ", ge1));
                                }
                            } catch (Exception e) {
                                LOG.e(e);
                            }
                        }

                        if ("librera:user_metadata:#genre".equals(attrName)) {
                            LOG.d("librera-userGenre", attrContent);
                            try {

                                meta.setGenre(add(meta.getGenre(), ", ", attrContent));
                            } catch (Exception e) {
                                LOG.e(e);
                            }
                        }

                    }

                    if ("reference".equals(xpp.getName()) && "cover".equals(xpp.getAttributeValue(null, "type"))) {
                        try {
                            String imgName = xpp.getAttributeValue(null, "href");
                            File rootFolder = new File(path).getParentFile();
                            final File img = new File(rootFolder, imgName);
                            FileInputStream fileStream = new FileInputStream(img);
                            meta.coverImage = BaseExtractor.getEntryAsByte(fileStream);
                            LOG.d("reference-img", img.getPath(), img.isFile());
                            fileStream.close();
                        } catch (Exception e) {
                            LOG.e(e);
                        }

                    }

                }
                eventType = xpp.next();
            }
            inputStream.close();
            meta.setYear(PubDate.published(dates));
        } catch (Exception e) {
            LOG.e(e);
        }

        return meta;

    }
}
