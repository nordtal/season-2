package eu.nordtal.season.stewardagent.config;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.settings.Checks;
import eu.nordtal.season.settings.DatabasePool;
import eu.nordtal.season.settings.DatabaseSettings;
import eu.nordtal.season.settings.DatabaseSpec;
import eu.nordtal.season.settings.Environment;
import eu.nordtal.season.settings.EnvironmentSettings;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.Settings;
import eu.nordtal.season.settings.SettingsException;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.slf4j.Logger;

/**
 * steward-agent's settings: the connection from the environment, the {@code runs} group from the database.
 *
 * Every value is checked once at load, so a bad one names its key and group before a run uses it.
 */
public final class AgentSettings {

    public static final String SERVICE = "steward-agent";

    /**
     * {@code NORDTAL_STEWARD_AGENT} for the runs group, {@code NORDTAL_STEWARD_AGENT_<GROUP>} for the others.
     */
    public static final Environment ENVIRONMENT =
            Environment.of("NORDTAL_STEWARD_AGENT").withMain("runs");

    /** {@code owner/name}, the only form the GitHub API takes. */
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+");

    /** A Modrinth id is eight characters of its own base62 alphabet. */
    private static final Pattern MODRINTH_ID = Pattern.compile("[A-Za-z0-9]{8}");

    private AgentSettings() {}

    /**
     * Returns the runs group. Every run reads it again, so a change in Steward counts from the next run.
     */
    public static Group<RunSpec> runsGroup() {
        return Group.of("runs", RunSpec.class).whileRunning();
    }

    public static Setting<RunSpec> runs(final Settings settings) throws SettingsException {
        return settings.load(runsGroup());
    }

    /** Loads the deploy-only project IDs, volumes root and GitHub token from the environment alone. */
    public static AgentEnvironmentSpec environment() throws SettingsException {
        return environment(ENVIRONMENT);
    }

    /** Loads the deploy-only project IDs, volumes root and GitHub token from {@code environment}. */
    public static AgentEnvironmentSpec environment(final Environment environment) throws SettingsException {
        return EnvironmentSettings.of(environment)
                .load(Group.of("runs", AgentEnvironmentSpec.class).checkedBy(AgentSettings::checkEnvironment))
                .get();
    }

    /** Loads the connection to the database from the environment, refusing an empty password. */
    public static Setting<DatabaseSpec> database() throws SettingsException {
        return EnvironmentSettings.of(ENVIRONMENT)
                .load(Group.of("database", DatabaseSpec.class).checkedBy(AgentSettings::checkDatabase));
    }

    public static DatabaseSettings stored(final DataSource dataSource, final Logger logger) {
        return DatabaseSettings.over(SettingStore.using(dataSource), SERVICE, ENVIRONMENT, logger);
    }

    /** Reads settings for a handed-over one-shot before migration without writing metadata tables. */
    public static DatabaseSettings readOnly(final DataSource dataSource, final Logger logger) {
        return DatabaseSettings.readOnly(SettingStore.using(dataSource), SERVICE, ENVIRONMENT, logger);
    }

    static void checkEnvironment(final AgentEnvironmentSpec config) {
        requireModrinthId("packetevents-project", config.packetEventsProject());
    }

    private static void checkDatabase(final DatabaseSpec config) {
        DatabasePool.check(config);
        if (config.jdbcUrl() == null || !config.jdbcUrl().startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("jdbc-url must be a PostgreSQL URL (jdbc:postgresql://host:port/db)");
        }
        if (config.password() == null || config.password().isBlank()) {
            throw new IllegalArgumentException("password is empty."
                    + " NORDTAL_STEWARD_AGENT_DATABASE_PASSWORD is what compose.yml sets from POSTGRES_PASSWORD;"
                    + " an empty one means the variable did not reach this container");
        }
        Checks.requirePositive("maximum-pool-size", config.maximumPoolSize());
    }

    /**
     * Reads the GitHub release repository from the deployment environment alone.
     * No stored setting and no default stands in for it, so a deployment without it does not start.
     *
     * @throws IllegalArgumentException when the variable is missing or not owner/name
     */
    public static String seasonRepository(final Environment environment) {
        final String key = "NORDTAL_STEWARD_AGENT_SEASON_REPO";
        final String configured = environment.variables().apply(key);
        if (configured == null || configured.isBlank()) {
            throw new IllegalArgumentException(key + " is missing. compose.yml sets it from SEASON_REPO in the"
                    + " environment file, a GitHub repository as owner/name");
        }
        final String repository = configured.strip();
        if (!REPO.matcher(repository).matches()) {
            throw new IllegalArgumentException(
                    key + " must be a GitHub repository as owner/name, was '" + repository + "'");
        }
        return repository;
    }

    private static void requireModrinthId(final String key, final String value) {
        if (!MODRINTH_ID.matcher(value).matches()) {
            // The author can rename a slug, so a slug fails here as an id.
            throw new IllegalArgumentException(key + " must be a Modrinth project id: eight"
                    + " alphanumeric characters, not the slug. Read it from the 'project_id' field"
                    + " of any version, or from a cdn.modrinth.com/data/<id>/ URL. Was '"
                    + value + "'");
        }
    }
}
