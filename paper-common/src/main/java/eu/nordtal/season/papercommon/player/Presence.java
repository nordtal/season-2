package eu.nordtal.season.papercommon.player;

import com.destroystokyo.paper.event.player.PlayerConnectionCloseEvent;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.access.AdminOperators;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import io.papermc.paper.event.player.PlayerServerFullCheckEvent;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.slf4j.Logger;

/** The beginning and end of a session: identity at pre-login, operator at join, everything dropped at quit. */
public final class Presence implements Listener {

    /** English only by necessity: without the identity there is no language to read. */
    static final DocumentSpec<DocumentSpec.None> DATABASE_UNREACHABLE = DocumentSpec.game(
                    "paper-common", "database-unreachable", "Login", DocumentSpec.Shape.KICK_SCREEN)
            .titled("Progress cannot be loaded");

    private final Executor mainThread;
    private final Identities identities;
    private final AdminOperators operators;
    private final MessageRenderer renderer;
    private final boolean refusesWithoutIdentity;
    private final Consumer<Player> languageKnown;
    private final Logger logger;
    private final Set<UUID> joined = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> awaitingJoin = new ConcurrentHashMap<>();
    private final QuitCloses quitCloses = new QuitCloses();

    public Presence(
            final Plugin plugin,
            final Identities identities,
            final AdminOperators operators,
            final MessageRenderer renderer,
            final boolean refusesWithoutIdentity,
            final Consumer<Player> languageKnown,
            final Logger logger) {
        this(
                PaperScheduler.of(Objects.requireNonNull(plugin, "plugin"))::onMain,
                identities,
                operators,
                renderer,
                refusesWithoutIdentity,
                languageKnown,
                logger);
    }

    Presence(
            final Executor mainThread,
            final Identities identities,
            final AdminOperators operators,
            final MessageRenderer renderer,
            final boolean refusesWithoutIdentity,
            final Consumer<Player> languageKnown,
            final Logger logger) {
        this.mainThread = Objects.requireNonNull(mainThread, "mainThread");
        this.identities = Objects.requireNonNull(identities, "identities");
        this.operators = Objects.requireNonNull(operators, "operators");
        this.renderer = Objects.requireNonNull(renderer, "renderer");
        this.refusesWithoutIdentity = refusesWithoutIdentity;
        this.languageKnown = Objects.requireNonNull(languageKnown, "languageKnown");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Reads the identity at pre-login. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(final AsyncPlayerPreLoginEvent event) {
        onPreLogin(
                event.getUniqueId(),
                event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED,
                reason -> event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, reason));
    }

    void onPreLogin(final UUID id, final boolean allowed, final Consumer<Component> disallow) {
        if (!allowed) {
            return;
        }
        final PlayerId player = PlayerId.of(id);
        try {
            identities.load(player);
            awaitingJoin.merge(id, 1, Integer::sum);
        } catch (final RuntimeException failure) {
            if (!refusesWithoutIdentity) {
                logger.warn("identity unreadable, player held as unknown: uuid={}", player, failure);
                identities.holdUnknown(player);
                awaitingJoin.merge(id, 1, Integer::sum);
                return;
            }
            logger.error("login refused, database unreachable: uuid={}", player, failure);
            disallow.accept(renderer.format(Locale.ENGLISH, Sent.of(DATABASE_UNREACHABLE)));
        }
    }

    /** Lets an admin join a full server. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onFullCheck(final PlayerServerFullCheckEvent event) {
        final UUID id = event.getPlayerProfile().getId();
        if (!event.isAllowed() && id != null && identities.isAdmin(PlayerId.of(id))) {
            event.allow(true);
        }
    }

    /** Grants operator from the held flag and calls {@code languageKnown} once every join handler ran. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(final PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        final UUID id = player.getUniqueId();
        joined.add(id);
        awaitingJoin.remove(id);
        operators.onJoin(id, identities.of(player).admin());
        mainThread.execute(() -> {
            if (player.isOnline()) {
                languageKnown.accept(player);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLoginOutcome(final AsyncPlayerPreLoginEvent event) {
        onPreLoginOutcome(event.getUniqueId(), event.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED);
    }

    void onPreLoginOutcome(final UUID id, final boolean allowed) {
        if (!allowed) {
            forgetAborted(id);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(final PlayerQuitEvent event) {
        final UUID id = event.getPlayer().getUniqueId();
        joined.remove(id);
        quitCloses.record(id);
        operators.onQuit(id);
        identities.forget(PlayerId.of(id));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onConnectionClose(final PlayerConnectionCloseEvent event) {
        final UUID id = event.getPlayerUniqueId();
        if (quitCloses.consume(id)) {
            return;
        }
        forgetAborted(id);
    }

    private void forgetAborted(final UUID id) {
        final boolean[] droppedLast = {false};
        awaitingJoin.computeIfPresent(id, (ignored, count) -> {
            if (count <= 1) {
                droppedLast[0] = true;
                return null;
            }
            return count - 1;
        });
        if (droppedLast[0] && !joined.contains(id)) {
            identities.forget(PlayerId.of(id));
        }
    }
}
