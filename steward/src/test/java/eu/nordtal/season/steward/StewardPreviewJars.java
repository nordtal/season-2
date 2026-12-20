package eu.nordtal.season.steward;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.announce.AnnouncementPosts;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.stewardagent.AgentStandIn;
import eu.nordtal.season.stewardagent.PluginJars;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Writes the stand-in plugin jars carrying bilingual game texts and a Discord document for {@link StewardPreview}. */
final class StewardPreviewJars {

    private StewardPreviewJars() {}

    /** Writes the smp and discord-bot stand-in jars into the agent's config mount. */
    static void write(final AgentStandIn agent) throws IOException {
        PluginJars.write(
                agent.configs.resolve("smp/smp-0.80.0.jar"),
                "{\"id\": \"smp\", \"editors\": {\"milestones\": \"milestones\", \"wheel\": \"wheel\"}, \"messages\": true}",
                Map.of("messages/smp/en.properties", """
                        welcome=Welcome, {player}!
                        motd=Nordtal Season 2
                        shop.closed=The shop is closed.
                        greeting.spawn=You arrived at spawn.
                        """, "messages/smp/de.properties", """
                        welcome=Willkommen, {player}!
                        motd=Nordtal Season 2
                        greeting.spawn=Du bist am Spawn angekommen.
                        """));
        PluginJars.write(
                agent.configs.resolve("discord-bot/discord-bot-0.80.0.jar"),
                "{\"id\": \"discord-bot\", \"editors\": {}, \"messages\": true}",
                Map.of(
                        "documents/discord/declarations.json",
                        """
                        [{"namespace":"discord","name":"welcome","title":"Welcome notice","area":"Onboarding",
                          "shape":"MESSAGE",
                          "values":{"player":{"kind":"text","example":"Alex"}},
                          "slots":[{"id":"join","type":"BUTTON","required":true,"values":{}}]},
                         {"namespace":"discord","name":"announcement","title":"New announcement","area":"Announcements",
                          "shape":"MESSAGE",
                          "values":{},
                          "slots":[]}]
                        """,
                        "documents/discord/welcome.json",
                        """
                        {"parts":[
                          {"type":"CONTAINER","accent":"#5865f2","parts":[
                            {"type":"TEXT","lines":[{"text":{"en":"Welcome {player}","de":"Willkommen, {player}"},"style":"TITLE"}]}]},
                          {"type":"ROW","items":[{"slot":"join","label":{"en":"Join","de":"Beitreten"}}]}]}
                        """,
                        "documents/discord/announcement.json",
                        """
                        {"parts":[
                          {"type":"CONTAINER","accent":"#5865f2","parts":[
                            {"type":"TEXT","lines":[{"text":{"en":"New announcement","de":"Neue Ankündigung"},"style":"TITLE"}]},
                            {"type":"TEXT","lines":[{"text":{"en":"Write the details here.","de":"Schreibe hier die Details."}}]}]}]}
                        """));
    }

    /** Seeds sample drafts, a scheduled announcement, a sent announcement and a template for preview screenshots. */
    static void seedAnnouncements(final TestDatabase postgres, final String adminId) {
        final AnnouncementBook steward = AnnouncementBook.using(postgres.dataSourceAs(DatabaseRole.STEWARD));
        final var botSource = postgres.dataSourceAs(DatabaseRole.DISCORD_BOT);
        final AnnouncementPosts botPosts = AnnouncementPosts.using(botSource);
        final Inbox<BotRequest> botInbox = Inbox.over(botSource, BotRequest.TABLE);
        final Actor admin = Actor.person(DiscordId.of(adminId));
        final Document maintenance = Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Scheduled maintenance","de":"Geplante Wartung"},"style":"TITLE"}]},
                  {"type":"TEXT","lines":[{"text":{"en":"SMP restarts tonight at 22:00 CET for a short update.","de":"Der SMP startet heute um 22:00 Uhr MEZ für ein kurzes Update neu."}}]}]}]}""");
        final Document weekend = Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Weekend build event","de":"Bau-Event am Wochenende"},"style":"TITLE"}]},
                  {"type":"TEXT","lines":[{"text":{"en":"Join us on Saturday at 18:00 CET at spawn.","de":"Komm am Samstag um 18:00 Uhr MEZ zum Spawn."}}]}]}]}""");
        final Document seasonOpen = Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Season 2 is live","de":"Season 2 ist gestartet"},"style":"TITLE"}]},
                  {"type":"TEXT","lines":[{"text":{"en":"Connect at play.nordtal.eu to start exploring.","de":"Verbinde dich unter play.nordtal.eu und leg los."}}]}]}]}""");
        final Map<String, String> channels = Map.of("en", "100000000000000010", "de", "100000000000000011");
        steward.createTemplate("Maintenance notice", maintenance);
        final long scheduledId = steward.create(maintenance, channels);
        steward.schedule(scheduledId, Clock.systemUTC().instant().plus(Duration.ofHours(6)), admin);
        steward.create(weekend, channels);
        final long sentId = steward.create(seasonOpen, channels);
        final AnnouncementBook.Sent sent = steward.send(sentId, admin, Schedule.within(Duration.ofMinutes(5)))
                .orElseThrow();
        final Map<Long, String> messageIds = Map.of(
                Objects.requireNonNull(sent.requests().get("en")), "120000000000000001",
                Objects.requireNonNull(sent.requests().get("de")), "120000000000000002");
        botInbox.drain(request -> {
            if (request.payload() instanceof final BotRequest.PostAnnouncementLanguage lang) {
                final String messageId = messageIds.get(request.id());
                if (messageId != null) {
                    final long attempt = botPosts.claimAttempt(lang.post(), request.id(), UUID.randomUUID(), "100")
                            .orElseThrow();
                    botPosts.completePosted(lang.post(), attempt, messageId);
                    return Outcome.done(null);
                }
            }
            return Outcome.failed(null);
        });
    }

    /**
     * Writes what the settings tab never lists: Nordtal's own folders and each kind of file a plugin folder must hide.
     *
     * {@code SettingsPageEndToEndTest} holds the page to listing none of them.
     */
    static void furnishWhatIsNeverListed(final Path plugins) throws IOException {
        writeFile(plugins.resolve("smp/config.yml"), "spawn: world\n");
        writeFile(plugins.resolve("smp/name-tags.yml"), "admin: red\n");
        writeFile(plugins.resolve("smp/colours.yml"), "brand: blue\n");
        writeFile(plugins.resolve("smp/translations/en.properties"), "greeting=Hello\n");
        writeFile(plugins.resolve("DisplayTags/config.yml"), "tags: []\n");
        final Path coreProtect = plugins.resolve("CoreProtect");
        writeFile(coreProtect.resolve("config.schema.json"), "{}\n");
        writeFile(coreProtect.resolve("config.yml.bak"), "use-mysql: true\n");
        writeFile(coreProtect.resolve("tmp/cache.yml"), "cached: true\n");
        writeFile(coreProtect.resolve("logs/latest.txt"), "started\n");
        writeFile(coreProtect.resolve("language.yml"), "rollback: Rollback\n");
        writeFile(coreProtect.resolve("database.yml"), "binary\0data\n");
        writeFile(coreProtect.resolve("big.yml"), "#".repeat(1024 * 1024) + "\n");
        writeFile(coreProtect.resolve("addon.jar"), "not a config\n");
        Files.createSymbolicLink(coreProtect.resolve("link.yml"), coreProtect.resolve("config.yml"));
    }

    private static void writeFile(final Path file, final String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }
}
