package eu.nordtal.season.database.message;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.notify.SignalHub;
import eu.nordtal.season.messages.MessageOverride;
import eu.nordtal.season.messages.Messages;
import eu.nordtal.season.messages.PackagedTexts;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

final class JdbiMessageOverrideStore implements MessageOverrideStore {

    private final Jdbi jdbi;
    private final AdminBlockStore adminBlocks;

    JdbiMessageOverrideStore(final DataSource dataSource) {
        final DataSource checked = Objects.requireNonNull(dataSource, "dataSource");
        this.jdbi = Jdbis.over(checked);
        this.adminBlocks = AdminBlockStore.using(checked);
    }

    @Override
    public void follow(final Messages messages, final SignalHub hub) {
        adminBlocks.follow(messages, hub);
        MessageOverrideStore.super.follow(messages, hub);
    }

    @Override
    public List<MessageOverride> overrides(final Collection<String> bundles) {
        if (bundles.isEmpty()) {
            return List.of();
        }
        final Map<String, List<String>> originals = originals(bundles);
        return jdbi.withHandle(handle -> handle.createQuery("""
                        SELECT bundle, key, language, variant, text FROM message_override
                        WHERE bundle = ANY(:bundles) ORDER BY bundle, key, language, variant""")
                .bindArray("bundles", String.class, List.copyOf(bundles))
                .map((rows, context) -> {
                    final String bundle = rows.getString("bundle");
                    final String key = rows.getString("key");
                    final String language = rows.getString("language");
                    final @Nullable List<String> original = originals.get(bundle + "/" + key + "/" + language);
                    return new MessageOverride(
                            bundle,
                            key,
                            language,
                            rows.getInt("variant"),
                            rows.getString("text"),
                            original == null ? null : PackagedTexts.hash(original));
                })
                .list());
    }

    @Override
    public Map<String, List<String>> originals(final Collection<String> bundles) {
        final Map<String, List<String>> originals = new LinkedHashMap<>();
        if (bundles.isEmpty()) {
            return originals;
        }
        jdbi.useHandle(handle -> handle.createQuery("""
                        SELECT bundle, key, language, text FROM message_override_original
                        WHERE bundle = ANY(:bundles) ORDER BY bundle, key, language, variant""")
                .bindArray("bundles", String.class, List.copyOf(bundles))
                .map((rows, context) -> Map.entry(
                        rows.getString("bundle") + "/" + rows.getString("key") + "/" + rows.getString("language"),
                        rows.getString("text")))
                .forEach(original -> originals
                        .computeIfAbsent(original.getKey(), key -> new ArrayList<>())
                        .add(original.getValue())));
        return originals;
    }

    @Override
    public void change(
            final String bundle,
            final String key,
            final String language,
            final List<String> texts,
            final List<String> original,
            final Actor actor) {
        changeAll(List.of(new Change(bundle, key, language, texts, original)), actor, ignored -> true);
    }

    @Override
    public boolean changeAll(
            final List<Change> changes, final Actor actor, final Predicate<List<MessageOverride>> expected) {
        if (changes.isEmpty()) {
            return true;
        }
        final Set<String> distinctBundles = new LinkedHashSet<>();
        changes.forEach(item -> distinctBundles.add(item.bundle()));
        final List<String> bundleList = distinctBundles.stream().sorted().toList();
        return jdbi.inTransaction(handle -> {
            // Transaction-scoped advisory locks serialize concurrent first saves when no rows exist for FOR UPDATE.
            for (final String bundle : bundleList) {
                handle.createQuery("SELECT pg_advisory_xact_lock(hashtext(:lockKey)) IS NULL")
                        .bind("lockKey", "message_override:" + bundle)
                        .mapTo(Boolean.class)
                        .one();
            }
            final List<MessageOverride> current = readOverrides(handle, bundleList, true);
            if (!expected.test(current)) {
                return false;
            }
            for (final Change item : changes) {
                writeChange(handle, item, actor);
                keepVersion(handle, item, actor);
            }
            // In the same transaction, one signal per distinct bundle.
            for (final String bundle : distinctBundles) {
                handle.createQuery("SELECT pg_notify('nordtal_messages', :bundle) IS NULL")
                        .bind("bundle", bundle)
                        .mapTo(Boolean.class)
                        .one();
            }
            return true;
        });
    }

