package com.foobnix.pdf.info;

import com.foobnix.model.AppBookmark;
import com.foobnix.ui2.AppDB;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the books that are no longer where their bookmarks say, among the books of the Library,
 * by the file name - what the progress and the marks of a book are filed under too.
 *
 * Made for one reading of a list: what is found is remembered, and the Library is read only when
 * a book is missing.
 */
public class MovedBooks {

    private final Map<String, List<String>> found = new HashMap<>();
    private Map<String, List<String>> library;

    /**
     * Points a bookmark of a moved book at the book. Only this copy of the bookmark changes, not
     * the saved one. With several books of that name it is the first of them, and all are in
     * {@link AppBookmark#movedTo} to choose from.
     */
    public void follow(AppBookmark bookmark) {
        final String path = bookmark.getPath();
        if (path == null) {
            return;
        }
        List<String> books = found.get(path);
        if (books == null) {
            books = isInPlace(path) ? Collections.<String>emptyList() : find(ExtUtils.getFileName(path));
            found.put(path, books);
        }
        if (!books.isEmpty()) {
            bookmark.setPath(books.get(0));
            bookmark.movedTo = books;
        }
    }

    private static boolean isInPlace(String path) {
        return ExtUtils.isExteralSD(path) || Clouds.isCloud(path) || new File(path).isFile();
    }

    private List<String> find(String name) {
        if (library == null) {
            library = byName(AppDB.get().getLibraryPaths());
        }
        final List<String> result = new ArrayList<>();
        final List<String> books = library.get(name);
        if (books != null) {
            for (String book : books) {
                // The Library may not know yet that a book is gone
                if (isInPlace(book)) {
                    result.add(book);
                }
            }
        }
        return result;
    }

    private static Map<String, List<String>> byName(Collection<String> paths) {
        // A book can be in the Library both as a file and as a document of a folder handed over:
        // that is one book, and the file is the one to open
        final Map<String, String> books = new LinkedHashMap<>();
        for (String path : paths) {
            if (path == null || TempBook.is(path)) {
                continue;
            }
            final String key = ExtUtils.getBookKey(path);
            if (!books.containsKey(key) || !ExtUtils.isExteralSD(path)) {
                books.put(key, path);
            }
        }
        final List<String> sorted = new ArrayList<>(books.values());
        Collections.sort(sorted);
        final Map<String, List<String>> result = new HashMap<>();
        for (String path : sorted) {
            final String name = ExtUtils.getFileName(path);
            List<String> same = result.get(name);
            if (same == null) {
                same = new ArrayList<>();
                result.put(name, same);
            }
            same.add(path);
        }
        return result;
    }
}
