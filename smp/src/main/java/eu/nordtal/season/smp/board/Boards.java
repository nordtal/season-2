package eu.nordtal.season.smp.board;

import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.context.MilestoneContext;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.messages.value.Example;
import eu.nordtal.season.packrendering.board.BoardSheet;
import eu.nordtal.season.papercommon.player.Identities;
import eu.nordtal.season.smp.aura.AuraRow;
import eu.nordtal.season.smp.config.BoardSpec;
import eu.nordtal.season.smp.config.BoardsSpec;
import eu.nordtal.season.smp.milestone.MilestoneNames;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.ObjectiveRow;
import eu.nordtal.season.smp.state.SeasonState;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Stands the two boards at spawn and the first three of the aura board beside it.
 * Readers share the board models, figures and one localized text set per language.
 */
public final class Boards {

    public static final Duration REFRESH = Duration.ofSeconds(5);

    /** The line width that prevents wrapping. It encodes as an ordinary varint, unlike {@code Integer.MAX_VALUE}. */
    private static final int NO_WRAPPING = 10_000;

    /** The accounts the figures need: three to show and four whose skins a client fetches ahead. */
    private static final int FIGURE_RANKS = 7;

    /** The reach of a board and its figures to either side, whose chunks stay loaded with it. */
    private static final double[] REACH = {-7, 0, 7};

    /** The lights and the figures stand up to this far before and behind the board. */
    private static final double[] DEPTH = {-1.5, 0, 1.5};

    /** The texts one locale pool shows on a board, and the cells they display. */
    record Written(List<BoardSheet.Cell> cells, List<TextDisplay> displays) {}

    record Milestone(MilestoneContext milestone) {}

    /** A {@code done} row reads as finished. */
    record Row(@Example("40") long amount, @Example("64") long target, boolean done) {}

    static final DocumentSpec<DocumentSpec.None> OBJECTIVE_TITLE =
            board("board-objective-title").titled("Objective board title");
    static final DocumentSpec<DocumentSpec.None> OBJECTIVE_FINISHED =
            board("board-objective-finished").titled("Objective board, every milestone finished");
    static final DocumentSpec<Milestone> OBJECTIVE_MILESTONE =
            board("board-objective-milestone", Milestone.class).titled("Objective board milestone");
    static final DocumentSpec<Row> OBJECTIVE_ROW =
            board("board-objective-row", Row.class).titled("Objective board, progress of a row");
    static final DocumentSpec<DocumentSpec.None> AURA_TITLE =
            board("board-aura-title").titled("Aura board title");
    static final DocumentSpec<DocumentSpec.None> AURA_EMPTY =
            board("board-aura-empty").titled("Aura board, nobody yet");

    private static DocumentSpec<DocumentSpec.None> board(final String name) {
        return DocumentSpec.game("smp", name, "Boards", DocumentSpec.Shape.HOLOGRAM);
    }

    private static <V extends Record> DocumentSpec<V> board(final String name, final Class<V> values) {
        return DocumentSpec.game("smp", name, "Boards", DocumentSpec.Shape.HOLOGRAM, values);
    }

    private final Plugin plugin;
    private final BoardsSpec config;
    private final SeasonState season;
    private final Supplier<MilestoneTrack> track;
    private final MessageRenderer renderer;
    private final Identities identities;
    private final TopThree figures;

    private final Map<BoardKind, BoardScenery> scenery = new EnumMap<>(BoardKind.class);
    private final Map<BoardKind, Map<Locale, Written>> texts = new EnumMap<>(BoardKind.class);
    private final Set<Chunk> tickets = new HashSet<>();

    private volatile List<AuraRow> leaderboard = List.of();
    private final Map<UUID, String> namesByUuid = new HashMap<>();

    public Boards(
            final Plugin plugin,
            final BoardsSpec config,
            final SeasonState season,
            final Supplier<MilestoneTrack> track,
            final MessageRenderer renderer,
            final Identities identities) {
        this.plugin = plugin;
        this.config = config;
        this.season = season;
        this.track = track;
        this.renderer = renderer;
        this.identities = identities;
        this.figures = new TopThree(new RigSkins(plugin));
    }

    public void stop() {
        figures.stop();
        scenery.values().forEach(BoardScenery::remove);
        scenery.clear();
        texts.values().forEach(byLocale -> byLocale.values().forEach(written -> remove(written.displays())));
        texts.clear();
        tickets.forEach(chunk -> chunk.removePluginChunkTicket(plugin));
        tickets.clear();
    }

    public void setLeaderboard(final List<AuraRow> rows) {
        this.leaderboard = List.copyOf(rows);
    }

    /** Moves the figures' breath on. Main thread only, once per server tick. */
    public void tick() {
        figures.tick();
    }

