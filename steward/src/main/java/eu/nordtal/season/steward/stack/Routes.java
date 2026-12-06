package eu.nordtal.season.steward.stack;

import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.steward.EditorialWrites;
import eu.nordtal.season.steward.auth.Gate;
import eu.nordtal.season.steward.journal.Journaled;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.journal.Unjournaled;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.BadRequestResponse;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Registers every route of {@link StackApi} with its {@link Gate}.
 * Reads and easily undone saves use {@link Gate#KEY_HELD}. Stack settings, plugin files and backup downloads
 * require {@link Gate#KEY_FRESH}.
 */
public final class Routes {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    /**
     * The setting groups, as service/name, whose save needs a step-up.
     * They decide what the stack runs, Steward's sign-in, and the pack every player's client downloads.
     */
    @SuppressWarnings("StringConcatToTextBlock") // Error Prone 2.53.0 crashes on this existing set during incremental
    // compilation.
    private static final Set<String> FRESH_KEY_GROUPS = Set.of(
            "steward/steward",
            "steward/web",
            "steward-agent/runs",
            "proxy/pack",
            "network/prices",
            "discord-bot/access",
            "network/players",
            "network/backup");

    private Routes() {}

    static void register(
            final StackApi api, final JavalinConfig config, final Caller caller, final EditorialWrites editorial) {
        serviceRoutes(api, config, caller);
        consoleRoute(api, config, caller);
        messageRoutes(api, config, caller, editorial);
        documentRoutes(api, config, caller, editorial);
        settingRoutes(api, config, caller);
        hostRoutes(api, config, caller);
        pluginRoutes(api, config, caller);
        availableRoute(api, config);
    }

    /** Registers the service table, one service's row and its live log. */
    private static void serviceRoutes(final StackApi api, final JavalinConfig config, final Caller caller) {
        config.routes.get("/api/services", ctx -> ctx.json(api.serviceTable()), Gate.KEY_HELD);
        config.routes.get("/api/topology", ctx -> ctx.json(api.network()), Gate.KEY_HELD);

        config.routes.get(
                "/api/services/{name}",
                ctx -> ctx.json(api.service(ctx.pathParam("name"))
                        .orElseThrow(() -> new RequestRefused(404, ANSWER.noService(ctx.pathParam("name"))))),
                Gate.KEY_HELD);

        config.routes.sse(
                "/api/services/{name}/logs",
                client -> {
                    if (!caller.stillSignedIn(client.ctx())) {
                        client.sendEvent("session-ended", LogFollows.SIGNED_OUT);
                        client.close();
                        return;
                    }
                    api.logFollows.serve(
                            client, client.ctx().pathParam("name"), () -> caller.stillSignedIn(client.ctx()));
                },
                Gate.KEY_HELD);
    }

    /** Registers the route that types one line into a server's console. The answer appears in the service log. */
    private static void consoleRoute(final StackApi api, final JavalinConfig config, final Caller caller) {
        config.routes.post(
                "/api/services/{name}/console",
                ctx -> {
                    final StackApi.ConsoleLine body = ctx.bodyAsClass(StackApi.ConsoleLine.class);
                    if (body == null || body.command() == null || body.command().isBlank()) {
                        throw new BadRequestResponse("command is the line to type");
                    }
                    final String stripped = body.command().strip();
                    final AgentWire.ConsoleReceipt receipt =
                            api.console(ctx.pathParam("name"), stripped, caller.actor(ctx), body.commandId());
                    if (!receipt.duplicate()) {
                        Journaling.line(ctx, new JournalDetail.ConsoleTyped(ctx.pathParam("name"), stripped));
                    }
                    ctx.status(202)
                            .json(new ConsoleSent(
                                    stripped,
                                    "the answer appears in this service's log",
                                    receipt.commandId(),
                                    receipt.status(),
                                    receipt.duplicate()));
                },
                Gate.KEY_FRESH,
                Journaled.as(JournalAction.CONSOLE));
    }

    /** Registers the routes for the setting groups, their descriptors and their save. */
    private static void settingRoutes(final StackApi api, final JavalinConfig config, final Caller caller) {
        config.routes.get("/api/descriptors", ctx -> ctx.json(api.agent.descriptors()), Gate.KEY_HELD);
        config.routes.get("/api/setting-groups", ctx -> api.settings.list(ctx), Gate.KEY_HELD);
        config.routes.put(
                "/api/setting-groups",
                ctx -> {
                    final var items = api.settings.parseBatch(ctx.body());
                    for (final var item : items) {
                        if (needsFreshKeyForSettings(item.service(), item.name())) {
                            caller.requireFreshKey(ctx);
                            break;
                        }
                    }
                    final var saved = api.settings.saveBatch(items, caller.actor(ctx));
                    for (final var item : items) {
                        Journaling.line(ctx, new JournalDetail.SettingsSaved(item.service(), item.name()));
                    }
                    ctx.json(saved);
                },
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_SETTINGS));
        config.routes.get("/api/setting-groups/{service}/{name}", ctx -> api.settings.one(ctx), Gate.KEY_HELD);
        config.routes.put(
                "/api/setting-groups/{service}/{name}",
                ctx -> {
                    final String service = ctx.pathParam("service");
                    final String group = ctx.pathParam("name");
                    if (needsFreshKeyForSettings(service, group)) {
                        caller.requireFreshKey(ctx);
                    }
                    api.settings.save(ctx, caller.actor(ctx));
                    Journaling.line(ctx, new JournalDetail.SettingsSaved(service, group));
                },
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_SETTINGS));
    }

    static boolean needsFreshKeyForSettings(final String service, final String group) {
        return FRESH_KEY_GROUPS.contains(service + "/" + group);
    }

    /** Registers the routes for message bundles and the search over every translation. */
    private static void messageRoutes(
            final StackApi api, final JavalinConfig config, final Caller caller, final EditorialWrites editorial) {
        config.routes.get("/api/messages", api.messages::list, Gate.KEY_HELD);
        config.routes.get("/api/message-versions", api.messages::versions, Gate.KEY_HELD);
        config.routes.get("/api/message-fallbacks", api.messages::fallbacks, Gate.KEY_HELD);
        config.routes.get("/api/message-check", api.messages::check, Gate.KEY_HELD);
        config.routes.get("/api/message-syntax", api.messages::syntax, Gate.KEY_HELD);
        // Draws a change of building blocks for the admin alone and changes nothing.
        config.routes.post(
                "/api/message-changes", api.messages::blockChanges, Gate.KEY_HELD, Unjournaled.SHOWN_TO_ONESELF);
        config.routes.put(
                "/api/messages",
                editorial.lock(ctx -> {
                    for (final String bundle : api.messages.save(ctx, caller.actor(ctx))) {
                        Journaling.line(ctx, new JournalDetail.MessagesSaved(bundle));
                    }
                }),
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_MESSAGES));
        config.routes.get("/api/translation-search", api.translationSearch::serve, Gate.KEY_HELD);
        config.routes.get("/api/translation-blocks", api.translationBlocks::list, Gate.KEY_HELD);
        config.routes.put(
                "/api/translation-blocks/{key}",
                editorial.lock(ctx -> Journaling.line(
                        ctx, new JournalDetail.MessagesSaved(api.translationBlocks.save(ctx, caller.actor(ctx))))),
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_MESSAGES));
        config.routes.delete(
                "/api/translation-blocks/{key}",
                editorial.lock(ctx -> Journaling.line(
                        ctx, new JournalDetail.MessagesSaved(api.translationBlocks.remove(ctx, caller.actor(ctx))))),
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_MESSAGES));
        config.routes.get("/api/translation-blocks/{key}/versions", api.translationBlocks::versions, Gate.KEY_HELD);
        config.routes.post(
                "/api/translation-blocks/{key}/versions/{id}/restore",
                editorial.lock(ctx -> Journaling.line(
                        ctx, new JournalDetail.MessagesSaved(api.translationBlocks.restore(ctx, caller.actor(ctx))))),
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_MESSAGES));
    }

    /** Registers the routes for Discord and game documents. */
    private static void documentRoutes(
            final StackApi api, final JavalinConfig config, final Caller caller, final EditorialWrites editorial) {
        config.routes.get("/api/documents", api.documents::list, Gate.KEY_HELD);
        config.routes.put(
                "/api/documents/{namespace}/{name}",
                editorial.lock(ctx -> Journaling.line(
                        ctx, new JournalDetail.MessagesSaved(api.documents.save(ctx, caller.actor(ctx))))),
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_MESSAGES));
        config.routes.delete(
                "/api/documents/{namespace}/{name}",
                editorial.lock(ctx -> Journaling.line(
                        ctx, new JournalDetail.MessagesSaved(api.documents.reset(ctx, caller.actor(ctx))))),
                Gate.KEY_HELD,
                Journaled.as(JournalAction.SAVE_MESSAGES));
        config.routes.get("/api/documents/{namespace}/{name}/versions", api.documents::versions, Gate.KEY_HELD);
        config.routes.post(
                "/api/document-images",
                ctx -> api.documents.upload(ctx, caller.actor(ctx)),
                Gate.KEY_HELD,
                Unjournaled.SHOWN_ONCE_SAVED);
        config.routes.get("/api/document-images/{id}", api.documents::image, Gate.KEY_HELD);
        // Draws a draft for the admin alone and changes nothing.
        config.routes.post("/api/documents/render", api.documents::render, Gate.KEY_HELD, Unjournaled.SHOWN_TO_ONESELF);
    }

    /** Registers the routes for the host numbers, the schedule, the backups and the action feed. */
    private static void hostRoutes(final StackApi api, final JavalinConfig config, final Caller caller) {
        config.routes.get("/api/host", ctx -> ctx.json(api.hostNumbers()), Gate.KEY_HELD);

        config.routes.get("/api/schedule", ctx -> ctx.json(api.schedule()), Gate.KEY_HELD);

        config.routes.get("/api/backups", ctx -> ctx.json(api.backupCatalogue()), Gate.KEY_HELD);
        config.routes.get("/api/backups/summary", ctx -> ctx.json(api.backupSummary()), Gate.KEY_HELD);

        config.routes.get(
                "/api/backups/{name}/download",
                ctx -> {
                    final String name = ctx.pathParam("name");
                    ctx.header("Cache-Control", "no-store");
                    final @Nullable Long bytes = api.download(ctx, name);
                    Journaling.line(ctx, new JournalDetail.BackupDownloaded(name, bytes));
                },
                Gate.KEY_FRESH,
                Journaled.as(JournalAction.DOWNLOAD_BACKUP));

        config.routes.post(
                "/api/backups/{name}/restore",
                ctx -> api.restore(ctx, caller.actor(ctx)),
                Gate.KEY_FRESH,
                Journaled.as(JournalAction.REQUEST_RUN));
    }

    /** Registers the routes for the plugins of one Minecraft server and the Modrinth search. */
    private static void pluginRoutes(final StackApi api, final JavalinConfig config, final Caller caller) {
        config.routes.get("/api/services/{name}/plugins", ctx -> api.plugins.list(ctx), Gate.KEY_HELD);
        config.routes.get("/api/services/{name}/plugins/search", ctx -> api.plugins.search(ctx), Gate.KEY_HELD);
        config.routes.post(
                "/api/services/{name}/plugins",
                ctx -> {
                    final AgentWire.PluginAdded added = api.plugins.add(ctx, caller.actor(ctx));
                    Journaling.line(ctx, new JournalDetail.PluginAdded(ctx.pathParam("name"), added.artifact()));
                },
                Gate.KEY_FRESH,
                Journaled.as(JournalAction.ADD_PLUGIN));
        config.routes.get("/api/services/{name}/plugin-files", ctx -> api.plugins.files(ctx), Gate.KEY_HELD);
        config.routes.get("/api/services/{name}/plugin-file", ctx -> api.plugins.file(ctx), Gate.KEY_HELD);
        // A file is saved like a settings group, and the journal names it by its folder and path.
        config.routes.put(
                "/api/services/{name}/plugin-file",
                ctx -> {
                    final AgentWire.PluginFile file =
                            api.plugins.save(ctx, caller.actor(ctx)).file();
                    Journaling.line(
                            ctx, new JournalDetail.SettingsSaved(file.service(), file.plugin() + "/" + file.path()));
                },
                Gate.KEY_FRESH,
                Journaled.as(JournalAction.SAVE_SETTINGS));
        config.routes.delete(
                "/api/services/{name}/plugins/{artifact}",
                ctx -> api.plugins.remove(ctx, caller.actor(ctx)),
                Gate.KEY_FRESH,
                Journaled.as(JournalAction.REMOVE_PLUGIN));
    }

    /** Registers the update preview, check attempt and legacy available routes before /api/updates/{id}. */
    private static void availableRoute(final StackApi api, final JavalinConfig config) {
        // Javalin matches in registration order, so these precede /api/updates/{id}, which Updates registers.
        config.routes.get(
                "/api/updates/available",
                ctx -> {
                    final Refreshed<AgentWire.Resolve> available = api.available;
                    if (available == null) {
                        throw new RequestRefused(
                                503, StewardTexts.TEXTS.steward().answer().noSources());
                    }
                    if (ctx.queryParam("refresh") != null) {
                        available.invalidate();
                    }
                    ctx.json(available.get());
                },
                Gate.KEY_HELD);
        config.routes.get(
                "/api/updates/preview",
                ctx -> {
                    final @Nullable String service = api.validatePreviewService(ctx.queryParam("service"));
                    final UpdateChecks checks = requireUpdateChecks(api);
                    ctx.json(checks.preview(service));
                },
                Gate.KEY_HELD);
        config.routes.post(
                "/api/updates/checks",
                ctx -> {
                    final UpdateChecks.@Nullable StartCheck body =
                            ctx.body().isBlank() ? null : ctx.bodyAsClass(UpdateChecks.StartCheck.class);
                    final @Nullable String raw =
                            body != null && body.service() != null ? body.service() : ctx.queryParam("service");
                    final @Nullable String service = api.validatePreviewService(raw);
                    final UpdateChecks checks = requireUpdateChecks(api);
                    ctx.status(202).json(checks.startOrJoin(service));
                },
                Gate.KEY_HELD,
                Unjournaled.SHOWN_TO_ONESELF);
        config.routes.get(
                "/api/updates/checks/{id}",
                ctx -> {
                    final UpdateChecks checks = requireUpdateChecks(api);
                    final String id = ctx.pathParam("id");
                    ctx.json(checks.attempt(id).orElseThrow(() -> new RequestRefused(404, ANSWER.noRequest(id))));
                },
                Gate.KEY_HELD);
    }

    private static UpdateChecks requireUpdateChecks(final StackApi api) {
        final UpdateChecks checks = api.updateChecks;
        if (checks == null) {
            throw new RequestRefused(503, StewardTexts.TEXTS.steward().answer().noSources());
        }
        return checks;
    }

    /**
     * The answer to a console line.
     *
     * @param where the place where the answer shows
     */
    public record ConsoleSent(
            String sent,
            String where,
            @Nullable String commandId,
            AgentWire.ConsoleReceiptStatus status,
            boolean duplicate) {

        public ConsoleSent(final String sent, final String where) {
            this(sent, where, null, AgentWire.ConsoleReceiptStatus.HANDED_OFF, false);
        }
    }
}
