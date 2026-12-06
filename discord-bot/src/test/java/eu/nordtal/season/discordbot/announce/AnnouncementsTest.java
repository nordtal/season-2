package eu.nordtal.season.discordbot.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.discordbot.StoredDocuments;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.messages.document.Documents;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.helpers.MessageFormatter;

class AnnouncementsTest {

    private static final Map<String, String> GUILD = Map.of("111", "news", "222", "neuigkeiten", "444", "closed");

    record Line(String level, String text) {}

    private final List<Line> logged = new ArrayList<>();
    private final List<String> sent = new ArrayList<>();
    private final List<String> edited = new ArrayList<>();

    private final Logger log = (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(), new Class<?>[] {Logger.class}, (proxy, method, arguments) -> {
                final String level = method.getName();
                if (level.startsWith("is")) {
                    return true;
                }
                if (arguments != null && arguments.length > 0 && arguments[0] instanceof final String format) {
                    final Object[] rest = Arrays.copyOfRange(arguments, 1, arguments.length);
                    final Object[] flat =
                            rest.length == 1 && rest[0] instanceof final Object[] varargs ? varargs : rest;
                    logged.add(new Line(
                            level, MessageFormatter.arrayFormat(format, flat).getMessage()));
                }
                return method.getReturnType() == String.class ? "test" : null;
            });

    private final Announcements.Channels channels = new Announcements.Channels() {
        @Override
        public Optional<String> name(final String channelId) {
            return Optional.ofNullable(GUILD.get(channelId));
        }

        @Override
        public String send(final String channelId, final MessageCreateData message) throws ExecutionException {
            if (channelId.equals("444")) {
                throw new ExecutionException(new IllegalStateException("Missing Permissions"));
            }
            sent.add(channelId + ": " + message.getContent());
            return "555001";
        }

        @Override
        public void edit(final String channelId, final String messageId, final MessageEditData message)
                throws ExecutionException {
            if (channelId.equals("444")) {
                throw new ExecutionException(new IllegalStateException("Unknown Message"));
            }
            edited.add(channelId + "/" + messageId + ": " + message.getContent());
        }
    };

    private final GuildLanguages languages = GuildLanguages.of(
            List.of(
                    new GuildLanguages.Language("en", "", "", "", "", "111"),
                    new GuildLanguages.Language("de", "", "", "", "", "222")),
            new eu.nordtal.season.common.language.Languages(List.of("en", "de")));

    private final Announcements subject = new Announcements(channels, languages, log);

    @Test
    void postingReturnsMessageIdAndLogsAtInfo() {
        final Announcements.Delivery result =
                subject.post("111", "en", MessageCreateData.fromContent("Season starts."));
        assertTrue(result.ok());
        assertEquals("555001", result.messageId());
        assertNull(result.error());
        assertEquals(List.of("111: Season starts."), sent);
        assertTrue(logged.stream()
                .anyMatch(line -> line.level().equals("info") && line.text().contains("message=555001")));
    }

    @Test
    void editingUpdatesMessageInPlaceAndReturnsErrorOnFailure() {
        final Announcements.Delivery ok =
                subject.edit("111", "555001", "en", MessageCreateData.fromContent("Season updated."));
        assertTrue(ok.ok());
        assertEquals(List.of("111/555001: Season updated."), edited);

        final Announcements.Delivery failed =
                subject.edit("444", "555001", "en", MessageCreateData.fromContent("Season updated."));
        assertFalse(failed.ok());
        assertEquals(eu.nordtal.season.database.inbox.BotRequest.DeliveryError.DELIVERY_FAILED, failed.error());

        final Announcements.Delivery missing =
                subject.edit("999", "555001", "en", MessageCreateData.fromContent("Season updated."));
        assertFalse(missing.ok());
        assertEquals(eu.nordtal.season.database.inbox.BotRequest.DeliveryError.CHANNEL_NOT_FOUND, missing.error());
    }

    @Test
    void retiredMilestoneDocumentsAreAbsent() {
        final var packaged = Documents.packaged(Announcements.class.getClassLoader(), StoredDocuments.NAMESPACE);
        for (final String name :
                List.of("announce-milestone", "announce-border", "announce-nether", "announce-end", "announce-words")) {
            assertFalse(packaged.containsKey(name), name);
        }
    }

    @Test
    void jdaChannelsScopesLookupsAndDispatchToConfiguredGuild() {
        final net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel foreignChannel =
                (net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel.class
                                .getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.channel.middleman.StandardGuildMessageChannel.class
                        },
                        (_, method, _) -> switch (method.getName()) {
                            case "getName" -> "foreign-news";
                            case "getId" -> "999";
                            default -> null;
                        });
        final net.dv8tion.jda.api.entities.Guild configuredGuild =
                (net.dv8tion.jda.api.entities.Guild) Proxy.newProxyInstance(
                        net.dv8tion.jda.api.entities.Guild.class.getClassLoader(),
                        new Class<?>[] {net.dv8tion.jda.api.entities.Guild.class},
                        (_, method, _) -> switch (method.getName()) {
                            case "getGuildChannelById" -> null;
                            case "getId" -> "1";
                            default -> null;
                        });
        final net.dv8tion.jda.api.JDA fakeJda = (net.dv8tion.jda.api.JDA) Proxy.newProxyInstance(
                net.dv8tion.jda.api.JDA.class.getClassLoader(),
                new Class<?>[] {net.dv8tion.jda.api.JDA.class},
                (_, method, args) -> switch (method.getName()) {
                    case "getStatus" -> net.dv8tion.jda.api.JDA.Status.CONNECTED;
                    case "getGuildById" -> "1".equals(String.valueOf(args[0])) ? configuredGuild : null;
                    case "getGuildChannelById", "getChannelById" -> foreignChannel;
                    case "getGuilds" -> List.of(configuredGuild);
                    default -> null;
                });

        final Announcements.Channels scoped = Announcements.Channels.of(fakeJda, "1");
        assertEquals(
                Optional.of(eu.nordtal.season.database.inbox.BotRequest.DeliveryError.CHANNEL_NOT_FOUND),
                scoped.checkDispatch("999"),
                "channel from a foreign guild must be refused as CHANNEL_NOT_FOUND");
        assertTrue(scoped.name("999").isEmpty(), "foreign guild channel name must not resolve");
        assertTrue(
                scoped.sendAsync("999", MessageCreateData.fromContent("hi"), "n", 1000L)
                        .isCompletedExceptionally(),
                "sendAsync must refuse channels outside the configured guild");
    }
}
