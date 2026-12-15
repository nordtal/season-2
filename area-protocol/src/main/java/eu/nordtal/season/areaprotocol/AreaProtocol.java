package eu.nordtal.season.areaprotocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Encodes and decodes messages of the {@code nordtal:areas} plugin channel between {@code smp} and {@code bridge-mod}.
 * Every payload starts with {@link #VERSION} and a message type byte.
 */
public final class AreaProtocol {

    /** The plugin channel name shared by server and client. */
    public static final String CHANNEL = "nordtal:areas";

    /** The current wire version. Unknown versions are dropped by {@link #decode}. */
    public static final byte VERSION = 1;

    private static final int MAX_REGIONS = 4096;
    private static final int MAX_CORNERS = 4096;

    private static final byte TYPE_HELLO = 1;
    private static final byte TYPE_HELLO_ACK = 2;
    private static final byte TYPE_REGION_BATCH = 3;
    private static final byte TYPE_REGION_ADD = 4;
    private static final byte TYPE_REGION_REMOVE = 5;
    private static final byte TYPE_REGIONS_CLEAR = 6;
    private static final byte TYPE_MOVE_CORNER = 7;
    private static final byte TYPE_INSERT_CORNER = 8;
    private static final byte TYPE_REMOVE_CORNER = 9;
    private static final byte TYPE_SET_HEIGHT = 10;
    private static final byte TYPE_TOGGLE_BLOCK = 11;
    private static final byte TYPE_UNDO = 12;
    private static final byte TYPE_REDO = 13;
    private static final byte TYPE_CANCEL = 14;
    private static final byte TYPE_OVERLAY_FILTER = 15;
    private static final byte TYPE_OVERLAY_BATCH = 16;

    private static final byte KIND_POLYGON = 1;
    private static final byte KIND_BOX = 2;
    private static final int ALL_OVERLAY_MASK = (1 << OverlayCategory.values().length) - 1;

    private AreaProtocol() {}

    /** The active server-driven editing session mode on the client. */
    public enum SessionMode {
        NONE,
        POLYGON_EDITOR,
        SPAWN_EXCEPTIONS;

        static @Nullable SessionMode fromOrdinal(final int ordinal) {
            final SessionMode[] values = values();
            return ordinal >= 0 && ordinal < values.length ? values[ordinal] : null;
        }
    }

    /** One toggleable category of configured areas in the admin overlay. */
    public enum OverlayCategory {
        SPAWN(0x4CB4FF),
        SPAWN_EXCEPTIONS(0x30D158),
        DUELS(0xFF9F0A),
        BORDERS(0xBF5AF2);

        private final int color;

        OverlayCategory(final int color) {
            this.color = color;
        }

        /** The RGB tint shared by the world renderer and the overlay legend. */
        public int color() {
            return color;
        }

        static @Nullable OverlayCategory fromOrdinal(final int ordinal) {
            final OverlayCategory[] values = values();
            return ordinal >= 0 && ordinal < values.length ? values[ordinal] : null;
        }
    }

    /** One read-only region belonging to an {@link OverlayCategory}. */
    public record OverlayRegion(OverlayCategory category, Region region) {

        public OverlayRegion {
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(region, "region");
        }
    }

    /** One region sent from the server to the client for rendering and interaction. */
    public sealed interface Region permits PolygonRegion, BoxRegion {
        String id();

        String label();

        int color();

        boolean editable();
    }

    /** A 3D or flat 2D polygon region whose corners name block columns. */
    public record PolygonRegion(
            String id,
            String label,
            int color,
            boolean editable,
            boolean heights,
            int bottom,
            int top,
            List<Corner> corners)
            implements Region {

        public PolygonRegion {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(label, "label");
            corners = List.copyOf(corners);
        }
    }

    /** An axis-aligned block box region spanning inclusive block coordinates. */
    public record BoxRegion(
            String id,
            String label,
            int color,
            boolean editable,
            int minX,
            int minY,
            int minZ,
            int maxX,
            int maxY,
            int maxZ)
            implements Region {

        public BoxRegion {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(label, "label");
        }
    }

    /** One decoded message of {@link #CHANNEL}. */
    public sealed interface Message
            permits Hello,
                    HelloAck,
                    RegionBatch,
                    RegionAdd,
                    RegionRemove,
                    RegionsClear,
                    MoveCorner,
                    InsertCorner,
                    RemoveCorner,
                    SetHeight,
                    ToggleBlock,
                    Undo,
                    Redo,
                    Cancel,
                    OverlayFilter,
                    OverlayBatch {}

    /** Client handshake announcing its supported protocol version. */
    public record Hello(int protocolVersion) implements Message {}

    /** Server handshake confirming protocol support and whether the admin overlay is permitted. */
    public record HelloAck(int protocolVersion, boolean overlayAllowed) implements Message {}

    /** Server snapshot replacing all active regions and history flags for a session. */
    public record RegionBatch(SessionMode mode, String world, boolean canUndo, boolean canRedo, List<Region> regions)
            implements Message {

        public RegionBatch {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(world, "world");
            regions = List.copyOf(regions);
        }
    }

    /** Server incremental update adding or replacing one region by id. */
    public record RegionAdd(Region region, boolean canUndo, boolean canRedo) implements Message {

        public RegionAdd {
            Objects.requireNonNull(region, "region");
        }
    }

    /** Server incremental update removing one region by id. */
    public record RegionRemove(String id, boolean canUndo, boolean canRedo) implements Message {

        public RegionRemove {
            Objects.requireNonNull(id, "id");
        }
    }

    /** Server signal clearing all active regions and closing the client session. */
    public record RegionsClear() implements Message {}

    /** Client edit moving an existing polygon corner to {@code x}, {@code z}. */
    public record MoveCorner(String regionId, int corner, int x, int z) implements Message {

        public MoveCorner {
            Objects.requireNonNull(regionId, "regionId");
        }
    }

    /** Client edit inserting a new polygon corner at {@code x}, {@code z} after corner {@code edge}. */
    public record InsertCorner(String regionId, int edge, int x, int z) implements Message {

        public InsertCorner {
            Objects.requireNonNull(regionId, "regionId");
        }
    }

    /** Client edit removing corner {@code corner} from polygon {@code regionId}. */
    public record RemoveCorner(String regionId, int corner) implements Message {

        public RemoveCorner {
            Objects.requireNonNull(regionId, "regionId");
        }
    }

    /** Client edit setting the bottom or top Y bound of polygon {@code regionId}. */
    public record SetHeight(String regionId, boolean top, int y) implements Message {

        public SetHeight {
            Objects.requireNonNull(regionId, "regionId");
        }
    }

    /** Client edit toggling a spawn exception block at {@code x}, {@code y}, {@code z}. */
    public record ToggleBlock(int x, int y, int z) implements Message {}

    /** Client request to undo the last authoritative edit. */
    public record Undo() implements Message {}

    /** Client request to redo the last undone authoritative edit. */
    public record Redo() implements Message {}

    /** Client request to cancel and close the active capture session cleanly. */
    public record Cancel() implements Message {}

    /** Client subscription naming which overlay categories the admin wants to see. */
    public record OverlayFilter(Set<OverlayCategory> categories) implements Message {

        public OverlayFilter {
            categories = Set.copyOf(categories);
        }
    }

    /** Server snapshot replacing all read-only admin overlay regions for {@code world}. */
    public record OverlayBatch(String world, List<OverlayRegion> regions) implements Message {

        public OverlayBatch {
            Objects.requireNonNull(world, "world");
            regions = List.copyOf(regions);
        }
    }

    /** Encodes {@code message} into a wire payload. */
    public static byte[] encode(final Message message) {
        Objects.requireNonNull(message, "message");
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            writeMessage(out, message);
        } catch (final IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    private static void writeMessage(final DataOutputStream out, final Message message) throws IOException {
        switch (message) {
            case Hello hello -> {
                out.writeByte(TYPE_HELLO);
                out.writeInt(hello.protocolVersion());
            }
            case HelloAck ack -> {
                out.writeByte(TYPE_HELLO_ACK);
                out.writeInt(ack.protocolVersion());
                out.writeBoolean(ack.overlayAllowed());
            }
            case RegionBatch batch -> writeRegionBatch(out, batch);
            case RegionAdd add -> {
                out.writeByte(TYPE_REGION_ADD);
                writeRegion(out, add.region());
                out.writeBoolean(add.canUndo());
                out.writeBoolean(add.canRedo());
            }
            case RegionRemove remove -> {
                out.writeByte(TYPE_REGION_REMOVE);
                out.writeUTF(remove.id());
                out.writeBoolean(remove.canUndo());
                out.writeBoolean(remove.canRedo());
            }
            case RegionsClear ignored -> out.writeByte(TYPE_REGIONS_CLEAR);
            case MoveCorner move ->
                writeCornerMove(out, TYPE_MOVE_CORNER, move.regionId(), move.corner(), move.x(), move.z());
            case InsertCorner insert ->
                writeCornerMove(out, TYPE_INSERT_CORNER, insert.regionId(), insert.edge(), insert.x(), insert.z());
            case RemoveCorner remove -> {
                out.writeByte(TYPE_REMOVE_CORNER);
                out.writeUTF(remove.regionId());
                out.writeInt(remove.corner());
            }
            case SetHeight height -> {
                out.writeByte(TYPE_SET_HEIGHT);
                out.writeUTF(height.regionId());
                out.writeBoolean(height.top());
                out.writeInt(height.y());
            }
            case ToggleBlock toggle -> {
                out.writeByte(TYPE_TOGGLE_BLOCK);
                out.writeInt(toggle.x());
                out.writeInt(toggle.y());
                out.writeInt(toggle.z());
            }
            case Undo ignored -> out.writeByte(TYPE_UNDO);
            case Redo ignored -> out.writeByte(TYPE_REDO);
            case Cancel ignored -> out.writeByte(TYPE_CANCEL);
            case OverlayFilter filter -> writeOverlayFilter(out, filter);
            case OverlayBatch batch -> writeOverlayBatch(out, batch);
        }
    }

    private static void writeOverlayFilter(final DataOutputStream out, final OverlayFilter filter) throws IOException {
        out.writeByte(TYPE_OVERLAY_FILTER);
        int mask = 0;
        for (final OverlayCategory category : filter.categories()) {
            mask |= 1 << category.ordinal();
        }
        out.writeByte(mask);
    }

    private static void writeOverlayBatch(final DataOutputStream out, final OverlayBatch batch) throws IOException {
        out.writeByte(TYPE_OVERLAY_BATCH);
        out.writeUTF(batch.world());
        out.writeInt(batch.regions().size());
        for (final OverlayRegion entry : batch.regions()) {
            out.writeByte(entry.category().ordinal());
            writeRegion(out, entry.region());
        }
    }

    private static void writeRegionBatch(final DataOutputStream out, final RegionBatch batch) throws IOException {
        out.writeByte(TYPE_REGION_BATCH);
        out.writeByte(batch.mode().ordinal());
        out.writeUTF(batch.world());
        out.writeBoolean(batch.canUndo());
        out.writeBoolean(batch.canRedo());
        out.writeInt(batch.regions().size());
        for (final Region region : batch.regions()) {
            writeRegion(out, region);
        }
    }

    private static void writeCornerMove(
            final DataOutputStream out,
            final int type,
            final String regionId,
            final int index,
            final int x,
            final int z)
            throws IOException {
        out.writeByte(type);
        out.writeUTF(regionId);
        out.writeInt(index);
        out.writeInt(x);
        out.writeInt(z);
    }

    private static void writeRegion(final DataOutputStream out, final Region region) throws IOException {
        switch (region) {
            case PolygonRegion polygon -> {
                out.writeByte(KIND_POLYGON);
                out.writeUTF(polygon.id());
                out.writeUTF(polygon.label());
                out.writeInt(polygon.color());
                out.writeBoolean(polygon.editable());
                out.writeBoolean(polygon.heights());
                out.writeInt(polygon.bottom());
                out.writeInt(polygon.top());
                out.writeInt(polygon.corners().size());
                for (final Corner corner : polygon.corners()) {
                    out.writeInt(corner.x());
                    out.writeInt(corner.z());
                }
            }
            case BoxRegion box -> {
                out.writeByte(KIND_BOX);
                out.writeUTF(box.id());
                out.writeUTF(box.label());
                out.writeInt(box.color());
                out.writeBoolean(box.editable());
                out.writeInt(box.minX());
                out.writeInt(box.minY());
                out.writeInt(box.minZ());
                out.writeInt(box.maxX());
                out.writeInt(box.maxY());
                out.writeInt(box.maxZ());
            }
        }
    }

    /** Decodes a wire payload and returns empty on null, truncated or unknown data without throwing. */
    public static Optional<Message> decode(final byte @Nullable [] data) {
        if (data == null || data.length < 2) {
            return Optional.empty();
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readByte() != VERSION) {
                return Optional.empty();
            }
            return Optional.ofNullable(readMessage(in, in.readByte()));
        } catch (final IOException | IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static @Nullable Message readMessage(final DataInputStream in, final byte type) throws IOException {
        return switch (type) {
            case TYPE_HELLO -> new Hello(in.readInt());
            case TYPE_HELLO_ACK -> new HelloAck(in.readInt(), in.readBoolean());
            case TYPE_REGION_BATCH -> readBatch(in);
            case TYPE_REGION_ADD -> {
                final Region region = readRegion(in);
                yield region == null ? null : new RegionAdd(region, in.readBoolean(), in.readBoolean());
            }
            case TYPE_REGION_REMOVE -> new RegionRemove(in.readUTF(), in.readBoolean(), in.readBoolean());
            case TYPE_REGIONS_CLEAR -> new RegionsClear();
            case TYPE_MOVE_CORNER -> new MoveCorner(in.readUTF(), in.readInt(), in.readInt(), in.readInt());
            case TYPE_INSERT_CORNER -> new InsertCorner(in.readUTF(), in.readInt(), in.readInt(), in.readInt());
            case TYPE_REMOVE_CORNER -> new RemoveCorner(in.readUTF(), in.readInt());
            case TYPE_SET_HEIGHT -> new SetHeight(in.readUTF(), in.readBoolean(), in.readInt());
            case TYPE_TOGGLE_BLOCK -> new ToggleBlock(in.readInt(), in.readInt(), in.readInt());
            case TYPE_UNDO -> new Undo();
            case TYPE_REDO -> new Redo();
            case TYPE_CANCEL -> new Cancel();
            case TYPE_OVERLAY_FILTER -> readOverlayFilter(in);
            case TYPE_OVERLAY_BATCH -> readOverlayBatch(in);
            default -> null;
        };
    }

    private static @Nullable OverlayFilter readOverlayFilter(final DataInputStream in) throws IOException {
        final int mask = in.readUnsignedByte();
        if ((mask & ~ALL_OVERLAY_MASK) != 0) {
            return null;
        }
        final Set<OverlayCategory> categories = EnumSet.noneOf(OverlayCategory.class);
        for (final OverlayCategory category : OverlayCategory.values()) {
            if ((mask & (1 << category.ordinal())) != 0) {
                categories.add(category);
            }
        }
        return new OverlayFilter(categories);
    }

    private static @Nullable OverlayBatch readOverlayBatch(final DataInputStream in) throws IOException {
        final String world = in.readUTF();
        final int count = in.readInt();
        if (count < 0 || count > MAX_REGIONS) {
            return null;
        }
        final List<OverlayRegion> regions = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            final OverlayCategory category = OverlayCategory.fromOrdinal(in.readUnsignedByte());
            if (category == null) {
                return null;
            }
            final Region region = readRegion(in);
            if (region == null) {
                return null;
            }
            regions.add(new OverlayRegion(category, region));
        }
        return new OverlayBatch(world, regions);
    }

    private static @Nullable RegionBatch readBatch(final DataInputStream in) throws IOException {
        final SessionMode mode = SessionMode.fromOrdinal(in.readUnsignedByte());
        if (mode == null) {
            return null;
        }
        final String world = in.readUTF();
        final boolean canUndo = in.readBoolean();
        final boolean canRedo = in.readBoolean();
        final int count = in.readInt();
        if (count < 0 || count > MAX_REGIONS) {
            return null;
        }
        final List<Region> regions = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            final Region region = readRegion(in);
            if (region == null) {
                return null;
            }
            regions.add(region);
        }
        return new RegionBatch(mode, world, canUndo, canRedo, regions);
    }

    private static @Nullable Region readRegion(final DataInputStream in) throws IOException {
        final byte kind = in.readByte();
        final String id = in.readUTF();
        final String label = in.readUTF();
        final int color = in.readInt();
        final boolean editable = in.readBoolean();
        return switch (kind) {
            case KIND_POLYGON -> {
                final boolean heights = in.readBoolean();
                final int bottom = in.readInt();
                final int top = in.readInt();
                final int count = in.readInt();
                if (count < 0 || count > MAX_CORNERS) {
                    yield null;
                }
                final List<Corner> corners = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    corners.add(new Corner(in.readInt(), in.readInt()));
                }
                yield new PolygonRegion(id, label, color, editable, heights, bottom, top, corners);
            }
            case KIND_BOX ->
                new BoxRegion(
                        id,
                        label,
                        color,
                        editable,
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt(),
                        in.readInt());
            default -> null;
        };
    }
}
