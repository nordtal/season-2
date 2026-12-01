package eu.nordtal.season.steward.texts;

import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.AdminTexts;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.CheckMessages;
import eu.nordtal.season.messages.MessageJson;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.spec.MessageSchema;
import eu.nordtal.season.messages.text.MessageSyntaxException;
import eu.nordtal.season.messages.text.MessageText;
import eu.nordtal.season.messages.text.NodeJson;
import io.javalin.http.Context;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Serves live admin, building-block and snippet trees over {@code /api/texts}; static UI chrome stays in code. */
public final class WebTexts {

    /** The bundles of the page: the Steward texts, the admin texts and the validator messages. */
    public static final List<Class<?>> SPECS = List.of(StewardTexts.class, AdminTexts.class, CheckMessages.class);

    private static final Set<String> ADMIN_KEYS = MessageSchema.entries(AdminTexts.class).stream()
            .map(MessageSchema.Entry::key)
            .collect(Collectors.toUnmodifiableSet());

    private static final List<String> BLOCK_PREFIXES = List.of("terms.", "values.", "snippets.");

    private final Messages messages;

    private WebTexts(final Messages messages) {
        this.messages = messages;
    }

    public static WebTexts load() {
        return new WebTexts(load(WebTexts.class.getClassLoader()));
    }

    /** Loads the bundles from {@code loader}. */
    public static Messages load(final ClassLoader loader) {
        return Messages.load(
                loader,
                SPECS.stream()
                        .map(spec -> "messages/" + MessageSchema.bundle(spec))
                        .toList(),
                Locales.DEFAULT);
    }

    public Messages messages() {
        return messages;
    }

    /** {@code GET /api/texts} answers live admin, terms, values and admin building-block trees only. */
    public void serve(final Context ctx) {
        ctx.json(liveTexts(messages));
    }

    /** Returns only live admin, terms, values and snippet trees, excluding static steward and check keys. */
    static Map<String, List<List<Object>>> liveTexts(final Messages messages) {
        final Map<String, List<List<Object>>> live = new TreeMap<>();
        MessageJson.texts(messages, Locales.DEFAULT).forEach((key, variants) -> {
            if (isLive(key)) {
                live.put(key, variants);
            }
        });
        for (final AdminBlock block : messages.blockCatalog().adminBlocks()) {
            final String source = block.text(Locales.DEFAULT_TAG);
            if (source != null) {
                try {
                    live.put(
                            block.key(),
                            List.of(NodeJson.of(MessageText.parse(source, false).nodes())));
                } catch (final MessageSyntaxException unreadable) {
                    live.put(
                            block.key(),
                            List.of(NodeJson.of(
                                    MessageText.verbatim(source, false).nodes())));
                }
            }
        }
        return live;
    }

    private static boolean isLive(final String key) {
        return ADMIN_KEYS.contains(key) || BLOCK_PREFIXES.stream().anyMatch(key::startsWith);
    }
}
