package org.ebookdroid.common.settings.books;

import androidx.test.platform.app.InstrumentationRegistry;
import com.foobnix.dao2.DaoMaster;
import com.foobnix.dao2.FileMeta;
import com.foobnix.dao2.FileMetaDao;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.ui2.AppDB;
import java.util.UUID;
import org.junit.Test;

import static org.junit.Assert.*;

public class ReaderProgressWriteTest {
    @Test public void closingABookPreservesMetadataSavedByAnotherWriter() {
        AppProfile.init(InstrumentationRegistry.getInstrumentation().getTargetContext());
        AppDB db = AppDB.get();
        String path = "/books/" + UUID.randomUUID() + ".epub";
        String key = ExtUtils.getFileName(path);
        try {
            FileMeta original = db.getOrCreate(path);
            original.setTitle("Old title");
            db.save(original);

            FileMetaDao other = new DaoMaster(db.getDao().getDatabase()).newSession().getFileMetaDao();
            FileMeta edited = other.load(path);
            edited.setTitle("New title");
            other.update(edited);

            AppBook position = new AppBook(path);
            position.p = 0.8f;
            SharedBooks.cache.put(key, position);
            SharedBooks.syncToDb(path);

            assertEquals(0.8f, db.load(path).getIsRecentProgress(), 0.0001f);
            other.detach(edited);
            FileMeta stored = other.load(path);
            assertEquals("New title", stored.getTitle());
            assertEquals(0.8f, stored.getIsRecentProgress(), 0.0001f);
        } finally {
            SharedBooks.cache.remove(key);
            db.deleteBy(path);
        }
    }
}
