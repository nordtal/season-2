package eu.nordtal.season.discordbot.announce;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPost;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.discordbot.config.GuildLanguages;
import eu.nordtal.season.discordrendering.FrozenMessage;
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
    private final List<String> editStoreEvents = new ArrayList<>();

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

    @Test
    void legacyBatchPostAnnouncementIsRefusedWithoutAnyDiscordCall() {
        final AdminAnnouncements service = new AdminAnnouncements(
                channels,
                LOG,
                _ -> Optional.empty(),
                null,
                null,
                UUID.randomUUID(),
                FIXED,
                Duration.ofSeconds(1),
                Runnable::run,
                (_, _) -> {});
        final BotRequest.PostAnnouncement.Answer answer = service.post(new BotRequest.PostAnnouncement(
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
    }

    @Test
    void legacyRevisionlessEditAnnouncementIsRefusedWithoutCallingDiscord() {
        final AdminAnnouncements service = new AdminAnnouncements(
                channels,
                LOG,
                _ -> Optional.empty(),
                null,
                null,
                UUID.randomUUID(),
                FIXED,
                Duration.ofSeconds(1),
                Runnable::run,
                (_, _) -> {});
        final Outcome outcome = service.edit(
                99L,
                new BotRequest.EditAnnouncement(
                        7, null, List.of(new BotRequest.EditAnnouncement.Target("en", "222", "9002"))));

        assertEquals(List.of(), editedMessages, "revisionless edit must never call Discord");
        final var done = assertInstanceOf(Outcome.Done.class, outcome);
        final var answer = assertInstanceOf(BotRequest.EditAnnouncement.Answer.class, done.answer());
        assertFalse(answer.targets().getFirst().edited());
        assertEquals(
                BotRequest.DeliveryError.REQUEST_CANCELLED,
                answer.targets().getFirst().error());
    }

    @Test
    void editingUsesThePinnedImmutableRevisionAndPreservesDeliveryMarker() {
        final var revB = new AnnouncementBook.FrozenDelivery(
                "approved-edit-b",
                List.of(new AnnouncementBook.FrozenTarget(
                        "en", "222", "{\"components\":[{\"type\":10,\"content\":\"Edited from revision B\"}]}")));
        final AdminAnnouncements service = new AdminAnnouncements(
                channels,
                LOG,
                _ -> Optional.empty(),
                markerStore(42L),
                stubEditStore(Map.of(55L, revB)),
                UUID.randomUUID(),
                FIXED,
                Duration.ofSeconds(1),
                Runnable::run,
                (_, _) -> {});

        final Outcome outcome = service.edit(
                10L,
                new BotRequest.EditAnnouncement(
                        7, 55L, List.of(new BotRequest.EditAnnouncement.Target("en", "222", "9002"))));
        final var done = assertInstanceOf(Outcome.Done.class, outcome);
        final var answer = assertInstanceOf(BotRequest.EditAnnouncement.Answer.class, done.answer());
        assertTrue(answer.targets().getFirst().edited());
        assertNull(answer.targets().getFirst().error());
        assertEquals(1, editedPayloads.size());
        assertTrue(
                editedPayloads.getFirst().toData().toString().contains("\"id\":" + AnnouncementPost.markerOf(42L)),
                "edit preserves the Components V2 delivery marker");
        assertTrue(
                editedPayloads.getFirst().toData().toString().contains("Edited from revision B"),
                "edit uses the pinned immutable revision payload");
        assertEquals(List.of("claim:10:en", "applied:100:55"), editStoreEvents);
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

    private AdminAnnouncements.EditStore stubEditStore(final Map<Long, AnnouncementBook.FrozenDelivery> revisions) {
        return new AdminAnnouncements.EditStore() {
            @Override
            public Optional<AnnouncementBook.FrozenDelivery> deliveryRevision(final long revision) {
                return Optional.ofNullable(revisions.get(revision));
            }

            @Override
            public Optional<Long> claimEdit(final long requestId, final String language, final UUID holder) {
                editStoreEvents.add("claim:" + requestId + ":" + language);
                return Optional.of(100L);
            }

            @Override
            public boolean completeApplied(
                    final long editId,
                    final Instant discordEditedAt,
                    final Instant observedStarted,
                    final Instant observedAt,
                    final Long observedRevision) {
                editStoreEvents.add("applied:" + editId + ":" + observedRevision);
                return true;
            }

            @Override
            public boolean completeDeletedTarget(
                    final long editId, final Instant observedStarted, final Instant observedAt) {
                editStoreEvents.add("deleted:" + editId);
                return true;
            }

            @Override
            public boolean completeFailed(final long editId, final BotRequest.DeliveryError error) {
                editStoreEvents.add("failed:" + editId + ":" + error);
                return true;
            }

            @Override
            public boolean completeAmbiguous(
                    final long editId, final BotRequest.DeliveryError error, final Instant observedAt) {
                editStoreEvents.add("ambiguous:" + editId + ":" + error);
                return true;
            }
        };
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
