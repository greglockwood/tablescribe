package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

public class JsonFileTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File file;

    @Before public void setUp() {
        file = new File(folder.getRoot(), "session.json");
    }

    @Test public void replacesTheWholeFile() throws Exception {
        JsonFile.write(file, new JSONObject().put("name", "a much longer first version"));
        JsonFile.write(file, new JSONObject().put("name", "b"));
        assertEquals("b", JsonFile.read(file).getString("name"));
        assertEquals("no temporary files stay behind", 1, folder.getRoot().list().length);
    }

    @Test public void missingFile() throws Exception {
        assertFalse(JsonFile.exists(file));
        assertEquals(0, JsonFile.readOrEmpty(file).length());
        assertThrows(IOException.class, () -> JsonFile.read(file));
    }

    @Test public void damagedFileIsReportedRatherThanTakenAsEmpty() throws Exception {
        Files.write(file.toPath(), "{\"name\": ".getBytes());
        assertThrows(JSONException.class, () -> JsonFile.readOrEmpty(file));
    }

    @Test public void failedWriteLeavesTheOldContents() throws Exception {
        JsonFile.write(file, new JSONObject().put("name", "old"));
        assertTrue(folder.getRoot().setWritable(false));
        try {
            assertThrows(IOException.class, () -> JsonFile.write(file, new JSONObject().put("name", "new")));
        } finally {
            assertTrue(folder.getRoot().setWritable(true));
        }
        assertEquals("old", JsonFile.read(file).getString("name"));
    }
}
