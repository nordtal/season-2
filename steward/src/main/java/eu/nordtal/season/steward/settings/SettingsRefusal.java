package eu.nordtal.season.steward.settings;

import eu.nordtal.season.database.DatabaseMessages;
import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.settings.rule.SettingRules;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A save the declared rules or the server's trial refused, answered with the broken rule as data for the form. */
public final class SettingsRefusal extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * The answer to a refused save.
     * It holds the reason in words, the broken rule where one is named, any allocated keys and all field issues.
     */
    public record Answer(
            String error,
            String code,
            SettingRules.@Nullable Breach refusal,
            @Nullable String group,
            @Nullable Map<String, String> generatedKeys,
            @Nullable List<SettingRules.Breach> issues) {

        public Answer(
                final String error,
                final String code,
                final SettingRules.@Nullable Breach refusal,
                final @Nullable String group) {
            this(error, code, refusal, group, null, null);
        }
    }

    private final transient MessageRef why;
    private final transient SettingRules.@Nullable Breach breach;
    private final @Nullable String group;
    private final @Nullable Map<String, String> generatedKeys;
    private final @Nullable List<SettingRules.Breach> issues;

    /**
     * Refuses a save.
     *
     * @param why the reason as a message of the database bundle
     * @param breach the broken rule, or {@code null} for a reason a rule does not name
     */
    public SettingsRefusal(final MessageRef why, final SettingRules.@Nullable Breach breach) {
        this(why, breach, null, null, null);
    }

    private SettingsRefusal(
            final MessageRef why,
            final SettingRules.@Nullable Breach breach,
            final @Nullable String group,
            final @Nullable Map<String, String> generatedKeys,
            final @Nullable List<SettingRules.Breach> issues) {
        super(why.key(), null, false, false);
        this.why = Objects.requireNonNull(why, "why");
        this.breach = breach;
        this.group = group;
        this.generatedKeys = generatedKeys == null || generatedKeys.isEmpty() ? null : Map.copyOf(generatedKeys);
        this.issues = issues == null || issues.isEmpty() ? null : List.copyOf(issues);
    }

    /** Returns this refusal as one of the group {@code service/name} inside a batch save. */
    SettingsRefusal inGroup(final String service, final String name) {
        return new SettingsRefusal(why, breach, service + "/" + name, generatedKeys, issues);
    }

    /** Attaches client-to-generated key mappings to this refusal so the editor can jump to new rows. */
    SettingsRefusal withGeneratedKeys(final Map<String, String> keys) {
        return new SettingsRefusal(why, breach, group, keys, issues);
    }

    /** Attaches every structured field issue discovered during validation. */
    SettingsRefusal withIssues(final List<SettingRules.Breach> allIssues) {
        return new SettingsRefusal(why, breach, group, generatedKeys, allIssues);
    }

    /** Refuses with the first breach of the declared rules, worded with the index of each entry. */
    static SettingsRefusal declared(final String service, final String shown, final SettingRules.Breach breach) {
        return new SettingsRefusal(
                DatabaseMessages.MESSAGES.server().settingsRefused(service, shown, breach.rule(), breach.value()),
                breach);
    }

    /** Refuses a write to an environment-pinned path, naming the variable when published. */
    static SettingsRefusal pinned(final String path, final @Nullable String variable) {
        final @Nullable String named = variable == null || variable.isBlank() ? null : variable;
        final SettingRules.Breach breach =
                new SettingRules.Breach(path, List.of(), SettingRule.VALID, named, "steward.settings.pinned");
        final MessageRef why = named == null
                ? DatabaseMessages.MESSAGES.server().settingPinnedDeployment(path)
                : DatabaseMessages.MESSAGES.server().settingPinned(path, named);
        return new SettingsRefusal(why, breach);
    }

    /** Refuses with a pure validator's {@link SettingRefused}, keeping its field-level breach. */
    static SettingsRefusal ofCheck(final String service, final SettingRefused refused) {
        final SettingRules.Breach breach =
                new SettingRules.Breach(refused.setting(), List.of(), refused.rule(), refused.value());
        return new SettingsRefusal(
                DatabaseMessages.MESSAGES
                        .server()
                        .settingsRefused(service, refused.setting(), refused.rule(), refused.value()),
                breach);
    }

    /** Refuses with the server's refusal, whose setting and rule are the breach when the server named them. */
    static SettingsRefusal ofServer(final MessageRef refusal) {
        final Object setting = refusal.args().get("setting");
        final Object rule = refusal.args().get("rule");
        if (setting == null || !(rule instanceof final SettingRule named)) {
            return new SettingsRefusal(refusal, null);
        }
        final Object value = refusal.args().get("value");
        return new SettingsRefusal(
                refusal,
                new SettingRules.Breach(
                        String.valueOf(setting), List.of(), named, value == null ? null : String.valueOf(value)));
    }

    public MessageRef why() {
        return why;
    }

    public SettingRules.@Nullable Breach breach() {
        return breach;
    }

    public @Nullable String group() {
        return group;
    }

    public @Nullable Map<String, String> generatedKeys() {
        return generatedKeys;
    }

    public @Nullable List<SettingRules.Breach> issues() {
        return issues;
    }
}
