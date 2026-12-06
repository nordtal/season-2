package eu.nordtal.season.database.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** Verifies the shared English run search vocabulary and excludes German backup aliases. */
class RunSearchVocabularyTest {

    @Test
    void matchesEnglishKindAndStatusTermsAndExcludesGermanBackupAlias() {
        assertTrue(RunSearchVocabulary.matchingKinds("backup").contains(UpdateKind.BACKUP));
        assertTrue(RunSearchVocabulary.matchingKinds("report").contains(UpdateKind.BACKUP));
        assertTrue(RunSearchVocabulary.matchingKinds("stop").contains(UpdateKind.DOWN));
        assertTrue(RunSearchVocabulary.matchingStatuses("failed").contains(UpdateStatus.FAILED));
        assertTrue(RunSearchVocabulary.matchingStatuses("waiting").contains(UpdateStatus.PENDING));
        assertEquals(Set.of(), RunSearchVocabulary.matchingKinds("sicherung"));
        assertEquals(Set.of(), RunSearchVocabulary.matchingStatuses("sicherung"));
    }
}
