package eu.nordtal.season.smp.rail;

import eu.nordtal.season.common.time.Scheduler;
import eu.nordtal.season.messagerendering.Lines;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.feedback.Feedback;
import eu.nordtal.season.messages.value.Example;
import eu.nordtal.season.packrendering.ui.Pill;
import eu.nordtal.season.packrendering.ui.Symbol;
import eu.nordtal.season.papercommon.hud.HudLine;
import eu.nordtal.season.papercommon.player.Identities;
import eu.nordtal.season.smp.feedback.SmpSounds;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.entity.Player;

/**
 * Says and draws each ride: departure and arrival in the action bar, the running ride in the HUD.
 * The HUD line holds station, bar and metres while the cart rides or holds its arrival.
 */
public final class RideFeedback implements HudLine, RideWatch {

    record Destination(@Example("Harbour") String name) {}

    record Left(@Example("240") long distance) {}

    static final DocumentSpec<Destination> DEPARTING = DocumentSpec.game(
                    "smp", "ride-departing", "Rails", DocumentSpec.Shape.ACTION_BAR, Destination.class)
            .titled("Ride departing");

    static final DocumentSpec<Destination> ARRIVED = DocumentSpec.game(
                    "smp", "ride-arrived", "Rails", DocumentSpec.Shape.ACTION_BAR, Destination.class)
            .titled("Ride arrived");

    static final DocumentSpec<Left> DISTANCE = DocumentSpec.game(
                    "smp", "hud-ride-distance", "HUD", DocumentSpec.Shape.BOSS_BAR, Left.class)
            .titled("Distance of a ride in the HUD");

    /** How often a departure strikes its sound. */
    static final int STRIKES = 3;

    /** The time between two strikes of a departure. */
    static final Duration STRIKE_SPACING = Duration.ofMillis(300);

    private final MessageRenderer renderer;
    private final Identities identities;
    private final SmpSounds sounds;
    private final Clock clock;
    private final Scheduler mainThread;
    private final RideDisplay display = new RideDisplay();

    /**
     * Creates the feedback of every ride.
     *
     * @param mainThread runs the later strikes of a departure on the main thread
     */
    public RideFeedback(
            final MessageRenderer renderer,
            final Identities identities,
            final SmpSounds sounds,
            final Clock clock,
            final Scheduler mainThread) {
        this.renderer = renderer;
        this.identities = identities;
        this.sounds = sounds;
        this.clock = clock;
        this.mainThread = mainThread;
    }

    @Override
    public void planned(final Player rider, final UUID station, final String name, final double left) {
        display.planned(rider.getUniqueId(), station, name, left).ifPresent(departing -> {
            tell(rider, DEPARTING, departing);
            depart(rider);
        });
    }

    /** Strikes the departure now and twice more after it. */
    private void depart(final Player rider) {
        sounds.play(rider, Feedback.DEPARTURE);
        for (int strike = 1; strike < STRIKES; strike++) {
            final Scheduler.Task _ =
                    mainThread.after(STRIKE_SPACING.multipliedBy(strike), () -> sounds.play(rider, Feedback.DEPARTURE));
        }
    }

    @Override
    public void moved(final Player rider, final double left) {
        display.moved(rider.getUniqueId(), left);
    }

    @Override
    public void arrived(final Player rider, final UUID station, final String name) {
        display.arrived(rider.getUniqueId(), station, name, clock.millis());
        tell(rider, ARRIVED, name);
        sounds.play(rider, Feedback.SMALL_SUCCESS);
    }

    @Override
    public void ended(final Player rider) {
        display.ended(rider.getUniqueId());
    }

    /** The ride HUD line while a ride runs or holds its arrival; empty otherwise. */
    @Override
    public List<Pill.Content> render(final Player player, final Locale locale) {
        return display.view(player.getUniqueId(), clock.millis())
                .map(view -> ride(view, locale))
                .orElse(List.of());
    }

    /** The station, a bar of the way done and the metres left. */
    private List<Pill.Content> ride(final RideDisplay.View view, final Locale locale) {
        return List.of(
                Pill.Content.of(Symbol.RAIL, view.station()),
                Pill.Content.bar(view.done(), renderer.plainLine(locale, DISTANCE.with(new Left(view.metres())))));
    }

    private void tell(final Player rider, final DocumentSpec<Destination> message, final String name) {
        rider.sendActionBar(Lines.joined(
                renderer.format(identities.languageOf(rider.getUniqueId()), message.with(new Destination(name)))));
    }
}
