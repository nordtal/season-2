package eu.nordtal.season.settings.network;

import eu.nordtal.season.common.language.Languages;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.access.Prestige;
import eu.nordtal.season.database.payment.Tier;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.messages.Palette;
import eu.nordtal.season.messages.context.MessageEnvironment;
import eu.nordtal.season.messages.context.NetworkContext;
import eu.nordtal.season.messages.context.SeasonContext;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.spec.Specs;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** The groups every process shares.
 * The players, season, prestige and NPC dialogue groups apply while a process runs, the others at the next start.
 */
public final class NetworkSettings {

    public static final Group<PlayersSpec> PLAYERS = Group.of("players", PlayersSpec.class)
            .checkedBy(NetworkSettings::checkPlayers)
            .whileRunning()
            .networkWide();

    public static final Group<SeasonSpec> SEASON =
            Group.of("season", SeasonSpec.class).whileRunning().networkWide();

    public static final Group<LanguageAndTimeSpec> LANGUAGE_AND_TIME = Group.of(
                    "language-and-time", LanguageAndTimeSpec.class)
            .checkedBy(NetworkSettings::checkLanguageAndTime)
            .whileRunning()
            .networkWide();

    /**
     * When each crest is reached and the colour of a name. The card of every name shows the crest.
     */
    public static final Group<PrestigeSpec> PRESTIGE = Group.of("prestige", PrestigeSpec.class)
            .checkedBy(NetworkSettings::checkPrestige)
            .whileRunning()
            .networkWide();

    public static final Group<PricesSpec> PRICES = Group.of("prices", PricesSpec.class)
            .checkedBy(NetworkSettings::checkPrices)
            .whileRunning()
            .networkWide();

    /** How an NPC's dialogue types, zooms and ends. Every Paper server reads it. */
    public static final Group<NpcDialogueSpec> NPC_DIALOGUE = Group.of("npc-dialogue", NpcDialogueSpec.class)
            .checkedBy(NetworkSettings::checkNpcDialogue)
            .whileRunning()
            .networkWide();

    /** Feedback sounds shared across every Paper server. */
    public static final Group<SoundsSpec> SOUNDS =
            Group.of("sounds", SoundsSpec.class).whileRunning().networkWide();

    /** Backup schedule, retention and disk policy shared by Steward and steward-agent. */
    public static final Group<BackupSpec> BACKUP = Group.of("backup", BackupSpec.class)
            .checkedBy(NetworkSettings::checkBackup)
            .whileRunning()
            .networkWide();

    private static final java.util.regex.Pattern HH_MM = java.util.regex.Pattern.compile("^([01]\\d|2[0-3]):[0-5]\\d$");

    private static final java.util.regex.Pattern HEX_COLOUR = java.util.regex.Pattern.compile("^#[0-9a-fA-F]{6}$");

    /** The widest zoom: above it the view would widen instead of narrow. */
    public static final double MOST_ZOOM = 1.0;

    /** The narrowest zoom, which the speed the zoom rides on still holds above standing still. */
    public static final double LEAST_ZOOM = 0.55;

    /** The lowest and the highest pitch the client plays a sound at. */
    public static final double LEAST_PITCH = 0.5;

    public static final double MOST_PITCH = 2.0;

    private NetworkSettings() {}

