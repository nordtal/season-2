package eu.nordtal.season.settings.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.RepositoryRoot;
import eu.nordtal.season.database.payment.Tier;
import eu.nordtal.season.messages.Palette;
import eu.nordtal.season.messages.context.MessageEnvironment;
import eu.nordtal.season.messages.context.NetworkContext;
import eu.nordtal.season.messages.context.SeasonContext;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.SettingsException;
import java.nio.file.Files;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Checks the network groups: one row is read by every process, and a value the network cannot run on is refused. */
class NetworkSettingsTest {

    private final MemorySettingStore store = new MemorySettingStore();

    /** What an admin stored, taken by the next load. */
    private final Map<String, Object> values = new LinkedHashMap<>();

    @Test
    void oneRowOfTheNetworkReachesEveryProcess() throws Exception {
        store.set(MemorySettingStore.NETWORK, "players", "max-players", 120);

        assertEquals(
                120, store.settings("proxy").load(NetworkSettings.PLAYERS).get().maxPlayers());
        assertEquals(
                120, store.settings("smp").load(NetworkSettings.PLAYERS).get().maxPlayers());
    }

    @Test
    void theNetworksRowsAreNotAnyProcesssOwn() throws Exception {
        // A row under the proxy's own name is not the network's, so the network's default stands.
        store.set("proxy", "players", "max-players", 120);

        assertEquals(
                500, store.settings("smp").load(NetworkSettings.PLAYERS).get().maxPlayers());
    }

    @Test
    void theLimitAndTheAllowlistArriveWhileAProcessRuns() throws Exception {
        final var players = store.settings("smp").load(NetworkSettings.PLAYERS);
        final PlayersSpec held = players.get();
        store.set(MemorySettingStore.NETWORK, "players", "command-allowlist", List.of("msg"));

        players.reload();

        assertEquals(List.of("msg"), held.commandAllowlist());
    }

    @Test
    void theParsedAllowlistFollowsAReload() throws Exception {
        final var players = store.settings("proxy").load(NetworkSettings.PLAYERS);
        final var allowlist = NetworkSettings.allowlist(players.get());
        assertTrue(allowlist.get().allows("/rules"));
        store.set(MemorySettingStore.NETWORK, "players", "command-allowlist", List.of("msg"));

        players.reload();

        assertFalse(allowlist.get().allows("/rules"));
        assertTrue(allowlist.get().allows("/msg Alex hi"));
    }

    @Test
    void theDefaultAllowlistIsOurOwnPlayerCommands() throws Exception {
        // The default is the assertion: every player on the network can type these commands.
        assertEquals(
                List.of("hg ready", "msg", "whisper", "r", "discord", "rules"),
                checked(NetworkSettings.PLAYERS).commandAllowlist());
    }

    @Test
    void aBlankAllowlistEntryIsRefusedBecauseItWouldBeDroppedSilently() {
        values.put("command-allowlist", List.of("msg", ""));

        assertRefused(NetworkSettings.PLAYERS, "command-allowlist");
    }

    @Test
    void anAllowlistEntryThatNamesNoCommandIsRefused() {
        values.put("command-allowlist", List.of("/"));

        assertRefused(NetworkSettings.PLAYERS, "command-allowlist");
    }

    @Test
    void anEmptyAllowlistIsAChoiceNotAMistake() throws Exception {
        values.put("command-allowlist", List.of());

        assertEquals(List.of(), checked(NetworkSettings.PLAYERS).commandAllowlist());
    }

    @Test
    void aNetworkWithoutRoomIsRefused() {
        values.put("max-players", 0);

        assertRefused(NetworkSettings.PLAYERS, "max-players");
    }

    @Test
    void theDefaultPriceListIsTheAgreedOne() throws Exception {
        final var tiers = NetworkSettings.tiers(checked(NetworkSettings.PRICES));

        assertEquals(List.of(30, 60, 90), tiers.all().stream().map(Tier::days).toList());
        assertEquals(
                List.of(300, 500, 700),
                tiers.all().stream().map(Tier::priceCents).toList());
        assertEquals(500, tiers.donationCents());
    }

    @Test
    void aLongerTierThatCostsLessIsRefused() {
        // A shortfall walks down to the highest tier the amount covers.
        values.put("tiers", List.of(tier(30, 300), tier(60, 900), tier(90, 700)));

        assertRefused(NetworkSettings.PRICES, "more expensive as they get longer");
    }

    @Test
    void twoTiersOfferingTheSameNumberOfDaysAreRefused() {
        // A purchase button carries a day count, so two tiers sharing one is an ambiguous lookup.
        values.put("tiers", List.of(tier(30, 300), tier(30, 500)));

        assertRefused(NetworkSettings.PRICES, "tiers[1].days holds 30 twice");
    }

