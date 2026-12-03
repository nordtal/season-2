package eu.nordtal.season.smp;

import eu.nordtal.season.displaytags.config.spec.NameTagConfigurationSpec;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingsException;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/** Reloads SMP setting groups and dispatches main-thread DisplayTags updates. */
final class SmpSettingsReload {

    private SmpSettingsReload() {}

    /** Reloads the name tags and dispatches {@code apply} onto the main thread when they changed. */
    static void reloadNameTags(
            final List<String> problems,
            final Setting<NameTagConfigurationSpec> setting,
            final Executor mainThread,
            final Consumer<NameTagConfigurationSpec> apply) {
        reload(problems, "the name tags", setting, () -> mainThread.execute(() -> apply.accept(setting.get())));
    }

    /** Reloads one group and runs {@code applied} if its values changed. A failure lands in {@code problems}. */
    static void reload(
            final List<String> problems, final String label, final Setting<?> setting, final Runnable applied) {
        try {
            if (setting.reload()) {
                applied.run();
            }
        } catch (final SettingsException | RuntimeException failure) {
            problems.add(label + ": " + failure.getMessage());
        }
    }
}
