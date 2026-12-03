package eu.nordtal.season.steward.settings;

import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.config.ConnectionSpec;
import eu.nordtal.season.steward.config.StewardEnvironmentSpec;
import eu.nordtal.season.steward.config.WebEnvironmentSpec;
import eu.nordtal.season.steward.config.WebSpec;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;

/** Serves {@code /api/settings} and the read-only {@code /api/system/environment} status. */
public final class Settings {

    private final WebSpec config;
    private final SystemEnvironment environment;

    public Settings(final WebSpec config, final SystemEnvironment environment) {
        this.config = config;
        this.environment = environment;
    }

    public void get(final Context ctx) {
        ctx.json(new PageSettings(config.avatars().minecraftHeadBaseUrl()));
    }

    public void environment(final Context ctx) {
        ctx.json(environment);
    }

    public record PageSettings(String minecraftHeadBaseUrl) {}

    /** Read-only deploy constants and configured flags for Steward's environment-only secrets. */
    public record SystemEnvironment(
            int port,
            String agentUrl,
            String bunqUrl,
            boolean discordClientSecretConfigured,
            boolean totpKeyConfigured,
            boolean backupKeyConfigured,
            boolean planeBackupTokenConfigured,
            boolean googleDriveClientSecretConfigured,
            boolean webPushPrivateKeyConfigured,
            boolean agentTokenConfigured,
            boolean bunqTokenConfigured) {

        public static SystemEnvironment of(
                final WebEnvironmentSpec web, final StewardEnvironmentSpec steward, final ConnectionSpec connections) {
            return new SystemEnvironment(
                    web.port(),
                    connections.agentUrl(),
                    connections.bunqUrl(),
                    !web.discord().clientSecret().isBlank(),
                    !web.totpKey().isBlank(),
                    !web.backupKey().isBlank(),
                    !web.planeBackupToken().isBlank(),
                    !web.googleDrive().clientSecret().isBlank(),
                    !web.webPush().privateKey().isBlank(),
                    !steward.agent().token().isBlank(),
                    !steward.bunq().token().isBlank());
        }
    }

    public void register(final JavalinConfig cfg) {
        cfg.routes.get("/api/settings", this::get, Gate.KEY_HELD);
        cfg.routes.get("/api/system/environment", this::environment, Gate.KEY_HELD);
    }
}