    @Test
    void anEmptyTierListIsANetworkThatHasNotPricedAnythingYet() throws Exception {
        // Prices are set in the interface after the stack is up.
        values.put("tiers", List.of());

        assertTrue(NetworkSettings.tiers(checked(NetworkSettings.PRICES)).all().isEmpty());
    }

    @Test
    void aDonationOfNothingIsRefused() {
        values.put("donation-cents", 0);

        assertRefused(NetworkSettings.PRICES, "donation-cents");
    }

    @Test
    void theDialogueDefaultsAreTheOnesItWasTriedWith() throws Exception {
        final NpcDialogueSpec dialogue = checked(NetworkSettings.NPC_DIALOGUE);

        assertEquals(30, dialogue.typingSpeed());
        assertEquals(0.8, dialogue.zoom());
        assertEquals(3.0, dialogue.endDistance());
        assertEquals(120.0, dialogue.endAngle());
        assertEquals(1.0, dialogue.tickPitch());
    }

    @Test
    void aDialogueChangeArrivesWhileAProcessRuns() throws Exception {
        final var dialogue = store.settings("smp").load(NetworkSettings.NPC_DIALOGUE);
        final NpcDialogueSpec held = dialogue.get();
        store.set(MemorySettingStore.NETWORK, "npc-dialogue", "typing-speed", 45);

        dialogue.reload();

        assertEquals(45, held.typingSpeed());
    }

    @Test
    void aZoomThatWidensTheViewIsRefused() {
        values.put("zoom", 1.2);

        assertRefused(NetworkSettings.NPC_DIALOGUE, "zoom must be at most 1.0");
    }

    @Test
    void aTickPitchTheClientDoesNotPlayIsRefused() {
        values.put("tick-pitch", 2.5);

        assertRefused(NetworkSettings.NPC_DIALOGUE, "tick-pitch must be from 0.5 to 2.0");
    }

    @Test
    void aZoomOfNothingIsRefused() {
        values.put("zoom", 0.0);

        assertRefused(NetworkSettings.NPC_DIALOGUE, "zoom");
    }

    @Test
    void aZoomThatWouldStopThePlayerIsRefused() {
        values.put("zoom", 0.5);

        assertRefused(NetworkSettings.NPC_DIALOGUE, "zoom must be at least 0.55");
    }

    @Test
    void anEndAngleBeyondTurningAroundIsRefused() {
        values.put("end-angle", 200.0);

        assertRefused(NetworkSettings.NPC_DIALOGUE, "end-angle must be at most 180");
    }

