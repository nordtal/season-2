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
import java.util.Map;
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
                "discord-bot", "bot", Map.of("admin-channel-id", "\"100000000000000014\""), admin, current -> true);
    }

    private static <T> Group<T> unchecked(final Group<T> group) {
        return new Group<>(group.name(), group.spec(), values -> {}, group.live(), group.network(), group.defaults());
    }
}
