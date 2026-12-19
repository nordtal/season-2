package eu.nordtal.season.discordbot;

import java.util.Locale;
import java.util.function.Supplier;
import net.dv8tion.jda.api.interactions.DiscordLocale;

/** Resolves a member's stored locale with a fallback to the Discord client locale on lookup failure. */
public final class InteractionLocales {

    private InteractionLocales() {}

    /** Returns the stored locale from {@code lookup}, falling back to German or English when the lookup fails. */
    public static Locale safeLocale(final Supplier<Locale> lookup, final DiscordLocale fallback) {
        try {
            return lookup.get();
        } catch (final RuntimeException ignored) {
            return fallback == DiscordLocale.GERMAN ? Locale.GERMAN : Locale.ENGLISH;
        }
    }
}
