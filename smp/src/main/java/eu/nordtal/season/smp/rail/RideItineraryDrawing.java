package eu.nordtal.season.smp.rail;

import eu.nordtal.season.messagerendering.GameDocument;
import eu.nordtal.season.packrendering.Glyphs;
import eu.nordtal.season.packrendering.menu.MenuFont;
import eu.nordtal.season.packrendering.ui.Colours;
import eu.nordtal.season.packrendering.ui.DialogCanvas;
import eu.nordtal.season.packrendering.ui.Letters;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.format.TextColor;
import org.jspecify.annotations.Nullable;

/** Draws the ride dialog's route view: the itinerary in the place of the map, above the shared bottom row. */
final class RideItineraryDrawing {

    /** The itinerary column in the route view, where the map stands in the map view. */
    static final int ITIN_X = 0;

    static final int ITIN_LINE_X = ITIN_X + 4;
    static final int ITIN_STOP_X = ITIN_X + 2;
    static final int ITIN_PIN_X = ITIN_X + 2;
    static final int ITIN_TEXT_X = ITIN_X + 16;
    static final int ITIN_TEXT_W = RideDialog.WIDTH - ITIN_TEXT_X;

    private static final int ORIGIN_Y = 0;
    private static final int LINE_TOP_Y = 9;
    static final int LINE_BOTTOM_Y = 102;
    static final int DEST_DIST_Y = 95;
    static final int DEST_NAME_Y = 104;

    /** The itinerary entries centre on this row between the origin and the destination's distance. */
    private static final int ENTRIES_CENTRE = (LINE_TOP_Y + DEST_DIST_Y) / 2;

    private static final int ENTRY_STEP = 11;
    private static final int MAX_ENTRIES = 7;
    private static final int ENTRY_HEIGHT = 5;

    private sealed interface ItinEntry permits SwitchEntry, StopEntry, MoreEntry {}

    private record SwitchEntry(int count) implements ItinEntry {}

    private record StopEntry(String name) implements ItinEntry {}

    private record MoreEntry(int omitted) implements ItinEntry {}

    private RideItineraryDrawing() {}

    /** Draws the route from the rider to {@code selected}: origin, passed stops and switches, distance and name. */
    static void draw(
            final DialogCanvas canvas,
            final GameDocument document,
            final RideList.Stop selected,
            final RideItinerary.@Nullable Plan plan) {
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
                RideItinerary.smallMetres(RideDialog.distance(document, selected.name(), metres)),
                Colours.SOFT);
        canvas.place(ITIN_PIN_X, DEST_NAME_Y, true, line -> line.mapArt(Glyphs.UI_MAP_ITIN_PIN, 7, Colours.ACCENT));
        drawStationName(canvas, DEST_NAME_Y, selected.name(), Colours.INK);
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
        final int first = ENTRIES_CENTRE - ((count - 1) * ENTRY_STEP + ENTRY_HEIGHT) / 2;
        for (int i = 0; i < count; i++) {
            final int y = first + i * ENTRY_STEP;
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
}
