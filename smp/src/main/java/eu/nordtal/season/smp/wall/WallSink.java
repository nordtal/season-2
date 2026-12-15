package eu.nordtal.season.smp.wall;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Packet transport for wall strips and panels, implemented by {@link WallPackets}. */
interface WallSink {

    int newId();

    void spawnPixel(UUID viewer, int id, Panel panel, double base, Band.Seen seen);

    void spawnFieldStrip(
            UUID viewer,
            int id,
            double anchorX,
            double anchorY,
            double anchorZ,
            double x,
            double z,
            float yaw,
            int width,
            double columnWidth,
            float viewRange,
            Band.Range range,
            int brightness,
            Strips.@Nullable FieldAppearance appearance);

    void updateFieldStrip(
            UUID viewer,
            int id,
            double anchorX,
            double anchorY,
            double anchorZ,
            double x,
            double z,
            int width,
            double columnWidth,
            Band.Range range,
            int ticks,
            @Nullable Integer brightness,
            Strips.@Nullable FieldAppearance appearance);

    void spawnFallbackStrip(
            UUID viewer,
            int id,
            double anchorX,
            double anchorY,
            double anchorZ,
            double x,
            double z,
            Strips.Layer layer,
            float yaw,
            double stripAnchorY,
            double slope,
            double columnWidth,
            float viewRange,
            int brightness,
            @Nullable String model);

    void updateFallbackStrip(
            UUID viewer,
            int id,
            double anchorX,
            double anchorY,
            double anchorZ,
            double x,
            double z,
            Strips.Layer layer,
            float yaw,
            double stripAnchorY,
            double slope,
            double columnWidth,
            int ticks,
            @Nullable Integer brightness,
            @Nullable String model);

    void updateFallbackBrightness(UUID viewer, int id, int brightness);

    void move(UUID viewer, int id, Panel panel, double base);

    void remodel(UUID viewer, int id, Band.Seen seen);

    default void bundle(final UUID viewer, final Runnable batch) {
        batch.run();
    }

    void hideStrips(UUID viewer, int... ids);

    void remove(UUID viewer, int... ids);

    /** Sends a ping barrier after staged or committed packets, returning a non-zero token when acks are tracked. */
    default int ping(final UUID viewer) {
        return 0;
    }

    /** Returns completed client ticks observed after {@code viewer} acknowledged {@code token}, or -1 if pending. */
    default int clientTicksAfterPing(final UUID viewer, final int token) {
        return -1;
    }

    /** Releases any packet listener owned by this transport. */
    default void close() {}
}
