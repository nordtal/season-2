package eu.nordtal.season.discordbot.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.messages.document.Document;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

class AdminAnnouncementsTest {

    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]}]}""");

    /** The channels of the guild the bot can see, and the one Discord refuses a post or edit in. */
    private static final Map<String, String> GUILD = Map.of("111", "ankuendigungen", "222", "news", "444", "closed");

    private static final Logger LOG = (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(),
            new Class<?>[] {Logger.class},
            (proxy, method, arguments) -> method.getName().startsWith("is") ? false : null);

    private final List<String> sent = new ArrayList<>();
    private final List<String> editedMessages = new ArrayList<>();
    private final List<BotRequest.PostAnnouncement.Posted> notedPosted = new ArrayList<>();
    private final List<BotRequest.EditAnnouncement.Edited> notedEdited = new ArrayList<>();
    private long nextId = 1000L;

    private final Announcements channels = new Announcements(
            new Announcements.Channels() {
                @Override
                public Optional<String> name(final String channelId) {
                    return Optional.ofNullable(GUILD.get(channelId));
                }

                @Override
                public String send(final String channelId, final MessageCreateData message) throws ExecutionException {
                    if (channelId.equals("444")) {
                        throw new ExecutionException(new IllegalStateException("missing access"));
                    }
                    sent.add(channelId + ": " + message.getContent());
                    return String.valueOf(++nextId);
                }

                @Override
                public void edit(final String channelId, final String messageId, final MessageEditData message)
                        throws ExecutionException {
                    if (channelId.equals("444")) {
                        throw new ExecutionException(new IllegalStateException("missing access"));
                    }
                    editedMessages.add(channelId + "/" + messageId + ": " + message.getContent());
                }
            },
            GuildLanguages.of(
                    List.of(new GuildLanguages.Language("en", "", "", "", "", "222")), new Languages(List.of("en"))),
            LOG);

    private AdminAnnouncements subject(final Optional<Document> document) {
        return new AdminAnnouncements(
                id -> document,
                (drawn, language) -> MessageCreateData.fromContent(
                        language + " " + drawn.parts().size()),
                channels,
                (id, results) -> notedPosted.addAll(results),
                (id, results) -> notedEdited.addAll(results),
                LOG);
    }

    @Test
    void approvedPayloadAndChannelsAreUsedAndEachMessageIdIsRecordedBeforeTheNextPost() {
        final var approval = new eu.nordtal.season.database.announce.AnnouncementBook.FrozenDelivery(
                "approved",
                List.of(
                        new eu.nordtal.season.database.announce.AnnouncementBook.FrozenTarget(
                                "en", "222", "{\"content\":\"Hello from approval\"}"),
                        new eu.nordtal.season.database.announce.AnnouncementBook.FrozenTarget(
                                "de", "111", "{\"content\":\"Hallo aus der Freigabe\"}")));
        final AdminAnnouncements service = new AdminAnnouncements(
                _ -> {
                    throw new AssertionError("An approved request must not read the draft");
                },
                (_, _) -> {
                    throw new AssertionError("An approved request must not render again");
                },
                channels,
                (_, results) -> {
                    assertEquals(1, results.size());
                    notedPosted.addAll(results);
                    assertEquals(notedPosted.size(), sent.size());
                    assertTrue(results.getFirst().messageId() != null);
                },
                (_, _) -> {},
                LOG,
                _ -> Optional.of(approval),
                _ -> Optional.empty());

        service.post(new BotRequest.PostAnnouncement(
                7,
                List.of(
                        new BotRequest.PostAnnouncement.Target("en", "111"),
                        new BotRequest.PostAnnouncement.Target("de", "111"))));
        assertEquals(List.of("222: Hello from approval", "111: Hallo aus der Freigabe"), sent);
    }

    @Test
    void editingUsesTheApprovedFrozenPayloadWithoutReadingOrRenderingTheDraft() {
        final var approval = new eu.nordtal.season.database.announce.AnnouncementBook.FrozenDelivery(
                "approved-edit",
                List.of(new eu.nordtal.season.database.announce.AnnouncementBook.FrozenTarget(
                        "en", "222", "{\"content\":\"Edited from approval\"}")));
        final AdminAnnouncements service = new AdminAnnouncements(
                _ -> {
                    throw new AssertionError("An approved edit must not read the draft");
                },
                (_, _) -> {
                    throw new AssertionError("An approved edit must not render again");
                },
                channels,
                (_, _) -> {},
                (_, results) -> notedEdited.addAll(results),
                LOG,
                _ -> Optional.of(approval),
                _ -> Optional.empty());

        final BotRequest.EditAnnouncement.Answer answer = service.edit(new BotRequest.EditAnnouncement(
                7, List.of(new BotRequest.EditAnnouncement.Target("en", "222", "9002"))));
        assertEquals(List.of("222/9002: Edited from approval"), editedMessages);
        assertEquals(1, notedEdited.size());
        assertTrue(answer.targets().getFirst().edited());
        assertNull(answer.targets().getFirst().error());
    }

    @Test
    void approvedComponentsReopenUploadedImagesAndPackagedBanners() {
        final String payload = """
                {"components":[{"type":10,"content":"Approved text"},{"type":12,"items":[
                    {"media":{"url":"upload://12"}},{"media":{"url":"attachment://link.png"}}]}]}""";
        try (var message = eu.nordtal.season.discordrendering.FrozenMessage.open(payload, address -> {
            assertEquals("upload://12", address);
            return Optional.of(net.dv8tion.jda.api.utils.FileUpload.fromData(new byte[] {1}, "stored.png"));
        })) {
            final String json = message.toData().toString();
            assertTrue(json.contains("Approved text"), json);
            assertTrue(json.contains("attachment://stored.png"), json);
            assertTrue(json.contains("attachment://link.png"), json);
            assertEquals(2, message.getFiles().size());
        }
    }

    @Test
    void eachLanguageGoesIntoTheChannelTheDraftChoseAndRecordsMessageIdOrError() {
        final BotRequest.PostAnnouncement.Answer answer = subject(Optional.of(HELLO))
                .post(new BotRequest.PostAnnouncement(
                        7,
                        List.of(
                                new BotRequest.PostAnnouncement.Target("de", "111"),
                                new BotRequest.PostAnnouncement.Target("en", "333"))));

        assertEquals(List.of("111: de 1"), sent, "the bot cannot see 333");
        assertEquals(2, notedPosted.size());
        assertTrue(answer.targets().get(0).posted());
        assertEquals("1001", answer.targets().get(0).messageId());
        assertNull(answer.targets().get(0).error());
        assertFalse(answer.targets().get(1).posted());
        assertNull(answer.targets().get(1).messageId());
        assertEquals(
                BotRequest.DeliveryError.CHANNEL_NOT_FOUND,
                answer.targets().get(1).error());
    }

    @Test
    void editingASentAnnouncementCallsEditMessageByIdAndRecordsOutcome() {
        final BotRequest.EditAnnouncement.Answer answer = subject(Optional.of(HELLO))
                .edit(new BotRequest.EditAnnouncement(
                        7,
                        List.of(
                                new BotRequest.EditAnnouncement.Target("de", "444", "9001"),
                                new BotRequest.EditAnnouncement.Target("en", "222", "9002"))));

        assertEquals(List.of("222/9002: en 1"), editedMessages);
        assertEquals(2, notedEdited.size());
        assertFalse(answer.targets().get(0).edited());
        assertEquals(
                BotRequest.DeliveryError.DELIVERY_FAILED,
                answer.targets().get(0).error());
        assertTrue(answer.targets().get(1).edited());
        assertNull(answer.targets().get(1).error());
    }

    @Test
    void postingThenEditingUpdatesTheSameDiscordMessageId() {
        final Document updated = Document.decode("""
                {"parts": [
                  {"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]},
                  {"type": "TEXT", "lines": [{"text": {"en": "Updated", "de": "Aktualisiert"}}]}
                ]}""");
        final BotRequest.PostAnnouncement.Answer posted = subject(Optional.of(HELLO))
                .post(new BotRequest.PostAnnouncement(7, List.of(new BotRequest.PostAnnouncement.Target("en", "222"))));
        final String messageId = posted.targets().getFirst().messageId();
        assertNotNull(messageId);
        assertEquals(List.of("222: en 1"), sent);

        final BotRequest.EditAnnouncement.Answer edited = subject(Optional.of(updated))
                .edit(new BotRequest.EditAnnouncement(
                        7, List.of(new BotRequest.EditAnnouncement.Target("en", "222", messageId))));
        assertTrue(edited.targets().getFirst().edited());
        assertEquals(List.of("222/" + messageId + ": en 2"), editedMessages);
    }

    @Test
    void anAnnouncementThatIsGonePostsNothing() {
        final BotRequest.PostAnnouncement.Answer answer = subject(Optional.empty())
                .post(new BotRequest.PostAnnouncement(7, List.of(new BotRequest.PostAnnouncement.Target("en", "222"))));

        assertEquals(List.of(), sent);
        assertEquals(List.of(), notedPosted);
        assertFalse(answer.targets().getFirst().posted());
        assertEquals(
                BotRequest.DeliveryError.ANNOUNCEMENT_MISSING,
                answer.targets().getFirst().error());
    }
}
