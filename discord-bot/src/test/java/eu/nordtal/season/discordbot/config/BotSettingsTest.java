package eu.nordtal.season.discordbot.config;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.discordbot.Mark;
import eu.nordtal.season.settings.MemorySettingStore;
import eu.nordtal.season.settings.SettingsException;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.spec.annotation.Protected;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BotSettingsTest {

    private final MemorySettingStore store = new MemorySettingStore();

    private static Map<String, Object> access() {
        return access(List.of(language("en", 30, 39), language("de", 33, 40)));
    }

    private static Map<String, Object> access(final List<Map<String, String>> languages) {
        final Map<String, Object> values = new LinkedHashMap<>();
        values.put("guild-id", "1");
        values.put("role-names.access", "Access");
        values.put("role-names.donor", "Donor");
        values.put("role-names.admin", "Admin");
        values.put("channels.admin", "24");
        values.put("payment.request-ttl-hours", 24);
        values.put("expiry-reminder-lead-days", 3);
        values.put("role-reconcile-interval-minutes", 10);
        values.put("languages", languages);
        return values;
    }

    /** Returns a language entry with a join channel numbered from {@code first} and a Hunger Games channel. */
    private static Map<String, String> language(final String tag, final int first, final int hungerGamesChannel) {
        final Map<String, String> entry = new LinkedHashMap<>();
        entry.put("tag", tag);
        entry.put("link-channel", String.valueOf(first + 2));
        entry.put("hunger-games-channel", String.valueOf(hungerGamesChannel));
        return entry;
    }

    private static final Languages NETWORK = new Languages(List.of("en", "de"));

    private AccessSpec taken(final Map<String, Object> values) throws SettingsException {
        return taken(values, NETWORK);
    }

    private AccessSpec taken(final Map<String, Object> values, final Languages network) throws SettingsException {
        return store.checked(BotSettings.SERVICE, BotSettings.accessGroup(network), values);
    }

    private String refused(final Map<String, Object> values) {
        return refused(values, NETWORK);
    }

    private String refused(final Map<String, Object> values, final Languages network) {
        return assertThrows(SettingsException.class, () -> taken(values, network))
                .getMessage();
    }

    private static Map<String, Object> germanWith(final String key, final String value) {
        final Map<String, String> german = language("de", 33, 40);
        german.put(key, value);
        return access(List.of(language("en", 30, 39), german));
    }

    @Test
    void aCompleteAccessGroupLoads() throws Exception {
        final AccessSpec config = taken(access());

        assertAll(
                () -> assertEquals("Access", config.roleNames().access()),
                () -> assertEquals("Admin", config.roleNames().admin()),
                () -> assertEquals("24", config.channels().admin()),
                () -> assertEquals(24, config.payment().requestTtlHours()),
                () -> assertEquals(
                        List.of("en", "de"),
                        config.languages().stream()
                                .map(AccessSpec.LanguageSpec::tag)
                                .toList()));
    }

    @Test
    void anAccessGroupStoredWithRoleIdsStillLoadsWithItsChannels() throws Exception {
        // An installation keeps old rows with role ids at paths that no longer exist, in every language.
        final Map<String, String> english = language("en", 30, 39);
        english.put("role", "1407097541761171496");
        final Map<String, String> german = language("de", 33, 40);
        german.put("role", "1407097130866311329");
        final Map<String, Object> values = access(List.of(english, german));
        values.remove("role-names.access");
        values.remove("role-names.donor");
        values.remove("role-names.admin");
        values.put("roles.access", "1544515346940301384");
        values.put("roles.donor", "1544515504889139301");

        final AccessSpec config = taken(values);

        assertAll(
                () -> assertEquals("Access", config.roleNames().access()),
                () -> assertEquals("35", config.languages().get(1).linkChannel()),
                () -> assertEquals(
                        "Deutsch", GuildLanguages.roleNameOf(config.languages().get(1))));
    }

    @Test
    void noAdminChannelIsABotThatStartsAndLogsItsAlertsInstead() throws Exception {
        // A guild without an admin channel must still start and report what else is missing.
        final Map<String, Object> values = access();
        values.put("channels.admin", "");

        assertEquals("", taken(values).channels().admin());
    }

    @Test
    void anAdminChannelThatIsPresentStillHasToBeASnowflake() {
        // An empty value is a decision. `<#24>` is a pasted mention.
        final Map<String, Object> values = access();
        values.put("channels.admin", "<#24>");

        final String message = refused(values);
        assertTrue(message.contains("channels.admin"), message);
    }

    @Test
    void theGuildIdIsTheOneValueTheBotCannotStartWithout() {
        final SettingsException error = assertThrows(
                SettingsException.class,
                () -> BotSettings.accessEnvironment(BotSettings.ENVIRONMENT.reading(key -> null)));
        assertTrue(error.getMessage().contains("guild-id"), error.getMessage());
    }

    @Test
    void anEmptyRoleNameIsRefusedByItsPathSinceTheBotWouldHaveNothingToFindTheRoleBy() {
        final Map<String, Object> values = access();
        values.put("role-names.admin", " ");

        final String message = refused(values);
        assertTrue(message.contains("role-names.admin"), message);
    }

    @Test
    void twoRolesOfOneNameAreRefusedSinceTheBotWouldTakeTheSameRoleForBoth() {
        final Map<String, Object> values = access();
        values.put("role-names.donor", "Access");

        final String message = refused(values);
        assertTrue(message.contains("role-names.donor"), message);
    }

    @Test
    void aLanguageRoleIsNamedAfterTheLanguageInItselfUnlessItsEntryNamesIt() throws Exception {
        final GuildLanguages languages = GuildLanguages.of(taken(germanWith("role-name", "German")), NETWORK);

        assertAll(
                () -> assertEquals(
                        "English", languages.byTag("en").orElseThrow().roleName()),
                () -> assertEquals("German", languages.byTag("de").orElseThrow().roleName()),
                () -> assertEquals(
                        "Deutsch",
                        GuildLanguages.of(taken(access()), NETWORK)
                                .byTag("de")
                                .orElseThrow()
                                .roleName()));
    }

    @Test
    void aLanguageRoleNamedLikeAnotherRoleIsRefusedNamingTheEntry() {
        final String message = refused(germanWith("role-name", "Admin"));

        assertTrue(message.contains("languages[de].role-name"), message);
    }

    @Test
    void aReplaceMeIdIsRefusedByNameRatherThanStartedWith() {
        // The placeholder is REPLACE_ME because zeros are a valid snowflake.
        final Map<String, Object> values = access();
        values.put("channels.admin", "REPLACE_ME");

        final String message = refused(values);
        assertTrue(message.contains("channels.admin"), "the message has to name the setting, was: " + message);
    }

    @Test
    void theLanguageListLoadsWithItsTagsRoleAndChannels() throws Exception {
        final AccessSpec config = taken(access());

        assertAll(
                () -> assertEquals(2, config.languages().size()),
                () -> assertEquals("en", config.languages().getFirst().tag()),
                () -> assertEquals("", config.languages().getFirst().roleName()),
                () -> assertEquals("32", config.languages().getFirst().linkChannel()),
                () -> assertEquals("de", config.languages().getLast().tag()),
                () -> assertEquals("35", config.languages().getLast().linkChannel()),
                () -> assertEquals("40", config.languages().getLast().hungerGamesChannel()));
    }

    @Test
    void aLanguageListWithoutTheDefaultLanguageStopsTheBotNamingIt() {
        final String message = refused(access(List.of(language("de", 33, 40))));

        assertTrue(message.contains("no entry for 'en'"), message);
    }

    @Test
    void aNetworkLanguageWithoutAnEntryStopsTheBotNamingIt() {
        final String message = refused(
                access(List.of(language("en", 30, 39), language("de", 33, 40))),
                new Languages(List.of("en", "de", "fr")));

        assertAll(
                () -> assertTrue(message.contains("no entry for 'fr'"), message),
                () -> assertTrue(message.contains("the network speaks"), message));
    }

    @Test
    void anEntryForALanguageTheNetworkDoesNotSpeakStopsTheBotNamingIt() {
        final String message =
                refused(access(List.of(language("en", 30, 39), language("de", 33, 40), language("fr", 36, 41))));

        assertAll(
                () -> assertTrue(message.contains("entry for 'fr'"), message),
                () -> assertTrue(message.contains("does not speak"), message));
    }

    @Test
    void anEmptyLanguageListStopsTheBot() {
        final String message = refused(access(List.of()));

        assertTrue(message.contains("no entry for 'en'"), message);
    }

    @Test
    void twoEntriesWithTheSameTagStopTheBot() {
        // A tag is the bundle name and the discord_user.locale value, so two entries with one tag are ambiguous.
        final String message = refused(access(List.of(language("en", 30, 39), language("en", 33, 40))));

        assertTrue(message.contains("Tags identify a language"), message);
    }

    @Test
    void anUpperCaseTagIsNotTheNetworksTag() {
        // The network refuses an upper case tag, so an entry with one matches no language.
        final String message = refused(access(List.of(language("en", 30, 39), language("DE", 33, 40))));

        assertTrue(message.contains("entry for 'DE'"), message);
    }

    @Test
    void aLanguageEntryWhoseIdsAreAllEmptyIsALanguageThatServesNothing() throws Exception {
        // An empty value switches off the setting it names. Configured lists it.
        final Map<String, String> empty = language("de", 33, 40);
        empty.replaceAll((key, value) -> key.equals("tag") ? value : "");

        final AccessSpec.LanguageSpec german = taken(access(List.of(language("en", 30, 39), empty)))
                .languages()
                .get(1);

        assertAll(
                () -> assertEquals("", german.roleName()),
                () -> assertEquals("", german.linkChannel()),
                () -> assertEquals("", german.hungerGamesChannel()));
    }

    @Test
    void aLanguageIdThatIsPresentStillHasToBeASnowflakeNamingTheEntry() {
        final String message = refused(germanWith("link-channel", "<#35>"));

        assertTrue(message.contains("languages[1].link-channel"), message);
    }

    @Test
    void aLanguageWithNoStatusChannelIsALanguageWithNoStatusChannel() throws Exception {
        final AccessSpec config = taken(access());

        assertEquals("", config.languages().getFirst().statusChannel());
        assertFalse(GuildLanguages.of(config, NETWORK).all().getFirst().hasStatusChannel());
    }

    @Test
    void aLanguageWithNoAnnouncementChannelGetsNoAnnouncementsAndTheBotStarts() throws Exception {
        // This is the second optional id: the announce rows of this language's servers read as "no channel".
        final AccessSpec config = taken(access());

        assertEquals("", config.languages().getFirst().announcementChannel());
        assertFalse(GuildLanguages.of(config, NETWORK).all().getFirst().hasAnnouncementChannel());
    }

    @Test
    void anAnnouncementChannelThatIsSetHasToBeARealSnowflake() {
        final String message = refused(germanWith("announcement-channel", "not-an-id"));

        assertTrue(message.contains("languages[1].announcement-channel"), message);
    }

    @Test
    void aStatusChannelThatIsSetHasToBeARealSnowflake() {
        // An absent value is accepted. A wrong value is not.
        final String message = refused(germanWith("status-channel", "not-an-id"));

        assertTrue(message.contains("languages[1].status-channel"), message);
    }

    @Test
    void aLinkCodeAttemptCapOfZeroWouldLockEverybodyOutAndIsRefused() {
        final Map<String, Object> values = access();
        values.put("link-code-attempts-per-hour", 0);

        final String message = refused(values);
        assertTrue(message.contains("link-code-attempts-per-hour"), message);
    }

    @Test
    void aTagTooLongForManagedMessageKindStopsTheBot() {
        // managed_message.kind is varchar(32) and holds CONTRIBUTION_<TAG>.
        final String message = refused(
                access(List.of(language("en", 30, 39), language("a".repeat(20), 33, 40))),
                new Languages(List.of("en", "a".repeat(20))));

        assertTrue(message.contains("languages[1].tag is longer than 19 characters"), message);
    }

    @Test
    void aThirdLanguageIsASettingEditAndNothingElse() throws Exception {
        // The source of the bot never names 'fr'. This entry is the whole change for a language.
        final Languages network = new Languages(List.of("en", "de", "fr"));
        final GuildLanguages languages = GuildLanguages.of(
                taken(access(List.of(language("en", 30, 39), language("de", 33, 40), language("fr", 36, 41))), network),
                network);
        final GuildLanguages.Language french = languages.byTag("fr").orElseThrow();

        assertAll(
                () -> assertEquals(3, languages.all().size()),
                () -> assertEquals(Locale.FRENCH, french.locale()),
                () -> assertEquals("Français", french.roleName()),
                () -> assertEquals("38", french.linkChannelId()),
                () -> assertEquals("41", french.hungerGamesChannelId()),
                () -> assertEquals("CONTRIBUTION_FR", french.contributionKind()),
                () -> assertEquals("HG_REGISTER_FR", french.hungerGamesRegisterKind()),
                () -> assertArrayEquals(
                        new Locale[] {Locale.ENGLISH, Locale.GERMAN, Locale.FRENCH}, languages.locales()),
                () -> assertEquals("32", languages.forLocale(Locale.ENGLISH).linkChannelId()));
    }

    @Test
    void theBotRefusesToStartWhileTheCredentialsAreEmpty() {
        final SettingsException error = assertThrows(
                SettingsException.class,
                () -> BotSettings.botEnvironment(BotSettings.ENVIRONMENT.reading(key -> null)));

        assertAll(
                () -> assertTrue(error.getMessage().contains("token"), error.getMessage()),
                () -> assertTrue(
                        error.getMessage().contains("NORDTAL_BOT_TOKEN"),
                        "the message has to name the variable to set: " + error.getMessage()));
    }

    /** The {@code @Protected} annotation and the startup rule of the bot name the same fallback language.
     *
     * Steward holds the removal refusal, so nothing at runtime detects a difference.
     */
    @Test
    void theLanguageStewardRefusesToRemoveIsTheOneThisBotFallsBackTo() throws Exception {
        final Method languages = AccessSpec.class.getMethod("languages");
        final Protected annotation = languages.getAnnotation(Protected.class);
        assertNotNull(
                annotation,
                "AccessSpec#languages() must carry @Protected - without it"
                        + " steward lets an operator remove the fallback language through the API,"
                        + " and the bot only notices on its next restart");
        assertEquals("tag", annotation.field(), "@Protected has to match on the element's own tag field");
        assertEquals(
                NetworkSettings.defaultLanguages().tags().getFirst(),
                annotation.value(),
                "the protected tag and the fallback tag are the same language or the rule protects"
                        + " the wrong entry");
    }

    @Test
    void theDefaultEntriesAreTheNetworksDefaultLanguagesSoTheTwoNeverStartApart() {
        assertEquals(
                NetworkSettings.defaultLanguages().tags(),
                DefaultLanguages.LIST.stream().map(AccessSpec.LanguageSpec::tag).toList());
    }

    @Test
    void theEnvironmentWinsAndStewardIsToldWhichPathItHolds() throws Exception {
        access().forEach((path, value) -> store.set(BotSettings.SERVICE, "access", path, value));

        final AccessSpec taken = BotSettings.access(
                        store.settings(
                                BotSettings.SERVICE,
                                BotSettings.ENVIRONMENT.reading(Map.of("NORDTAL_ACCESS_CHANNELS_ADMIN", "99")::get)),
                        NETWORK)
                .get();

        assertEquals("99", taken.channels().admin());
        assertEquals(
                List.of("channels.admin"),
                store.group(BotSettings.SERVICE, "access").orElseThrow().environment());
        assertEquals(
                "2",
                BotSettings.accessEnvironment(
                                BotSettings.ENVIRONMENT.reading(Map.of("NORDTAL_ACCESS_GUILD_ID", "2")::get))
                        .guildId());
    }

    private OnboardingSpec onboarding(final Map<String, Object> values) throws SettingsException {
        return store.checked(
                BotSettings.SERVICE, BotSettings.onboardingGroup(new Languages(List.of("en", "de"))), values);
    }

    private static Map<String, String> country(
            final String key, final String name, final String zone, final String language) {
        return Map.of(
                "key",
                key,
                "name",
                name,
                "zone",
                zone,
                "language",
                language,
                "emoji",
                eu.nordtal.season.discordbot.Mark.flag("DE"),
                "glyph",
                "flag-germany");
    }

    @Test
    void retainedRegionAndChangeChannelOverridesDoNotAffectCountryOnboarding() throws Exception {
        final OnboardingSpec config = onboarding(Map.of(
                "change-channel", "not a channel",
                "regions", List.of(Map.of("name", "Old region")),
                "regions[0].zone", "not a zone",
                "regions.name", "Old name",
                "channel", "123"));
        assertEquals("123", config.channel());
        assertEquals(DefaultCountries.LIST.size(), config.countries().size());
        assertEquals("de", config.countries().getFirst().key());
    }

    @Test
    void defaultsOfferTenCountriesWithTheLockOff() throws Exception {
        final OnboardingSpec config = onboarding(Map.of());
        assertFalse(config.lock());
        assertEquals("", config.channel());
        assertEquals(10, config.countries().size());
        assertEquals(
                List.of("de", "at", "ch", "nl", "gb", "us-east", "us-central", "us-mountain", "us-west", "other"),
                config.countries().stream().map(OnboardingSpec.CountrySpec::key).toList());
        assertTrue(
                BotSettings.onboardingGroup(new Languages(List.of("en", "de"))).live());
    }

    @Test
    void countriesMayShareAZoneAndMayFollowTheNetworkZone() throws Exception {
        assertEquals(
                3,
                onboarding(Map.of(
                                "countries",
                                List.of(
                                        country("de", "Germany", "Europe/Berlin", "de"),
                                        country("at", "Austria", "Europe/Berlin", "de"),
                                        country("other", "Other", "", "en"))))
                        .countries()
                        .size());
    }

    @Test
    void countryKeysAreUniqueAndLanguagesMustBelongToTheNetwork() {
        assertThrows(
                SettingsException.class,
                () -> onboarding(Map.of(
                        "countries",
                        List.of(
                                country("de", "Germany", "Europe/Berlin", "de"),
                                country("de", "Austria", "Europe/Vienna", "de")))));
        assertThrows(
                SettingsException.class,
                () -> onboarding(Map.of("countries", List.of(country("fr", "France", "Europe/Paris", "fr")))));
        assertThrows(
                SettingsException.class,
                () -> onboarding(Map.of("countries", List.of(country("bad", "Bad", "Mars/Olympus", "en")))));
        assertThrows(SettingsException.class, () -> onboarding(Map.of("countries", List.of())));
        assertThrows(SettingsException.class, () -> onboarding(Map.of("channel", "<#5>")));
        assertThrows(SettingsException.class, () -> onboarding(Map.of("change-language-channel", "<#5>")));
        assertThrows(
                SettingsException.class, () -> onboarding(Map.of("channel", "123", "change-language-channel", "123")));
    }

    @Test
    void aLanguageEmojiIsAnEmojiOrAServerEmojiAndNeverAWord() {
        BotSettings.requireEmoji("emoji", Mark.flag("DE"));
        BotSettings.requireEmoji("emoji", Mark.GLOBE);
        BotSettings.requireEmoji("emoji", "<:nordtal:123456789012345678>");
        assertThrows(IllegalArgumentException.class, () -> BotSettings.requireEmoji("emoji", "hello"));
        assertThrows(IllegalArgumentException.class, () -> BotSettings.requireEmoji("emoji", ":de:"));
    }
}
