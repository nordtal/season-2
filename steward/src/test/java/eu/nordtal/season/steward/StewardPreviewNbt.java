package eu.nordtal.season.steward;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import org.jspecify.annotations.Nullable;

/** Encodes minimal Minecraft data-component NBT payloads that {@code ItemNbt} decodes for preview inventories. */
final class StewardPreviewNbt {

    private static final int END = 0;
    private static final int INT = 3;
    private static final int STRING = 8;
    private static final int LIST = 9;
    private static final int COMPOUND = 10;

    private StewardPreviewNbt() {}

    record StoredItem(String id, int count) {}

    /** Builds a gzipped NBT compound with the preview item's components. */
    static byte[] item(
            final @Nullable String displayName,
            final Map<String, Integer> enchantments,
            final List<String> lore,
            final @Nullable Integer damage,
            final @Nullable Integer maxDamage,
            final List<StoredItem> contents) {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(bytes);
                DataOutputStream out = new DataOutputStream(gzip)) {
            out.writeByte(COMPOUND);
            out.writeUTF("");
            out.writeByte(COMPOUND);
            out.writeUTF("components");
            writeComponents(out, displayName, enchantments, lore, damage, maxDamage, contents);
            out.writeByte(END);
            out.writeByte(END);
        } catch (final IOException failure) {
            throw new UncheckedIOException("failed to encode preview item NBT", failure);
        }
        return bytes.toByteArray();
    }

    private static void writeComponents(
            final DataOutputStream out,
            final @Nullable String displayName,
            final Map<String, Integer> enchantments,
            final List<String> lore,
            final @Nullable Integer damage,
            final @Nullable Integer maxDamage,
            final List<StoredItem> contents)
            throws IOException {
        if (displayName != null) {
            out.writeByte(STRING);
            out.writeUTF("minecraft:custom_name");
            out.writeUTF(displayName);
        }
        if (!enchantments.isEmpty()) {
            writeEnchantments(out, enchantments);
        }
        if (!lore.isEmpty()) {
            writeLore(out, lore);
        }
        if (damage != null) {
            out.writeByte(INT);
            out.writeUTF("minecraft:damage");
            out.writeInt(damage);
        }
        if (maxDamage != null) {
            out.writeByte(INT);
            out.writeUTF("minecraft:max_damage");
            out.writeInt(maxDamage);
        }
        if (!contents.isEmpty()) {
            writeContents(out, contents);
        }
    }

    private static void writeEnchantments(final DataOutputStream out, final Map<String, Integer> enchantments)
            throws IOException {
        out.writeByte(COMPOUND);
        out.writeUTF("minecraft:enchantments");
        out.writeByte(COMPOUND);
        out.writeUTF("levels");
        for (final Map.Entry<String, Integer> entry : enchantments.entrySet()) {
            out.writeByte(INT);
            out.writeUTF(entry.getKey());
            out.writeInt(entry.getValue());
        }
        out.writeByte(END);
        out.writeByte(END);
    }

    private static void writeLore(final DataOutputStream out, final List<String> lore) throws IOException {
        out.writeByte(LIST);
        out.writeUTF("minecraft:lore");
        out.writeByte(STRING);
        out.writeInt(lore.size());
        for (final String line : lore) {
            out.writeUTF(line);
        }
    }

    private static void writeContents(final DataOutputStream out, final List<StoredItem> contents) throws IOException {
        out.writeByte(LIST);
        out.writeUTF("minecraft:container");
        out.writeByte(COMPOUND);
        out.writeInt(contents.size());
        for (int slot = 0; slot < contents.size(); slot++) {
            final StoredItem item = contents.get(slot);
            out.writeByte(INT);
            out.writeUTF("slot");
            out.writeInt(slot);
            out.writeByte(COMPOUND);
            out.writeUTF("item");
            out.writeByte(STRING);
            out.writeUTF("id");
            out.writeUTF(item.id());
            out.writeByte(INT);
            out.writeUTF("count");
            out.writeInt(item.count());
            out.writeByte(END);
            out.writeByte(END);
        }
    }
}