    /**
     * Refuses a zoom outside {@link #LEAST_ZOOM} and {@link #MOST_ZOOM}, and a tick pitch the client does not play.
     * The rules cannot say either.
     *
     * @throws IllegalArgumentException naming the wrong value
     */
    public static void checkNpcDialogue(final NpcDialogueSpec spec) {
        if (!Double.isFinite(spec.zoom())) {
            throw new IllegalArgumentException(
                    "zoom must be from " + LEAST_ZOOM + " to " + MOST_ZOOM + ", was " + spec.zoom());
        }
        if (spec.zoom() > MOST_ZOOM) {
            throw new IllegalArgumentException(
                    "zoom must be at most " + MOST_ZOOM + " so the view narrows, was " + spec.zoom());
        }
        if (spec.zoom() < LEAST_ZOOM) {
            throw new IllegalArgumentException(
                    "zoom must be at least " + LEAST_ZOOM + " so the player can still move, was " + spec.zoom());
        }
        if (!Double.isFinite(spec.endDistance()) || spec.endDistance() <= 0) {
            throw new IllegalArgumentException("end-distance must be greater than zero, was " + spec.endDistance());
        }
        if (!Double.isFinite(spec.endAngle())) {
            throw new IllegalArgumentException("end-angle must be from 0 to 180 degrees, was " + spec.endAngle());
        }
        if (spec.endAngle() <= 0) {
            throw new IllegalArgumentException("end-angle must be greater than zero, was " + spec.endAngle());
        }
        if (spec.endAngle() > 180) {
            throw new IllegalArgumentException("end-angle must be at most 180 degrees, was " + spec.endAngle());
        }
        if (!(spec.tickPitch() >= LEAST_PITCH && spec.tickPitch() <= MOST_PITCH)) {
            throw new IllegalArgumentException("tick-pitch must be from " + LEAST_PITCH + " to " + MOST_PITCH
                    + ", the pitches the client plays, was " + spec.tickPitch());
        }
    }

    /** Returns the price list and the rule that turns arrived money into a grant. */
    public static Tiers tiers(final PricesSpec spec) {
        return Tiers.of(
                spec.tiers().stream()
                        .map(tier -> new Tier(tier.days(), tier.priceCents()))
                        .toList(),
                spec.donationCents());
    }

    public static Prestige prestige(final PrestigeSpec spec) {
        return new Prestige(prestigeHours(spec));
    }

    public static List<String> prestigeColours(final PrestigeSpec spec) {
        final PrestigeSpec.TierColoursSpec tiers = spec.colours();
        return List.of(
                tiers.tier01(),
                tiers.tier02(),
                tiers.tier03(),
                tiers.tier04(),
                tiers.tier05(),
                tiers.tier06(),
                tiers.tier07(),
                tiers.tier08(),
                tiers.tier09(),
                tiers.tier10(),
                tiers.tier11(),
                tiers.tier12(),
                tiers.tier13());
    }

    public static List<Integer> prestigeHours(final PrestigeSpec spec) {
        final PrestigeSpec.TierHoursSpec tiers = spec.hours();
        return List.of(
                tiers.tier01(),
                tiers.tier02(),
                tiers.tier03(),
                tiers.tier04(),
                tiers.tier05(),
                tiers.tier06(),
                tiers.tier07(),
                tiers.tier08(),
                tiers.tier09(),
                tiers.tier10(),
                tiers.tier11(),
                tiers.tier12(),
                tiers.tier13());
    }

    /** Refuses a price list the purchase flow cannot offer: more days cost more.
     * The spec declares the rest.
     *
     * @throws IllegalArgumentException naming the first wrong value
     */
    public static void checkPrices(final PricesSpec spec) {
        final List<PricesSpec.TierSpec> byDays = spec.tiers().stream()
                .sorted(Comparator.comparingInt(PricesSpec.TierSpec::days))
                .toList();
        for (int index = 1; index < byDays.size(); index++) {
            if (byDays.get(index).priceCents() <= byDays.get(index - 1).priceCents()) {
                throw new IllegalArgumentException("tiers must get more expensive as they get longer: "
                        + byDays.get(index).days() + " days costs "
                        + byDays.get(index).priceCents() + "c but "
                        + byDays.get(index - 1).days() + " days costs "
                        + byDays.get(index - 1).priceCents() + "c");
            }
        }
    }

    public static Languages languages(final LanguageAndTimeSpec spec) {
        final List<String> tags = new ArrayList<>(List.of(Locales.DEFAULT_TAG));
        spec.languages().stream()
                .filter(tag -> !tag.equals(Locales.DEFAULT_TAG))
                .forEach(tags::add);
        return new Languages(tags);
    }

    public static Languages defaultLanguages() {
        return languages(Specs.createDefault(LanguageAndTimeSpec.class));
    }

