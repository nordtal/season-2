package eu.nordtal.season.map;

import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.messages.Tone;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Verifies that the map frontend brand stylesheet stays aligned with {@link Tone#BRAND}. */
final class MapBrandCssTest {

    @Test
    void mapBrandStylesheetMatchesBrandTone() throws IOException {
        final String css = Files.readString(Path.of("frontend/src/brand.gen.css"), StandardCharsets.UTF_8);
        assertTrue(css.contains("--brand: " + Tone.BRAND.hex() + ";"), "brand.gen.css must match Tone.BRAND");
    }
}
