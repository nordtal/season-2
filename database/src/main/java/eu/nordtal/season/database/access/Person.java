package eu.nordtal.season.database.access;

import eu.nordtal.season.common.id.DiscordId;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One person as a list shows them. {@code accessUntil} counts revoked grants, {@code accessActive} does not.
 *
 * @param memberState {@code MEMBER}, {@code LEFT} or {@code BANNED}, as text so a hand-written value shows
 * @param country the key of the country the member chose in the start channel, null for none
 * @param timeZone the zone the game shows them times in, null for the network's
 * @param updated when the row last changed, which {@link AccessReader#people(int)} orders by
 * @param accessUntil the latest {@code valid_until} of any grant, revoked ones included. Null if none
 * @param validUntil the latest end of any non-revoked, unexpired period
 * @param playtimeSeconds the total online time, null if the account was never online
 * @param adminGrantedBy the admin who granted this one, null for the root and for non-admins
 * @param packExemptBy the admin who let this account play without the resource pack, null unless one did
 * @param aura the aura on the SMP, zero before the first change
 * @param spins the earned wheel spins left
 * @param online whether the proxy lists the linked Minecraft account as connected
 * @param lastSeen when the linked Minecraft account last left the network, null if it never did
 */
public record Person(
        DiscordId discordId,
        String memberState,
        boolean donor,
        boolean admin,
        String locale,
        boolean localeChosen,
        @Nullable String country,
        @Nullable String timeZone,
        Instant updated,
        @Nullable UUID minecraftUuid,
        @Nullable Instant linked,
        @Nullable Instant accessUntil,
        boolean accessActive,
        @Nullable Instant validUntil,
        AccessStatus accessStatus,
        @Nullable Instant accessAt,
        @Nullable String discordUsername,
        @Nullable Instant discordUsernameUpdated,
        @Nullable String discordDisplayName,
        @Nullable Instant discordDisplayNameUpdated,
        @Nullable String discordAvatarUrl,
        @Nullable Instant discordAvatarUrlUpdated,
        @Nullable String mcName,
        @Nullable Instant mcNameUpdated,
        @Nullable Long playtimeSeconds,
        @Nullable String adminGrantedBy,
        @Nullable Instant adminGrantedAt,
        @Nullable String packExemptBy,
        @Nullable Instant packExemptAt,
        int aura,
        int spins,
        boolean online,
        @Nullable Instant lastSeen) {
    /** Current access and the latest effective end when there is no remaining grant. */
    public enum AccessStatus {
        NONE(0),
        EXPIRED(1),
        REVOKED(2),
        SCHEDULED(3),
        ACTIVE(4);

        private final int rank;

        AccessStatus(final int rank) {
            this.rank = rank;
        }

        int rank() {
            return rank;
        }

        static AccessStatus atRank(final int rank) {
            return switch (rank) {
                case 0 -> NONE;
                case 1 -> EXPIRED;
                case 2 -> REVOKED;
                case 3 -> SCHEDULED;
                case 4 -> ACTIVE;
                default -> throw new IllegalArgumentException("unknown access rank: " + rank);
            };
        }
    }
}
