package eu.nordtal.season.steward.messages;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import eu.nordtal.season.common.json.Json;
import eu.nordtal.season.common.language.Locales;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.steward.texts.RequestRefused;
import eu.nordtal.season.steward.texts.StewardTexts;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.Context;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Optimistic revision hashes and request-body parsers for messages and documents. */
final class TextRevisions {

    private static final StewardTexts.Steward.Answer ANSWER =
            StewardTexts.TEXTS.steward().answer();

    private TextRevisions() {}

    /** One parsed document save request with an optional optimistic revision hash. */
    record DocumentSave(Document document, @Nullable String revision) {}

    /** Computes a deterministic SHA-256 revision hash over stored message overrides. */
    static String ofOverrides(final List<MessageOverride> rows) {
        final List<MessageOverride> sorted = rows.stream()
                .sorted(Comparator.comparing(MessageOverride::bundle)
                        .thenComparing(MessageOverride::key)
                        .thenComparing(MessageOverride::language)
                        .thenComparingInt(MessageOverride::variant))
                .toList();
        final StringBuilder payload = new StringBuilder();
        for (final MessageOverride row : sorted) {
            payload.append(row.bundle())
                    .append('\0')
                    .append(row.key())
                    .append('\0')
                    .append(row.language())
                    .append('\0')
                    .append(row.variant())
                    .append('\0')
                    .append(row.text())
                    .append('\n');
        }
        return sha256(payload.toString());
    }

