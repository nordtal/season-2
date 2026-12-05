package eu.nordtal.season.settings.network;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.settings.rule.Unique;
import eu.nordtal.season.spec.Specs;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Order;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@ConfigSpec
public interface PricesSpec {

    @Order(1)
    @Name("Access tiers")
    @Key("tiers")
    @Unique("days")
    @Explain("Saved changes apply to new offers. Existing requests keep their quoted price and duration.")
    default List<TierSpec> tiers() {
        return List.of(tier(30, 300), tier(60, 500), tier(90, 700));
    }

    /** A donation grants the donor role. */
    @Order(2)
    @Name("Donation amount")
    @Key("donation-cents")
    @Positive
    @Help("Checkout offers this amount as an optional donation. Payment settlement also uses it as the minimum surplus"
            + " that qualifies as a donation when no donation was ordered.")
    default int donationCents() {
        return 500;
    }

    @ConfigSpec
    interface TierSpec {

        @Order(1)
        @Name("Access duration")
        @Key("days")
        @Positive
        @NoExplanationNeeded
        default int days() {
            return 30;
        }

        @Order(2)
        @Name("Access price")
        @Key("price-cents")
        @Positive
        @NoExplanationNeeded
        default int priceCents() {
            return 300;
        }
    }

    /** {@code createUnsafe} applies no defaults, so every {@code @Key} of {@link TierSpec} is listed. */
    private static TierSpec tier(final int days, final int priceCents) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("days", days);
        values.put("price-cents", priceCents);
        return Specs.createUnsafe(TierSpec.class, values);
    }
}
