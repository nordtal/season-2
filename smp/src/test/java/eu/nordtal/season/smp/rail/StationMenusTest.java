package eu.nordtal.season.smp.rail;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.packrendering.ui.DialogPanel;
import eu.nordtal.season.packrendering.ui.DialogTitle;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class StationMenusTest {

    @Test
    void anAcceptedNameIsSavedAndEveryOtherVerdictRedrawsWithItsRefusal() {
        assertNull(StationMenus.refusal(StationNames.Verdict.ACCEPTED));
        assertEquals("name-empty", StationMenus.refusal(StationNames.Verdict.EMPTY));
        assertEquals("name-too-long", StationMenus.refusal(StationNames.Verdict.TOO_LONG));
        assertEquals("name-taken", StationMenus.refusal(StationNames.Verdict.TAKEN));
    }

    @Test
    void aSaveTogglesTheMapOnlyWhenTheCheckboxDiffersFromTheStation() {
        assertTrue(StationMenus.togglesHidden(true, true), "a hidden station the save shows");
        assertTrue(StationMenus.togglesHidden(false, false), "a shown station the save hides");
        assertFalse(StationMenus.togglesHidden(false, true));
        assertFalse(StationMenus.togglesHidden(true, false));
    }

    @Test
    void theExampleRideContextHasAxisAlignedEdgesAndBuildsEveryCanvas() {
        final RideDialog.Context context = StationMenus.EXAMPLE_RIDE_CONTEXT;
        for (final RailEdge edge : context.graph().edges()) {
            final List<RailPos> points = new ArrayList<>();
            points.add(edge.from());
            points.addAll(edge.rails());
            points.add(edge.to());
            for (int index = 0; index < points.size() - 1; index++) {
                final RailPos from = points.get(index);
                final RailPos to = points.get(index + 1);
                assertDoesNotThrow(() -> Heading.between(from, to), from + " -> " + to);
            }
        }
        final var document = RideDialogTest.rideDocument();
        final var send = RideDialogTest.fakeSend();
        for (final RideList.Stop stop : context.stops()) {
            final RideDialog.State selected = RideDialog.State.initial().withSelection(stop.station(), null);
            assertNotNull(RideDialog.buildMapCanvas(document, context, selected, send, RideDialogTest.NOOP)
                    .build(DialogTitle.of(DialogPanel.RIDE_161)));
            assertNotNull(RideDialog.buildRouteCanvas(
                            document, context, selected.withView(RideDialog.View.ROUTE, 0), send, RideDialogTest.NOOP)
                    .build(DialogTitle.of(DialogPanel.RIDE_161)));
            assertTrue(
                    RideItinerary.of(
                                    context.graph(),
                                    context.origin(),
                                    context.stations(),
                                    context.hidden(),
                                    stop.station(),
                                    context.spawnName(),
                                    "Here")
                            .isPresent(),
                    "route to " + stop.name());
        }
        assertNotNull(RideDialog.buildListCanvas(
                        document,
                        context,
                        RideDialog.State.initial().withView(RideDialog.View.LIST, 0),
                        send,
                        RideDialogTest.NOOP)
                .build(DialogTitle.of(DialogPanel.RIDE_161)));
    }
}
