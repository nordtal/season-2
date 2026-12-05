package eu.nordtal.season.database.payment;

import eu.nordtal.season.common.id.DiscordId;
import java.util.Optional;
import java.util.UUID;
import org.jdbi.v3.sqlobject.config.RegisterConstructorMapper;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.statement.SqlQuery;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;

@RegisterConstructorMapper(PaymentOffer.class)
interface PaymentOfferDao {

    @SqlQuery("""
            INSERT INTO payment_offer (id, discord_id, days, price_cents, donation_cents, donating)
            VALUES (:id, :buyer, :days, :price, :donation, :donating)
            ON CONFLICT (id) DO NOTHING
            RETURNING id, days, price_cents, donation_cents, donating, revision
            """)
    Optional<PaymentOffer> offer(
            @Bind("id") UUID id,
            @Bind("buyer") DiscordId buyer,
            @Bind("days") int days,
            @Bind("price") int price,
            @Bind("donation") int donation,
            @Bind("donating") boolean donating);

    @SqlQuery("""
            SELECT id, days, price_cents, donation_cents, donating, revision FROM payment_offer
            WHERE id = :id AND discord_id = :buyer AND NOT withdrawn AND expires > now()
            """)
    Optional<PaymentOffer> current(@Bind("id") UUID id, @Bind("buyer") DiscordId buyer);

    @SqlQuery("""
            SELECT EXISTS (SELECT 1 FROM payment_offer WHERE id = :id AND discord_id = :buyer AND revision = :revision)
            """)
    boolean isRevision(@Bind("id") UUID id, @Bind("buyer") DiscordId buyer, @Bind("revision") int revision);

    @SqlUpdate("""
            UPDATE payment_offer SET withdrawn = true
            WHERE id <> :id AND discord_id = :buyer AND NOT withdrawn
            """)
    void withdrawOthers(@Bind("buyer") DiscordId buyer, @Bind("id") UUID id);

    @SqlQuery("""
            UPDATE payment_offer SET donating = NOT donating, revision = revision + 1
            WHERE id = :id AND discord_id = :buyer AND revision = :revision
              AND NOT withdrawn AND expires > now()
            RETURNING id, days, price_cents, donation_cents, donating, revision
            """)
    Optional<PaymentOffer> toggle(@Bind("id") UUID id, @Bind("buyer") DiscordId buyer, @Bind("revision") int revision);

    @SqlUpdate("""
            UPDATE payment_offer SET withdrawn = true
            WHERE id = :id AND discord_id = :buyer AND revision = :revision
              AND NOT withdrawn AND expires > now()
            """)
    int withdraw(@Bind("id") UUID id, @Bind("buyer") DiscordId buyer, @Bind("revision") int revision);
}
