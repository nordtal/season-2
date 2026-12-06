package eu.nordtal.season.steward;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import eu.nordtal.season.database.DatabaseJson;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.alert.AlertChannel;
import eu.nordtal.season.database.alert.AlertType;
import eu.nordtal.season.steward.map.WorldMapApi;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * The JSON codec of steward's API: {@link DatabaseJson}'s codec, with the enums of {@link #LOWERCASE} in lowercase.
 */
public final class WireJson {

    /** The enums that the codec writes and reads in lowercase. */
    public static final List<Class<? extends Enum<?>>> LOWERCASE = List.of(
            AlertType.class,
            AlertChannel.class,
            Alert.Level.class,
            Alert.Target.Kind.class,
            WorldMapApi.TerrainState.class);

    private static final Gson GSON = build();

    private WireJson() {}

    /** Returns the codec of steward's routes. */
    public static Gson gson() {
        return GSON;
    }

    /** Returns how the wire spells a constant. */
    public static String spelled(final Enum<?> constant) {
        return LOWERCASE.contains(constant.getDeclaringClass())
                ? constant.name().toLowerCase(Locale.ROOT)
                : constant.name();
    }

    private static Gson build() {
        final GsonBuilder builder = DatabaseJson.gson().newBuilder();
        for (final Class<? extends Enum<?>> type : LOWERCASE) {
            register(builder, type);
        }
        return builder.create();
    }

    private static <E extends Enum<?>> void register(final GsonBuilder builder, final Class<E> type) {
        builder.registerTypeAdapter(type, new Lowercase<>(type).nullSafe());
    }

    private static final class Lowercase<E extends Enum<?>> extends TypeAdapter<E> {
        private final Class<E> type;

        Lowercase(final Class<E> type) {
            this.type = type;
        }

        @Override
        public void write(final JsonWriter out, final E value) throws IOException {
            out.value(spelled(value));
        }

        @Override
        public E read(final JsonReader in) throws IOException {
            final String text = in.nextString();
            for (final E constant : type.getEnumConstants()) {
                if (spelled(constant).equals(text)) {
                    return constant;
                }
            }
            throw new IOException("no " + type.getSimpleName() + " is spelled " + text);
        }
    }
}
