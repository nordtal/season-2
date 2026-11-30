package eu.nordtal.season.smp.rail;

import eu.nordtal.season.messagerendering.GameDocument;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Slot;
import eu.nordtal.season.messages.value.Example;
import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.menu.MenuFont;
import eu.nordtal.season.packrendering.ui.BodyColumn;
import eu.nordtal.season.packrendering.ui.BodyLine;
import eu.nordtal.season.packrendering.ui.Colours;
import eu.nordtal.season.packrendering.ui.DialogCanvas;
import eu.nordtal.season.packrendering.ui.DialogPanel;
import eu.nordtal.season.packrendering.ui.DialogTitle;
import eu.nordtal.season.packrendering.ui.FocusRing;
import eu.nordtal.season.packrendering.ui.Letters;
import eu.nordtal.season.packrendering.ui.Look;
import eu.nordtal.season.packrendering.ui.Symbol;
import eu.nordtal.season.packrendering.ui.Tooltip;
import eu.nordtal.season.papercommon.dialog.Dialogs;
import eu.nordtal.season.papercommon.dialog.Paging;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

/** The ride dialog for a rider in a minecart: a terrain map, route itinerary and toggleable station list. */
final class RideDialog {

    record Stop(
            @Example("Harbour") String name,
            @Example("8925") long distance) {}

    /**
     * Interactive view state preserved across pan, zoom, selection and list-toggle redraws.
     * {@code zoomedFrom} is the view before the last zoom, so zooming back returns to it exactly.
     */
    record State(
            boolean listMode,
            int page,
            @Nullable UUID selected,
            RideMapView.@Nullable Viewport viewport,
            RideMapView.@Nullable Viewport zoomedFrom) {

        static State initial() {
            return new State(false, 0, null, null, null);
        }

        State withListMode(final boolean nextList, final int nextPage) {
            return new State(nextList, nextPage, selected, viewport, zoomedFrom);
        }

        State withSelection(final UUID nextSelected, final RideMapView.@Nullable Viewport nextViewport) {
            return new State(false, page, nextSelected, nextViewport, null);
        }

        State withViewport(final RideMapView.Viewport nextViewport) {
            return new State(false, page, selected, nextViewport, null);
        }

        /** Zooms {@code view} to {@code scale}, back to the view before the last zoom when nothing moved since. */
        State zoomedTo(final RideMapView.Viewport view, final int scale) {
            final RideMapView.@Nullable Viewport back = zoomedFrom;
            final RideMapView.Viewport next =
                    back != null && back.scale() == scale && view.equals(viewport) ? back : view.zoomed(scale);
            return new State(false, page, selected, next, view);
        }
    }

    /** Complete snapshot of the network and rider position used to render one ride dialog frame. */
    record Context(
            RailGraph graph,
            RailPos origin,
            Collection<StationRow> stations,
            Set<UUID> hidden,
            List<RideList.Stop> stops,
            String spawnName) {}

    static final DocumentSpec<DocumentSpec.None> DOCUMENT = DocumentSpec.menu(
                    "smp",
                    "ride",
                    "Menus",
                    DocumentSpec.None.class,
                    1,
                    Slot.label("distance", Stop.class),
                    Slot.label("add"),
                    Slot.label("remove"),
                    Slot.label("favourite"),
                    Slot.label("none"),
                    Slot.label("pager", Paging.Page.class),
                    Slot.label("ride"),
                    Slot.label("origin-track"),
                    Slot.label("pan-left"),
                    Slot.label("pan-right"),
                    Slot.label("pan-up"),
                    Slot.label("pan-down"),
                    Slot.label("zoom-in"),
                    Slot.label("zoom-out"),
                    Slot.label("list"),
                    Slot.label("map"),
                    Slot.label("select-hint"),
                    Slot.label("recenter"),
                    Slot.label("close"))
            .titled("Ride");

    /** What the rider's clicks do: ride to the selected stop, star it, select a stop, update state or close. */
    interface Answers {

        void ride(Player player, UUID station, State state);

