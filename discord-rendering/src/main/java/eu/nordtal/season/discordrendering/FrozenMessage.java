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

    /** Returns a canonical content fingerprint of a stored frozen Discord payload for readback matching. */
    public static String contentFingerprint(final String frozenPayloadJson) {
        final DataObject data = DataObject.fromJson(frozenPayloadJson);
        if (data.isNull("components")) {
            return "content:" + data.getString("content", "");
        }
        final DataArray normalized = normalizeArray(data.getArray("components"));
        return "components:" + normalized;
    }

    /** Returns the matching canonical fingerprint for a live Discord message's content and Components V2 tree. */
    public static String contentFingerprint(
            final String rawContent, final List<? extends MessageTopLevelComponent> components) {
        if (components.isEmpty()) {
            return "content:" + rawContent;
        }
        final DataObject built = new MessageCreateBuilder()
                .useComponentsV2()
                .setComponents(List.copyOf(components))
                .build()
                .toData();
        return "components:" + normalizeArray(built.getArray("components"));
    }

    private static DataArray normalizeArray(final DataArray source) {
        final DataArray out = DataArray.empty();
        for (int index = 0; index < source.length(); index++) {
            if (source.isType(index, DataType.OBJECT)) {
                out.add(normalizeObject(source.getObject(index)));
            } else if (source.isType(index, DataType.ARRAY)) {
                out.add(normalizeArray(source.getArray(index)));
            } else if (source.isType(index, DataType.STRING)) {
                out.add(source.getString(index));
            } else if (source.isType(index, DataType.INT)) {
                out.add(source.getLong(index));
            } else if (source.isType(index, DataType.FLOAT)) {
                out.add(source.getDouble(index));
            } else if (source.isType(index, DataType.BOOLEAN)) {
                out.add(source.getBoolean(index));
            } else {
                out.add(null);
            }
        }
        return out;
    }

    private static DataObject normalizeObject(final DataObject source) {
        final DataObject out = DataObject.empty();
        final List<String> keys = new ArrayList<>(source.keys());
        keys.sort(String::compareTo);
        for (final String key : keys) {
            if (isTransientKey(key) || source.isNull(key)) {
                continue;
            }
            if (key.equals("spoiler") && source.isType(key, DataType.BOOLEAN) && !source.getBoolean(key)) {
                continue;
            }
            if (key.equals("disabled") && source.isType(key, DataType.BOOLEAN) && !source.getBoolean(key)) {
                continue;
            }
            if (key.equals("url") && source.isType(key, DataType.STRING)) {
                out.put(key, normalizeUrl(source.getString(key)));
            } else if (source.isType(key, DataType.OBJECT)) {
                out.put(key, normalizeObject(source.getObject(key)));
            } else if (source.isType(key, DataType.ARRAY)) {
                out.put(key, normalizeArray(source.getArray(key)));
            } else {
                out.put(key, source.get(key));
            }
        }
        return out;
    }

    private static boolean isTransientKey(final String key) {
        return key.equals("id")
                || key.equals("proxy_url")
                || key.equals("width")
                || key.equals("height")
                || key.equals("size")
                || key.equals("content_type")
                || key.equals("placeholder")
                || key.equals("placeholder_version")
                || key.equals("loading_state")
                || key.equals("flags");
    }

    private static String normalizeUrl(final String raw) {
        final String stripped = raw.startsWith(ATTACHMENT + UPLOAD) ? raw.substring(ATTACHMENT.length()) : raw;
        if (stripped.startsWith(UPLOAD)) {
            return "upload:" + stripped.substring(UPLOAD.length());
        }
        if (stripped.startsWith(ATTACHMENT)) {
            return normalizeAttachmentName(stripped.substring(ATTACHMENT.length()));
        }
        final int attachmentsIndex = stripped.indexOf("/attachments/");
        if (attachmentsIndex >= 0) {
            final int query = stripped.indexOf('?', attachmentsIndex);
            final String path = query >= 0 ? stripped.substring(0, query) : stripped;
            final int slash = path.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < path.length()) {
                return normalizeAttachmentName(path.substring(slash + 1));
            }
        }
        return stripped;
    }

    private static String normalizeAttachmentName(final String filename) {
        if (filename.startsWith("upload-")) {
            final int dot = filename.indexOf('.', "upload-".length());
            final String id =
                    dot > 0 ? filename.substring("upload-".length(), dot) : filename.substring("upload-".length());
            return "upload:" + id;
        }
        return "attachment:" + filename;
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
