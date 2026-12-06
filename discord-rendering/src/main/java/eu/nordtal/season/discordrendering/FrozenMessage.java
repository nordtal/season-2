package eu.nordtal.season.discordrendering;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;
import net.dv8tion.jda.api.components.MessageTopLevelComponent;
import net.dv8tion.jda.api.components.utils.ComponentDeserializer;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.data.DataArray;
import net.dv8tion.jda.api.utils.data.DataObject;
import net.dv8tion.jda.api.utils.data.DataType;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;

/** Opens the files and components of an approved Discord message without rendering its source. */
public final class FrozenMessage {

    /** Minimum reserved component id for delivery markers; authored payloads must stay below it. */
    public static final int MARKER_BASE = 1_000_000;

    private static final String ATTACHMENT = "attachment://";
    private static final String UPLOAD = "upload://";

    private FrozenMessage() {}

    public static MessageCreateData open(final String payload, final Function<String, Optional<FileUpload>> uploads) {
        return openInternal(payload, uploads, OptionalInt.empty());
    }

    /**
     * Opens an approved payload and stamps {@code marker} on its first top-level component.
     * Refuses any payload that already carries a component id in the reserved marker range.
     */
    public static MessageCreateData openWithMarker(
            final String payload, final Function<String, Optional<FileUpload>> uploads, final int marker) {
        if (marker <= MARKER_BASE) {
            throw new IllegalArgumentException("delivery marker must exceed " + MARKER_BASE + ", got " + marker);
        }
        return openInternal(payload, uploads, OptionalInt.of(marker));
    }

    /** Extracts the delivery marker from the first top-level component, or empty when none is present. */
    public static OptionalInt markerOf(final List<? extends MessageTopLevelComponent> components) {
        if (components.isEmpty()) {
            return OptionalInt.empty();
        }
        final int uniqueId = components.getFirst().getUniqueId();
        return uniqueId > MARKER_BASE ? OptionalInt.of(uniqueId) : OptionalInt.empty();
    }

    private static MessageCreateData openInternal(
            final String payload, final Function<String, Optional<FileUpload>> uploads, final OptionalInt marker) {
        final DataObject data = DataObject.fromJson(payload);
        final Map<String, FileUpload> stored = new LinkedHashMap<>();
        final List<String> banners = new ArrayList<>();
        files(data, uploads, stored, banners);
        if (data.isNull("components")) {
            if (marker.isPresent()) {
                throw new IllegalArgumentException("payload has no top-level component for delivery marker");
            }
            return MessageCreateData.fromContent(data.getString("content"));
        }
        final DataArray rawComponents = data.getArray("components");
        rejectReservedIds(rawComponents);
        if (marker.isPresent()) {
            if (rawComponents.length() == 0 || !rawComponents.isType(0, DataType.OBJECT)) {
                throw new IllegalArgumentException("payload has no top-level component for delivery marker");
            }
            rawComponents.getObject(0).put("id", marker.getAsInt());
        }
        final List<FileUpload> files =
                DocumentFiles.files(banners.stream().distinct().toList(), List.copyOf(stored.values()));
        final List<MessageTopLevelComponent> components = new ComponentDeserializer(files)
                .deserializeAs(MessageTopLevelComponent.class, rawComponents)
                .toList();
        return new MessageCreateBuilder()
                .useComponentsV2()
                .setComponents(components)
                .setFiles(files)
                .build();
    }

    private static void rejectReservedIds(final DataArray array) {
        for (int index = 0; index < array.length(); index++) {
            if (array.isType(index, DataType.OBJECT)) {
                rejectReservedIds(array.getObject(index));
            } else if (array.isType(index, DataType.ARRAY)) {
                rejectReservedIds(array.getArray(index));
            }
        }
    }

    private static void rejectReservedIds(final DataObject object) {
        if (object.isType("id", DataType.INT)) {
            final int id = object.getInt("id");
            if (id >= MARKER_BASE) {
                throw new IllegalArgumentException("payload carries reserved delivery marker id: " + id);
            }
        }
        for (final String key : object.keys()) {
            if (object.isType(key, DataType.OBJECT)) {
                rejectReservedIds(object.getObject(key));
            } else if (object.isType(key, DataType.ARRAY)) {
                rejectReservedIds(object.getArray(key));
            }
        }
    }

    private static void files(
            final DataObject object,
            final Function<String, Optional<FileUpload>> uploads,
            final Map<String, FileUpload> stored,
            final List<String> banners) {
        if (object.isType("url", DataType.STRING)) {
            final String address = object.getString("url");
            final String source =
                    address.startsWith(ATTACHMENT + UPLOAD) ? address.substring(ATTACHMENT.length()) : address;
            if (source.startsWith(UPLOAD)) {
                final FileUpload file =
                        stored.computeIfAbsent(source, key -> uploads.apply(key).orElseThrow());
                object.put("url", ATTACHMENT + file.getName());
            } else if (source.startsWith(ATTACHMENT)) {
                banners.add(source.substring(ATTACHMENT.length()));
            }
        }
        for (final String key : object.keys()) {
            if (object.isType(key, DataType.OBJECT)) {
                files(object.getObject(key), uploads, stored, banners);
            } else if (object.isType(key, DataType.ARRAY)) {
                files(object.getArray(key), uploads, stored, banners);
            }
        }
    }

    private static void files(
            final DataArray array,
            final Function<String, Optional<FileUpload>> uploads,
            final Map<String, FileUpload> stored,
            final List<String> banners) {
        for (int index = 0; index < array.length(); index++) {
            if (array.isType(index, DataType.OBJECT)) {
                files(array.getObject(index), uploads, stored, banners);
            } else if (array.isType(index, DataType.ARRAY)) {
                files(array.getArray(index), uploads, stored, banners);
            }
        }
    }
}
