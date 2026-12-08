package eu.nordtal.season.steward;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies Steward's rendered UI invariants across five viewports in Chromium against {@link StewardPreview}. */
class RenderedInvariantsEndToEndTest {

    @TempDir
    Path scratch;

    @Test
    void renderedPagesSatisfyLayoutTypographyContrastControlAndFocusInvariantsAcrossFiveViewports() throws Exception {
        PlaywrightPreviewRunner.run(
                scratch,
                "steward/frontend/e2e/rendered-invariants.ts",
                "rendered-invariants.log",
                4,
                (preview, state) -> List.of(preview.base(), state.toString()));
    }
}
