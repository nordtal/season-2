package eu.nordtal.season.smp.rail;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.messagerendering.GameDocument;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.packbuilder.map.MapPack;
import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.menu.MenuFont;
import eu.nordtal.season.packrendering.ui.Advances;
import eu.nordtal.season.packrendering.ui.BodyLine;
import eu.nordtal.season.packrendering.ui.DialogCanvas;
import eu.nordtal.season.packrendering.ui.DialogPanel;
import eu.nordtal.season.packrendering.ui.DialogTitle;
import eu.nordtal.season.packrendering.ui.Letters;
import eu.nordtal.season.packrendering.ui.Symbol;
import eu.nordtal.season.papercommon.dialog.Dialogs;
import eu.nordtal.season.papercommon.dialog.Paging;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntUnaryOperator;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Verifies the ride map and ride list panels, layout geometry, hidden destination unpinning and font references. */
class RideDialogTest {

    /** How far the 26.3 client advances a glyph of a font it lacks. */
    private static final int CLIENT_MISSING_ADVANCE = 6;

    private static final AppliedDocuments DOCUMENTS =
            new AppliedDocuments(RideDialogTest.class.getClassLoader(), Set.of("smp"));

    private static final MessageRenderer RENDERER = MessageRenderer.of(
                    Messages.load("messages/database", Locale.ENGLISH, Locale.GERMAN))
            .reading(DOCUMENTS);

    static final RideDialog.Answers NOOP = new RideDialog.Answers() {
        @Override
        public void ride(final Player player, final UUID station, final RideDialog.State state) {}

        @Override
        public void star(final Player player, final UUID station, final RideDialog.State state) {}

        @Override
        public void select(final Player player, final UUID station, final RideDialog.State state) {}

        @Override
        public void update(final Player player, final RideDialog.State state) {}

        @Override
        public void close(final Player player) {}
    };

    static GameDocument rideDocument() {
        return rideDocument(Locale.ENGLISH);
    }

    static GameDocument rideDocument(final Locale locale) {
        return new GameDocument(
                RENDERER, DOCUMENTS.applied(RideDialog.DOCUMENT), Viewer.of(locale), new DocumentSpec.None());
    }

    static Dialogs.Send fakeSend() {
        return new Dialogs(Runnable::run, (player, feedback) -> {}).send();
    }

    @Test
    void theMapFillsTheRidePanelAboveOneRowOfControls() {
        assertEquals(280, DialogPanel.RIDE_LIST_33.width());
        assertEquals(296, DialogPanel.RIDE_161.width());
        assertEquals(161, DialogPanel.RIDE_161.height());
        assertEquals(DialogPanel.RIDE_161.contentWidth(), RideDialog.WIDTH);
        assertEquals(RideDialog.WIDTH, RideDialog.MAP_OUTER_W);
        assertEquals(RideMapView.VIEW_WIDTH, RideDialog.MAP_OUTER_W - 2);
        assertEquals(RideMapView.VIEW_HEIGHT, RideDialog.MAP_OUTER_H - 2);
        assertEquals(DialogPanel.RIDE_161.contentHeight(), RideDialog.CONTROLS_Y + BodyLine.PLATE);
    }

