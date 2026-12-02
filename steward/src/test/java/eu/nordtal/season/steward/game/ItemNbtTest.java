package eu.nordtal.season.steward.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

/** Tests decoding display metadata from Paper's serialized item NBT. */
class ItemNbtTest {

    @Test
    void decodesModernDataComponentsFromGzippedNbt() throws Exception {
        final byte[] payload = gzippedCompound(out -> {
            writeString(out, "id", "minecraft:netherite_sword");
            writeInt(out, "count", 1);
            writeCompound(out, "components", comp -> {
                writeString(comp, "minecraft:custom_name", "{\"text\":\"Frostbite\",\"italic\":false}");
                writeCompound(
                        comp,
                        "minecraft:enchantments",
                        ench -> writeCompound(ench, "levels", levels -> {
                            writeInt(levels, "minecraft:sharpness", 5);
                            writeInt(levels, "minecraft:mending", 1);
                        }));
                writeStringList(
                        comp,
                        "minecraft:lore",
                        List.of("{\"text\":\"Forged in Season 2\"}", "{\"text\":\"Arena Champion\"}"));
                writeInt(comp, "minecraft:damage", 420);
                writeInt(comp, "minecraft:max_damage", 2031);
            });
        });

        final ItemNbt.Metadata meta = ItemNbt.decode(payload);
        assertEquals("Frostbite", meta.displayName());
        assertEquals(
                List.of(
                        new Inventories.Enchantment("minecraft:mending", 1),
                        new Inventories.Enchantment("minecraft:sharpness", 5)),
                meta.enchantments());
        assertEquals(List.of("Forged in Season 2", "Arena Champion"), meta.lore());
        assertEquals(420, meta.damage());
        assertEquals(2031, meta.maxDamage());
        assertNull(meta.contents());
    }

    @Test
    void decodesABundleInsideAModernShulkerBox() throws Exception {
        final byte[] payload = gzippedCompound(out -> writeCompound(
                out,
                "components",
                components -> writeCompoundList(components, "minecraft:container", slot -> {
                    writeInt(slot, "slot", 4);
                    writeCompound(slot, "item", bundle -> {
                        writeString(bundle, "id", "minecraft:bundle");
                        writeInt(bundle, "count", 1);
                        writeCompound(
                                bundle,
                                "components",
                                nested -> writeCompoundList(nested, "minecraft:bundle_contents", item -> {
                                    writeString(item, "id", "minecraft:emerald");
                                    writeInt(item, "count", 12);
                                }));
                    });
                })));

        assertEquals(
                List.of(new Inventories.ContainedStack(
                        "minecraft:bundle",
                        1,
                        null,
                        List.of(new Inventories.ContainedStack("minecraft:emerald", 12, null, null)))),
                ItemNbt.decode(payload).contents());
    }

    @Test
    void malformedOrEmptyBytesReturnEmptyMetadataWithoutThrowing() {
        assertEquals(ItemNbt.Metadata.EMPTY, ItemNbt.decode(new byte[0]));
        assertEquals(ItemNbt.Metadata.EMPTY, ItemNbt.decode(new byte[] {0x00}));
        assertEquals(ItemNbt.Metadata.EMPTY, ItemNbt.decode(new byte[] {0x1F, (byte) 0x8B, 0x01, 0x02}));
        final ItemNbt.Metadata empty = ItemNbt.decode(new byte[] {0x0A, 0x00, 0x00, 0x00});
        assertNull(empty.displayName());
        assertTrue(empty.enchantments().isEmpty());
        assertTrue(empty.lore().isEmpty());
        assertNull(empty.damage());
        assertNull(empty.maxDamage());
        assertNull(empty.contents());
    }

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static byte[] gzippedCompound(final Writer body) throws IOException {
        final ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(raw)) {
            out.writeByte(10);
            out.writeUTF("");
            body.write(out);
            out.writeByte(0);
        }
        final ByteArrayOutputStream zipped = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(zipped)) {
            gz.write(raw.toByteArray());
        }
        return zipped.toByteArray();
    }

    private static void writeCompound(final DataOutputStream out, final String name, final Writer body)
            throws IOException {
        out.writeByte(10);
        out.writeUTF(name);
        body.write(out);
        out.writeByte(0);
    }

    private static void writeString(final DataOutputStream out, final String name, final String value)
            throws IOException {
        out.writeByte(8);
        out.writeUTF(name);
        out.writeUTF(value);
    }

    private static void writeInt(final DataOutputStream out, final String name, final int value) throws IOException {
        out.writeByte(3);
        out.writeUTF(name);
        out.writeInt(value);
    }

    private static void writeStringList(final DataOutputStream out, final String name, final List<String> values)
            throws IOException {
        out.writeByte(9);
        out.writeUTF(name);
        out.writeByte(8);
        out.writeInt(values.size());
        for (final String value : values) {
            out.writeUTF(value);
        }
    }

    private static void writeCompoundList(final DataOutputStream out, final String name, final Writer item)
            throws IOException {
        out.writeByte(9);
        out.writeUTF(name);
        out.writeByte(10);
        out.writeInt(1);
        item.write(out);
        out.writeByte(0);
    }
}