        void star(Player player, UUID station, State state);

        void select(Player player, UUID station, State state);

        void update(Player player, State state);

        void close(Player player);
    }

    static final int EACH = 9;

    /** Width of the ride dialog's content inside {@link DialogPanel#RIDE_243}. */
    static final int WIDTH = DialogPanel.RIDE_243.contentWidth();

    /** A list row spans the content width minus the star button and its gap. */
    static final int ROW = WIDTH - BodyLine.SIDE_GAP - BodyLine.PLATE;

    /** Map frame geometry in content coordinates on {@link DialogPanel#RIDE_243}. */
    static final int MAP_X = 0;

    static final int MAP_Y = 0;
    static final int MAP_LEFT_W = DialogPanel.TILE;
    static final int MAP_RIGHT_W = 34;
    static final int MAP_OUTER_W = MAP_LEFT_W + MAP_RIGHT_W;
    static final int MAP_OUTER_H = 194;
    static final int MAP_INNER_X = 1;
    static final int MAP_INNER_Y = 1;

    /** The bottom row of pan, recenter, zoom and list or map buttons, the same in both views. */
    static final int CONTROLS_Y = MAP_Y + MAP_OUTER_H + 7;

    /** The itinerary column right of the map, 7 px clear of its frame, and the star and ride plates under it. */
    static final int ITIN_X = MAP_OUTER_W + 7;

    static final int ITIN_LINE_X = ITIN_X + 4;
    static final int ITIN_STOP_X = ITIN_X + 2;
    static final int ITIN_PIN_X = ITIN_X + 2;
    static final int ITIN_TEXT_X = ITIN_X + 16;
    static final int ITIN_TEXT_W = WIDTH - ITIN_TEXT_X;
    static final int ACTION_Y = MAP_Y + MAP_OUTER_H - BodyLine.PLATE;
    static final int RIDE_X = ITIN_X + BodyLine.PLATE + BodyLine.SIDE_GAP;
    static final int RIDE_PLATE_W = WIDTH - RIDE_X;
    static final int TOGGLE_W = WIDTH - ITIN_X;

    /** The zoom plates end flush with the map frame's right edge; Recentre aligns beside them. */
    static final int ZOOM_OUT_X = MAP_OUTER_W - BodyLine.PLATE;

    static final int ZOOM_IN_X = ZOOM_OUT_X - BodyLine.PLATE - BodyLine.SIDE_GAP;
    static final int RECENTER_MIN_X = 4 * (BodyLine.PLATE + BodyLine.SIDE_GAP) + 7;
    static final int RECENTER_RIGHT = ZOOM_IN_X - 7;

    private static final int ORIGIN_Y = 0;
    private static final int LINE_TOP_Y = 9;
    static final int LINE_BOTTOM_Y = 158;
    static final int DEST_DIST_Y = 151;
    static final int DEST_NAME_Y = 160;

    /** The itinerary entries centre on this row between the origin and the destination's distance. */
    private static final int ENTRIES_CENTRE = 80;

    private static final int ENTRY_STEP = 11;
    private static final int ENTRY_STEP_FULL = 10;
    private static final int MAX_ENTRIES = 10;
    private static final int ENTRY_HEIGHT = 5;

    private static final int LIST_Y = 1;
    private static final int TEXT_TOP = 50;
    private static final int EMPTY_TEXT = BodyColumn.BODY_TOP + 5;

    private sealed interface ItinEntry permits SwitchEntry, StopEntry, MoreEntry {}

    private record SwitchEntry(int count) implements ItinEntry {}

    private record StopEntry(String name) implements ItinEntry {}

    private record MoreEntry(int omitted) implements ItinEntry {}

    private RideDialog() {}

    /** Builds the ride dialog (empty state, map view or station list) for {@code context} and {@code state}. */
    static Dialog of(
            final GameDocument document,
            final Context context,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        if (context.stops().isEmpty()) {
            return emptyDialog(document, send, answers);
        }
        if (state.listMode()) {
            return listDialog(document, context, state, send, answers);
        }
        return mapDialog(document, context, state, send, answers);
    }