    /** Draws both boards for each player in their world. Main thread only. */
    public void renderAll() {
        final Map<BoardKind, BoardPlace> places = new EnumMap<>(BoardKind.class);
        for (final BoardSpec spec : config.boards()) {
            final Optional<BoardKind> kind = BoardKind.parse(spec.kind());
            final World world = Bukkit.getWorld(spec.world());
            if (kind.isPresent() && world != null) {
                places.putIfAbsent(kind.get(), BoardPlace.of(world, spec));
            }
        }
        // A board that moved or lost a part takes everything with it, before any board is drawn.
        if (scenery.entrySet().stream()
                .anyMatch(entry ->
                        !entry.getValue().intact() || !entry.getValue().place().equals(places.get(entry.getKey())))) {
            stop();
        }
        places.forEach((kind, place) -> {
            stand(kind, place);
            renderBoard(kind, place);
        });
    }

    private void renderBoard(final BoardKind kind, final BoardPlace place) {
        final List<Player> players = place.world().getPlayers();
        if (players.isEmpty()) {
            return;
        }
        final Map<Locale, List<Player>> viewersByLocale = new HashMap<>();
        for (final Player player : players) {
            final Locale locale = boardLocale(identities.languageOf(player.getUniqueId()));
            viewersByLocale.computeIfAbsent(locale, key -> new ArrayList<>()).add(player);
        }
        final Map<Locale, Written> byLocale = texts.computeIfAbsent(kind, key -> new HashMap<>());
        for (final Locale locale : viewersByLocale.keySet()) {
            final BoardSheet.Sheet sheet = sheet(kind, locale);
            final List<BoardSheet.Cell> cells = new ArrayList<>(sheet.texts());
            // The bars follow the geometry of the reader's localized rows.
            cells.addAll(sheet.bars());
            byLocale.put(locale, writeLocale(byLocale.get(locale), place, cells));
        }
        syncVisibility(plugin, byLocale, viewersByLocale);
    }

    private void stand(final BoardKind kind, final BoardPlace place) {
        if (!scenery.containsKey(kind)) {
            for (final double reach : REACH) {
                for (final double depth : DEPTH) {
                    final Chunk chunk = place.at(reach, 0, depth).getChunk();
                    if (tickets.add(chunk)) {
                        chunk.addPluginChunkTicket(plugin);
                    }
                }
            }
            scenery.put(kind, new BoardScenery(place));
        }
        if (kind == BoardKind.AURA) {
            final List<AuraRow> rows = leaderboard;
            figures.show(
                    place,
                    rows.stream().limit(FIGURE_RANKS).map(AuraRow::mcUuid).toList());
        }
    }

    private static Written writeLocale(
            final @Nullable Written shown, final BoardPlace place, final List<BoardSheet.Cell> cells) {
        if (shown == null
                || shown.displays().size() != cells.size()
                || !shown.displays().stream().allMatch(Entity::isValid)) {
            if (shown != null) {
                remove(shown.displays());
            }
            final List<TextDisplay> displays = new ArrayList<>(cells.size());
            for (final BoardSheet.Cell cell : cells) {
                displays.add(spawn(place, cell));
            }
            return new Written(cells, displays);
        }
        for (int index = 0; index < cells.size(); index++) {
            final BoardSheet.Cell cell = cells.get(index);
            if (!cell.equals(shown.cells().get(index))) {
                final TextDisplay display = shown.displays().get(index);
                display.teleport(place.at(cell.x(), cell.y(), cell.z()));
                frame(display, cell);
            }
        }
        return new Written(cells, shown.displays());
    }

    /** Shows each player only the pooled displays matching their locale and hides other locales. */
    static void syncVisibility(
            final Plugin plugin, final Map<Locale, Written> byLocale, final Map<Locale, List<Player>> viewersByLocale) {
        for (final Map.Entry<Locale, List<Player>> entry : viewersByLocale.entrySet()) {
            final Locale wanted = entry.getKey();
            for (final Player player : entry.getValue()) {
                for (final Map.Entry<Locale, Written> pool : byLocale.entrySet()) {
                    final boolean shouldSee = pool.getKey().equals(wanted);
                    for (final TextDisplay display : pool.getValue().displays()) {
                        if (shouldSee) {
                            if (!player.canSee(display)) {
                                player.showEntity(plugin, display);
                            }
                        } else if (player.canSee(display)) {
                            player.hideEntity(plugin, display);
                        }
                    }
                }
            }
        }
    }

    /** Normalizes a player's language to one of the two pooled board locales. */
    static Locale boardLocale(final Locale locale) {
        return "de".equals(locale.getLanguage()) ? Locale.GERMAN : Locale.ENGLISH;
    }

    private static TextDisplay spawn(final BoardPlace place, final BoardSheet.Cell cell) {
        final Location at = place.at(cell.x(), cell.y(), cell.z());
        return place.world().spawn(at, TextDisplay.class, entity -> configureTextDisplay(entity, cell));
    }