    @Test
    void theBottomRowsControlsStandApartAndTheirLabelsFit() {
        final int panRight = 3 * (BodyLine.PLATE + BodyLine.SIDE_GAP) + BodyLine.PLATE;
        assertTrue(panRight + 7 <= RideDialog.ZOOM_IN_X);
        assertTrue(RideDialog.RECENTER_X + BodyLine.PLATE + 7 <= RideDialog.ROUTE_X);
        assertEquals(RideDialog.LIST_X, RideDialog.ROUTE_X + BodyLine.PLATE + BodyLine.SIDE_GAP);
        assertEquals(RideDialog.STAR_X, RideDialog.LIST_X + RideDialog.LIST_W + 7);
        assertEquals(RideDialog.WIDTH, RideDialog.RIDE_X + RideDialog.RIDE_PLATE_W);
        final int list = Symbol.BEFORE_TEXT + Letters.visibleWidth("999") + 2 * BodyLine.PAD;
        assertTrue(list <= RideDialog.LIST_W, "list " + list);
        final int pager = Dialogs.pagerWidth(Paging.of(99, RideDialog.EACH), 16);
        assertTrue(pager + 7 <= RideDialog.MAP_TOGGLE_X, "pager " + pager);
        for (final Locale locale : List.of(Locale.ENGLISH, Locale.GERMAN)) {
            final GameDocument doc = rideDocument(locale);
            final int ride = Letters.visibleWidth(doc.label("ride")) + 2 * BodyLine.PAD;
            assertTrue(ride <= RideDialog.RIDE_PLATE_W, locale + " ride " + ride);
            final int map = Letters.visibleWidth(doc.label("map")) + Symbol.BEFORE_TEXT + 2 * BodyLine.PAD;
            assertTrue(map <= BodyLine.MAP_TOGGLE_BUTTON, locale + " map " + map);
        }
    }

    @Test
    void zoomingOutAndBackInReturnsToTheSameView() {
        final RideMapView.Viewport close = new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, 10, 7);
        final RideDialog.State start = RideDialog.State.initial().withViewport(close);

        final RideDialog.State out = start.zoomedTo(close, 16);
        final RideDialog.State back = out.zoomedTo(out.viewport(), RideMapView.SCALE_DEFAULT);