    private static Dialog emptyDialog(final GameDocument document, final Dialogs.Send send, final Answers answers) {
        final DialogTitle title = DialogTitle.of(DialogPanel.RIDE_LIST_33, TEXT_TOP)
                .header(Symbol.RAIL, Dialogs.plain(document.title()), List.of());
        title.centred(EMPTY_TEXT, document.label("none"), Colours.SOFT);
        return Dialog.create(builder -> builder.empty()
                .base(Dialogs.base(title.build()).body(List.of()).build())
                .type(closeFooter(document, send, answers)));
    }

    private static Dialog mapDialog(
            final GameDocument document,
            final Context context,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        final DialogCanvas canvas = buildMapCanvas(document, context, state, send, answers);
        final DialogTitle title = DialogTitle.of(DialogPanel.RIDE_243, canvas.panelTop())
                .header(Symbol.RAIL, Dialogs.plain(document.title()), List.of());
        return Dialog.create(builder -> builder.empty()
                .base(Dialogs.base(title.build())
                        .body(List.of(Dialogs.line(canvas, FocusRing.Ground.BEVEL_FOOT, title)))
                        .build())
                .type(closeFooter(document, send, answers)));
    }

    private static DialogType closeFooter(final GameDocument document, final Dialogs.Send send, final Answers answers) {
        final var close = send.action((player, response) -> answers.close(player));
        return Dialogs.bodyOnly(BodyLine.normalButton(document.label("close")), BodyLine.NATIVE_BUTTON, close);
    }

