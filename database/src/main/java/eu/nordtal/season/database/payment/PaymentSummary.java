package eu.nordtal.season.database.payment;

import eu.nordtal.season.common.id.DiscordId;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** One payment request together with the payer's Discord and Minecraft display fields. */
public record PaymentSummary(
        UUID id,
        String reference,
        DiscordId discordId,
        int days,
        int amountCents,
        int donationCents,
        PaymentRequestStatus status,
        @Nullable Long bunqTabId,
        @Nullable String shareUrl,
        @Nullable Long bunqPaymentId,
        Instant created,
        Instant expires,
        @Nullable Instant settled,
        @Nullable TabRefusal tabRefusal,
        @Nullable Instant tabFailed,
        @Nullable Instant tabCancelled,
        boolean cancellationPending,
        @Nullable Integer matchedCents,
        @Nullable PaymentMatch matchedBy,
        @Nullable String discordUsername,
        @Nullable String discordDisplayName,
        @Nullable String discordAvatarUrl,
        @Nullable UUID minecraftUuid,
        @Nullable String mcName) {}