    /** Returns the allowlist of {@code players}, parsed again only after a reload changed it. */
    public static Supplier<CommandAllowlist> allowlist(final PlayersSpec players) {
        final AtomicReference<Map.Entry<List<String>, CommandAllowlist>> parsed = new AtomicReference<>();
        return () -> {
            final List<String> entries = players.commandAllowlist();
            final Map.Entry<List<String>, CommandAllowlist> held = parsed.get();
            if (held != null && held.getKey().equals(entries)) {
                return held.getValue();
            }
            final CommandAllowlist current = CommandAllowlist.parse(entries);
            parsed.set(Map.entry(List.copyOf(entries), current));
            return current;
        };
    }

    public static SeasonContext season(final SeasonSpec spec) {
        return new SeasonContext(spec.number(), spec.name());
    }

    public static NetworkContext network(final SeasonSpec spec) {
        return new NetworkContext(NetworkContext.NORDTAL.name(), spec.serverAddress(), spec.discordInvite());
    }

    /** Returns what every message of {@code service} can name and how it shows times and tones. */
    public static MessageEnvironment environment(
            final String service,
            final SeasonSpec season,
            final LanguageAndTimeSpec languageAndTime,
            final Palette palette) {
        return MessageEnvironment.of(service, season(season), network(season), zone(languageAndTime), palette);
    }

    public static ZoneId zone(final LanguageAndTimeSpec spec) {
        return ZoneId.of(spec.defaultTimeZone());
    }

    /**
     * Refuses an allowlist the network cannot run on. An empty allowlist is valid.
     *
     * @throws IllegalArgumentException naming the first wrong value
     */
    public static void checkPlayers(final PlayersSpec spec) {
        for (final String entry : spec.commandAllowlist()) {
            // A blank entry would be dropped silently.
            if (entry == null || entry.isBlank()) {
                throw new IllegalArgumentException("command-allowlist has a blank entry, which allows nothing");
            }
            // CommandAllowlist#parse strips a leading slash and namespace, so "/" becomes empty too.
            if (!CommandAllowlist.names(entry)) {
                throw new IllegalArgumentException("command-allowlist entry '" + entry
                        + "' is nothing once the slash and namespace are taken off; write a path like 'hg ready'");
            }
        }
    }

    /** Refuses a time of day that is neither blank nor strict 24-hour {@code HH:mm}. */
    public static void checkTimeOfDay(final String key, final String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        if (!HH_MM.matcher(value.strip()).matches()) {
            throw new IllegalArgumentException(key + " must be a 24-hour time (HH:mm) or empty, was '" + value + "'");
        }
    }

    /** Refuses a backup schedule whose time of day is not blank or {@code HH:mm}. */
    public static void checkBackup(final BackupSpec spec) {
        checkTimeOfDay("at", spec.at());
    }

    /** Refuses any prestige colour that is not a six-digit {@code #rrggbb} hex colour. */
    public static void checkPrestige(final PrestigeSpec spec) {
        checkHexColour("admin", spec.admin());
        final List<String> colours = prestigeColours(spec);
        for (int index = 0; index < colours.size(); index++) {
            final String key = String.format(Locale.ROOT, "colours.tier-%02d", index + 1);
            checkHexColour(key, colours.get(index));
        }
    }

    /** Refuses a colour that is not a six-digit {@code #rrggbb} hex value. */
    public static void checkHexColour(final String key, final String value) {
        if (value == null || !HEX_COLOUR.matcher(value).matches()) {
            throw new IllegalArgumentException(key + " must be a #rrggbb hex colour, was '" + value + "'");
        }
    }

    public static void checkLanguageAndTime(final LanguageAndTimeSpec spec) {
        final Set<String> seen = new HashSet<>();
        for (final String tag : spec.languages()) {
            if (tag == null || tag.isBlank() || !tag.equals(tag.strip().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("languages holds '" + tag + "', which is not a lower case tag");
            }
            seen.add(tag);
        }
        if (!seen.contains(Locales.DEFAULT_TAG)) {
            throw new IllegalArgumentException("languages must include " + Locales.DEFAULT_TAG);
        }
        try {
            ZoneId.of(spec.defaultTimeZone());
        } catch (final DateTimeException unknown) {
            throw new IllegalArgumentException(
                    "default-time-zone '" + spec.defaultTimeZone()
                            + "' is not a zone; write an IANA name such as Europe/Berlin",
                    unknown);
        }
    }
}
