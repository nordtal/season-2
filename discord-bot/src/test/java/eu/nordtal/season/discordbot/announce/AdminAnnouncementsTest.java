package eu.nordtal.season.discordbot.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.discordrendering.FrozenMessage;
import eu.nordtal.season.messages.document.Document;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import net.dv8tion.jda.api.utils.messages.MessageEditData;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

class AdminAnnouncementsTest {

    private static final Document HELLO = Document.decode("""
            {"parts": [{"type": "TEXT", "lines": [{"text": {"en": "Hello", "de": "Hallo"}}]}]}""");

    /** The channels of the guild the bot can see, and the one Discord refuses a post or edit in. */
    private static final Map<String, String> GUILD = Map.of("111", "ankuendigungen", "222", "news", "444", "closed");

    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-06T12:00:00Z"), ZoneOffset.UTC);

    private static final Logger LOG = (Logger) Proxy.newProxyInstance(
            Logger.class.getClassLoader(),
            new Class<?>[] {Logger.class},
            (proxy, method, arguments) -> method.getName().startsWith("is") ? false : null);

    private final List<String> sent = new ArrayList<>();
    private final List<String> editedMessages = new ArrayList<>();
    private final List<MessageEditData> editedPayloads = new ArrayList<>();
    private final List<BotRequest.EditAnnouncement.Edited> notedEdited = new ArrayList<>();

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
                    return "1001";
                }

                @Override
                public void edit(final String channelId, final String messageId, final MessageEditData message)
                        throws ExecutionException {
                    if (channelId.equals("444")) {
                        throw new ExecutionException(new IllegalStateException("missing access"));
                    }
                    editedMessages.add(channelId + "/" + messageId + ": " + message.getContent());
                    editedPayloads.add(message);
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
                (id, results) -> notedEdited.addAll(results),
                LOG,
                _ -> Optional.empty(),
                _ -> Optional.empty(),
                null,
                UUID.randomUUID(),
                FIXED,
                Duration.ofSeconds(1),
                Runnable::run,
                (_, _) -> {});
    }

    @Test
    void legacyBatchPostAnnouncementIsRefusedWithoutAnyDiscordCall() {
        final BotRequest.PostAnnouncement.Answer answer = subject(Optional.of(HELLO))
                .post(new BotRequest.PostAnnouncement(
                        7,
                        List.of(
                                new BotRequest.PostAnnouncement.Target("de", "111"),
                                new BotRequest.PostAnnouncement.Target("en", "222"))));

        assertEquals(List.of(), sent, "legacy batch POST_ANNOUNCEMENT must never call Discord");
        assertEquals(2, answer.targets().size());
        assertFalse(answer.targets().get(0).posted());
        assertNull(answer.targets().get(0).messageId());
        assertEquals(
                BotRequest.DeliveryError.REQUEST_CANCELLED,
                answer.targets().get(0).error());
        assertFalse(answer.targets().get(1).posted());
        assertEquals(
                BotRequest.DeliveryError.REQUEST_CANCELLED,
                answer.targets().get(1).error());
    }

    @Test
    void editingUsesTheApprovedFrozenPayloadAndPreservesDeliveryMarker() {
        final var approval = new AnnouncementBook.FrozenDelivery(
                "approved-edit",
                List.of(new AnnouncementBook.FrozenTarget(
                        "en", "222", "{\"components\":[{\"type\":10,\"content\":\"Edited from approval\"}]}")));
        final AdminAnnouncements.PostStore markerStore = markerStore(42L);
        final AdminAnnouncements service = new AdminAnnouncements(
                _ -> {
                    throw new AssertionError("An approved edit must not read the draft");
                },
                (_, _) -> {
                    throw new AssertionError("An approved edit must not render again");
                },
                channels,
                (_, results) -> notedEdited.addAll(results),
                LOG,
                _ -> Optional.of(approval),
                _ -> Optional.empty(),
                markerStore,
                UUID.randomUUID(),
                FIXED,
                Duration.ofSeconds(1),
                Runnable::run,
                (_, _) -> {});

        final BotRequest.EditAnnouncement.Answer answer = service.edit(new BotRequest.EditAnnouncement(
                7, List.of(new BotRequest.EditAnnouncement.Target("en", "222", "9002"))));
        assertEquals(1, notedEdited.size());
        assertTrue(answer.targets().getFirst().edited());
        assertNull(answer.targets().getFirst().error());
        assertEquals(1, editedPayloads.size());
        assertTrue(
                editedPayloads.getFirst().toData().toString().contains("\"id\":" + AnnouncementPost.markerOf(42L)),
                "edit preserves the Components V2 delivery marker");
    }

    @Test
    void approvedComponentsReopenUploadedImagesAndPackagedBanners() {
        final String payload = """
                {"components":[{"type":10,"content":"Approved text"},{"type":12,"items":[
                    {"media":{"url":"upload://12"}},{"media":{"url":"attachment://link.png"}}]}]}""";
        try (var message = FrozenMessage.openWithMarker(
                payload,
                address -> {
                    assertEquals("upload://12", address);
                    return Optional.of(FileUpload.fromData(new byte[] {1}, "stored.png"));
                },
                AnnouncementPost.markerOf(11L))) {
            final String json = message.toData().toString();
            assertTrue(json.contains("Approved text"), json);
            assertTrue(json.contains("attachment://stored.png"), json);
            assertTrue(json.contains("attachment://link.png"), json);
            assertTrue(json.contains("\"id\":" + AnnouncementPost.markerOf(11L)), json);
            assertEquals(2, message.getFiles().size());
        }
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

    private static AdminAnnouncements.PostStore markerStore(final long postId) {
        return new AdminAnnouncements.PostStore() {
            @Override
            public Optional<AnnouncementPost.DeliveryPayload> readForDelivery(final long id) {
                return Optional.empty();
            }

            @Override
            public boolean refuseWithoutIo(final long id, final long reqId, final BotRequest.DeliveryError reason) {
                return false;
            }

            @Override
            public Optional<Long> claimAttempt(final long id, final long reqId, final UUID holder, final String floor) {
                return Optional.empty();
            }

            @Override
            public boolean completePosted(final long id, final long attemptId, final String messageId) {
                return false;
            }

            @Override
            public boolean completeRefused(final long id, final long attemptId, final BotRequest.DeliveryError error) {
                return false;
            }

            @Override
            public boolean completeAmbiguous(
                    final long id, final long attemptId, final BotRequest.DeliveryError error) {
                return false;
            }

            @Override
            public OptionalLong postedMarkerId(final long announcementId, final String language) {
                return OptionalLong.of(postId);
            }
        };
    }
}
