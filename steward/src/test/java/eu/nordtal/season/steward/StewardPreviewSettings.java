package eu.nordtal.season.steward;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.LanguageAndTimeSpec;
import eu.nordtal.season.settings.network.NetworkSettings;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Publishes setting groups with sample environment overrides and writes modified settings for the preview. */
final class StewardPreviewSettings {

    /** Environment variables applied when publishing preview groups so locked settings appear in Steward. */
    private static final Map<String, String> PREVIEW_ENV = Map.of(
            "NORDTAL_PREVIEW_DISTANCES_VIEW_DISTANCE", "16",
            "NORDTAL_PREVIEW_STEWARD_HTTP_TIMEOUT_SECONDS", "45",
            "NORDTAL_PREVIEW_ALERTS_DISK_PERCENT", "88");

    private StewardPreviewSettings() {}

    /** Returns the preview environment applied when publishing and loading preview setting groups. */
    static Environment environment() {
        return Environment.of("NORDTAL_PREVIEW").reading(PREVIEW_ENV::get);
    }

    /** Publishes every setting group with preview environment overrides applied. */
    static void publish(final TestDatabase postgres) throws SettingsException {
        final SettingStore store = SettingStore.using(postgres.dataSource());
        final Environment environment = environment();
        for (final SettingRoots.Root root : SettingRoots.ROOTS) {
            DatabaseSettings.over(
                            store, root.service(), environment, LoggerFactory.getLogger(StewardPreviewSettings.class))
                    .load(unchecked(root.group()));
        }
    }

    /** Writes realistic modified setting overrides across network, SMP, Discord and Steward groups. */
    static void seedOverrides(final TestDatabase postgres, final String adminId) {
        final SettingStore store = SettingStore.using(postgres.dataSourceAs(DatabaseRole.STEWARD));
        if (!store.overrides(java.util.List.of(SettingStore.NETWORK, "smp", "steward", "discord-bot"))
                .isEmpty()) {
            return;
        }
        final Actor admin = Actor.person(DiscordId.of(adminId));

        store.change(
                SettingStore.NETWORK,
                "backup",
                Map.of(
                        "at", "\"04:30\"",
                        "retention.daily", "10",
                        "budget-percent", "35"),
                admin,
                current -> true);

        store.change(
                "steward",
                "steward",
                Map.of(
                        "update.at", "\"05:15\"",
                        "bunq.poll-interval-seconds", "45"),
                admin,
                current -> true);

        store.change("smp", "distances", Map.of("simulation-distance", "8"), admin, current -> true);

        store.change("steward", "alerts", Map.of("memory-percent", "85"), admin, current -> true);

        store.change(
                "discord-bot",
                "access",
                Map.of("channels.admin", "\"100000000000000014\"", "languages", """
                        [{"tag":"en","role-name":"English","link-channel":"100000000000000015","hunger-games-channel":"100000000000000012","status-channel":"","announcement-channel":"100000000000000010","category":"100000000000000009","rules-channel":"100000000000000013","emoji":""},
                         {"tag":"de","role-name":"Deutsch","link-channel":"100000000000000015","hunger-games-channel":"100000000000000012","status-channel":"","announcement-channel":"100000000000000011","category":"100000000000000009","rules-channel":"100000000000000013","emoji":""}]
                        """),
                admin,
                current -> true);
    }

    /** Reloads Steward's live setting groups in the preview after a save so {@code /api/schedule} reflects edits. */
    static void reload(final Steward.Configs configs) {
        final Logger log = LoggerFactory.getLogger(StewardPreviewSettings.class);
        try {
            configs.alerts().reload();
        } catch (final SettingsException broken) {
            log.warn("preview alerts reload rejected: {}", broken.getMessage());
        }
        try {
            if (configs.prices().reload()) {
                configs.tiers().set(NetworkSettings.tiers(configs.prices().get()));
            }
        } catch (final SettingsException broken) {
            log.warn("preview prices reload rejected: {}", broken.getMessage());
        }
        try {
            if (configs.languageAndTime().reload()) {
                final LanguageAndTimeSpec updated = configs.languageAndTime().get();
                configs.zone().set(NetworkSettings.zone(updated));
                configs.languages().set(NetworkSettings.languages(updated));
            }
        } catch (final SettingsException broken) {
            log.warn("preview language-and-time reload rejected: {}", broken.getMessage());
        }
        try {
            configs.backup().reload();
        } catch (final SettingsException broken) {
            log.warn("preview backup reload rejected: {}", broken.getMessage());
        }
        try {
            configs.handle().reload();
        } catch (final SettingsException broken) {
            log.warn("preview steward reload rejected: {}", broken.getMessage());
        }
    }

    private static <T> Group<T> unchecked(final Group<T> group) {
        return new Group<>(group.name(), group.spec(), values -> {}, group.live(), group.network(), group.defaults());
    }
}
