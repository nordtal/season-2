package eu.nordtal.season.stewardagent.config;

import eu.nordtal.season.settings.rule.Required;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.NoExplanationNeeded;
import eu.nordtal.season.spec.annotation.Secret;

/** Deploy-only project IDs, mount root and GitHub token for steward-agent, read from the environment alone. */
@ConfigSpec
public interface AgentEnvironmentSpec {

    @Key("packetevents-project")
    @Required
    @NoExplanationNeeded
    default String packetEventsProject() {
        return "HYKaKraK";
    }

    @Key("voicechat-project")
    @NoExplanationNeeded
    default String voiceChatProject() {
        return "9eGKb6K1";
    }

    @Key("prism-project")
    @NoExplanationNeeded
    default String prismProject() {
        return "oLV8Vvxy";
    }

    @Key("nbtapi-project")
    @NoExplanationNeeded
    default String nbtApiProject() {
        return "nfGCP9fk";
    }

    @Key("volumes-root")
    @Required
    @NoExplanationNeeded
    default String volumesRoot() {
        return "/volumes";
    }

    @Key("github-token")
    @Secret
    @NoExplanationNeeded
    default String githubToken() {
        return "";
    }
}