    @Test
    void nonFiniteDialogueNumbersAreRefusedDirectly() {
        for (final double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> NetworkSettings.checkNpcDialogue(new NpcDialogueSpec() {
                        @Override
                        public double zoom() {
                            return bad;
                        }
                    }));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> NetworkSettings.checkNpcDialogue(new NpcDialogueSpec() {
                        @Override
                        public double endDistance() {
                            return bad;
                        }
                    }));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> NetworkSettings.checkNpcDialogue(new NpcDialogueSpec() {
                        @Override
                        public double endAngle() {
                            return bad;
                        }
                    }));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> NetworkSettings.checkNpcDialogue(new NpcDialogueSpec() {
                        @Override
                        public double tickPitch() {
                            return bad;
                        }
                    }));
        }
    }

    private static Map<String, Object> tier(final int days, final int priceCents) {
        return Map.of("days", days, "price-cents", priceCents);
    }

    @Test
    void theCrestTableIsTheOneTheHoursDeclare() throws Exception {
        values.put("hours.tier-02", 3);

        assertEquals(
                3 * 3600L,
                NetworkSettings.prestige(checked(NetworkSettings.PRESTIGE)).secondsFor(2));
    }

    @Test
    void aFirstTierThatNeedsPlayedHoursIsRefused() {
        // Tier 1 is the crest a player has before playing at all.
        values.put("hours.tier-01", 1);

        assertRefused(NetworkSettings.PRESTIGE, "hours.tier-01 must be at most 0");
    }

    @Test
    void hoursThatDoNotRiseAreRefused() {
        // Tier 2 at no hours would be reached in the same second as tier 1, which no player could ever wear.
        values.put("hours.tier-02", 0);

        assertRefused(NetworkSettings.PRESTIGE, "hours.tier-02 must be greater than tier-01");
    }

    @Test
    void theSeasonDefaultsToThisOne() throws Exception {
        final SeasonSpec season = checked(NetworkSettings.SEASON);

        assertEquals(2, season.number());
        assertEquals("Season 2", season.name());
        assertEquals("play.nordtal.eu", season.serverAddress());
        assertEquals("https://nordtal.eu", season.discordInvite());
    }

    @Test
    void everyMessageNamesTheSeasonAnAdminSet() throws Exception {
        values.put("number", 3);
        values.put("name", "Staffel Drei");
        values.put("server-address", "mc.nordtal.eu");
        values.put("discord-invite", "https://discord.gg/nordtal");

        final SeasonSpec season = checked(NetworkSettings.SEASON);
        assertEquals(new SeasonContext(3, "Staffel Drei"), NetworkSettings.season(season));
        assertEquals(
                new NetworkContext("Nordtal", "mc.nordtal.eu", "https://discord.gg/nordtal"),
                NetworkSettings.network(season));
        final MessageEnvironment environment = NetworkSettings.environment(
                "smp", season, store.checked("smp", NetworkSettings.LANGUAGE_AND_TIME, Map.of()), Palette.DEFAULTS);
        assertEquals(
                new NetworkContext("Nordtal", "mc.nordtal.eu", "https://discord.gg/nordtal"),
                environment.globals().get("network"));
    }

    @Test
    void aBlankServerAddressIsRefused() {
        values.put("server-address", " ");

        assertRefused(NetworkSettings.SEASON, "server-address");
    }

    @Test
    void aBlankDiscordInviteIsRefused() {
        values.put("discord-invite", " ");

        assertRefused(NetworkSettings.SEASON, "discord-invite");
    }

    @Test
    void aSeasonWithoutANameIsRefused() {
        values.put("name", " ");

        assertRefused(NetworkSettings.SEASON, "name");
    }

    @Test
    void aSeasonWithoutANumberIsRefused() {
        values.put("number", 0);

        assertRefused(NetworkSettings.SEASON, "number");
    }

    @Test
    void theLanguagesStartWithTheDefaultWhereverTheListPutsIt() throws Exception {
        values.put("languages", List.of("de", "en", "fr"));

        assertEquals(
                List.of("en", "de", "fr"),
                NetworkSettings.languages(checked(NetworkSettings.LANGUAGE_AND_TIME))
                        .tags());
    }

    @Test
    void theZoneIsTheOneTheNetworkTellsTimeIn() throws Exception {
        values.put("default-time-zone", "Europe/Helsinki");

        assertEquals(ZoneId.of("Europe/Helsinki"), NetworkSettings.zone(checked(NetworkSettings.LANGUAGE_AND_TIME)));
    }

    @Test
    void theDefaultsAreEnglishAndGermanInBerlin() throws Exception {
        final LanguageAndTimeSpec spec = checked(NetworkSettings.LANGUAGE_AND_TIME);

        assertEquals(List.of("en", "de"), NetworkSettings.languages(spec).tags());
        assertEquals(ZoneId.of("Europe/Berlin"), NetworkSettings.zone(spec));
    }

    @Test
    void theContainersLogInTheDefaultZone() throws Exception {
        final String zone = checked(NetworkSettings.LANGUAGE_AND_TIME).defaultTimeZone();
        final String compose = Files.readString(RepositoryRoot.path().resolve("compose.yml"));
        final Matcher zones = Pattern.compile("TZ: \\$\\{TZ:-([^}]+)}").matcher(compose);
        int found = 0;
        while (zones.find()) {
            assertEquals(zone, zones.group(1), "a container's default TZ left the network's default zone");
            found++;
        }
        assertTrue(found > 0, "compose.yml sets no TZ at all");
    }

    @Test
    void aZoneThatDoesNotExistIsRefused() {
        values.put("default-time-zone", "Europe/Atlantis");

        assertRefused(NetworkSettings.LANGUAGE_AND_TIME, "default-time-zone");
    }

    @Test
    void aDefaultLanguageTheListLeavesOutIsRefused() {
        values.put("languages", List.of("de"));

        assertRefused(NetworkSettings.LANGUAGE_AND_TIME, "languages");
    }

    @Test
    void aStoredLegacyDefaultDoesNotChangeTheNetworkFallback() throws Exception {
        store.set(MemorySettingStore.NETWORK, "language-and-time", "default-language", "en");
        store.set(MemorySettingStore.NETWORK, "language-and-time", "languages", List.of("de", "en"));
        final var spec =
                store.settings("proxy").load(NetworkSettings.LANGUAGE_AND_TIME).get();

        assertEquals(List.of("en", "de"), NetworkSettings.languages(spec).tags());
    }

    @Test
    void aLanguageListedTwiceIsRefused() {
        values.put("languages", List.of("en", "de", "de"));

        assertRefused(NetworkSettings.LANGUAGE_AND_TIME, "languages");
    }

    @Test
    void aTagThatIsNotLowerCaseIsRefused() {
        values.put("languages", List.of("en", "DE"));

        assertRefused(NetworkSettings.LANGUAGE_AND_TIME, "languages");
    }

    private <T> T checked(final Group<T> group) throws SettingsException {
        return store.checked("smp", group, values);
    }

    private void assertRefused(final Group<?> group, final String key) {
        final SettingsException refused = assertThrows(SettingsException.class, () -> checked(group));
        assertTrue(refused.getMessage().contains(key), refused.getMessage());
    }
}
