package com.foobnix.work;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** A private instrumentation fixture for partial and failed directory listings. */
public class LoadingFolderTestProvider extends ContentProvider {
    private final AtomicReference<String> lastFolder = new AtomicReference<>();

    @Override public boolean onCreate() { return true; }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                   String[] selectionArgs, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(projection);
        String folder = DocumentsContract.getTreeDocumentId(uri);
        if (!"children".equals(uri.getLastPathSegment())) {
            addDocument(cursor, folder, "Library", Document.MIME_TYPE_DIR);
            return cursor;
        }
        Bundle extras = new Bundle();
        if (folder.startsWith("offline-")) {
            extras.putString(DocumentsContract.EXTRA_ERROR, "Folder is offline");
        } else {
            addDocument(cursor, "first", "First.epub", "application/epub+zip");
            if (folder.equals(lastFolder.getAndSet(folder))) {
                addDocument(cursor, "second", "Second.pdf", "application/pdf");
            } else {
                extras.putBoolean(DocumentsContract.EXTRA_LOADING, true);
                getContext().getContentResolver().notifyChange(uri, null);
            }
        }
        cursor.setExtras(extras);
        return cursor;
    }

    private static void addDocument(MatrixCursor cursor, String id, String name, String mimeType) {
        cursor.newRow().add(Document.COLUMN_DOCUMENT_ID, id)
                .add(Document.COLUMN_DISPLAY_NAME, name)
                .add(Document.COLUMN_MIME_TYPE, mimeType)
                .add(Document.COLUMN_SIZE, 100L)
                .add(Document.COLUMN_LAST_MODIFIED, 1000L);
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        // The fixture models a provider that can only be opened with a folder grant.
        DocumentsContract.getTreeDocumentId(uri);
        String id = DocumentsContract.getDocumentId(uri);
        return openPipeHelper(uri, "application/octet-stream", null, id,
                (pipe, ignored, type, options, text) -> {
                    try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe)) {
                        out.write(text.getBytes(StandardCharsets.UTF_8));
                    } catch (IOException closed) {
                        // The metadata reader can close the pipe without consuming the whole file.
                    }
                });
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
