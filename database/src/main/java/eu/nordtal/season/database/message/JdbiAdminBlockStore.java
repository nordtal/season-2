package eu.nordtal.season.database.message;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.messages.AdminBlock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

final class JdbiAdminBlockStore implements AdminBlockStore {

    private final Jdbi jdbi;

    JdbiAdminBlockStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public List<AdminBlock> blocks() {
        return jdbi.withHandle(handle -> {
            final Map<String, String> names = new LinkedHashMap<>();
            handle.createQuery("SELECT key, name FROM admin_block ORDER BY key")
                    .map((rows, ctx) -> Map.entry(rows.getString("key"), rows.getString("name")))
                    .forEach(entry -> names.put(entry.getKey(), entry.getValue()));
            if (names.isEmpty()) {
                return List.of();
            }
            final Map<String, Map<String, String>> texts = new LinkedHashMap<>();
            handle.createQuery("SELECT block_key, language, text FROM admin_block_text ORDER BY block_key, language")
                    .map((rows, ctx) -> Map.entry(
                            rows.getString("block_key"), Map.entry(rows.getString("language"), rows.getString("text"))))
                    .forEach(entry -> texts.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashMap<>())
                            .put(entry.getValue().getKey(), entry.getValue().getValue()));
            final Map<String, List<AdminBlock.Parameter>> parameters = new LinkedHashMap<>();
            handle.createQuery("""
                            SELECT block_key, name, kind, example FROM admin_block_parameter
                            ORDER BY block_key, ordinal""")
                    .map((rows, ctx) -> Map.entry(
                            rows.getString("block_key"),
                            new AdminBlock.Parameter(
                                    rows.getString("name"), rows.getString("kind"), rows.getString("example"))))
                    .forEach(entry -> parameters
                            .computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                            .add(entry.getValue()));
            final List<AdminBlock> result = new ArrayList<>(names.size());
            names.forEach((key, name) -> result.add(new AdminBlock(
                    key, name, parameters.getOrDefault(key, List.of()), texts.getOrDefault(key, Map.of()))));
            return List.copyOf(result);
        });
    }

    @Override
    public Optional<AdminBlock> block(final String key) {
        return blocks().stream().filter(block -> block.key().equals(key)).findFirst();
    }

    @Override
    public void save(final AdminBlock block, final Actor actor) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("""
                            INSERT INTO admin_block (key, name, actor_kind, actor_id, changed)
                            VALUES (:key, :name, :kind, :id, now())
                            ON CONFLICT (key) DO UPDATE SET name = excluded.name,
                                actor_kind = excluded.actor_kind, actor_id = excluded.actor_id,
                                changed = excluded.changed""")
                    .bind("key", block.key())
                    .bind("name", block.name())
                    .bind("kind", actor.kind().name())
                    .bind("id", actor.id())
                    .execute();
            handle.createUpdate("DELETE FROM admin_block_text WHERE block_key = :key")
                    .bind("key", block.key())
                    .execute();
            block.texts()
                    .forEach((language, text) -> handle.createUpdate("""
                            INSERT INTO admin_block_text (block_key, language, text)
                            VALUES (:key, :language, :text)""")
                            .bind("key", block.key())
                            .bind("language", language)
                            .bind("text", text)
                            .execute());
            handle.createUpdate("DELETE FROM admin_block_parameter WHERE block_key = :key")
                    .bind("key", block.key())
                    .execute();
            for (int ordinal = 0; ordinal < block.parameters().size(); ordinal++) {
                final AdminBlock.Parameter parameter = block.parameters().get(ordinal);
                handle.createUpdate("""
                                INSERT INTO admin_block_parameter (block_key, ordinal, name, kind, example)
                                VALUES (:key, :ordinal, :name, :kind, :example)""")
                        .bind("key", block.key())
                        .bind("ordinal", ordinal)
                        .bind("name", parameter.name())
                        .bind("kind", parameter.kind())
                        .bind("example", parameter.example())
                        .execute();
            }
            keepVersion(handle, block.key(), block, actor);
            signal(handle);
        });
    }

    @Override
    public void remove(final String key, final Actor actor) {
        jdbi.useTransaction(handle -> {
            handle.createUpdate("DELETE FROM admin_block WHERE key = :key")
                    .bind("key", key)
                    .execute();
            keepVersion(handle, key, null, actor);
            signal(handle);
        });
    }

    @Override
    public Map<String, Long> revisions() {
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT block_key, max(id) AS revision FROM admin_block_version GROUP BY block_key")
                .reduceRows(new LinkedHashMap<String, Long>(), (result, row) -> {
                    result.put(row.getColumn("block_key", String.class), row.getColumn("revision", Long.class));
                    return result;
                }));
    }

    @Override
    public List<Version> versions(final String key) {
        return jdbi.withHandle(handle -> {
            final List<VersionRow> rows = handle.createQuery("""
                            SELECT id, name, actor_kind, actor_id, saved FROM admin_block_version
                            WHERE block_key = :key ORDER BY id DESC""")
                    .bind("key", key)
                    .map((rs, ctx) -> new VersionRow(
                            rs.getLong("id"),
                            rs.getString("name"),
                            Actor.of(rs.getString("actor_kind"), rs.getString("actor_id")),
                            rs.getObject("saved", OffsetDateTime.class).toInstant()))
                    .list();
            if (rows.isEmpty()) {
                return List.of();
            }
            final List<Long> ids = rows.stream().map(VersionRow::id).toList();
            final Map<Long, Map<String, String>> texts = new LinkedHashMap<>();
            handle.createQuery("""
                            SELECT version_id, language, text FROM admin_block_version_text
                            WHERE version_id = ANY(:ids) ORDER BY version_id, language""")
                    .bindArray("ids", Long.class, ids)
                    .map((rs, ctx) -> Map.entry(
                            rs.getLong("version_id"), Map.entry(rs.getString("language"), rs.getString("text"))))
                    .forEach(entry -> texts.computeIfAbsent(entry.getKey(), ignored -> new LinkedHashMap<>())
                            .put(entry.getValue().getKey(), entry.getValue().getValue()));
            final Map<Long, List<AdminBlock.Parameter>> parameters = new LinkedHashMap<>();
            handle.createQuery("""
                            SELECT version_id, name, kind, example FROM admin_block_version_parameter
                            WHERE version_id = ANY(:ids) ORDER BY version_id, ordinal""")
                    .bindArray("ids", Long.class, ids)
                    .map((rs, ctx) -> Map.entry(
                            rs.getLong("version_id"),
                            new AdminBlock.Parameter(
                                    rs.getString("name"), rs.getString("kind"), rs.getString("example"))))
                    .forEach(entry -> parameters
                            .computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>())
                            .add(entry.getValue()));
            return rows.stream()
                    .map(row -> new Version(
                            row.id(),
                            row.name() == null
                                    ? null
                                    : new AdminBlock(
                                            key,
                                            row.name(),
                                            parameters.getOrDefault(row.id(), List.of()),
                                            texts.getOrDefault(row.id(), Map.of())),
                            row.actor(),
                            row.saved()))
                    .toList();
        });
    }

    private record VersionRow(long id, @Nullable String name, Actor actor, java.time.Instant saved) {}

    private static void keepVersion(
            final Handle handle, final String key, final @Nullable AdminBlock block, final Actor actor) {
        final long versionId = handle.createQuery("""
                        INSERT INTO admin_block_version (block_key, name, actor_kind, actor_id, saved)
                        VALUES (:key, :name, :kind, :id, now()) RETURNING id""")
                .bind("key", key)
                .bind("name", block == null ? null : block.name())
                .bind("kind", actor.kind().name())
                .bind("id", actor.id())
                .mapTo(Long.class)
                .one();
        if (block == null) {
            return;
        }
        block.texts()
                .forEach((language, text) -> handle.createUpdate("""
                        INSERT INTO admin_block_version_text (version_id, language, text)
                        VALUES (:versionId, :language, :text)""")
                        .bind("versionId", versionId)
                        .bind("language", language)
                        .bind("text", text)
                        .execute());
        for (int ordinal = 0; ordinal < block.parameters().size(); ordinal++) {
            final AdminBlock.Parameter parameter = block.parameters().get(ordinal);
            handle.createUpdate("""
                            INSERT INTO admin_block_version_parameter (version_id, ordinal, name, kind, example)
                            VALUES (:versionId, :ordinal, :name, :kind, :example)""")
                    .bind("versionId", versionId)
                    .bind("ordinal", ordinal)
                    .bind("name", parameter.name())
                    .bind("kind", parameter.kind())
                    .bind("example", parameter.example())
                    .execute();
        }
    }

    private static void signal(final Handle handle) {
        handle.createQuery("SELECT pg_notify('nordtal_messages', :bundle) IS NULL")
                .bind("bundle", AdminBlock.NAMESPACE)
                .mapTo(Boolean.class)
                .one();
    }
}
