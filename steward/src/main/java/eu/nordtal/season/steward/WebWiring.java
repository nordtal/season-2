package eu.nordtal.season.steward;

import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.steward.auth.ActorRef;
import eu.nordtal.season.steward.auth.Credentials;
import eu.nordtal.season.steward.auth.DiscordAuth;
import eu.nordtal.season.steward.auth.SecondFactor;
import eu.nordtal.season.steward.auth.WebAuthn;
import eu.nordtal.season.steward.config.WebSpec;
import eu.nordtal.season.steward.data.Data;
import eu.nordtal.season.steward.game.GameDataRoutes;
import eu.nordtal.season.steward.map.WorldMapApi;
import eu.nordtal.season.steward.pack.PackEligibility;
import eu.nordtal.season.steward.stack.StackApi;
import eu.nordtal.season.steward.update.Updates;
import io.javalin.http.Context;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.function.Function;

/** Static route wiring helpers shared by {@link Web}. */
final class WebWiring {

    private WebWiring() {}

    static PackEligibility packEligibilityOf(final Data data, final StackApi stack) {
        return new PackEligibility(
                data.publishedPacks(), data.packBuilds(), data.packOffers(), data.updates(), stack::smpRuntime);
    }

    static Updates updatesOf(
            final Data data,
            final Function<Context, DiscordAuth.Account> signedIn,
            final SecondFactor secondFactor,
            final ActorRef.Resolver actors,
            final Clock clock,
            final PackEligibility packEligibility,
            final AgentClient agent,
            final StackApi stack) {
        return Updates.forWeb(
                data,
                signedIn,
                secondFactor::requireStepUp,
                actors,
                clock,
                packEligibility,
                agent,
                stack::recordFreshPreview);
    }

    static WorldMapApi worldMapOf(
            final Path mapTilesDir, final Data data, final GameDataRoutes gameData, final Clock clock) {
        final SettingStore settingStore = SettingStore.using(data.dataSource());
        return new WorldMapApi(
                mapTilesDir,
                () -> WorldMapApi.readConfiguredWorlds(settingStore),
                () -> gameData.read().worlds().getOrDefault("smp", List.of()),
                clock);
    }

    static WebAuthn webAuthnOf(final WebSpec config, final Credentials credentials) {
        return new WebAuthn(config.webauthn().relyingPartyId(), config.publicUrl(), credentials);
    }
}
