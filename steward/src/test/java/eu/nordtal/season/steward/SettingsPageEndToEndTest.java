package eu.nordtal.season.steward;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * smp's settings tab in Chromium, over the preview's Steward, the agent's plugin file routes and its volume.
 *
 * {@code frontend/e2e/settings-plugins.ts} drives the page; Chromium is {@code NORDTAL_CHROMIUM}.
 */
class SettingsPageEndToEndTest {

    @TempDir
    Path scratch;

    @Test
    void theTabListsTheNordtalGroupsThenExactlyThePluginFilesAndASaveWritesOnlyItsFile() throws Exception {
        PlaywrightPreviewRunner.run(
                scratch,
                "steward/frontend/e2e/settings-plugins.ts",
                "browser.log",
                3,
                (preview, state) -> List.of(
                        preview.base(),
                        state.toString(),
                        preview.volumes().toString(),
                        PlaywrightPreviewRunner.property("steward.shots")));
    }
}
