package eu.nordtal.season.steward;

import eu.nordtal.season.stewardagent.AgentStandIn;
import eu.nordtal.season.stewardagent.PluginJars;
import java.io.IOException;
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
}
