package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

/** Reads and writes the local admin area overlay category toggles in the Minecraft instance's config folder. */
final class OverlayPreferences {

    /** The properties file name inside the Minecraft config directory. */
    static final String FILE = "nordtal-area-overlay.properties";

    private OverlayPreferences() {}

    /** Reads the saved enabled categories from {@code file}, or returns an empty set when absent or unreadable. */
    static Set<OverlayCategory> read(final Path file) {
        final EnumSet<OverlayCategory> enabled = EnumSet.noneOf(OverlayCategory.class);
        if (!Files.exists(file)) {
            return enabled;
        }
        final Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (final IOException ignored) {
            return enabled;
        }
        for (final OverlayCategory category : OverlayCategory.values()) {
            if (Boolean.parseBoolean(
                    properties.getProperty(key(category), "false").strip())) {
                enabled.add(category);
            }
        }
        return enabled;
    }

    /** Writes {@code enabled} categories to {@code file}, creating parent directories when needed. */
    static void write(final Path file, final Set<OverlayCategory> enabled) throws IOException {
        final Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        final Properties properties = new Properties();
        for (final OverlayCategory category : OverlayCategory.values()) {
            properties.setProperty(key(category), Boolean.toString(enabled.contains(category)));
        }
        try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            properties.store(writer, null);
        }
    }

    private static String key(final OverlayCategory category) {
        return category.name().toLowerCase(Locale.ROOT);
    }
}
