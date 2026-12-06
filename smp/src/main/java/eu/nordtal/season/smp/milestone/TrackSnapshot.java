package eu.nordtal.season.smp.milestone;

import java.util.Objects;

/** Live applied track identity read by guarded operations across SMP features. */
public record TrackSnapshot(MilestoneTrack track, long resetGeneration, String appliedRevision) {

    public TrackSnapshot {
        Objects.requireNonNull(track, "track");
        Objects.requireNonNull(appliedRevision, "appliedRevision");
    }
}
