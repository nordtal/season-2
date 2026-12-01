package eu.nordtal.season.steward.config;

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
import java.net.URI;
import java.net.URISyntaxException;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Holds the settings of Steward.
 * Each value is checked once at load, so a bad value names its key and group at startup.
 */
public final class StewardSettings {

    public static final String SERVICE = "steward";

    /** {@code NORDTAL_STEWARD} for the steward group, else {@code NORDTAL_STEWARD_<GROUP>}. */
    public static final Environment ENVIRONMENT =
            Environment.of("NORDTAL_STEWARD").withMain("steward");

    private static final String LOCALHOST = "localhost";

    private StewardSettings() {}

    public static Group<StewardSpec> stewardGroup() {
        return Group.of("steward", StewardSpec.class)
                .checkedBy(StewardSettings::checkSteward)
                .whileRunning();
    }

    private static void checkSteward(final StewardSpec config) {
        if (config.update() != null) {
            eu.nordtal.season.settings.network.NetworkSettings.checkTimeOfDay(
                    "update.at", config.update().at());
        }
    }

    public static Setting<StewardSpec> steward(final Settings settings) throws SettingsException {
        return settings.load(stewardGroup());
    }

    /** Returns the alerts group. A change applies at the next reading of the monitor. */
    public static Group<AlertsSpec> alertsGroup() {
        return Group.of("alerts", AlertsSpec.class).whileRunning();
    }

    public static Setting<AlertsSpec> alerts(final Settings settings) throws SettingsException {
        return settings.load(alertsGroup());
    }

    public static Group<WebSpec> webGroup() {
        return Group.of("web", WebSpec.class).checkedBy(StewardSettings::checkWeb);
    }

    public static Setting<WebSpec> web(final Settings settings) throws SettingsException {
        return settings.load(webGroup());
    }

    /** Loads the deploy-only web port and secrets from the environment alone. */
    public static WebEnvironmentSpec webEnvironment() throws SettingsException {
        return webEnvironment(ENVIRONMENT);
    }

    /** Loads the deploy-only web port and secrets from {@code environment}. */
    public static WebEnvironmentSpec webEnvironment(final Environment environment) throws SettingsException {
        return EnvironmentSettings.of(environment)
                .load(Group.of("web", WebEnvironmentSpec.class))
                .get();
    }

    /** Loads the deploy-only internal service tokens from the environment alone. */
    public static StewardEnvironmentSpec stewardEnvironment() throws SettingsException {
        return stewardEnvironment(ENVIRONMENT);
    }

    /** Loads the deploy-only internal service tokens from {@code environment}. */
    public static StewardEnvironmentSpec stewardEnvironment(final Environment environment) throws SettingsException {
        return EnvironmentSettings.of(environment)
                .load(Group.of("steward", StewardEnvironmentSpec.class))
                .get();
    }

    /** Reads both endpoints from the environment alone. A missing one stops the start. */
    public static ConnectionSpec connections(final Environment environment) throws SettingsException {
        return EnvironmentSettings.of(environment.withMain("connections"))
                .load(Group.of("connections", ConnectionSpec.class).checkedBy(StewardSettings::checkConnections))
                .get();
    }

    private static void checkConnections(final ConnectionSpec config) {
        requireEndpoint("NORDTAL_STEWARD_AGENT_URL", config.agentUrl());
        requireEndpoint("NORDTAL_STEWARD_BUNQ_URL", config.bunqUrl());
    }

