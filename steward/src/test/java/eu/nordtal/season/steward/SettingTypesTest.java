package eu.nordtal.season.steward;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks that the committed setting groups are the ones the specs give, so a renamed field breaks the frontend. */
class SettingTypesTest {

    @Test
    void theCommittedTypesAreTheOnesTheSpecsGive() throws IOException {
        assertEquals(
                SettingTypes.types(),
                Files.readString(SettingTypes.TYPES, StandardCharsets.UTF_8),
                "frontend/src/lib/settings.gen.ts is stale: run ./gradlew :steward:generateApiTypes");
    }

    @Test
    void theCommittedGroupsAreTheOnesTheSpecsGive() throws IOException {
        assertEquals(
                SettingTypes.groups(),
                Files.readString(SettingTypes.GROUPS, StandardCharsets.UTF_8),
                "frontend/src/lib/settings.gen.json is stale: run ./gradlew :steward:generateApiTypes");
    }

    @Test
    void everyGroupIsListedOnce() {
        final List<String> ids =
                SettingRoots.ROOTS.stream().map(SettingRoots.Root::id).toList();
        assertEquals(ids.stream().distinct().toList(), ids);
        assertEquals(37, ids.size());
    }
}
