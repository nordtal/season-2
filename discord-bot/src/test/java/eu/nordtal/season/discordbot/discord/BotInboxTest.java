package eu.nordtal.season.discordbot.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.DatabaseMessages;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.InboxStatus;
import eu.nordtal.season.database.inbox.MessagePreview;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Request;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.messages.spec.Display;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BotInboxTest {

    private static final DiscordId ADMIN = DiscordId.of("400000000000000001");

    private final List<String> carriedOut = new ArrayList<>();

    private final AccessChanges effects = new AccessChanges() {

        @Override
        public Instant grant(final DiscordId discordId, final int days, final Actor by) {
            carriedOut.add("grant " + discordId + " " + days + " by " + filed(by));
            return Instant.parse("2026-10-20T00:00:00Z");
        }

        @Override
        public int revoke(final DiscordId discordId, final Actor by) {
            carriedOut.add("revoke " + discordId + " by " + filed(by));
            return 2;
        }

        @Override
        public boolean unlink(final DiscordId discordId, final Actor by) {
            carriedOut.add("unlink " + discordId + " by " + filed(by));
            return true;
        }

        @Override
        public void setPlaytime(final DiscordId discordId, final long seconds, final Actor by) {
            carriedOut.add("playtime " + discordId + " " + seconds + " by " + filed(by));
        }
    };

    private final BotInbox subject = new BotInbox(
            effects,
            announcement -> {
                carriedOut.add("post announcement " + announcement.announcement());
                return new BotRequest.PostAnnouncement.Answer(announcement.targets().stream()
                        .map(target -> new BotRequest.PostAnnouncement.Posted(target.language(), true, "777", null))
                        .toList());
            },
            (requestId, post) -> {
                carriedOut.add("post language " + requestId + " post=" + post.post());
                return post.post() == 99L ? Outcome.open() : Outcome.done(null);
            },
            (requestId, announcement) -> {
                carriedOut.add("edit announcement " + announcement.announcement());
                return Outcome.done(new BotRequest.EditAnnouncement.Answer(announcement.targets().stream()
                        .map(target -> new BotRequest.EditAnnouncement.Edited(target.language(), true, null))
                        .toList()));
            },
            alert -> {
                carriedOut.add("alert " + alert.entry() + " " + alert.mention());
                return true;
            },
            booked -> carriedOut.add("told " + booked.payment()),
            previewed -> {
                carriedOut.add("preview " + previewed.person() + " "
                        + previewed.preview().text());
                return !previewed.person().equals(CLOSED);
            },
            previewed -> {
                carriedOut.add("document " + previewed.person() + " "
                        + previewed.preview().language());
                return true;
            },
            previewed -> {
                carriedOut.add(
                        "payload " + previewed.person() + " " + previewed.language() + " " + previewed.payload());
                return !previewed.person().equals(CLOSED);
            });

    /** Discord delivers nothing to this admin, whose direct messages are closed. */
    private static final DiscordId CLOSED = DiscordId.of("400000000000000009");

    private static final BotRequest.PaymentBooked BOOKED = new BotRequest.PaymentBooked(
            UUID.fromString("00000000-0000-0000-0000-000000000007"),
            UUID.fromString("00000000-0000-0000-0000-000000000008"));

    private static Request<BotRequest> row(final BotRequest payload, final Actor actor) {
        return new Request<>(
                1,
                BotRequest.TABLE.kindOf(payload),
                payload,
                InboxStatus.RUNNING,
                actor,
                Instant.now(),
                Instant.now(),
                null,
                Instant.now(),
                null,
                null,
                null,
                null);
    }

    private String answer(final BotRequest payload) {
        return Json.encode(done(payload));
    }

    private @Nullable Object done(final BotRequest payload) {
        final Outcome outcome = subject.handle(row(payload, Actor.person(ADMIN)));
        return assertInstanceOf(Outcome.Done.class, outcome).answer();
    }

    @Test
    void eachKindReachesItsOwnEffect() {
        final DiscordId someone = DiscordId.of("400000000000000002");
        answer(new BotRequest.Grant(someone, 30));
        answer(new BotRequest.Revoke(someone));
        answer(new BotRequest.Unlink(someone));
        answer(BOOKED);
        answer(new BotRequest.SetPlaytime(someone, 7200));

        assertEquals(
                List.of(
                        "grant 400000000000000002 30 by PERSON 400000000000000001",
                        "revoke 400000000000000002 by PERSON 400000000000000001",
                        "unlink 400000000000000002 by PERSON 400000000000000001",
                        "told 00000000-0000-0000-0000-000000000007",
                        "playtime 400000000000000002 7200 by PERSON 400000000000000001"),
                carriedOut);
    }

    @Test
    void anAccessChangeAnswersWithItsKindsTypedAnswer() {
        final DiscordId someone = DiscordId.of("400000000000000002");
        assertEquals(
                new BotRequest.Grant.Answer(Instant.parse("2026-10-20T00:00:00Z")),
                done(new BotRequest.Grant(someone, 30)));
        assertEquals(new BotRequest.Revoke.Answer(2), done(new BotRequest.Revoke(someone)));
        assertEquals(new BotRequest.Unlink.Answer(true), done(new BotRequest.Unlink(someone)));
        assertNull(done(BOOKED));
        assertNull(done(new BotRequest.SetPlaytime(someone, 7200)));
    }

    @Test
    void aPreviewIsSentToTheAdminAndRefusedWhereDiscordDeliversNothing() {
        final MessagePreview preview = new MessagePreview(
                DatabaseMessages.MESSAGES.season().notLaunched().key(),
                "de",
                "**{text}**",
                Display.DISCORD_MESSAGE,
                "network",
                Map.of("text", "Hallo"));

        final Outcome sent = subject.handle(row(new BotRequest.PreviewMessage(ADMIN, preview), Actor.person(ADMIN)));
        final Outcome bounced =
                subject.handle(row(new BotRequest.PreviewMessage(CLOSED, preview), Actor.person(CLOSED)));

        assertEquals(new Outcome.Done(null), sent);
        assertEquals(
                ServerRefusal.NOT_DELIVERED,
                assertInstanceOf(Outcome.Refused.class, bounced).refusal().reason());
        assertEquals(
                List.of("preview 400000000000000001 **{text}**", "preview 400000000000000009 **{text}**"), carriedOut);
    }

    @Test
    void aRenderedPayloadReachesTheAdminUnchangedAndIsRefusedWhereDiscordDeliversNothing() {
        final String payload = "{\"content\":\"Hallo\"}";

        final Outcome sent = subject.handle(
                row(new BotRequest.PreviewPayload(ADMIN, "de", payload, null, null), Actor.person(ADMIN)));
        final Outcome bounced = subject.handle(
                row(new BotRequest.PreviewPayload(CLOSED, "de", payload, null, null), Actor.person(CLOSED)));

        assertEquals(new Outcome.Done(null), sent);
        assertEquals(
                ServerRefusal.NOT_DELIVERED,
                assertInstanceOf(Outcome.Refused.class, bounced).refusal().reason());
        assertEquals(
                List.of("payload 400000000000000001 de " + payload, "payload 400000000000000009 de " + payload),
                carriedOut);
    }

    @Test
    void postAndEditAnnouncementsDispatchToTheirHandlers() {
        final Object posted =
                done(new BotRequest.PostAnnouncement(5, List.of(new BotRequest.PostAnnouncement.Target("de", "111"))));
        final Object edited = done(new BotRequest.EditAnnouncement(
                5, List.of(new BotRequest.EditAnnouncement.Target("de", "111", "777"))));

        assertEquals(List.of("post announcement 5", "edit announcement 5"), carriedOut);
        assertEquals(
                new BotRequest.PostAnnouncement.Answer(
                        List.of(new BotRequest.PostAnnouncement.Posted("de", true, "777", null))),
                posted);
        assertEquals(
                new BotRequest.EditAnnouncement.Answer(
                        List.of(new BotRequest.EditAnnouncement.Edited("de", true, null))),
                edited);

        final Outcome synced = subject.handle(row(new BotRequest.PostAnnouncementLanguage(12L), Actor.person(ADMIN)));
        final Outcome async = subject.handle(row(new BotRequest.PostAnnouncementLanguage(99L), Actor.person(ADMIN)));
        assertEquals(Outcome.done(null), synced);
        assertEquals(Outcome.open(), async);
        assertEquals(
                List.of(
                        "post announcement 5",
                        "edit announcement 5",
                        "post language 1 post=12",
                        "post language 1 post=99"),
                carriedOut);
    }

    @Test
    void anAlertIsPostedWithItsMentionAndSaysItWentOut() {
        final UUID entry = UUID.fromString("00000000-0000-0000-0000-000000000042");
        final String answer = answer(new BotRequest.PostAlert(entry, true));

        assertEquals(List.of("alert " + entry + " true"), carriedOut);
        assertEquals("{\"posted\":\"true\"}", answer);
    }

    @Test
    void aRowStewardAskedForIsFiledAsTheSystem() {
        subject.handle(row(new BotRequest.Revoke(DiscordId.of("400000000000000002")), Actor.STEWARD));

        // Steward is its own actor kind and never a name in the id column.
        assertEquals(List.of("revoke 400000000000000002 by STEWARD null"), carriedOut);
    }

    private static String filed(final Actor by) {
        return by.kind() + " " + by.id();
    }
}
