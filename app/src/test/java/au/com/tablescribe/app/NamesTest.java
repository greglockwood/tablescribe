package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class NamesTest {
    @Test public void folderNameIsSafeOnDisk() {
        assertEquals("curse-of-strahd-part-2", Names.folder("Curse of Strahd: Part 2!", List.of()));
        assertEquals("café-ünder", Names.folder("Café Ünder", List.of()));
        assertEquals("untitled", Names.folder("../..", List.of()));
    }

    @Test public void folderNameIsUniqueIgnoringCase() {
        assertEquals("strahd-3", Names.folder("Strahd", List.of("STRAHD", "strahd-2")));
    }

    @Test public void folderNameStaysWithinTheLengthLimit() {
        String first = Names.folder("a".repeat(200), List.of());
        String second = Names.folder("a".repeat(200), List.of(first));
        assertEquals(Names.MAX_LENGTH, first.length());
        assertTrue(second.endsWith("-2"));
        assertTrue(second.length() <= Names.MAX_LENGTH);
    }

    @Test public void fileNameKeepsCaseAndSpaces() {
        assertEquals("NPCs Places", Names.file("  NPCs / Places?  "));
        assertEquals("hidden", Names.file("..hidden"));
        assertEquals("", Names.file("///"));
    }
}