    /** Returns whether every expected bundle revision matches {@code current}. */
    static boolean overridesMatch(final Map<String, String> expected, final List<MessageOverride> current) {
        if (expected.isEmpty()) {
            return true;
        }
        final Map<String, List<MessageOverride>> byBundle = new HashMap<>();
        for (final MessageOverride row : current) {
            byBundle.computeIfAbsent(row.bundle(), ignored -> new ArrayList<>()).add(row);
        }
        for (final Map.Entry<String, String> entry : expected.entrySet()) {
            final String actual = ofOverrides(byBundle.getOrDefault(entry.getKey(), List.of()));
            if (!actual.equals(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    /** Reads expected per-bundle revisions from {@code body} or {@code If-Match}. */
    static Map<String, String> expectedBundleRevisions(
            final JsonObject body, final @Nullable String ifMatch, final List<String> touchedBundles) {
        final Map<String, String> result = new LinkedHashMap<>();
        final JsonElement revisions = body.get("revisions");
        if (revisions != null && !revisions.isJsonNull()) {
            if (!revisions.isJsonObject()) {
                throw new BadRequestResponse("`revisions` has to be an object of bundle to revision hash.");
            }
            for (final Map.Entry<String, JsonElement> entry :
                    revisions.getAsJsonObject().entrySet()) {
                if (!entry.getValue().isJsonPrimitive()
                        || !entry.getValue().getAsJsonPrimitive().isString()) {
                    throw new BadRequestResponse("Each entry of `revisions` has to be a text.");
                }
                result.put(entry.getKey(), entry.getValue().getAsString());
            }
            return result;
        }
        final @Nullable String single = singleRevision(body, ifMatch);
        if (single != null) {
            final List<String> distinct = touchedBundles.stream().distinct().toList();
            if (distinct.size() != 1) {
                throw new BadRequestResponse(
                        "A multi-bundle save sends `revisions` by bundle rather than a single `revision`.");
            }
            result.put(distinct.getFirst(), single);
        }
        return result;
    }

    private static @Nullable String singleRevision(final JsonObject body, final @Nullable String ifMatch) {
        final JsonElement field = body.get("revision");
        if (field != null && !field.isJsonNull()) {
            if (!field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString()) {
                throw new BadRequestResponse("`revision` has to be a text.");
            }
            return field.getAsString();
        }
        if (ifMatch != null && !ifMatch.isBlank()) {
            return ifMatch.strip().replaceAll("^\"|\"$", "");
        }
        return null;
    }

    /** Computes a deterministic SHA-256 revision hash for one stored document (or empty when packaged). */
    static String ofDocument(final DocumentStore.@Nullable StoredDocument stored) {
        return sha256(
                stored == null
                        ? ""
                        : stored.replaced() + "\0" + stored.document().json());
    }

    /** Parses a document save request from either a bare document or a {@code {document, revision}} wrapper. */
    static DocumentSave parseDocumentSave(final Context ctx) {
        final String raw = ctx.body();
        final @Nullable String header = ctx.header("If-Match");
        @Nullable
        String revision = header != null && !header.isBlank()
                ? header.strip().replaceAll("^\"|\"$", "")
                : ctx.queryParam("revision");
        final Document document;
        try {
            final JsonObject tree = Json.tree(raw).getAsJsonObject();
            if (tree.has("document") && tree.get("document").isJsonObject() && !tree.has("parts")) {
                if (tree.has("revision")
                        && tree.get("revision").isJsonPrimitive()
                        && tree.get("revision").getAsJsonPrimitive().isString()) {
                    revision = tree.get("revision").getAsString();
                }
                document = Document.decode(tree.get("document").toString());
            } else {
                document = Document.decode(raw);
            }
        } catch (final RuntimeException malformed) {
            throw new RequestRefused(400, ANSWER.notJson());
        }
        if (document == null) {
            throw new RequestRefused(400, ANSWER.empty());
        }
        return new DocumentSave(document, revision);
    }

    static JsonObject jsonObject(final @Nullable String body) {
        try {
            return Json.tree(body == null ? "" : body).getAsJsonObject();
        } catch (final JsonSyntaxException | IllegalStateException | IllegalArgumentException e) {
            throw new BadRequestResponse("The body has to be a JSON object.");
        }
    }

    static String stringField(final JsonObject body, final String field) {
        final JsonElement value = body.get(field);
        if (value == null
                || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isString()) {
            throw new BadRequestResponse("`" + field + "` has to be a text.");
        }
        return value.getAsString();
    }

    static List<MessagesApi.Change> messageChanges(final JsonObject body, final Pattern languagePattern) {
        final JsonElement changes = body.get("changes");
        if (changes == null || !changes.isJsonObject()) {
            throw new BadRequestResponse(
                    "`changes` has to be an object of bundle to key to {\"<language>\": [variants]},"
                            + " where null resets that language.");
        }
        final List<MessagesApi.Change> all = new ArrayList<>();
        for (final Map.Entry<String, JsonElement> bundle :
                changes.getAsJsonObject().entrySet()) {
            if (!bundle.getValue().isJsonObject()) {
                throw new BadRequestResponse(bundle.getKey() + " has to be an object of key to its languages.");
            }
            for (final Map.Entry<String, JsonElement> change :
                    bundle.getValue().getAsJsonObject().entrySet()) {
                if (!change.getValue().isJsonObject()) {
                    throw new BadRequestResponse(change.getKey()
                            + " has to be an object of language to its variants, like {\"en\": [\"...\"]}.");
                }
                for (final Map.Entry<String, JsonElement> text :
                        change.getValue().getAsJsonObject().entrySet()) {
                    if (!languagePattern.matcher(text.getKey()).matches()) {
                        throw new BadRequestResponse(
                                "A language is a lowercase tag like \"en\", not " + text.getKey() + ".");
                    }
                    all.add(new MessagesApi.Change(
                            bundle.getKey(),
                            change.getKey(),
                            text.getKey(),
                            variantsOf(change.getKey(), text.getValue())));
                }
            }
        }
        if (all.isEmpty()) {
            throw new BadRequestResponse("`changes` is empty - there is nothing to save.");
        }
        return all;
    }

    private static List<String> variantsOf(final String key, final @Nullable JsonElement value) {
        if (value == null || value.isJsonNull()) {
            return List.of();
        }
        if (!value.isJsonArray() || value.getAsJsonArray().isEmpty()) {
            throw new BadRequestResponse(key + " has to name each language's variants as a list of texts, or null.");
        }
        final List<String> variants = new ArrayList<>();
        for (final JsonElement variant : value.getAsJsonArray()) {
            if (!variant.isJsonPrimitive() || !variant.getAsJsonPrimitive().isString()) {
                throw new BadRequestResponse(key + " has a variant that is not a text.");
            }
            variants.add(variant.getAsString());
        }
        return variants;
    }

    /** Parses an optional {@code adminBlock} payload from {@code POST /api/message-changes}. */
    static @Nullable AdminBlock adminBlockChange(final JsonObject body) {
        final JsonElement raw = body.get("adminBlock");
        if (raw == null || raw.isJsonNull()) {
            return null;
        }
        if (!raw.isJsonObject()) {
            throw new BadRequestResponse("`adminBlock` has to be an object.");
        }
        final JsonObject obj = raw.getAsJsonObject();
        final String key = stringField(obj, "key");
        if (!AdminBlock.validKey(key)) {
            throw new BadRequestResponse(
                    key + " is not a valid building block key. Use snippets.<name> in lowercase kebab case.");
        }
        final TranslationBlocksApi.@Nullable AdminBlockDraft draft =
                Json.decode(obj.toString(), TranslationBlocksApi.AdminBlockDraft.class);
        if (draft == null || draft.name() == null || draft.texts() == null) {
            throw new BadRequestResponse("`adminBlock` requires name and texts.");
        }
        final Map<String, String> texts = new LinkedHashMap<>();
        draft.texts().forEach((language, text) -> {
            if (!Locales.isValidTag(language)) {
                throw new BadRequestResponse(language + " is not a valid language tag.");
            }
            if (text != null && !text.isBlank()) {
                texts.put(language, text);
            }
        });
        if (!texts.containsKey(Locales.DEFAULT_TAG)) {
            throw new BadRequestResponse("Enter an English text for the building block.");
        }
        final List<AdminBlock.Parameter> params =
                draft.parameters() == null ? List.of() : List.copyOf(draft.parameters());
        return new AdminBlock(key, draft.name().strip(), params, texts);
    }

    /** Returns {@code current} with {@code block} replacing any existing entry of the same key, or appended. */
    static List<AdminBlock> withReplaced(final List<AdminBlock> current, final AdminBlock block) {
        final List<AdminBlock> next = new ArrayList<>();
        boolean replaced = false;
        for (final AdminBlock existing : current) {
            if (existing.key().equals(block.key())) {
                next.add(block);
                replaced = true;
            } else {
                next.add(existing);
            }
        }
        if (!replaced) {
            next.add(block);
        }
        return next;
    }

    /** Computes per-bundle revision hashes across every known bundle in {@code bundles}. */
    static Map<String, String> revisionsByBundle(final List<String> bundles, final List<MessageOverride> storedRows) {
        final Map<String, List<MessageOverride>> byBundle = new java.util.TreeMap<>();
        bundles.forEach(bundle -> byBundle.computeIfAbsent(bundle, ignored -> new ArrayList<>()));
        // Hash every stored row of each bundle so orphaned keys match JdbiMessageOverrideStore.changeAll.
        for (final MessageOverride row : storedRows) {
            final List<MessageOverride> list = byBundle.get(row.bundle());
            if (list != null) {
                list.add(row);
            }
        }
        final Map<String, String> revisions = new java.util.TreeMap<>();
        byBundle.forEach((bundle, rows) -> revisions.put(bundle, ofOverrides(rows)));
        return Map.copyOf(revisions);
    }

    private static String sha256(final String text) {
        try {
            final MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (final NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
