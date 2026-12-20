package eu.nordtal.season.discordbot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.AdminTexts;
import eu.nordtal.season.discordrendering.DiscordRenderer;
import eu.nordtal.season.discordrendering.DocumentRenderer;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.PackagedTexts;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.messages.spec.TextFormat;
import eu.nordtal.season.messages.value.Kind;
import eu.nordtal.season.messages.value.Mention;
import eu.nordtal.season.messages.value.Money;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DiscordRendererTest {

    private static final DocumentRenderer DOCUMENTS = StoredDocumentsStandIn.renderer();
    private static final Instant AT = Instant.parse("2026-10-03T18:40:00Z");

    @Test
    void aTextBeingTriedIsWrittenAsTheKeysTextsAreWithItsValuesEscaped() {
        assertEquals(
                "**Red\\_Fox\\*\\*** heißt jetzt so.",
                DOCUMENTS
                        .messages()
                        .format(
                                Locale.GERMAN,
                                AdminTexts.TEXTS.journal().renameKey("Red_Fox**"),
                                "**{label}** heißt jetzt so."));
    }

    @Test
    void aValueInACodeSpanIsWrittenWithoutBackslashes() {
        assertEquals(
                "**Minecraft** `Red_Fox*ˋ`, not **Red\\_Fox**",
                DOCUMENTS
                        .messages()
                        .format(
                                Locale.ENGLISH,
                                "**Minecraft** `{name}`, not **{other}**",
                                Map.of("name", "Red_Fox*`", "other", "Red_Fox"),
                                Map.of(),
                                TextFormat.DISCORD_MARKDOWN,
                                "test"));
    }

    @Test
    void aMomentIsDiscordsTimestampInEveryReadersZone() {
        assertEquals(
                "Your access is valid until **<t:1791052800:f>**.",
                text(Locale.ENGLISH, Replies.DM_GRANTED, new Replies.Until(AT)));
    }

    @Test
    void aMemberIsAMentionAndMoneyIsWrittenAsTheReadersLanguageWritesIt() {
        final Mention member = new Mention(DiscordId.of("123"), "Al_ex");
        final Replies.Paid paid = new Replies.Paid(Money.euroCents(300), 30, AT);

        assertEquals(
                "Sent to <@123>.",
                DOCUMENTS
                        .messages()
                        .format(
                                Locale.ENGLISH,
                                "Sent to {member}.",
                                Map.of("member", member),
                                Map.of("member", Kind.MENTION),
                                TextFormat.DISCORD_MARKDOWN,
                                "test"));
        assertTrue(text(Locale.ENGLISH, Replies.DM_GRANTED_SHORT, paid).contains("€3.00"));
        assertTrue(text(Locale.GERMAN, Replies.DM_GRANTED_SHORT, paid).contains("3,00\u00a0€"));
    }

    @Test
    void anOverrideOfTheDaysBlockReachesTheAdminsGrant() {
        final Messages messages =
                Messages.load(DiscordRendererTest.class.getClassLoader(), DocumentRenderer.BUNDLES, Locale.ENGLISH);
        final String days = "values.duration.days";
        messages.override(List.of(new MessageOverride(
                Messages.VALUES,
                days,
                "en",
                0,
                "{n, plural, one {# whole day} other {# whole days}}",
                PackagedTexts.hash(messages.packaged(Messages.VALUES, days, Locale.ENGLISH)))));
        final DocumentRenderer renderer =
                new DocumentRenderer(DiscordRenderer.of(messages), StoredDocumentsStandIn.none());

        final String text = renderer.reply(
                        Locale.ENGLISH, new Sent<>(Replies.DM_GRANTED_ADMIN, new Replies.Given(30, AT)))
                .text();

        assertTrue(text.contains("30 whole days"), text);
    }

    private static <V extends Record> String text(
            final Locale locale, final eu.nordtal.season.messages.document.DocumentSpec<V> document, final V values) {
        return DOCUMENTS.reply(locale, new Sent<>(document, values)).text();
    }
}