    /** Builds the ride map canvas on {@link DialogPanel#RIDE_243} for {@code context} and {@code state}. */
    static DialogCanvas buildMapCanvas(
            final GameDocument document,
            final Context context,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        final RideList.Stop selected = resolveSelection(context.stops(), state.selected());
        final Map<UUID, StationRow> byId = new HashMap<>();
        context.stations().forEach(row -> byId.put(row.id(), row));
        final @Nullable StationRow selectedRow = byId.get(selected.station());
        final boolean selectedHidden = context.hidden().contains(selected.station());
        final RideMapView.Viewport viewport = state.viewport() != null
                ? state.viewport()
                : RideMapView.initial(context.origin(), selectedRow == null ? null : selectedRow.pos(), selectedHidden);
        final State resolved = new State(false, state.page(), selected.station(), viewport, state.zoomedFrom());
        final Optional<RideItinerary.Plan> plan = RideItinerary.of(
                context.graph(),
                context.origin(),
                context.stations(),
                context.hidden(),
                selected.station(),
                context.spawnName(),
                document.label("origin-track"));

        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.RIDE_243);
        drawTerrainAndFrame(canvas, viewport);
        final List<RideMapView.Run> runs = RideMapView.rasterize(
                context.graph(), plan.map(RideItinerary.Plan::routeRails).orElse(List.of()), viewport);
        drawRails(canvas, runs);
        drawMapMarkers(canvas, document, context, selected, resolved, viewport, runs, send, answers);
        drawMapControls(canvas, document, context, resolved, viewport, send, answers);
        drawItinerary(canvas, document, selected, plan.orElse(null), resolved, send, answers);
        return canvas;
    }

    private static RideList.Stop resolveSelection(final List<RideList.Stop> stops, final @Nullable UUID wanted) {
        if (wanted != null) {
            for (final RideList.Stop stop : stops) {
                if (stop.station().equals(wanted)) {
                    return stop;
                }
            }
        }
        return stops.getFirst();
    }

    private static void drawTerrainAndFrame(final DialogCanvas canvas, final RideMapView.Viewport view) {
        canvas.place(
                MAP_X,
                MAP_Y,
                true,
                line -> line.art(Glyphs.UI_MAP_BG_LEFT, MAP_LEFT_W).art(Glyphs.UI_MAP_BG_RIGHT, MAP_RIGHT_W));
        final String font = view.mapFont();
        final int offsetX = view.offsetX();
        for (int row = 0; row < RideMapView.TILE_ROWS; row++) {
            final int ty = view.tileY() + row;
            if (ty >= view.rows()) {
                continue;
            }
            for (int col = 0; col < RideMapView.TILE_COLUMNS; col++) {
                final int tx = view.tileX() + col;
                if (tx >= view.columns()) {
                    continue;
                }
                final String glyph = view.tileGlyph(tx, ty, row);
                final int x = MAP_INNER_X + offsetX + col * RideMapView.TILE_PX;
                canvas.place(x, MAP_INNER_Y, true, line -> line.externalTile(font, glyph, RideMapView.TILE_PX));
            }
        }
        canvas.place(
                MAP_X,
                MAP_Y,
                true,
                line -> line.art(Glyphs.UI_MAP_BORDER_LEFT, MAP_LEFT_W).art(Glyphs.UI_MAP_BORDER_RIGHT, MAP_RIGHT_W));
    }

    private static void drawRails(final DialogCanvas canvas, final List<RideMapView.Run> runs) {
        final Map<Integer, List<RideMapView.Run>> byRow = new TreeMap<>();
        for (final RideMapView.Run run : runs) {
            byRow.computeIfAbsent(run.y(), ignored -> new ArrayList<>()).add(run);
        }
        for (final Map.Entry<Integer, List<RideMapView.Run>> entry : byRow.entrySet()) {
            final List<RideMapView.Run> rowRuns = entry.getValue();
            canvas.place(MAP_INNER_X, MAP_INNER_Y + entry.getKey(), true, line -> {
                for (final RideMapView.Run run : rowRuns) {
                    line.at(run.x()).mapRuns(run.width(), layerColour(run.layer()));
                }
            });
        }
    }

    private static TextColor layerColour(final RideMapView.Layer layer) {
        return switch (layer) {
            case RAIL_EDGE -> Colours.MAP_RAIL_EDGE;
            case RAIL -> Colours.MAP_RAIL;
            case ROUTE_EDGE -> Colours.MAP_ROUTE_EDGE;
            case ROUTE -> Colours.ACCENT;
        };
    }

    /** A station drawn on the map: where, whether a click selects it, and the name its label shows. */
    private record Placed(
            StationRow row,
            int px,
            int py,
            RideList.@Nullable Stop stop,
            @Nullable String name) {}

    private static void drawMapMarkers(
            final DialogCanvas canvas,
            final GameDocument document,
            final Context context,
            final RideList.Stop selected,
            final State state,
            final RideMapView.Viewport view,
            final List<RideMapView.Run> runs,
            final Dialogs.Send send,
            final Answers answers) {
        final List<Placed> ordered = visibleStations(context, selected, view);
        final boolean atStation =
                ordered.stream().anyMatch(station -> station.row().pos().equals(context.origin()));
        final List<RideMapView.Marker> markers = new ArrayList<>();
        for (final Placed station : ordered) {
            final boolean isDestination = station.row().id().equals(selected.station());
            final int size = RideMapView.markerSize(view.scale(), isDestination);
            markers.add(new RideMapView.Marker(
                    station.px(), station.py(), station.name() == null ? "" : station.name(), size));
        }
        final int[] badge = RideMapView.badgeBox(context.origin(), atStation, view, markers);
        final int[] originMark = badge == null ? RideMapView.originMarkBox(context.origin(), view) : null;
        final int[] riderBox = badge == null ? originMark : badge;
        final boolean destinationShown =
                !ordered.isEmpty() && ordered.getFirst().row().id().equals(selected.station());
        final List<RideMapView.LabelBox> boxes =
                RideMapView.labels(markers, destinationShown, riderBox == null ? List.of() : List.of(riderBox), runs);

        final String selectHint = document.label("select-hint");
        Placed destinationStation = null;
        for (final Placed station : ordered) {
            if (station.row().id().equals(selected.station())) {
                destinationStation = station;
                continue;
            }
            drawStationMarker(canvas, document, station, false, view.scale(), selectHint, state, send, answers);
        }
        // Later marks cover earlier ones: stations, the rider's own mark, the selected destination, the cart badge.
        if (originMark != null) {
            canvas.place(
                    MAP_INNER_X + originMark[0],
                    MAP_INNER_Y + originMark[1],
                    true,
                    line -> line.mapArt(Glyphs.UI_MAP_ORIGIN_MARK, originMark[2]));
        }
        if (destinationStation != null) {
            drawStationMarker(
                    canvas, document, destinationStation, true, view.scale(), selectHint, state, send, answers);
        }
        if (badge != null) {
            canvas.place(
                    MAP_INNER_X + badge[0],
                    MAP_INNER_Y + badge[1],
                    true,
                    line -> line.mapArt(Glyphs.UI_MAP_CART_BADGE, badge[2]));
        }
        for (final RideMapView.LabelBox box : boxes) {
            drawLabel(canvas, box, box.destination());
        }
    }

    private static void drawStationMarker(
            final DialogCanvas canvas,
            final GameDocument document,
            final Placed station,
            final boolean isDestination,
            final int scale,
            final String selectHint,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        final int size = RideMapView.markerSize(scale, isDestination);
        final int dx = RideMapView.markerX(station.px(), size);
        final int dy = RideMapView.markerY(station.py(), size);
        final RideList.@Nullable Stop stop = station.stop();
        final BodyLine.Press press;
        if (stop == null) {
            press = BodyLine.Press.NONE;
        } else {
            final String dist = distance(document, stop.name(), stop.distance());
            press = new BodyLine.Press(
                    isDestination ? null : send.click(player -> answers.select(player, stop.station(), state)),
                    Tooltip.hover(stop.name(), dist, isDestination ? null : selectHint));
        }
        final String glyph = isDestination
                ? Glyphs.UI_MAP_DISC_ACCENT
                : (size == RideMapView.MARKER_SMALL ? Glyphs.UI_MAP_DISC_SMALL : Glyphs.UI_MAP_DISC);
        canvas.place(
                MAP_INNER_X + dx, MAP_INNER_Y + dy, true, line -> line.button(press, part -> part.mapArt(glyph, size)));
    }

    /** Returns the stations not hidden inside {@code view}, the selected one first. */
    private static List<Placed> visibleStations(
            final Context context, final RideList.Stop selected, final RideMapView.Viewport view) {
        final Map<UUID, RideList.Stop> stops = new HashMap<>();
        context.stops().forEach(stop -> stops.put(stop.station(), stop));
        final List<Placed> ordered = new ArrayList<>();
        for (final StationRow row : context.stations()) {
            final int px = view.pixelX(row.x());
            final int py = view.pixelY(row.z());
            if (context.hidden().contains(row.id()) || !view.visible(px, py)) {
                continue;
            }
            final Placed station =
                    new Placed(row, px, py, stops.get(row.id()), RideItinerary.displayName(row, context.spawnName()));
            if (row.id().equals(selected.station())) {
                ordered.addFirst(station);
            } else {
                ordered.add(station);
            }
        }
        return ordered;
    }

    private static void drawLabel(final DialogCanvas canvas, final RideMapView.LabelBox box, final boolean accent) {
        final int x = MAP_INNER_X + box.x();
        final int y = MAP_INNER_Y + box.y();
        for (int row = 0; row < RideMapView.LabelBox.HEIGHT; row++) {
            canvas.place(x, y + row, true, line -> {
                if (accent) {
                    line.mapRuns(box.width(), Colours.ACCENT);
                } else {
                    line.mapShade(box.width());
                }
            });
        }
        canvas.text(x + 1, y + 1, box.text(), Colours.ON_ACCENT);
    }

    private static String distance(final GameDocument document, final String name, final long metres) {
        return document.label("distance", new Stop(name, metres));
    }

    private static void drawMapControls(
            final DialogCanvas canvas,
            final GameDocument document,
            final Context context,
            final State state,
            final RideMapView.Viewport view,
            final Dialogs.Send send,
            final Answers answers) {
        drawPanButtons(canvas, document, state, view, send, answers);
        drawRecenterButton(canvas, document, context.origin(), state, view, send, answers);
        controlPlate(
                canvas,
                ZOOM_IN_X,
                Symbol.PLUS,
                view.canZoomIn(),
                document.label("zoom-in"),
                send,
                player -> answers.update(player, state.zoomedTo(view, view.zoomInScale())));
        controlPlate(
                canvas,
                ZOOM_OUT_X,
                Symbol.MINUS,
                view.canZoomOut(),
                document.label("zoom-out"),
                send,
                player -> answers.update(player, state.zoomedTo(view, view.zoomOutScale())));

        final BodyLine.Press listPress = new BodyLine.Press(
                send.click(player -> answers.update(player, state.withListMode(true, state.page()))),
                Tooltip.hover(document.label("list"), null, null));
        canvas.plate(
                ITIN_X,
                CONTROLS_Y,
                TOGGLE_W,
                Symbol.LIST,
                Integer.toString(context.stops().size()),
                Look.NORMAL,
                listPress);
    }

    private static void drawPanButtons(
            final DialogCanvas canvas,
            final GameDocument document,
            final State state,
            final RideMapView.Viewport view,
            final Dialogs.Send send,
            final Answers answers) {
        final int step = BodyLine.PLATE + BodyLine.SIDE_GAP;
        controlPlate(
                canvas,
                0,
                Symbol.LEFT,
                view.canPanLeft(),
                document.label("pan-left"),
                send,
                player -> answers.update(player, state.withViewport(view.pan(-1, 0))));
        controlPlate(
                canvas,
                step,
                Symbol.UP,
                view.canPanUp(),
                document.label("pan-up"),
                send,
                player -> answers.update(player, state.withViewport(view.pan(0, -1))));
        controlPlate(
                canvas,
                2 * step,
                Symbol.DOWN,
                view.canPanDown(),
                document.label("pan-down"),
                send,
                player -> answers.update(player, state.withViewport(view.pan(0, 1))));
        controlPlate(
                canvas,
                3 * step,
                Symbol.RIGHT,
                view.canPanRight(),
                document.label("pan-right"),
                send,
                player -> answers.update(player, state.withViewport(view.pan(1, 0))));
    }

    private static void drawRecenterButton(
            final DialogCanvas canvas,
            final GameDocument document,
            final RailPos origin,
            final State state,
            final RideMapView.Viewport view,
            final Dialogs.Send send,
            final Answers answers) {
        if (view.visible(view.pixelX(origin.x()), view.pixelY(origin.z()))) {
            return;
        }
        final RideMapView.Viewport recentered = RideMapView.centredOn(view.scale(), origin.x(), origin.z());
        if (recentered.equals(view)) {
            return;
        }
        final String label = document.label("recenter");
        final int width = recenterWidth(label);
        final BodyLine.Press recenterPress =
                new BodyLine.Press(send.click(player -> answers.update(player, state.withViewport(recentered))), null);
        canvas.plate(recenterX(width), CONTROLS_Y, width, Symbol.CART, label, Look.NORMAL, recenterPress);
    }

    static int recenterWidth(final String label) {
        return Math.min(
                RECENTER_RIGHT - RECENTER_MIN_X,
                Math.max(76, Letters.visibleWidth(label) + Symbol.BEFORE_TEXT + 2 * BodyLine.PAD));
    }

    static int recenterX(final int width) {
        return RECENTER_RIGHT - width;
    }

    private static void controlPlate(
            final DialogCanvas canvas,
            final int x,
            final Symbol symbol,
            final boolean enabled,
            final String label,
            final Dialogs.Send send,
            final Consumer<Player> action) {
        final Look look = enabled ? Look.NORMAL : Look.DISABLED;
        final BodyLine.Press press = enabled
                ? new BodyLine.Press(send.click(action), Tooltip.hover(label, null, null))
                : BodyLine.Press.NONE;
        canvas.symbolPlate(x, CONTROLS_Y, symbol, look.ink(), look, press, label);
    }

    private static void drawItinerary(
            final DialogCanvas canvas,
            final GameDocument document,
            final RideList.Stop selected,
            final RideItinerary.@Nullable Plan plan,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        final String originName = plan != null ? plan.originName() : document.label("origin-track");
        canvas.place(ITIN_X, ORIGIN_Y, true, line -> line.mapArt(Glyphs.UI_MAP_ITIN_CART, 11, Colours.ACCENT));
        drawStationName(canvas, ORIGIN_Y, originName, Colours.INK);

        for (int y = LINE_TOP_Y; y < LINE_BOTTOM_Y; y++) {
            canvas.place(ITIN_LINE_X, y, true, line -> line.mapRuns(3, Colours.ACCENT));
        }

        if (plan != null) {
            drawItineraryEntries(canvas, buildEntries(plan));
        }

        final int metres = plan != null ? plan.distance() : selected.distance();
        canvas.small(
                ITIN_TEXT_X,
                DEST_DIST_Y,
                RideItinerary.smallMetres(distance(document, selected.name(), metres)),
                Colours.SOFT);
        canvas.place(ITIN_PIN_X, DEST_NAME_Y, true, line -> line.mapArt(Glyphs.UI_MAP_ITIN_PIN, 7, Colours.ACCENT));
        drawStationName(canvas, DEST_NAME_Y, selected.name(), Colours.INK);

        final BodyLine.Press starPress = new BodyLine.Press(
                send.click(player -> answers.star(player, selected.station(), state)),
                Tooltip.hover(document.label(selected.favourite() ? "remove" : "add"), null, null));
        canvas.star(
                ITIN_X,
                ACTION_Y,
                selected.favourite(),
                selected.favourite() ? document.label("favourite") : null,
                starPress);

        final BodyLine.Press ridePress =
                new BodyLine.Press(send.click(player -> answers.ride(player, selected.station(), state)), null);
        canvas.plate(RIDE_X, ACTION_Y, RIDE_PLATE_W, null, document.label("ride"), Look.PRIMARY, ridePress);
    }

    private static List<ItinEntry> buildEntries(final RideItinerary.Plan plan) {
        final List<ItinEntry> entries = new ArrayList<>();
        for (final RideItinerary.Passed passed : plan.passed()) {
            if (passed.switchesBefore() > 0) {
                entries.add(new SwitchEntry(passed.switchesBefore()));
            }
            entries.add(new StopEntry(passed.name()));
        }
        if (plan.switchesBeforeDestination() > 0) {
            entries.add(new SwitchEntry(plan.switchesBeforeDestination()));
        }
        if (entries.size() <= MAX_ENTRIES) {
            return entries;
        }
        final List<ItinEntry> fitted = new ArrayList<>(MAX_ENTRIES);
        fitted.addAll(entries.subList(0, MAX_ENTRIES - 2));
        final int omitted = entries.size() - (MAX_ENTRIES - 1);
        fitted.add(new MoreEntry(omitted));
        fitted.add(entries.getLast());
        return fitted;
    }

    private static void drawItineraryEntries(final DialogCanvas canvas, final List<ItinEntry> entries) {
        final int count = entries.size();
        final int step = count == MAX_ENTRIES ? ENTRY_STEP_FULL : ENTRY_STEP;
        final int first = ENTRIES_CENTRE - ((count - 1) * step + ENTRY_HEIGHT) / 2;
        for (int i = 0; i < count; i++) {
            final int y = first + i * step;
            final ItinEntry entry = entries.get(i);
            if (entry instanceof SwitchEntry sw) {
                canvas.place(ITIN_TEXT_X, y + 1, true, line -> line.mapArt(Glyphs.UI_MAP_SWITCH, 7, Colours.SOFT));
                canvas.small(ITIN_TEXT_X + 9, y, Integer.toString(sw.count()), Colours.SOFT);
            } else if (entry instanceof MoreEntry more) {
                canvas.small(ITIN_TEXT_X, y, "+" + more.omitted(), Colours.SOFT);
            } else if (entry instanceof StopEntry stop) {
                canvas.place(ITIN_STOP_X, y, true, line -> line.mapArt(Glyphs.UI_MAP_STOP, 7));
                if (RideItinerary.fitsSmallFont(stop.name())) {
                    canvas.small(ITIN_TEXT_X, y, MenuFont.fit(stop.name(), ITIN_TEXT_W), Colours.SOFT);
                } else {
                    canvas.text(ITIN_TEXT_X, y - 1, Letters.cut(stop.name(), ITIN_TEXT_W), Colours.SOFT);
                }
            }
        }
    }

    private static void drawStationName(
            final DialogCanvas canvas, final int y, final String name, final TextColor colour) {
        if (RideItinerary.fitsSmallFont(name)) {
            canvas.small(ITIN_TEXT_X, y + 1, MenuFont.fit(name, ITIN_TEXT_W), colour);
        } else {
            canvas.text(ITIN_TEXT_X, y, Letters.cut(name, ITIN_TEXT_W), colour);
        }
    }

    private static Dialog listDialog(
            final GameDocument document,
            final Context context,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        final DialogCanvas canvas = buildListCanvas(document, context, state, send, answers);
        final DialogTitle title = DialogTitle.of(DialogPanel.RIDE_243, canvas.panelTop())
                .header(Symbol.RAIL, Dialogs.plain(document.title()), List.of());
        return Dialog.create(builder -> builder.empty()
                .base(Dialogs.base(title.build())
                        .body(List.of(Dialogs.line(canvas, FocusRing.Ground.BEVEL_FOOT, title)))
                        .build())
                .type(closeFooter(document, send, answers)));
    }

    /** Builds the paged station list on {@link DialogPanel#RIDE_243}, the map's panel, for {@code state}. */
    static DialogCanvas buildListCanvas(
            final GameDocument document,
            final Context context,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        final List<RideList.Stop> stops = context.stops();
        final Paging paging = Paging.of(stops.size(), EACH);
        final int page = Math.clamp(state.page(), 0, Math.max(0, paging.pages() - 1));
        final List<RideList.Stop> shown = paging.slice(stops, page);
        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.RIDE_243);
        for (int index = 0; index < shown.size(); index++) {
            final RideList.Stop stop = shown.get(index);
            canvas.place(
                    0,
                    LIST_Y + index * BodyColumn.STEP,
                    true,
                    line -> listRow(line, document, stop, state, send, answers));
        }
        if (paging.paged()) {
            final String words = document.label("pager", paging.page(page));
            canvas.place(
                    0,
                    CONTROLS_Y,
                    true,
                    line -> send.pager(
                            line,
                            paging,
                            page,
                            words,
                            (player, nextPage) -> answers.update(player, state.withListMode(true, nextPage))));
        }
        final BodyLine.Press mapPress =
                new BodyLine.Press(send.click(player -> answers.update(player, state.withListMode(false, page))), null);
        canvas.plate(ITIN_X, CONTROLS_Y, TOGGLE_W, Symbol.MAP, document.label("map"), Look.NORMAL, mapPress);
        return canvas;
    }

    private static void listRow(
            final BodyLine line,
            final GameDocument document,
            final RideList.Stop stop,
            final State state,
            final Dialogs.Send send,
            final Answers answers) {
        final String distance = distance(document, stop.name(), stop.distance());
        final BodyLine.Press pick =
                new BodyLine.Press(send.click(player -> answers.select(player, stop.station(), state)), null);
        final BodyLine.Press star = new BodyLine.Press(
                send.click(player -> answers.star(player, stop.station(), state)),
                Tooltip.hover(document.label(stop.favourite() ? "remove" : "add"), null, null));
        line.button(pick, part -> part.row(ROW, null, null, stop.name(), distance, Look.NORMAL))
                .gap(BodyLine.SIDE_GAP)
                .button(star, part -> {
                    part.star(stop.favourite());
                    if (stop.favourite()) {
                        part.words(document.label("favourite"));
                    }
                });
    }
}
