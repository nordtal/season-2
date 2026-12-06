package eu.nordtal.season.database.setting;

import com.google.gson.JsonParser;
import eu.nordtal.season.common.Sha256;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Computes the canonical revision hash shared by Steward and game servers for a setting group's stored overrides. */
public final class SettingRevisions {

    private SettingRevisions() {}

    /** Returns the SHA-256 fingerprint of {@code stored} sorted by path with canonical JSON values. */
    public static String of(final List<SettingStore.Value> stored) {
        Objects.requireNonNull(stored, "stored");
        final StringBuilder text = new StringBuilder();
        stored.stream()
                .sorted(Comparator.comparing(SettingStore.Value::path))
                .forEach(value -> text.append(value.path())
                        .append('=')
                        .append(JsonParser.parseString(value.value()))
                        .append('\n'));
        return Sha256.hex(text.toString());
    }

    /** Returns {@code stored} as an insertion-ordered map of path to JSON text sorted by path. */
    public static Map<String, String> asMap(final List<SettingStore.Value> stored) {
        Objects.requireNonNull(stored, "stored");
        final Map<String, String> map = new LinkedHashMap<>();
        stored.stream()
                .sorted(Comparator.comparing(SettingStore.Value::path))
                .forEach(value -> map.put(value.path(), value.value()));
        return map;
    }
}
