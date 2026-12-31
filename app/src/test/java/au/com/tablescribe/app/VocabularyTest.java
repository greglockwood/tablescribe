package au.com.tablescribe.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class VocabularyTest {
    private static final String LIST = "Ravenloft\n# NPCs\nStrahd\n Ireena Kolyana \n\nstrahd\n# Places\nBarovia; Vallaki\nStrahd";

    @Test public void splitsPastedTextAndDropsDuplicates() {
        assertEquals(List.of("Feywild", "Shadar-kai", "Aarakocra", "Anthony Swiftstride"),
            Vocabulary.terms("Feywild; Shadar-kai,Aarakocra\n Anthony Swiftstride ;;\r\nfeywild"));
        assertEquals(List.of(), Vocabulary.terms(" \n ; , "));
    }

    @Test public void spellingVariantsAreDifferentTerms() {
        assertEquals(List.of("Vecna", "Veckna"), Vocabulary.terms("Vecna\nVeckna"));
    }

    @Test public void headingsAreNotTerms() {
        assertEquals(List.of("Ravenloft", "Strahd", "Ireena Kolyana", "Barovia", "Vallaki"), Vocabulary.terms(LIST));
    }

    @Test public void categoriesFollowTheHeadings() {
        var categories = Vocabulary.categories(LIST);
        assertEquals(List.of("", "NPCs", "Places"), new ArrayList<>(categories.keySet()));
        assertEquals(List.of("Ravenloft"), categories.get(""));
        assertEquals(List.of("Strahd", "Ireena Kolyana"), categories.get("NPCs"));
        assertEquals("a term is only in the first category that has it",
            List.of("Barovia", "Vallaki"), categories.get("Places"));
    }

    @Test public void tidyingKeepsHeadingsAndTerms() {
        String tidy = Vocabulary.tidy(LIST);
        assertEquals(Vocabulary.categories(LIST), Vocabulary.categories(tidy));
        assertEquals("tidy text stays the same", tidy, Vocabulary.tidy(tidy));
        assertTrue(tidy.contains("Barovia\nVallaki"));
    }

    @Test public void combinesTextsInOrder() {
        assertEquals("Strahd; Barovia; Ireena", Vocabulary.combine(List.of("Strahd\nBarovia", "barovia; Ireena", "")));
        assertEquals("", Vocabulary.combine(List.of()));
    }

    @Test public void versionChangesWithTheVocabulary() {
        assertEquals(Vocabulary.version("Strahd; Barovia"), Vocabulary.version("Strahd; Barovia"));
        assertNotEquals(Vocabulary.version("Strahd; Barovia"), Vocabulary.version("Strahd"));
    }
}
