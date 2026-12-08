package eu.nordtal.season.steward;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.internalapi.InternalClient;
import eu.nordtal.season.internalapi.agent.AgentClient;
import eu.nordtal.season.internalapi.agent.AgentWire;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.Refused;
import eu.nordtal.season.steward.settings.SettingsRefusal;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.config.JavalinConfig;
import io.javalin.http.Context;
import io.javalin.http.HttpResponseException;
import io.javalin.http.HttpStatus;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The exceptions that get their own response instead of a bare 500. */
public final class ErrorHandlers {

    private static final Logger log = LoggerFactory.getLogger(ErrorHandlers.class);

    private ErrorHandlers() {}

    /**
     * Installs the handlers.
     *
     * @param texts Steward's bundles with the admins' overrides, which render a {@link RequestRefused}
     * @param database the database bundle with the admins' overrides, which words a {@link Refused}
     */
    public static void install(final JavalinConfig cfg, final Messages texts, final Messages database) {
        install(cfg, texts, () -> Objects.requireNonNull(database, "database"));
    }

    /** Installs the handlers using a live supplier for the database bundle. */
    public static void install(final JavalinConfig cfg, final Messages texts, final Supplier<Messages> database) {
        Objects.requireNonNull(texts, "texts");
        Objects.requireNonNull(database, "database");
        // The page recovers from SECOND_FACTOR_REQUIRED by running the ceremony and retrying the request.
        cfg.routes.exception(RequestRefused.class, (refused, ctx) -> {
            final Duration wait = refused.retryAfter();
            if (wait != null) {
                ctx.header("Retry-After", String.valueOf(wait.toSeconds()));
            }
            ctx.status(refused.status()).json(requestRefusedBody(texts, refused));
        });

        // The form marks the setting by the refusal's setting, rule and entries, and shows the error beside it.
        cfg.routes.exception(
                SettingsRefusal.class,
                (refused, ctx) -> ctx.status(422)
                        .json(new SettingsRefusal.Answer(
                                texts.format(
                                        Locales.DEFAULT,
                                        StewardTexts.TEXTS
                                                .steward()
                                                .answer()
                                                .settingsRefused(
                                                        database.get().format(Locales.DEFAULT, refused.why()))),
                                "SETTINGS_REFUSED",
                                refused.breach(),
                                refused.group(),
                                refused.generatedKeys(),
                                refused.issues())));

        cfg.routes.exception(
                Refused.class,
                (refused, ctx) -> ctx.status(409)
                        .json(Map.of(
                                "error",
                                database.get()
                                        .format(
                                                Locales.DEFAULT,
                                                refused.refusal().message()),
                                "code",
                                refused.reason().name())));

        // The agent's own refusal says whether Docker caused the failure.
        cfg.routes.exception(InternalClient.Failure.class, (failure, ctx) -> {
            log.warn("service not answering: service={} cause={}", failure.where(), failure.getMessage());
            final AgentWire.Refusal refusal = AgentClient.refusal(failure)
                    .orElseGet(() -> new AgentWire.Refusal(String.valueOf(failure.getMessage()), failure.where()));
            ctx.status(failure.status() == 0 ? 502 : failure.status())
                    .json(Map.of(
                            "error",
                            refusal.error(),
                            "where",
                            refusal.where(),
                            "detail",
                            failure.body() == null ? "" : failure.body()));
        });

        // Javalin's built-in HTTP exceptions default to plain text without Accept: application/json.
        cfg.routes.exception(HttpResponseException.class, ErrorHandlers::writeHttpException);
    }

    private static void writeHttpException(final HttpResponseException refused, final Context ctx) {
        final String message =
                refused.getMessage() == null || refused.getMessage().isBlank()
                        ? HttpStatus.forStatus(refused.getStatus()).getMessage()
                        : refused.getMessage();
        ctx.status(refused.getStatus()).json(Map.of("error", message));
    }

    private static Map<String, Object> requestRefusedBody(final Messages texts, final RequestRefused refused) {
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", texts.format(Locales.DEFAULT, refused.why()));
        if (refused.code() != null) {
            body.put("code", refused.code());
        }
        if (refused.group() != null) {
            body.put("group", refused.group());
        }
        if (refused.retryable()) {
            body.put("retryable", true);
        }
        if (refused.problems() != null) {
            body.put("problems", refused.problems());
        }
        return body;
    }
}
