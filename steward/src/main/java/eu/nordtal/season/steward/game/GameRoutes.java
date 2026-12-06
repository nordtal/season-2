package eu.nordtal.season.steward.game;

import eu.nordtal.season.steward.EditorialWrites;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.journal.Unjournaled;
import io.javalin.config.JavalinConfig;

/**
 * Registers the routes that ask a game server or the bot, and the game data they are drawn with.
 * The interface holds no connection to a server: each route writes or reads a request in a server's inbox.
 */
public final class GameRoutes {

    private GameRoutes() {}

    public static void register(
            final JavalinConfig cfg,
            final CommandApi commands,
            final GameActions games,
            final Inventories inventories,
            final Announcements announcements,
            final GameDataRoutes gameData,
            final ConsoleCommands consoleCommands,
            final EditorialWrites editorial) {
        cfg.routes.get("/api/commands/{id}", commands::outcome, Gate.KEY_HELD);
        cfg.routes.delete("/api/commands/{id}", commands::withdraw, Gate.KEY_HELD, Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.get("/api/smp/capture", commands::captureReadiness, Gate.KEY_HELD);
        cfg.routes.post(
                "/api/smp/take-in",
                ctx -> GameActions.answer(ctx, commands.takeIn(ctx)),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.post(
                "/api/smp/take-position",
                ctx -> GameActions.answer(ctx, commands.takePosition(ctx)),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.post(
                "/api/smp/area-editor",
                ctx -> GameActions.answer(ctx, commands.editAreas(ctx)),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.post(
                "/api/smp/area-draft",
                ctx -> GameActions.answer(ctx, commands.areaDraft(ctx)),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.post(
                "/api/smp/spawn-exceptions-editor",
                ctx -> GameActions.answer(ctx, commands.editSpawnExceptions(ctx)),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_ONCE_SAVED);
        cfg.routes.post(
                "/api/smp/spawn-exceptions-draft",
                ctx -> GameActions.answer(ctx, commands.spawnExceptionDraft(ctx)),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_ONCE_SAVED);

        // These routes read the same rows by their target instead of by command name.
        cfg.routes.get("/api/smp/track", games::track, Gate.KEY_HELD);
        cfg.routes.get("/api/smp/milestones-editor", games::milestonesEditor, Gate.KEY_HELD);
        cfg.routes.post("/api/smp/objective", games::completeObjective, Gate.KEY_FRESH, Unjournaled.IN_THE_CHANGE);
        cfg.routes.post("/api/smp/milestone", games::unlockMilestone, Gate.KEY_FRESH, Unjournaled.IN_THE_CHANGE);
        cfg.routes.post("/api/smp/track/reset", games::resetTrack, Gate.KEY_FRESH, Unjournaled.IN_THE_CHANGE);
        cfg.routes.post("/api/people/{id}/aura", games::setAura, Gate.KEY_HELD, Unjournaled.IN_THE_CHANGE);
        cfg.routes.post("/api/people/{id}/spins", games::setSpins, Gate.KEY_HELD, Unjournaled.IN_THE_CHANGE);
        inventories.register(cfg);
        cfg.routes.get("/api/hunger-games/round", games::round, Gate.KEY_HELD);
        cfg.routes.post("/api/hunger-games/start", games::startRound, Gate.KEY_HELD, Unjournaled.IN_THE_CHANGE);
        registerAnnouncements(cfg, announcements, editorial);
        cfg.routes.post(
                "/api/announcements/{id}/test",
                ctx -> GameActions.answer(ctx, commands.preview(ctx, announcements.test(ctx))),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_TO_ONESELF);
        cfg.routes.get("/api/game-data", gameData::read, Gate.KEY_HELD);
        cfg.routes.get("/api/game-data/{version}/icons.png", gameData::icons, Gate.KEY_HELD);
        cfg.routes.get("/api/services/{name}/commands", consoleCommands::tree, Gate.KEY_HELD);
    }

    private static void registerAnnouncements(
            final JavalinConfig cfg, final Announcements announcements, final EditorialWrites editorial) {
        cfg.routes.get("/api/announcements", announcements::list, Gate.KEY_HELD);
        cfg.routes.get("/api/announcements/{id}", announcements::read, Gate.KEY_HELD);
        cfg.routes.post("/api/announcements", editorial.lock(announcements::create), Gate.KEY_HELD, Unjournaled.DRAFT);
        cfg.routes.put(
                "/api/announcements/{id}", editorial.lock(announcements::change), Gate.KEY_HELD, Unjournaled.DRAFT);
        cfg.routes.delete(
                "/api/announcements/{id}", editorial.lock(announcements::delete), Gate.KEY_HELD, Unjournaled.DRAFT);
        cfg.routes.post(
                "/api/announcements/{id}/cancel",
                editorial.lock(announcements::cancel),
                Gate.KEY_HELD,
                Unjournaled.DRAFT);
        cfg.routes.post(
                "/api/announcements/{id}/duplicate",
                editorial.lock(announcements::duplicate),
                Gate.KEY_HELD,
                Unjournaled.DRAFT);
        cfg.routes.put(
                "/api/announcements/{id}/schedule",
                editorial.lock(announcements::schedule),
                Gate.KEY_FRESH,
                Unjournaled.DRAFT);
        cfg.routes.post(
                "/api/announcements/{id}/send",
                editorial.lock(announcements::send),
                Gate.KEY_FRESH,
                Unjournaled.IN_THE_CHANGE);
        cfg.routes.post(
                "/api/announcements/{id}/edit",
                editorial.lock(announcements::edit),
                Gate.KEY_FRESH,
                Unjournaled.IN_THE_CHANGE);
        cfg.routes.post(
                "/api/announcements/{id}/inspect", announcements::inspect, Gate.KEY_HELD, Unjournaled.SHOWN_TO_ONESELF);
        cfg.routes.post(
                "/api/announcement-templates",
                editorial.lock(announcements::createTemplate),
                Gate.KEY_HELD,
                Unjournaled.DRAFT);
        cfg.routes.put(
                "/api/announcement-templates/{id}",
                editorial.lock(announcements::changeTemplate),
                Gate.KEY_HELD,
                Unjournaled.DRAFT);
        cfg.routes.delete(
                "/api/announcement-templates/{id}",
                editorial.lock(announcements::deleteTemplate),
                Gate.KEY_HELD,
                Unjournaled.DRAFT);
    }
}
