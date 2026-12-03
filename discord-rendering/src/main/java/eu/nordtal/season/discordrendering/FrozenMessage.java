package eu.nordtal.season.discordrendering;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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

    private static final String ATTACHMENT = "attachment://";
    private static final String UPLOAD = "upload://";

    private FrozenMessage() {}

    public static MessageCreateData open(final String payload, final Function<String, Optional<FileUpload>> uploads) {
        final DataObject data = DataObject.fromJson(payload);
        final Map<String, FileUpload> stored = new LinkedHashMap<>();
        final List<String> banners = new ArrayList<>();
        files(data, uploads, stored, banners);
        if (data.isNull("components")) {
            return MessageCreateData.fromContent(data.getString("content"));
        }
        final List<FileUpload> files =
                DocumentFiles.files(banners.stream().distinct().toList(), List.copyOf(stored.values()));
        final List<MessageTopLevelComponent> components = new ComponentDeserializer(files)
                .deserializeAs(MessageTopLevelComponent.class, data.getArray("components"))
                .toList();
        return new MessageCreateBuilder()
                .useComponentsV2()
                .setComponents(components)
                .setFiles(files)
                .build();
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