    private static void requireEndpoint(final String variable, final @Nullable String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(variable + " is missing. compose.yml sets it");
        }
        final URI parsed;
        try {
            parsed = new URI(url);
        } catch (final URISyntaxException malformed) {
            throw new IllegalArgumentException(variable + " must be an http(s) URL, was '" + url + "'", malformed);
        }
        if (!("http".equals(parsed.getScheme()) || "https".equals(parsed.getScheme())) || parsed.getHost() == null) {
            throw new IllegalArgumentException(variable + " must be an http(s) URL, was '" + url + "'");
        }
    }

    public static Setting<DatabaseSpec> database() throws SettingsException {
        return EnvironmentSettings.of(ENVIRONMENT)
                .load(Group.of("database", DatabaseSpec.class).checkedBy(StewardSettings::checkDatabase));
    }

    public static DatabaseSettings stored(final DataSource dataSource, final Logger logger) {
        return stored(dataSource, ENVIRONMENT, logger);
    }

    public static DatabaseSettings stored(
            final DataSource dataSource, final Environment environment, final Logger logger) {
        return DatabaseSettings.over(SettingStore.using(dataSource), SERVICE, environment, logger);
    }

    private static void checkWeb(final WebSpec config) {
        requirePublicUrl(config.publicUrl());
        requireRelyingParty(config.webauthn() == null ? null : config.webauthn().relyingPartyId(), config.publicUrl());
    }

    private static void checkDatabase(final DatabaseSpec config) {
        DatabasePool.check(config);
        if (config.jdbcUrl() == null || !config.jdbcUrl().startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("jdbc-url must be a PostgreSQL URL (jdbc:postgresql://host:port/db)");
        }
        if (config.password() == null || config.password().isBlank()) {
            throw new IllegalArgumentException("password is empty."
                    + " NORDTAL_STEWARD_DATABASE_PASSWORD is what compose.yml sets"
                    + " from POSTGRES_PASSWORD; an empty one means the variable did not"
                    + " reach this container");
        }
        Checks.requirePositive("maximum-pool-size", config.maximumPoolSize());
    }

    static void requirePublicUrl(final @Nullable String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("public-url is empty - it is the address this"
                    + " interface answers on, e.g. https://steward.nordtal.eu");
        }
        if (url.endsWith("/")) {
            throw new IllegalArgumentException("public-url must not end with a slash, or the redirect URI would "
                    + "have two and Discord would not match it");
        }
        final URI parsed;
        try {
            parsed = new URI(url);
        } catch (URISyntaxException notAUrl) {
            throw new IllegalArgumentException("public-url is not a URL: " + notAUrl.getMessage());
        }
        final String scheme = parsed.getScheme();
        if (scheme == null || !(scheme.equals("http") || scheme.equals("https"))) {
            throw new IllegalArgumentException("public-url must start with http:// or https:// - Discord is given "
                    + "it verbatim as the redirect URI and refuses anything else, was " + url);
        }
        if (parsed.getHost() == null || parsed.getHost().isBlank()) {
            throw new IllegalArgumentException("public-url names no host: " + url);
        }
        if (parsed.getQuery() != null || parsed.getFragment() != null) {
            throw new IllegalArgumentException("public-url carries a query or a fragment: " + url
                    + ". The redirect URI is this plus /auth/callback, and Discord compares it as"
                    + " a string");
        }
    }

    /** Checks the relying party ID against {@code publicUrl}. A browser refuses a mismatch without a message. */
    static void requireRelyingParty(final @Nullable String relyingPartyId, final String publicUrl) {
        if (relyingPartyId == null || relyingPartyId.isBlank()) {
            throw new IllegalArgumentException("webauthn.relying-party-id is empty - it is the"
                    + " domain every security key is registered against, e.g. nordtal.eu");
        }
        final String id = relyingPartyId.trim().toLowerCase(java.util.Locale.ROOT);
        if (id.contains("/") || id.contains(":")) {
            throw new IllegalArgumentException("webauthn.relying-party-id is a DOMAIN, not a URL"
                    + " - no scheme, no port, no path. Was: " + relyingPartyId);
        }
        // Two labels at least, to refuse a bare TLD. Localhost is the only exception.
        final boolean loopback = LOCALHOST.equals(id) && LOCALHOST.equals(hostOf(publicUrl));
        if (!loopback && (!id.contains(".") || id.startsWith(".") || id.endsWith("."))) {
            throw new IllegalArgumentException("webauthn.relying-party-id is " + relyingPartyId
                    + ", which is not a registrable domain. It needs at least a name and a suffix,"
                    + " e.g. nordtal.eu - a browser refuses a bare TLD, in silence."
                    + " The one exception is localhost, and only when public-url is on it too");
        }
        final String host = hostOf(publicUrl);
        final String lowered = host == null ? "" : host;
        if (!lowered.equals(id) && !lowered.endsWith("." + id)) {
            throw new IllegalArgumentException("webauthn.relying-party-id is " + relyingPartyId
                    + ", which " + host + " is not under. A key can only be registered against the"
                    + " domain the browser is on or a parent of it, so every sign-in would fail in"
                    + " the browser with nothing arriving here. Either make it " + host
                    + " or a parent of it, or correct public-url");
        }
    }

    private static @Nullable String hostOf(final String publicUrl) {
        final String host;
        try {
            host = new URI(publicUrl).getHost();
        } catch (URISyntaxException notAUrl) {
            // requirePublicUrl runs first and reports this.
            throw new IllegalArgumentException("public-url is not a URL: " + notAUrl.getMessage());
        }
        return host == null ? null : host.toLowerCase(java.util.Locale.ROOT);
    }
}
