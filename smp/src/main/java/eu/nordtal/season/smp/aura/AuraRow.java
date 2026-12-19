package eu.nordtal.season.smp.aura;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One row of the aura leaderboard with the player's last known Minecraft name when available. */
public record AuraRow(UUID mcUuid, @Nullable String name, int aura) {}
