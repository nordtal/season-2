package eu.nordtal.season.steward;

import eu.nordtal.season.steward.config.StewardEnvironmentSpec;
import eu.nordtal.season.steward.config.WebEnvironmentSpec;

/** Preview-only environment specs so StewardPreview stays under the file-length limit. */
final class StewardPreviewEnv {

    private StewardPreviewEnv() {}

    static WebEnvironmentSpec web(final int port, final String totpKey) {
        return new WebEnvironmentSpec() {
            @Override
            public int port() {
                return port;
            }

            @Override
            public String totpKey() {
                return totpKey;
            }

            @Override
            public String backupKey() {
                return totpKey;
            }

            @Override
            public DiscordSecrets discord() {
                return new DiscordSecrets() {
                    @Override
                    public String clientSecret() {
                        return StandInDiscord.CLIENT_SECRET;
                    }
                };
            }

            @Override
            public GoogleDriveSecrets googleDrive() {
                return new GoogleDriveSecrets() {
                    @Override
                    public String clientSecret() {
                        return "preview";
                    }
                };
            }

            @Override
            public WebPushSecrets webPush() {
                return new WebPushSecrets() {};
            }
        };
    }

    static final StewardEnvironmentSpec STEWARD = new StewardEnvironmentSpec() {
        @Override
        public BunqSecrets bunq() {
            return new BunqSecrets() {};
        }

        @Override
        public AgentSecrets agent() {
            return new AgentSecrets() {
                @Override
                public String token() {
                    return "preview-agent-token";
                }
            };
        }
    };
}
