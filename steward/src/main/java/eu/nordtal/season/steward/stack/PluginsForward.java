package eu.nordtal.season.steward.stack;

import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.inbox.StewardRequest;
import eu.nordtal.season.database.setting.RestartMarkStore;
import eu.nordtal.season.database.update.UpdateDirectory;
import eu.nordtal.season.database.update.UpdateKind;
import eu.nordtal.season.database.update.UpdateRequest;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.steward.journal.Journaling;
import eu.nordtal.season.steward.settings.Reloading;
import eu.nordtal.season.steward.settings.SettingsApi;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.io.StringReader;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;

/** Forwards the plugins of one server, their search, install and raw validated config files to steward-agent. */
public final class PluginsForward {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();
    private static final StewardTexts.Steward.Said ANSWERED =
            StewardTexts.TEXTS.steward().said();

    private final AgentClient agent;
    private final UpdateDirectory updates;
    private volatile SettingsApi.RestartMarker restartMarker;

    public PluginsForward(final AgentClient agent, final UpdateDirectory updates) {
        this(agent, updates, SettingsApi.RestartMarker.NOOP);
    }

    public PluginsForward(
            final AgentClient agent, final UpdateDirectory updates, final SettingsApi.RestartMarker restartMarker) {
        this.agent = agent;
        this.updates = updates;
        this.restartMarker = Objects.requireNonNull(restartMarker, "restartMarker");
    }

    /** Binds the restart marker notified after a plugin config file save succeeds. */
    void bindRestartMarker(final SettingsApi.RestartMarker restartMarker) {
        this.restartMarker = Objects.requireNonNull(restartMarker, "restartMarker");
    }

    void list(final Context ctx) {
        ctx.json(agent.plugins(service(ctx)));
    }

    void search(final Context ctx) {
        ctx.json(agent.searchPlugins(service(ctx), Objects.requireNonNullElse(ctx.queryParam("q"), "")));
    }

    /** {@code POST /api/services/{name}/plugins} adds a plugin row. */
    AgentWire.PluginAdded add(final Context ctx, final Actor by) {
        final AgentWire.PluginAsk ask = ctx.bodyAsClass(AgentWire.PluginAsk.class);
        if (ask == null) {
            throw new BadRequestResponse("the body is the Modrinth project to install");
        }
        final AgentWire.PluginAdded added = agent.addPlugin(service(ctx), new AgentWire.AddPlugin(ask, by));
        ctx.status(201).json(added);
        return added;
    }

    /** The answer to {@code DELETE /api/services/{name}/plugins/{artifact}}. */
    public record RemovalAsked(long id, UpdateKind kind, String artifact) {}

    /** {@code DELETE /api/services/{name}/plugins/{artifact}} writes a REMOVE_PLUGIN run request. */
    void remove(final Context ctx, final Actor actor) {
        final String artifact = ctx.pathParam("artifact");
        final UpdateRequest written;
        try {
            written = updates.submit(
                    new StewardRequest.RemovePlugin(artifact), List.of(service(ctx)), actor, Duration.ZERO);
        } catch (final IllegalArgumentException malformed) {
            throw new BadRequestResponse(malformed.getMessage());
        }
        Journaling.line(ctx, new JournalDetail.PluginRemoved(written.id(), service(ctx), artifact));
        ctx.status(202).json(new RemovalAsked(written.id(), written.kind(), artifact));
    }

    void files(final Context ctx) {
        ctx.json(agent.pluginFiles(service(ctx)));
    }

    /** A plugin file as the browser opens it: its raw text and revision for comment-preserving editing. */
    public record PluginFileView(AgentWire.PluginFile file, String text, String revision) {}

    void file(final Context ctx) {
        final AgentWire.PluginFileDocument document = agent.pluginFile(service(ctx), plugin(ctx), path(ctx));
        ctx.json(new PluginFileView(document.file(), document.text(), document.revision()));
    }

    /** The body of a plugin file's save: the whole text and the revision it was edited from. */
    public record PluginFileEdit(String text, String revision) {}

    /** A saved plugin file, which its server reads at its next start. */
    public record PluginFileSaved(AgentWire.PluginFile file, String revision, Reloading reload) {}