    @Override
    public List<Version> versions(final String bundle, final String key, final String language) {
        return jdbi.withHandle(handle -> {
            final List<VersionRow> rows = handle.createQuery("""
                            SELECT id, actor_kind, actor_id, saved FROM message_version
                            WHERE bundle = :bundle AND key = :key AND language = :language ORDER BY id DESC""")
                    .bind("bundle", bundle)
                    .bind("key", key)
                    .bind("language", language)
                    .map((rs, ctx) -> new VersionRow(
                            rs.getLong("id"),
                            Actor.of(rs.getString("actor_kind"), rs.getString("actor_id")),
                            rs.getObject("saved", OffsetDateTime.class).toInstant()))
                    .list();
            if (rows.isEmpty()) {
                return List.of();
            }
            final List<Long> ids = rows.stream().map(VersionRow::id).toList();
            final Map<Long, List<String>> texts = new LinkedHashMap<>();
            handle.createQuery("""
                            SELECT version_id, text FROM message_version_text
                            WHERE version_id = ANY(:ids) ORDER BY version_id, variant""")
                    .bindArray("ids", Long.class, ids)
                    .map((rs, ctx) -> Map.entry(rs.getLong("version_id"), rs.getString("text")))
                    .forEach(entry -> texts.computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                            .add(entry.getValue()));
            return rows.stream()
                    .map(row -> new Version(
                            row.id(),
                            bundle,
                            key,
                            language,
                            texts.getOrDefault(row.id(), List.of()),
                            row.actor(),
                            row.saved()))
                    .toList();
        });
    }

    private record VersionRow(long id, Actor actor, Instant saved) {}

    private static List<MessageOverride> readOverrides(
            final Handle handle, final List<String> bundles, final boolean forUpdate) {
        final Map<String, List<String>> originals = new LinkedHashMap<>();
        handle.createQuery("""
                        SELECT bundle, key, language, text FROM message_override_original
                        WHERE bundle = ANY(:bundles) ORDER BY bundle, key, language, variant""")
                .bindArray("bundles", String.class, bundles)
                .map((rows, context) -> Map.entry(
                        rows.getString("bundle") + "/" + rows.getString("key") + "/" + rows.getString("language"),
                        rows.getString("text")))
                .forEach(original -> originals
                        .computeIfAbsent(original.getKey(), key -> new ArrayList<>())
                        .add(original.getValue()));
        final String sql = """
                SELECT bundle, key, language, variant, text FROM message_override
                WHERE bundle = ANY(:bundles) ORDER BY bundle, key, language, variant""" + (forUpdate ? " FOR UPDATE" : "");
        return handle.createQuery(sql)
                .bindArray("bundles", String.class, bundles)
                .map((rows, context) -> {
                    final String bundle = rows.getString("bundle");
                    final String key = rows.getString("key");
                    final String language = rows.getString("language");
                    final @Nullable List<String> original = originals.get(bundle + "/" + key + "/" + language);
                    return new MessageOverride(
                            bundle,
                            key,
                            language,
                            rows.getInt("variant"),
                            rows.getString("text"),
                            original == null ? null : PackagedTexts.hash(original));
                })
                .list();
    }

    private static void writeChange(final Handle handle, final Change item, final Actor actor) {
        for (final String table : List.of("message_override", "message_override_original")) {
            handle.createUpdate(
                            "DELETE FROM " + table + " WHERE bundle = :bundle AND key = :key AND language = :language")
                    .bind("bundle", item.bundle())
                    .bind("key", item.key())
                    .bind("language", item.language())
                    .execute();
        }
        for (int variant = 0; variant < item.texts().size(); variant++) {
            handle.createUpdate("""
                            INSERT INTO message_override
                                (bundle, key, language, variant, text, actor_kind, actor_id, changed)
                            VALUES (:bundle, :key, :language, :variant, :text, :kind, :id, now())""")
                    .bind("bundle", item.bundle())
                    .bind("key", item.key())
                    .bind("language", item.language())
                    .bind("variant", variant)
                    .bind("text", item.texts().get(variant))
                    .bind("kind", actor.kind().name())
                    .bind("id", actor.id())
                    .execute();
        }
        for (int variant = 0;
                !item.texts().isEmpty() && variant < item.original().size();
                variant++) {
            handle.createUpdate("""
                            INSERT INTO message_override_original (bundle, key, language, variant, text)
                            VALUES (:bundle, :key, :language, :variant, :text)""")
                    .bind("bundle", item.bundle())
                    .bind("key", item.key())
                    .bind("language", item.language())
                    .bind("variant", variant)
                    .bind("text", item.original().get(variant))
                    .execute();
        }
    }

    private static void keepVersion(final Handle handle, final Change item, final Actor actor) {
        final long versionId = handle.createQuery("""
                        INSERT INTO message_version (bundle, key, language, actor_kind, actor_id, saved)
                        VALUES (:bundle, :key, :language, :kind, :id, now()) RETURNING id""")
                .bind("bundle", item.bundle())
                .bind("key", item.key())
                .bind("language", item.language())
                .bind("kind", actor.kind().name())
                .bind("id", actor.id())
                .mapTo(Long.class)
                .one();
        for (int variant = 0; variant < item.texts().size(); variant++) {
            handle.createUpdate("""
                            INSERT INTO message_version_text (version_id, variant, text)
                            VALUES (:versionId, :variant, :text)""")
                    .bind("versionId", versionId)
                    .bind("variant", variant)
                    .bind("text", item.texts().get(variant))
                    .execute();
        }
    }
}
