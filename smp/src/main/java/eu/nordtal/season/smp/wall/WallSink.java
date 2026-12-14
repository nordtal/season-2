package eu.nordtal.season.smp.wall;

import java.util.UUID;

/** Packet transport for wall strips and panels, implemented by {@link WallPackets}. */
interface WallSink {

    int newId();

    void spawnPixel(UUID viewer, int id, Panel panel, double base, Band.Seen seen);

    void spawnFieldStrip(
            UUID viewer,
            int id,
            Strips.FieldStrip strip,
            double y,
            float viewRange,
            Band.Range range,
            int brightness,
            int positionInterpTicks);

    void stretchFieldStrip(UUID viewer, int id, double y, Band.Range range, double columnWidth, int ticks);

    void updateFieldBrightness(UUID viewer, int id, int brightness);

    void settleFieldStrip(
            UUID viewer,
            int id,
            double y,
            float yaw,
            float viewRange,
            Band.Range range,
            double columnWidth,
            int ticks,
            Strips.FieldAppearance appearance,
            int brightness);

    void remodelFieldStrip(UUID viewer, int id, Strips.FieldAppearance appearance);

    void spawnFallbackStrip(
            UUID viewer,
            int id,
            Strips.FallbackStrip strip,
            double y,
            float viewRange,
            int brightness,
            int positionInterpTicks);

    void settleFallbackStrip(
            UUID viewer,
            int id,
            Strips.Layer layer,
            double y,
            float yaw,
            double anchorY,
            double slope,
            double columnWidth,
            float viewRange,
            String model,
            int brightness);

    void updateFallbackBrightness(UUID viewer, int id, int brightness);

    void moveFallbackStrip(
            UUID viewer,
            int id,
            Strips.Layer layer,
            double y,
            float yaw,
            double anchorY,
            double slope,
            double columnWidth,
            int ticks);

    void teleportStrip(UUID viewer, int id, double x, double y, double z);

    default void resetPositionInterpolation(final UUID viewer, final int id) {}

    void remodelFallbackStrip(UUID viewer, int id, String model);

    void move(UUID viewer, int id, Panel panel, double base);

    void remodel(UUID viewer, int id, Band.Seen seen);

    default void bundle(final UUID viewer, final Runnable batch) {
        batch.run();
    }

    void hideStrips(UUID viewer, int... ids);

    void remove(UUID viewer, int... ids);
}
