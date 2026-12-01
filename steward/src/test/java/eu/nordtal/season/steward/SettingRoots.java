package eu.nordtal.season.steward;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Colours;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DistancesSpec;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.steward.config.StewardSettings;
import eu.nordtal.season.steward.config.WebSpec;
import eu.nordtal.season.stewardagent.config.AgentSettings;
import java.util.List;
import org.slf4j.LoggerFactory;

/**
 * Lists every setting group a process of the season publishes, with the service that publishes it.
 *
 * {@code SettingTypes} writes the frontend's types from it and {@code StewardPreview} publishes it. A group's check
 * is left out where it needs a running server.
 */
public final class SettingRoots {

    private static final String SMP = "eu.nordtal.season.smp.config.";
    private static final String SOUNDS = "eu.nordtal.season.papercommon.sound.SoundsSpec";

    /** A group and the service that loads it. A network group is published under {@link SettingStore#NETWORK}. */
    public record Root(String service, Group<?> group) {

        public String owner() {
            return group.network() ? SettingStore.NETWORK : service;
        }

        public String id() {
            return owner() + "/" + group.name();
        }
    }

    public static final List<Root> ROOTS = List.of(
            restart("smp", "worlds", SMP + "WorldsSpec"),
            new Root("smp", distances(32, 10)),
            live("smp", "border", SMP + "BorderSpec"),
            live("smp", "custom-border", SMP + "CustomBorderSpec"),
            live("smp", "spawn", SMP + "SpawnSpec"),
            live("smp", "spawn-exceptions", SMP + "SpawnExceptionsSpec"),
            live("smp", "milestones", SMP + "MilestonesSpec"),
            live("smp", "advancement-awards", SMP + "AdvancementAwardsSpec"),
            live("smp", "wheel", SMP + "WheelSpec"),
            live("smp", "duels", SMP + "DuelsSpec"),
            live("smp", "deaths-and-graves", SMP + "DeathsSpec"),
            live("smp", "rails", SMP + "RailsSpec"),
            live("smp", "tunnel-miner", SMP + "TunnelMinerSpec"),
            live("smp", "boards", SMP + "BoardsSpec"),
            new Root("smp", Colours.GROUP.whileRunning()),
            live("smp", "sounds", SOUNDS),
            live("smp", "nametags", "eu.nordtal.season.displaytags.config.spec.NameTagConfigurationSpec"),
            restart("hunger-games", "config", "eu.nordtal.season.hungergames.config.HungerGamesSpec"),
            new Root("hunger-games", distances(0, 0)),
            new Root("hunger-games", Colours.GROUP.whileRunning()),
            live("hunger-games", "sounds", SOUNDS),
            restart("limbo", "config", "eu.nordtal.season.limbo.config.LimboSpec"),
            new Root("limbo", distances(0, 0)),
            new Root("limbo", Colours.GROUP.whileRunning()),
            live("proxy", "queue", "eu.nordtal.season.proxy.config.QueueSpec"),
            new Root("steward", NetworkSettings.PLAYERS),
            new Root("steward", NetworkSettings.SEASON),
            new Root("steward", NetworkSettings.LANGUAGE_AND_TIME),
            new Root("steward", NetworkSettings.PRESTIGE),
            restart("proxy", "gate", "eu.nordtal.season.proxy.config.GateSpec"),
            live("proxy", "network", "eu.nordtal.season.proxy.config.NetworkSpec"),
            live("proxy", "pack", "eu.nordtal.season.proxy.config.PackSpec"),
            new Root("proxy", Colours.GROUP),
            new Root("steward", NetworkSettings.NPC_DIALOGUE),
            new Root("steward", NetworkSettings.PRICES),
            restart("discord-bot", "access", "eu.nordtal.season.discordbot.config.AccessSpec"),
            live("discord-bot", "onboarding", "eu.nordtal.season.discordbot.config.OnboardingSpec"),
            restart("discord-bot", "bot", "eu.nordtal.season.discordbot.config.BotSpec"),
            new Root("steward", StewardSettings.stewardGroup()),
            new Root("steward", StewardSettings.alertsGroup()),
            new Root("steward", Group.of("web", WebSpec.class)),
            new Root("steward-agent", AgentSettings.runsGroup()));

    private SettingRoots() {}

    /** Publishes every root into {@code store} as its process does at its start, without the process's checks. */
    static void publish(final SettingStore store) throws SettingsException {
        for (final Root root : ROOTS) {
            DatabaseSettings.over(
                            store,
                            root.service(),
                            Environment.of("NORDTAL_PREVIEW").reading(variable -> null),
                            LoggerFactory.getLogger(SettingRoots.class))
                    .load(unchecked(root.group()));
        }
    }

    private static <T> Group<T> unchecked(final Group<T> group) {
        return new Group<>(group.name(), group.spec(), values -> {}, group.live(), group.network(), group.defaults());
    }

    private static Group<DistancesSpec> distances(final int view, final int simulation) {
        return Group.of("distances", DistancesSpec.class)
                .whileRunning()
                .defaulting("view-distance", view)
                .defaulting("simulation-distance", simulation);
    }

    private static Root live(final String service, final String name, final String spec) {
        return new Root(service, Group.of(name, specOf(spec)).whileRunning());
    }

    private static Root restart(final String service, final String name, final String spec) {
        return new Root(service, Group.of(name, specOf(spec)));
    }

    /** A spec of another service comes from the {@code settingSpecs} classpath, which only tests and tasks hold. */
    private static Class<?> specOf(final String name) {
        try {
            return Class.forName(name);
        } catch (final ClassNotFoundException missing) {
            throw new IllegalStateException(name + " is not on the classpath: run through Gradle", missing);
        }
    }
}
