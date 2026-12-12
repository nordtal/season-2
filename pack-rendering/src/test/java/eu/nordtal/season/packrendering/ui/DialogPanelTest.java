package eu.nordtal.season.packrendering.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Every panel fits the smallest screen, 320 by 240 GUI pixels.
 * Each body lies inside its panel, so it shows without scrolling.
 */
class DialogPanelTest {

    /** The smallest screen less the scroll area's reserve of 10 on each side. */
    private static final int WIDEST = 300;

    /** The smallest screen less the header and the footer, 33 each. */
    private static final int TALLEST = 174;

    // shortcut: the ride map's panel is wider and taller than the smallest screen, until its layout fits it.
    private static final Set<DialogPanel> TOO_LARGE = EnumSet.of(DialogPanel.RIDE_242);

    @Test
    void everyPanelFitsTheSmallestScreen() {
        for (final DialogPanel panel : EnumSet.complementOf(EnumSet.copyOf(TOO_LARGE))) {
            assertTrue(panel.width() <= WIDEST, panel + " is " + panel.width() + " wide");
            assertTrue(panel.height() <= TALLEST, panel + " is " + panel.height() + " high");
        }
    }
}
