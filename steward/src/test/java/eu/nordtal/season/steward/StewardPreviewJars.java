package eu.nordtal.season.steward;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.announce.AnnouncementBook;
import eu.nordtal.season.database.inbox.BotRequest;
import eu.nordtal.season.database.inbox.Schedule;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.stewardagent.AgentStandIn;
import eu.nordtal.season.stewardagent.PluginJars;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;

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
                        welcome=welcome-de, {player}!
                        motd=Nordtal Season 2
                        greeting.spawn=spawn-de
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
                            {"type":"TEXT","lines":[{"text":{"en":"Welcome {player}","de":"welcome-de {player}"},"style":"TITLE"}]}]},
                          {"type":"ROW","items":[{"slot":"join","label":{"en":"Join","de":"join-de"}}]}]}
                        """,
                        "documents/discord/announcement.json",
                        """
                        {"parts":[
                          {"type":"CONTAINER","accent":"#5865f2","parts":[
                            {"type":"TEXT","lines":[{"text":{"en":"New announcement","de":"Neue Ankündigung"},"style":"TITLE"}]},
                            {"type":"TEXT","lines":[{"text":{"en":"Write the details here.","de":"Hier die Details schreiben."}}]}]}]}
                        """));
    }

    /** Seeds sample drafts, a scheduled announcement, a sent announcement and a template for preview screenshots. */
    static void seedAnnouncements(final TestDatabase postgres, final String adminId) {
        final AnnouncementBook steward = AnnouncementBook.using(postgres.dataSourceAs(DatabaseRole.STEWARD));
        final AnnouncementBook bot = AnnouncementBook.using(postgres.dataSourceAs(DatabaseRole.DISCORD_BOT));
        final Actor admin = Actor.person(DiscordId.of(adminId));
        final Document maintenance = Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Scheduled maintenance","de":"Geplante Wartung"},"style":"TITLE"}]},
                  {"type":"TEXT","lines":[{"text":{"en":"SMP restarts tonight at 22:00 CET for a short update.","de":"SMP startet heute um 22:00 Uhr MEZ für ein kurzes Update neu."}}]}]}]}""");
        final Document weekend = Document.decode("""
                {"parts":[{"type":"CONTAINER","accent":"#5865f2","parts":[
                  {"type":"TEXT","lines":[{"text":{"en":"Weekend build event","de":"Wochenend-Bauevent"},"style":"TITLE"}]},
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
        steward.send(sentId, admin, Schedule.within(Duration.ofMinutes(5)));
        bot.posted(
                sentId,
                List.of(
                        new BotRequest.PostAnnouncement.Posted("en", true, "120000000000000001", null),
                        new BotRequest.PostAnnouncement.Posted("de", true, "120000000000000002", null)));
    }
}
