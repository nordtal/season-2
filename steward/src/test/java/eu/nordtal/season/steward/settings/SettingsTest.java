package eu.nordtal.season.steward.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.steward.config.ConnectionSpec;
import eu.nordtal.season.steward.config.StewardEnvironmentSpec;
import eu.nordtal.season.steward.config.WebEnvironmentSpec;
import eu.nordtal.season.steward.config.WebSpec;
import io.javalin.Javalin;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

/** Verifies that {@code /api/system/environment} reports configured booleans without leaking secret values. */
class SettingsTest {

    @Test
    void systemEnvironmentReportsConfiguredFlagsWithoutLeakingSecrets() throws Exception {
        final Settings.SystemEnvironment env =
                Settings.SystemEnvironment.of(webEnvironment(), stewardEnvironment(), connections());
        final Settings settings = new Settings(webSpec(), env);

        final Javalin app = Javalin.create(cfg -> {
                    cfg.startup.showJavalinBanner = false;
                    settings.register(cfg);
                })
                .start("127.0.0.1", 0);
        try {
            final HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(
                            HttpRequest.newBuilder(
                                            URI.create("http://127.0.0.1:" + app.port() + "/api/system/environment"))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            final String body = response.body();
            assertFalse(body.contains("super-secret-totp"), body);
            assertFalse(body.contains("super-secret-discord"), body);
            assertFalse(body.contains("super-secret-agent"), body);
            assertTrue(body.contains("\"port\":8080"), body);
            assertTrue(body.contains("\"discordClientSecretConfigured\":true"), body);
            assertTrue(body.contains("\"totpKeyConfigured\":true"), body);
            assertTrue(body.contains("\"backupKeyConfigured\":false"), body);
            assertTrue(body.contains("\"agentTokenConfigured\":true"), body);
            assertTrue(body.contains("\"bunqTokenConfigured\":false"), body);
        } finally {
            app.stop();
        }
    }

    private static WebEnvironmentSpec webEnvironment() {
        return new WebEnvironmentSpec() {
            @Override
            public int port() {
                return 8080;
            }

            @Override
            public String totpKey() {
                return "super-secret-totp";
            }

            @Override
            public DiscordSecrets discord() {
                return new DiscordSecrets() {
                    @Override
                    public String clientSecret() {
                        return "super-secret-discord";
                    }
                };
            }

            @Override
            public GoogleDriveSecrets googleDrive() {
                return new GoogleDriveSecrets() {};
            }

            @Override
            public WebPushSecrets webPush() {
                return new WebPushSecrets() {};
            }
        };
    }

    private static StewardEnvironmentSpec stewardEnvironment() {
        return new StewardEnvironmentSpec() {
            @Override
            public BunqSecrets bunq() {
                return new BunqSecrets() {};
            }

            @Override
            public AgentSecrets agent() {
                return new AgentSecrets() {
                    @Override
                    public String token() {
                        return "super-secret-agent";
                    }
                };
            }
        };
    }

    private static ConnectionSpec connections() {
        return new ConnectionSpec() {
            @Override
            public String agentUrl() {
                return "http://steward-agent:8081";
            }

            @Override
            public String bunqUrl() {
                return "http://steward-bunq:8082";
            }
        };
    }

    private static WebSpec webSpec() {
        return new WebSpec() {
            @Override
            public DiscordSpec discord() {
                return new DiscordSpec() {};
            }

            @Override
            public AvatarSpec avatars() {
                return new AvatarSpec() {};
            }

            @Override
            public WebAuthnSpec webauthn() {
                return new WebAuthnSpec() {};
            }

            @Override
            public WebPushSpec webPush() {
                return new WebPushSpec() {};
            }

            @Override
            public GoogleDriveSpec googleDrive() {
                return new GoogleDriveSpec() {};
            }
        };
    }
}