    /** Configures a spawned board text display before framing its cell. */
    static void configureTextDisplay(final TextDisplay entity, final BoardSheet.Cell cell) {
        entity.setVisibleByDefault(false);
        entity.setBillboard(Display.Billboard.FIXED);
        entity.setSeeThrough(false);
        entity.setPersistent(false);
        entity.setViewRange(1.0f);
        entity.setShadowed(false);
        entity.setDefaultBackground(false);
        entity.setBrightness(BoardScenery.SHEET_BRIGHTNESS);
        // A wrapped line would leave its column.
        entity.setLineWidth(NO_WRAPPING);
        frame(entity, cell);
    }

    /** Gives a text everything of its cell but its place. */
    private static void frame(final TextDisplay entity, final BoardSheet.Cell cell) {
        entity.setBackgroundColor(Color.fromARGB(cell.background()));
        entity.setAlignment(
                switch (cell.align()) {
                    case LEFT -> TextDisplay.TextAlignment.LEFT;
                    case CENTER -> TextDisplay.TextAlignment.CENTER;
                    case RIGHT -> TextDisplay.TextAlignment.RIGHT;
                });
        entity.setTransformation(new Transformation(
                new Vector3f(), new Quaternionf(), new Vector3f(cell.scaleX(), cell.scaleY(), 1f), new Quaternionf()));
        entity.text(cell.text());
    }

    private static void remove(final List<TextDisplay> displays) {
        displays.forEach(Entity::remove);
    }

    private BoardSheet.Sheet sheet(final BoardKind kind, final Locale locale) {
        return switch (kind) {
            case OBJECTIVE -> objectiveSheet(locale);
            case AURA -> auraSheet(locale);
        };
    }

    private BoardSheet.Sheet objectiveSheet(final Locale locale) {
        final String title = plain(renderer.format(locale, Sent.of(OBJECTIVE_TITLE)));
        // A single read keeps the name and the rows of one milestone together.
        final SeasonState.Active active = season.active();
        if (active.unread()) {
            return BoardSheet.objectives(title, null, null, List.of());
        }
        final String key = active.key();
        if (key == null) {
            final String finished = plain(renderer.format(locale, Sent.of(OBJECTIVE_FINISHED)));
            return BoardSheet.objectives(title, null, finished, List.of());
        }
        final MilestoneTrack current = track.get();
        final String milestone = plain(renderer.format(
                locale,
                OBJECTIVE_MILESTONE.with(
                        new Milestone(new MilestoneContext(MilestoneNames.of(renderer, locale, current, key))))));
        final List<BoardSheet.ObjectiveLine> lines = new ArrayList<>();
        for (final ObjectiveRow objective : active.objectives()) {
            final String label = plain(renderer.format(
                    locale,
                    OBJECTIVE_ROW.with(new Row(objective.amount(), objective.target(), objective.completed()))));
            lines.add(new BoardSheet.ObjectiveLine(
                    MilestoneNames.objective(renderer, locale, current, key, objective.key()),
                    label,
                    objective.ratio(),
                    objective.completed()));
        }
        return BoardSheet.objectives(title, milestone, null, lines);
    }

    private BoardSheet.Sheet auraSheet(final Locale locale) {
        final List<BoardSheet.AuraLine> lines = new ArrayList<>();
        for (final AuraRow row : leaderboard) {
            final @Nullable Player online = Bukkit.getPlayer(row.mcUuid());
            lines.add(new BoardSheet.AuraLine(
                    row.mcUuid(), resolveName(row, online == null ? null : online.getName()), row.aura()));
        }
        return BoardSheet.aura(
                plain(renderer.format(locale, Sent.of(AURA_TITLE))),
                plain(renderer.format(locale, Sent.of(AURA_EMPTY))),
                lines,
                locale);
    }

    // The sheet is printed in its own inks, so a rendered line gives its words and no colour.
    private static String plain(final Component line) {
        return PlainTextComponentSerializer.plainText().serialize(line);
    }

    /** Resolves a leaderboard name without blocking offline lookups and without caching UUID fallbacks. */
    String resolveName(final AuraRow row, final @Nullable String onlineName) {
        return resolveName(namesByUuid, row, onlineName);
    }

    static String resolveName(final Map<UUID, String> cache, final AuraRow row, final @Nullable String onlineName) {
        final UUID uuid = row.mcUuid();
        if (onlineName != null && !onlineName.isBlank()) {
            cache.put(uuid, onlineName);
            return onlineName;
        }
        final @Nullable String dbName = row.name();
        if (dbName != null && !dbName.isBlank()) {
            cache.put(uuid, dbName);
            return dbName;
        }
        final @Nullable String cached = cache.get(uuid);
        if (cached != null) {
            return cached;
        }
        return uuid.toString().substring(0, 8);
    }
}
