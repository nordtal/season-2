package eu.nordtal.season.steward;

import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.database.update.RunSearchVocabulary;
import eu.nordtal.season.database.update.UpdateKind;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Writes Steward's frontend run search aliases from {@link RunSearchVocabulary#KIND_ALIASES}.
 *
 * {@code :steward:generateApiTypes} runs it. {@code RunSearchTermsTest} fails while the committed file differs.
 */
final class RunSearchTerms {

    static final Path TARGET = Path.of("frontend/src/lib/run-search-terms.gen.ts");

    private RunSearchTerms() {}

    static String render() {
        final StringBuilder out = new StringBuilder();
        out.append("/** English run kind search aliases from RunSearchVocabulary; written by ");
        out.append("`./gradlew :steward:generateApiTypes`. */\n");
        out.append("import type { UpdateKind } from \"@/lib/api.gen\"\n\n");
        out.append("export const RUN_KIND_SEARCH_TERMS: Partial<Record<UpdateKind, readonly string[]>> = {\n");
        for (final UpdateKind kind : UpdateKind.values()) {
            final List<String> terms = RunSearchVocabulary.KIND_ALIASES.get(kind);
            if (terms == null) {
                continue;
            }
            final String encoded = terms.stream().map(Json::encode).collect(Collectors.joining(", "));
            out.append("  ").append(kind.name()).append(": [").append(encoded).append("],\n");
        }
        out.append("}\n");
        return out.toString();
    }
}
