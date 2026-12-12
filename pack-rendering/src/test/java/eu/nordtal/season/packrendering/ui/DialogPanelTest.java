package eu.nordtal.season.packrendering.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Every panel fits the smallest screen, 320 by 240 GUI pixels.
 * Each body lies inside its panel, so it shows without scrolling.
 */
class DialogPanelTest {

    /** The smallest screen less the scroll area's reserve of 10 on each side. */
    private static final int WIDEST = 300;

    /**
     * The tallest body that shows on the smallest screen without scrolling.
     * That is the screen less the header and the footer, 33 each, and the 10 px the client keeps between the body and
     * the empty button grid it adds under every dialog list.
     */
    private static final int TALLEST = 164;

    @Test
    void everyPanelFitsTheSmallestScreen() {
        for (final DialogPanel panel : DialogPanel.values()) {
            assertTrue(panel.width() <= WIDEST, panel + " is " + panel.width() + " wide");
            assertTrue(panel.height() <= TALLEST, panel + " is " + panel.height() + " high");
        }
    }
}