    /**
     * {@code PUT /api/services/{name}/plugin-file} validates YAML/JSON syntax and writes the file.
     *
     * A file changed on disk since {@code revision} is a 409.
     */
    PluginFileSaved save(final Context ctx, final Actor by) {
        final PluginFileEdit edit = ctx.bodyAsClass(PluginFileEdit.class);
        // Gson leaves a missing field null whatever the record declares.
        if (edit == null || edit.revision() == null || edit.text() == null) {
            throw new BadRequestResponse("the body is the file's text and the revision it was edited from");
        }
        validateSyntax(path(ctx), edit.text());
        final AgentWire.PluginFileSaved written;
        try {
            written = agent.savePluginFile(
                    service(ctx),
                    plugin(ctx),
                    path(ctx),
                    new AgentWire.PluginFileSave(edit.text(), edit.revision(), by));
        } catch (final InternalClient.Failure refused) {
            // The agent's own 409 would read as the agent being down.
            if (refused.status() != 409) {
                throw refused;
            }
            throw changedOnDisk(ctx);
        }
        final String targetService = service(ctx);
        restartMarker.mark(targetService, RestartMarkStore.SourceKind.PLUGIN_FILE, plugin(ctx) + "/" + path(ctx), by);
        final PluginFileSaved saved = new PluginFileSaved(
                written.file(),
                written.revision(),
                Reloading.restartRequired(ANSWERED.setting(false, targetService, false)));
        ctx.json(saved);
        return saved;
    }

    /** Validates YAML and JSON syntax before writing, throwing a 400 naming the line and column on error. */
    static void validateSyntax(final String path, final String text) {
        final String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".yml") || lower.endsWith(".yaml")) {
            final LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            try {
                for (final var _ : new Yaml(options).composeAll(new StringReader(text))) {
                    // Drain every document so syntax errors in later documents are caught.
                }
            } catch (final MarkedYAMLException invalid) {
                final Mark mark =
                        invalid.getProblemMark() != null ? invalid.getProblemMark() : invalid.getContextMark();
                final String location = mark == null
                        ? ""
                        : "at line " + (mark.getLine() + 1) + ", column " + (mark.getColumn() + 1) + ": ";
                final String problem =
                        invalid.getProblem() != null ? invalid.getProblem() : String.valueOf(invalid.getMessage());
                throw new RequestRefused(400, ANSWER.invalidConfigFile("YAML", location + problem));
            } catch (final YAMLException invalid) {
                throw new RequestRefused(400, ANSWER.invalidConfigFile("YAML", String.valueOf(invalid.getMessage())));
            }
        } else if (lower.endsWith(".json")) {
            try {
                final var _ = JsonParser.parseString(text);
            } catch (final JsonSyntaxException invalid) {
                final Throwable cause = invalid.getCause() != null ? invalid.getCause() : invalid;
                throw new RequestRefused(400, ANSWER.invalidConfigFile("JSON", formatJsonError(cause.getMessage())));
            }
        }
    }

    /** Strips Gson's internal troubleshooting URL, lenient hint and JSON path so the alert reads cleanly. */
    static String formatJsonError(final @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return "malformed JSON";
        }
        final String cleaned = raw.replaceAll("\\s*See https?://\\S+", "")
                .replaceAll("\\s+path\\s+\\S+", "")
                .replaceFirst("^Use JsonReader\\.setStrictness\\([^)]*\\) to accept\\s+", "")
                .trim();
        return cleaned.isEmpty() ? "malformed JSON" : cleaned;
    }

    private static RequestRefused changedOnDisk(final Context ctx) {
        return new RequestRefused(409, ANSWER.settingsChanged(service(ctx), plugin(ctx) + "/" + path(ctx)));
    }

    private static String plugin(final Context ctx) {
        return required(ctx, "plugin");
    }

    private static String path(final Context ctx) {
        return required(ctx, "path");
    }

    private static String required(final Context ctx, final String name) {
        final String value = ctx.queryParam(name);
        if (value == null || value.isBlank()) {
            throw new BadRequestResponse("?" + name + "= names the file");
        }
        return value;
    }

    private static String service(final Context ctx) {
        final String service = ctx.pathParam("name");
        if (!service.matches("[a-z0-9][a-z0-9-]{0,62}")) {
            throw new BadRequestResponse("\"" + service + "\" is not a service name");
        }
        return service;
    }
}