        assertEquals(16, out.viewport().scale());
        assertEquals(close, back.viewport());
        final RideDialog.State panned = out.withViewport(out.viewport().pan(1, 0));
        assertEquals(
                panned.viewport().zoomed(RideMapView.SCALE_DEFAULT),
                panned.zoomedTo(panned.viewport(), RideMapView.SCALE_DEFAULT).viewport());
    }

    @Test
    void theDestinationsDistanceStandsClearAboveItsNameAndPin() {
        assertEquals(4, RideItineraryDrawing.ITIN_LINE_X);
        assertEquals(16, RideItineraryDrawing.ITIN_TEXT_X);
        assertEquals(266, RideItineraryDrawing.ITIN_TEXT_W);
        assertEquals(95, RideItineraryDrawing.DEST_DIST_Y);
        assertEquals(104, RideItineraryDrawing.DEST_NAME_Y);
        assertEquals(2, RideItineraryDrawing.DEST_NAME_Y - RideItineraryDrawing.LINE_BOTTOM_Y);
        assertEquals(3, RideItineraryDrawing.DEST_NAME_Y - (RideItineraryDrawing.DEST_DIST_Y + 1 + MenuFont.HEIGHT));
        assertTrue(RideItineraryDrawing.DEST_NAME_Y + 8 <= RideDialog.MAP_OUTER_H);
    }

    @Test
    void thirtyTwoCharacterStationNamesFitInFullInTheItineraryAndInOneListRow() {
        for (final String longest : List.of("Ferry Landing at Saltmarsh Point", "Bernsteinbucht am Nordfjordhafen")) {
            assertEquals(32, longest.length());
            assertEquals(MenuFont.fold(longest), MenuFont.fit(longest, RideItineraryDrawing.ITIN_TEXT_W));
            final int room = BodyLine.rowRoom(RideDialog.ROW, false, "12,400 m");
            assertTrue(Letters.visibleWidth(longest) <= room, "room " + room + " for " + Letters.visibleWidth(longest));
        }
    }

    @Test
    void offStationOriginReadsHereInEnglishAndHierInGerman() {
        assertEquals("Here", rideDocument(Locale.ENGLISH).label("origin-track"));
        assertEquals("Hier", rideDocument(Locale.GERMAN).label("origin-track"));
        assertEquals("Recentre", rideDocument(Locale.ENGLISH).label("recenter"));
        assertEquals("Zentrieren", rideDocument(Locale.GERMAN).label("recenter"));
        assertEquals("Close", rideDocument(Locale.ENGLISH).label("close"));
        assertEquals("Schließen", rideDocument(Locale.GERMAN).label("close"));
    }

    @Test
    void theMapAndListShareThePanelAndHiddenDestinationsStayUnpinned() {
        final RailPos origin = new RailPos(400, 64, 400);
        final RailPos junction = new RailPos(560, 64, 400);
        final RailPos mid = new RailPos(720, 64, 400);
        final RailPos dest = new RailPos(880, 64, 400);
        final UUID midId = new UUID(0, 2);
        final UUID destId = new UUID(0, 3);
        final List<StationRow> stations = List.of(
                station(new UUID(0, 1), origin, null), station(midId, mid, "Market"), station(destId, dest, "Harbour"));
        final RailGraph graph = new RailGraph(
                List.of(origin, mid, dest),
                List.of(junction),
                List.of(
                        RailEdge.of(origin, junction, List.of(new RailPos(480, 64, 400))),
                        RailEdge.of(junction, mid, List.of(new RailPos(640, 64, 400))),
                        RailEdge.of(mid, dest, List.of(new RailPos(800, 64, 400))),
                        RailEdge.of(junction, new RailPos(560, 64, 560), List.of(new RailPos(560, 64, 480)))));
        final List<RideList.Stop> stops = List.of(
                new RideList.Stop(destId, "Harbour", 480, true), new RideList.Stop(midId, "Market", 320, false));

        final RideDialog.Context visibleCtx = new RideDialog.Context(graph, origin, stations, Set.of(), stops, "Spawn");
        final DialogCanvas visibleCanvas =
                RideDialog.buildMapCanvas(rideDocument(), visibleCtx, RideDialog.State.initial(), fakeSend(), NOOP);
        final Component visibleBuilt = visibleCanvas.build(DialogTitle.of(DialogPanel.RIDE_161));
        assertBodyRowsAdvanceAsComposed(visibleCanvas);
        final DialogCanvas listCanvas = RideDialog.buildListCanvas(
                rideDocument(),
                visibleCtx,
                RideDialog.State.initial().withView(RideDialog.View.LIST, 0),
                fakeSend(),
                NOOP);
        assertEquals(visibleCanvas.rows(), listCanvas.rows(), "map and list share one panel");
        assertBodyRowsAdvanceAsComposed(listCanvas);
        assertTrue(containsGlyph(visibleBuilt, Glyphs.UI_MAP_DISC_ACCENT), "visible destination is pinned on the map");
        assertFalse(containsGlyph(visibleBuilt, Glyphs.UI_MAP_ITIN_CART), "the map view leaves the itinerary out");
        assertTrue(containsFont(visibleBuilt, RideMapView.FONT + 8), "terrain map font is drawn");
        assertFalse(containsGlyph(visibleBuilt, "Recentre"), "recentre stays hidden when cart is visible");

        final RideDialog.Context hiddenCtx =
                new RideDialog.Context(graph, origin, stations, Set.of(destId), stops, "Spawn");
        final DialogCanvas hiddenCanvas = RideDialog.buildMapCanvas(
                rideDocument(),
                hiddenCtx,
                new RideDialog.State(
                        RideDialog.View.MAP,
                        0,
                        destId,
                        new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, 0, 0),
                        null),
                fakeSend(),
                NOOP);
        final Component hiddenBuilt = hiddenCanvas.build(DialogTitle.of(DialogPanel.RIDE_161));
        assertFalse(
                containsGlyph(hiddenBuilt, Glyphs.UI_MAP_DISC_ACCENT),
                "a hidden destination picked from the list must stay unpinned");
    }

    @Test
    void theRouteViewDrawsTheItineraryWhereTheMapStands() {
        final RailPos origin = new RailPos(400, 64, 400);
        final RailPos dest = new RailPos(880, 64, 400);
        final UUID destId = new UUID(0, 3);
        final RideDialog.Context ctx = new RideDialog.Context(
                new RailGraph(List.of(origin, dest), List.of(), List.of(RailEdge.of(origin, dest, List.of()))),
                origin,
                List.of(station(new UUID(0, 1), origin, null), station(destId, dest, "Harbour")),
                Set.of(),
                List.of(new RideList.Stop(destId, "Harbour", 480, true)),
                "Spawn");
        final DialogCanvas mapCanvas =
                RideDialog.buildMapCanvas(rideDocument(), ctx, RideDialog.State.initial(), fakeSend(), NOOP);
        final DialogCanvas routeCanvas = RideDialog.buildRouteCanvas(
                rideDocument(), ctx, RideDialog.State.initial().withView(RideDialog.View.ROUTE, 0), fakeSend(), NOOP);

        assertEquals(mapCanvas.rows(), routeCanvas.rows(), "map and route share one panel");
        assertBodyRowsAdvanceAsComposed(routeCanvas);
        final Component routeBuilt = routeCanvas.build(DialogTitle.of(DialogPanel.RIDE_161));
        assertTrue(containsGlyph(routeBuilt, Glyphs.UI_MAP_ITIN_CART), "itinerary origin uses 11x7 cart glyph");
        assertTrue(containsGlyph(routeBuilt, Glyphs.UI_MAP_ITIN_PIN), "itinerary destination uses 7x8 pin glyph");
        assertFalse(containsFont(routeBuilt, RideMapView.FONT + 8), "the route view draws no terrain");
        assertTrue(containsGlyph(routeBuilt, "Map"), "the route view switches back to the map");
    }

    @Test
    void farZoomsDrawSmallUnselectedMarkersAndSelectedMarkerLast() {
        final RailPos origin = new RailPos(400, 64, 400);
        final RailPos dest = new RailPos(880, 64, 400);
        final UUID destId = new UUID(0, 3);
        final List<StationRow> stations = List.of(
                new StationRow(new UUID(0, 1), "world", origin.x(), 64, origin.z(), "EAST_WEST", null, null, null),
                new StationRow(
                        destId,
                        "world",
                        dest.x(),
                        64,
                        dest.z(),
                        "EAST_WEST",
                        UUID.randomUUID(),
                        "Harbour",
                        Instant.EPOCH));
        final RailGraph graph =
                new RailGraph(List.of(origin, dest), List.of(), List.of(RailEdge.of(origin, dest, List.of())));
        final RideDialog.Context ctx = new RideDialog.Context(
                graph, origin, stations, Set.of(), List.of(new RideList.Stop(destId, "Harbour", 480, true)), "Spawn");

        final Component closeBuilt = RideDialog.buildMapCanvas(
                        rideDocument(),
                        ctx,
                        RideDialog.State.initial().withViewport(new RideMapView.Viewport(8, 0, 0)),
                        fakeSend(),
                        NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161));
        final List<String> closeGlyphs = collectGlyphs(closeBuilt);
        assertTrue(
                closeGlyphs.lastIndexOf(Glyphs.UI_MAP_DISC_ACCENT) > closeGlyphs.lastIndexOf(Glyphs.UI_MAP_DISC),
                "selected destination marker must be drawn after unselected markers");

        final Component farBuilt = RideDialog.buildMapCanvas(
                        rideDocument(),
                        ctx,
                        RideDialog.State.initial().withViewport(new RideMapView.Viewport(64, 0, 0)),
                        fakeSend(),
                        NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161));
        assertTrue(containsGlyph(farBuilt, Glyphs.UI_MAP_DISC_SMALL), "far zooms draw small unselected markers");
        assertFalse(containsGlyph(farBuilt, Glyphs.UI_MAP_DISC), "far zooms do not draw large unselected markers");
        final List<String> farGlyphs = collectGlyphs(farBuilt);
        assertTrue(
                farGlyphs.lastIndexOf(Glyphs.UI_MAP_DISC_ACCENT) > farGlyphs.lastIndexOf(Glyphs.UI_MAP_DISC_SMALL),
                "selected destination marker must be drawn after small far-zoom markers");
    }

    @Test
    void theRouteLiesUnderEveryMarkerAndTheCartBadgeLiesOnTop() {
        final RailPos origin = new RailPos(400, 64, 400);
        final RailPos dest = new RailPos(880, 64, 400);
        final UUID destId = new UUID(0, 3);
        final List<StationRow> stations =
                List.of(station(new UUID(0, 1), origin, null), station(destId, dest, "Harbour"));
        final RailGraph graph =
                new RailGraph(List.of(origin, dest), List.of(), List.of(RailEdge.of(origin, dest, List.of())));
        final RideDialog.Context ctx = new RideDialog.Context(
                graph, origin, stations, Set.of(), List.of(new RideList.Stop(destId, "Harbour", 480, true)), "Spawn");

        final List<String> glyphs = collectGlyphs(RideDialog.buildMapCanvas(
                        rideDocument(),
                        ctx,
                        RideDialog.State.initial().withViewport(new RideMapView.Viewport(8, 0, 0)),
                        fakeSend(),
                        NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161)));

        final int station = glyphs.indexOf(Glyphs.UI_MAP_DISC);
        final int destination = glyphs.indexOf(Glyphs.UI_MAP_DISC_ACCENT);
        final int badge = glyphs.indexOf(Glyphs.UI_MAP_CART_BADGE);
        assertTrue(
                0 <= station && station < destination && destination < badge,
                station + " " + destination + " " + badge);
        assertTrue(
                glyphs.subList(0, station).stream().anyMatch(Glyphs.UI_MAP_PX::contains),
                "the route is drawn before the first marker");
        assertTrue(
                glyphs.subList(station, badge).stream().noneMatch(Glyphs.UI_MAP_PX::contains),
                "no rail or route pixel is drawn over a marker or the cart badge");
        assertFalse(glyphs.contains(Glyphs.UI_MAP_ORIGIN_MARK), "the cart badge replaces the rider's mark");
    }

    @Test
    void aCrowdedFarZoomMarksTheRiderBetweenTheStationsAndTheDestination() {
        final RailPos origin = new RailPos(4700, 64, 3500);
        final RailPos dest = new RailPos(4700, 64, 3500 + 576);
        final UUID destId = new UUID(0, 7);
        final List<StationRow> stations = List.of(
                station(new UUID(0, 1), origin, null),
                station(new UUID(0, 2), new RailPos(4700 - 320, 64, 3500 - 320), "Quarry"),
                station(new UUID(0, 3), new RailPos(4700 + 320, 64, 3500 - 320), "Mill"),
                station(new UUID(0, 4), new RailPos(4700 - 320, 64, 3500 + 320), "Harbour"),
                station(new UUID(0, 5), new RailPos(4700 + 320, 64, 3500 + 320), "Lighthouse"),
                station(new UUID(0, 6), new RailPos(4700, 64, 3500 - 576), "North Gate"),
                station(destId, dest, "South Gate"));
        final RailGraph graph =
                new RailGraph(List.of(origin, dest), List.of(), List.of(RailEdge.of(origin, dest, List.of())));
        final RideDialog.Context ctx = new RideDialog.Context(
                graph,
                origin,
                stations,
                Set.of(),
                List.of(new RideList.Stop(destId, "South Gate", 576, true)),
                "Spawn");

        final List<String> glyphs = collectGlyphs(RideDialog.buildMapCanvas(
                        rideDocument(),
                        ctx,
                        RideDialog.State.initial().withViewport(new RideMapView.Viewport(64, 0, 0)),
                        fakeSend(),
                        NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161)));

        assertFalse(glyphs.contains(Glyphs.UI_MAP_CART_BADGE), "the crowded cluster leaves the cart badge no place");
        final int firstStation = glyphs.indexOf(Glyphs.UI_MAP_DISC_SMALL);
        final int lastStation = glyphs.lastIndexOf(Glyphs.UI_MAP_DISC_SMALL);
        final int rider = glyphs.indexOf(Glyphs.UI_MAP_ORIGIN_MARK);
        final int destination = glyphs.indexOf(Glyphs.UI_MAP_DISC_ACCENT);
        assertTrue(
                0 <= firstStation && lastStation < rider && rider < destination,
                firstStation + " " + lastStation + " " + rider + " " + destination);
        assertTrue(
                glyphs.subList(firstStation, destination).stream().noneMatch(Glyphs.UI_MAP_PX::contains),
                "no rail or route pixel is drawn over a marker or the rider's mark");
    }

    private static StationRow station(final UUID id, final RailPos pos, final @Nullable String name) {
        return new StationRow(
                id,
                "world",
                pos.x(),
                64,
                pos.z(),
                "EAST_WEST",
                name == null ? null : UUID.randomUUID(),
                name,
                name == null ? null : Instant.EPOCH);
    }

    @Test
    void recenterButtonAppearsOnlyWhenOriginIsOutsideViewport() {
        final RailPos origin = new RailPos(400, 64, 400);
        final UUID destId = new UUID(0, 3);
        final RideDialog.Context ctx = new RideDialog.Context(
                new RailGraph(List.of(origin), List.of(), List.of()),
                origin,
                List.of(),
                Set.of(),
                List.of(new RideList.Stop(destId, "Harbour", 480, true)),
                "Spawn");
        final Component pannedBuilt = RideDialog.buildMapCanvas(
                        rideDocument(),
                        ctx,
                        RideDialog.State.initial()
                                .withViewport(new RideMapView.Viewport(RideMapView.SCALE_MIN, 40, 40)),
                        fakeSend(),
                        NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161));
        assertTrue(containsGlyph(pannedBuilt, "Recentre"), "recentre appears when cart leaves viewport");

        final RideDialog.Context outsidePlay = new RideDialog.Context(
                new RailGraph(List.of(new RailPos(-1000, 64, -1000)), List.of(), List.of()),
                new RailPos(-1000, 64, -1000),
                List.of(),
                Set.of(),
                List.of(new RideList.Stop(destId, "Harbour", 480, true)),
                "Spawn");
        final Component clampedBuilt = RideDialog.buildMapCanvas(
                        rideDocument(),
                        outsidePlay,
                        RideDialog.State.initial()
                                .withViewport(new RideMapView.Viewport(RideMapView.SCALE_DEFAULT, 0, 0)),
                        fakeSend(),
                        NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161));
        assertFalse(containsGlyph(clampedBuilt, "Recentre"), "recentre stays hidden when clamped view cannot move");
    }

    @Test
    void closingTheRideDialogDismountsAStandingCartAndLeavesADrivenCartAlone() {
        final boolean[] closed = {false};
        final boolean[] ejected = {false};
        final boolean[] hintCleared = {false};
        final org.bukkit.entity.minecart.RideableMinecart cart =
                (org.bukkit.entity.minecart.RideableMinecart) java.lang.reflect.Proxy.newProxyInstance(
                        RideDialogTest.class.getClassLoader(),
                        new Class<?>[] {org.bukkit.entity.minecart.RideableMinecart.class},
                        (proxy, method, args) -> {
                            if (method.getName().equals("removePassenger")) {
                                ejected[0] = true;
                                return true;
                            }
                            throw new UnsupportedOperationException(method.getName());
                        });
        final Player rider = (Player) java.lang.reflect.Proxy.newProxyInstance(
                RideDialogTest.class.getClassLoader(), new Class<?>[] {Player.class}, (proxy, method, args) -> {
                    if (method.getName().equals("closeDialog")) {
                        closed[0] = true;
                        return null;
                    }
                    if (method.getName().equals("getVehicle")) {
                        return cart;
                    }
                    if (method.getName().equals("sendActionBar")) {
                        hintCleared[0] = Component.empty().equals(args[0]);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });

        StationMenus.closeRide(rider, ignored -> true);
        assertTrue(closed[0]);
        assertFalse(ejected[0], "a driven cart must not be dismounted");
        assertFalse(hintCleared[0], "a driven cart keeps its ride line in the action bar");

        closed[0] = false;
        StationMenus.closeRide(rider, ignored -> false);
        assertTrue(closed[0]);
        assertTrue(ejected[0], "a standing cart must be dismounted on close");
        assertTrue(hintCleared[0], "the client's dismount hint must not outlast the dismount");
    }

    @Test
    void itineraryOverflowShowsOmittedCountAndNonSmallDestinationUsesVanillaFallback() {
        final List<RailPos> nodes = new ArrayList<>();
        final List<StationRow> stations = new ArrayList<>();
        final List<RailEdge> edges = new ArrayList<>();
        for (int i = 0; i <= 12; i++) {
            final RailPos pos = new RailPos(400 + i * 80, 64, 400);
            nodes.add(pos);
            final String name = i == 12 ? "Station ★" : "Stop " + i;
            stations.add(new StationRow(
                    new UUID(0, i + 1L),
                    "world",
                    pos.x(),
                    64,
                    pos.z(),
                    "EAST_WEST",
                    UUID.randomUUID(),
                    name,
                    Instant.EPOCH));
            if (i > 0) {
                edges.add(RailEdge.of(nodes.get(i - 1), pos, List.of()));
            }
        }
        final UUID destId = new UUID(0, 13);
        final RailGraph graph = new RailGraph(nodes, List.of(), edges);
        final List<RideList.Stop> stops = List.of(new RideList.Stop(destId, "Station ★", 960, false));
        final RideDialog.Context ctx =
                new RideDialog.Context(graph, nodes.getFirst(), stations, Set.of(), stops, "Spawn");

        final Component built = RideDialog.buildRouteCanvas(
                        rideDocument(), ctx, RideDialog.State.initial(), fakeSend(), NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161));

        assertTrue(containsGlyph(built, "+5"), "overflowing itinerary must show omitted count");
        assertTrue(containsGlyph(built, "Station ★"), "non-small destination label falls back to vanilla text");
    }

    /**
     * Checks that every row but the box's text row advances 0, with the map pack's terrain fonts and without them.
     * The client centres the first row by its advance.
     */
    private static void assertBodyRowsAdvanceAsComposed(final DialogCanvas canvas) {
        final DialogTitle title = DialogTitle.of(DialogPanel.RIDE_161).header(Symbol.RAIL, "Ride", List.of());
        final List<Integer> rows = Advances.rows(
                canvas.build(title), terrainFonts(code -> MapPack.SPACES.getOrDefault(code, RideMapView.TILE_PX + 1)));
        assertEquals(0, rows.getFirst(), "first row " + rows);
        final List<Integer> missing = Advances.rows(canvas.build(title), terrainFonts(code -> CLIENT_MISSING_ADVANCE));
        assertEquals(rows, missing, "rows without the map pack");
    }

    private static Map<String, IntUnaryOperator> terrainFonts(final IntUnaryOperator advance) {
        final Map<String, IntUnaryOperator> fonts = new HashMap<>();
        for (final int scale : MapPack.SCALES) {
            fonts.put(RideMapView.FONT + scale, advance);
        }
        return fonts;
    }

    private static boolean containsGlyph(final Component component, final String glyph) {
        if (component instanceof TextComponent text && text.content().contains(glyph)) {
            return true;
        }
        return component.children().stream().anyMatch(child -> containsGlyph(child, glyph));
    }

    private static boolean containsFont(final Component component, final String fontId) {
        if (component.font() != null && fontId.equals(component.font().asString())) {
            return true;
        }
        return component.children().stream().anyMatch(child -> containsFont(child, fontId));
    }

    private static List<String> collectGlyphs(final Component component) {
        final List<String> out = new ArrayList<>();
        collectGlyphs(component, out);
        return out;
    }

    private static void collectGlyphs(final Component component, final List<String> out) {
        if (component instanceof TextComponent text && !text.content().isEmpty()) {
            text.content().codePoints().forEach(cp -> out.add(Character.toString(cp)));
        }
        for (final Component child : component.children()) {
            collectGlyphs(child, out);
        }
    }
}
