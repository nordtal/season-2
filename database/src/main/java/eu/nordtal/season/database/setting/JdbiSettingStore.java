package eu.nordtal.season.database.setting;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.PackSaveReceipt;
import eu.nordtal.season.database.notify.Channel;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.core.Jdbi;
import org.jspecify.annotations.Nullable;

final class JdbiSettingStore implements SettingStore {

    private static final String GROUP_COLUMNS =
            "service, name, schema::text AS schema, defaults::text AS defaults, environment, live, problem, published";

    private final Jdbi jdbi;

    JdbiSettingStore(final DataSource dataSource) {
        this.jdbi = Jdbis.over(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public void publish(
            final String service,
            final String name,
            final String schema,
            final String defaults,
            final List<String> environment,
            final boolean live) {
        publishDetailed(
                service,
                name,
                schema,
                defaults,
                environment.stream()
                        .map(path -> new EnvOverride(path, "", null))
                        .toList(),
                live);
    }

    @Override
    public void publishDetailed(
            final String service,
            final String name,
            final String schema,
            final String defaults,
            final List<EnvOverride> environmentOverrides,
            final boolean live) {
        final List<String> environment =
                environmentOverrides.stream().map(EnvOverride::path).toList();
        jdbi.useTransaction(handle -> {
            lockGroup(handle, service + "/" + name);
            handle.createUpdate("""
                            INSERT INTO setting_group (service, name, schema, defaults, environment, live, problem, published)
                            VALUES (:service, :name, CAST(:schema AS jsonb), CAST(:defaults AS jsonb), :environment, :live,
                                    NULL, now())
                            ON CONFLICT (service, name) DO UPDATE
                                SET schema = excluded.schema, defaults = excluded.defaults,
                                    environment = excluded.environment, live = excluded.live, problem = NULL,
                                    published = excluded.published""")
                    .bind("service", service)
                    .bind("name", name)
                    .bind("schema", schema)
                    .bind("defaults", defaults)
                    .bindArray("environment", String.class, environment)
                    .bind("live", live)
                    .execute();
            replaceGroupEnv(handle, service, name, environmentOverrides);
            signal(handle, Channel.SETTING_META, service);
        });
    }

    private static void replaceGroupEnv(
            final Handle handle, final String service, final String name, final List<EnvOverride> overrides) {
        handle.createUpdate("DELETE FROM setting_group_env WHERE service = :service AND name = :name")
                .bind("service", service)
                .bind("name", name)
                .execute();
        for (final EnvOverride override : overrides) {
            handle.createUpdate("""
                            INSERT INTO setting_group_env (service, name, path, variable, value)
                            VALUES (:service, :name, :path, :variable, CAST(:value AS jsonb))
                            ON CONFLICT (service, name, path) DO UPDATE
                                SET variable = excluded.variable, value = excluded.value""")
                    .bind("service", service)
                    .bind("name", name)
                    .bind("path", override.path())
                    .bind("variable", override.variable())
                    .bind("value", override.value())
                    .execute();
        }
    }

    @Override
    public void problem(final String service, final String name, final @Nullable String problem) {
        jdbi.useTransaction(handle -> {
            lockGroup(handle, service + "/" + name);
            final int updated = handle.createUpdate(
                            "UPDATE setting_group SET problem = :problem WHERE service = :service AND name = :name"
                                    + " AND problem IS DISTINCT FROM :problem")
                    .bind("service", service)
                    .bind("name", name)
                    .bind("problem", problem)
                    .execute();
            if (updated > 0) {
                signal(handle, Channel.SETTING_META, service);
            }
        });
    }

    @Override
    public void reportConsumer(
            final String service, final String name, final String consumer, final List<String> environment) {
        reportConsumerDetailed(
                service,
                name,
                consumer,
                environment.stream()
                        .map(path -> new EnvOverride(path, "", null))
                        .toList());
    }

    @Override
    public void reportConsumerDetailed(
            final String service,
            final String name,
            final String consumer,
            final List<EnvOverride> environmentOverrides) {
        jdbi.useTransaction(handle -> {
            lockGroup(handle, service + "/" + name);
            handle.createUpdate("""
                            INSERT INTO setting_group_consumer (service, name, consumer, problem, reported)
                            VALUES (:service, :name, :consumer, NULL, now())
                            ON CONFLICT (service, name, consumer) DO UPDATE
                                SET problem = NULL, reported = excluded.reported""")
                    .bind("service", service)
                    .bind("name", name)
                    .bind("consumer", consumer)
                    .execute();
            handle.createUpdate("""
                            DELETE FROM setting_group_consumer_env
                            WHERE service = :service AND name = :name AND consumer = :consumer""")
                    .bind("service", service)
                    .bind("name", name)
                    .bind("consumer", consumer)
                    .execute();
            for (final EnvOverride override : environmentOverrides) {
                handle.createUpdate("""
                                INSERT INTO setting_group_consumer_env (service, name, consumer, path, variable, value)
                                VALUES (:service, :name, :consumer, :path, :variable, CAST(:value AS jsonb))
                                ON CONFLICT (service, name, consumer, path) DO UPDATE
                                    SET variable = excluded.variable, value = excluded.value""")
                        .bind("service", service)
                        .bind("name", name)
                        .bind("consumer", consumer)
                        .bind("path", override.path())
                        .bind("variable", override.variable())
                        .bind("value", override.value())
                        .execute();
            }
            signal(handle, Channel.SETTING_META, service);
        });
    }

    @Override
    public void consumerProblem(
            final String service, final String name, final String consumer, final @Nullable String problem) {
        jdbi.useTransaction(handle -> {
            lockGroup(handle, service + "/" + name);
            final int updated = handle.createUpdate("""
                            INSERT INTO setting_group_consumer (service, name, consumer, problem, reported)
                            VALUES (:service, :name, :consumer, :problem, now())
                            ON CONFLICT (service, name, consumer) DO UPDATE
                                SET problem = excluded.problem, reported = excluded.reported
                                WHERE setting_group_consumer.problem IS DISTINCT FROM excluded.problem""")
                    .bind("service", service)
                    .bind("name", name)
                    .bind("consumer", consumer)
                    .bind("problem", problem)
                    .execute();
            if (updated > 0) {
                signal(handle, Channel.SETTING_META, service);
            }
        });
    }

    @Override
    public List<Value> overrides(final Collection<String> services) {
        if (services.isEmpty()) {
            return List.of();
        }
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT service, name, path, setting_override_value(service, name, path)::text AS value"
                                + " FROM setting_override WHERE service = ANY(:services) ORDER BY service, name, path")
                .bindArray("services", String.class, List.copyOf(services))
                .map((rows, context) -> valueOf(rows))
                .list());
    }

    @Override
    public List<Group> groups() {
        return jdbi.withHandle(handle -> {
            final List<Group> raw = handle.createQuery(
                            "SELECT " + GROUP_COLUMNS + " FROM setting_group ORDER BY service, name")
                    .map((rows, context) -> groupOf(rows))
                    .list();
            return withConsumers(handle, raw);
        });
    }

    @Override
    public Optional<Group> group(final String service, final String name) {
        return jdbi.withHandle(handle -> handle.createQuery(
                        "SELECT " + GROUP_COLUMNS + " FROM setting_group WHERE service = :service AND name = :name")
                .bind("service", service)
                .bind("name", name)
                .map((rows, context) -> groupOf(rows))
                .findOne()
                .map(group -> withConsumers(handle, List.of(group)).getFirst()));
    }

    @Override
    public List<String> consumers(final String service, final String name) {
        return jdbi.withHandle(handle -> handle.createQuery("SELECT consumer FROM setting_group_consumer"
                        + " WHERE service = :service AND name = :name ORDER BY consumer")
                .bind("service", service)
                .bind("name", name)
                .mapTo(String.class)
                .list());
    }

    private static List<Group> withConsumers(final Handle handle, final List<Group> groups) {
        if (groups.isEmpty()) {
            return groups;
        }
        final Map<String, List<String>> publishedPaths = new java.util.HashMap<>();
        groups.forEach(group -> publishedPaths.put(group.service() + "/" + group.name(), group.environment()));
        final Map<String, Map<String, EnvOverride>> overridesByGroup = new java.util.HashMap<>();
        handle.createQuery("SELECT service, name, path, variable, value::text AS value FROM setting_group_env"
                        + " ORDER BY service, name, path")
                .map((rows, ctx) -> Map.entry(
                        rows.getString("service") + "/" + rows.getString("name"),
                        new EnvOverride(rows.getString("path"), rows.getString("variable"), rows.getString("value"))))
                .filter(entry -> publishedPaths
                        .getOrDefault(entry.getKey(), List.of())
                        .contains(entry.getValue().path()))
                .forEach(entry -> overridesByGroup
                        .computeIfAbsent(entry.getKey(), ignored -> new java.util.TreeMap<>())
                        .put(entry.getValue().path(), entry.getValue()));
        handle.createQuery("SELECT service, name, path, variable, value::text AS value FROM setting_group_consumer_env"
                        + " ORDER BY service, name, path, consumer")
                .map((rows, ctx) -> Map.entry(
                        rows.getString("service") + "/" + rows.getString("name"),
                        new EnvOverride(rows.getString("path"), rows.getString("variable"), rows.getString("value"))))
                .forEach(entry -> overridesByGroup
                        .computeIfAbsent(entry.getKey(), ignored -> new java.util.TreeMap<>())
                        .putIfAbsent(entry.getValue().path(), entry.getValue()));
        final Map<String, List<String>> problemByGroup = new java.util.HashMap<>();
        handle.createQuery("SELECT service, name, consumer, problem FROM setting_group_consumer"
                        + " WHERE problem IS NOT NULL ORDER BY service, name, consumer")
                .map((rows, ctx) -> new String[] {
                    rows.getString("service") + "/" + rows.getString("name"),
                    rows.getString("consumer") + ": " + rows.getString("problem")
                })
                .forEach(pair -> problemByGroup
                        .computeIfAbsent(pair[0], ignored -> new java.util.ArrayList<>())
                        .add(pair[1]));
        return groups.stream()
                .map(group -> mergeConsumerState(group, overridesByGroup, problemByGroup))
                .toList();
    }

    private static Group mergeConsumerState(
            final Group group,
            final Map<String, Map<String, EnvOverride>> overridesByGroup,
            final Map<String, List<String>> problemByGroup) {
        final String key = group.service() + "/" + group.name();
        final Map<String, EnvOverride> groupOverrides = overridesByGroup.getOrDefault(key, Map.of());
        final List<String> consumerProblems = problemByGroup.getOrDefault(key, List.of());
        if (groupOverrides.isEmpty() && consumerProblems.isEmpty()) {
            return group;
        }
        final java.util.Set<String> mergedEnv = new java.util.TreeSet<>(group.environment());
        mergedEnv.addAll(groupOverrides.keySet());
        final List<String> allProblems = new java.util.ArrayList<>();
        if (group.problem() != null && !group.problem().isBlank()) {
            allProblems.add(group.problem());
        }
        allProblems.addAll(consumerProblems);
        final @Nullable String mergedProblem = allProblems.isEmpty() ? null : String.join("; ", allProblems);
        return new Group(
                group.service(),
                group.name(),
                group.schema(),
                group.defaults(),
                List.copyOf(mergedEnv),
                group.live(),
                mergedProblem,
                group.published(),
                List.copyOf(groupOverrides.values()));
    }

    @Override
    public boolean change(
            final String service,
            final String name,
            final Map<String, @Nullable String> values,
            final Actor actor,
            final Predicate<List<Value>> current) {
        return changeWithReceipt(service, name, values, actor, current).isPresent();
    }

    @Override
    public Optional<PackSaveReceipt> changeWithReceipt(
            final String service,
            final String name,
            final Map<String, @Nullable String> values,
            final Actor actor,
            final Predicate<List<Value>> current) {
        return jdbi.inTransaction(handle -> {
            // One lock per group until the transaction ends, also for a group not yet published.
            handle.execute(
                    "SELECT pg_advisory_xact_lock(hashtext('setting_override'), hashtext(?))", service + "/" + name);
            final List<Value> held = handle.createQuery("""
                            SELECT service, name, path, setting_override_value(service, name, path)::text AS value FROM setting_override
                            WHERE service = :service AND name = :name ORDER BY path""")
                    .bind("service", service)
                    .bind("name", name)
                    .map((rows, context) -> valueOf(rows))
                    .list();
            if (!current.test(held)) {
                return Optional.empty();
            }
            for (final Map.Entry<String, @Nullable String> value : values.entrySet()) {
                if (value.getValue() == null) {
                    remove(handle, service, name, value.getKey());
                } else {
                    set(handle, service, name, value.getKey(), value.getValue(), actor);
                }
            }
            signal(handle, service);
            return Optional.of(PackSaveReceipt.readWithin(handle));
        });
    }

    @Override
    public Optional<String> changeAll(final List<BatchChange> batch, final Actor actor) {
        return Optional.ofNullable(changeAllWithReceipt(batch, actor).conflict());
    }

    @Override
    public BatchResult changeAllWithReceipt(final List<BatchChange> batch, final Actor actor) {
        if (batch.isEmpty()) {
            return new BatchResult(null, null);
        }
        return jdbi.inTransaction(handle -> {
            final List<BatchChange> ordered = batch.stream()
                    .sorted(java.util.Comparator.comparing(item -> item.service() + "/" + item.name()))
                    .toList();
            for (final BatchChange item : ordered) {
                handle.execute(
                        "SELECT pg_advisory_xact_lock(hashtext('setting_override'), hashtext(?))",
                        item.service() + "/" + item.name());
                final List<Value> held = handle.createQuery("""
                                SELECT service, name, path, setting_override_value(service, name, path)::text AS value FROM setting_override
                                WHERE service = :service AND name = :name ORDER BY path""")
                        .bind("service", item.service())
                        .bind("name", item.name())
                        .map((rows, context) -> valueOf(rows))
                        .list();
                if (!item.current().test(held)) {
                    return new BatchResult(item.service() + "/" + item.name(), null);
                }
            }
            final java.util.Set<String> services = new java.util.LinkedHashSet<>();
            for (final BatchChange item : ordered) {
                for (final Map.Entry<String, @Nullable String> value :
                        item.values().entrySet()) {
                    if (value.getValue() == null) {
                        remove(handle, item.service(), item.name(), value.getKey());
                    } else {
                        set(handle, item.service(), item.name(), value.getKey(), value.getValue(), actor);
                    }
                }
                services.add(item.service());
            }
            for (final String service : services) {
                signal(handle, service);
            }
            return new BatchResult(null, PackSaveReceipt.readWithin(handle));
        });
    }

    @Override
    public <T> Optional<T> changeAllIf(
            final List<BatchChange> batch,
            final Collection<String> extraLockedGroups,
            final Actor actor,
            final Function<LockedTransaction, Optional<T>> verify) {
        Objects.requireNonNull(batch, "batch");
        Objects.requireNonNull(extraLockedGroups, "extraLockedGroups");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(verify, "verify");
        return jdbi.inTransaction(handle -> {
            final List<BatchChange> ordered = batch.stream()
                    .sorted(java.util.Comparator.comparing(item -> item.service() + "/" + item.name()))
                    .toList();
            final Set<String> locks = new TreeSet<>(extraLockedGroups);
            ordered.forEach(item -> locks.add(item.service() + "/" + item.name()));
            locks.forEach(groupKey -> lockGroup(handle, groupKey));
            final Optional<T> rejected = verify.apply(lockedView(handle));
            if (rejected.isPresent()) {
                return rejected;
            }
            final java.util.Set<String> services = new java.util.LinkedHashSet<>();
            for (final BatchChange item : ordered) {
                for (final Map.Entry<String, @Nullable String> value :
                        item.values().entrySet()) {
                    if (value.getValue() == null) {
                        remove(handle, item.service(), item.name(), value.getKey());
                    } else {
                        set(handle, item.service(), item.name(), value.getKey(), value.getValue(), actor);
                    }
                }
                services.add(item.service());
            }
            for (final String service : services) {
                signal(handle, service);
            }
            return Optional.empty();
        });
    }

    private static void lockGroup(final Handle handle, final String groupKey) {
        handle.execute("SELECT pg_advisory_xact_lock(hashtext('setting_override'), hashtext(?))", groupKey);
    }

    private static LockedTransaction lockedView(final Handle handle) {
        return new LockedTransaction() {
            @Override
            public Handle handle() {
                return handle;
            }

            @Override
            public Optional<Group> group(final String service, final String name) {
                return handle.createQuery("SELECT " + GROUP_COLUMNS
                                + " FROM setting_group WHERE service = :service AND name = :name")
                        .bind("service", service)
                        .bind("name", name)
                        .map((rows, context) -> groupOf(rows))
                        .findOne()
                        .map(group -> withConsumers(handle, List.of(group)).getFirst());
            }

            @Override
            public List<Value> overrides(final String service, final String name) {
                return handle.createQuery("""
                                SELECT service, name, path, setting_override_value(service, name, path)::text AS value
                                FROM setting_override
                                WHERE service = :service AND name = :name ORDER BY path""")
                        .bind("service", service)
                        .bind("name", name)
                        .map((rows, context) -> valueOf(rows))
                        .list();
            }
        };
    }

    private static void set(
            final Handle handle,
            final String service,
            final String name,
            final String path,
            final String value,
            final Actor actor) {
        handle.createUpdate("""
                        INSERT INTO setting_override (service, name, path, actor_kind, actor_id, changed)
                        VALUES (:service, :name, :path, :kind, :id, now())
                        ON CONFLICT (service, name, path) DO UPDATE
                            SET actor_kind = excluded.actor_kind, actor_id = excluded.actor_id,
                                changed = excluded.changed""")
                .bind("service", service)
                .bind("name", name)
                .bind("path", path)
                .bind("kind", actor.kind().name())
                .bind("id", actor.id())
                .execute();
        handle.createUpdate("""
                        DELETE FROM setting_override_node
                        WHERE service = :service AND name = :name AND path = :path""")
                .bind("service", service)
                .bind("name", name)
                .bind("path", path)
                .execute();
        handle.createUpdate("""
                        INSERT INTO setting_override_node
                            (service, name, path, node, parent, field, ordinal, kind, string, number, flag)
                        SELECT :service, :name, :path, n.* FROM setting_override_nodes(CAST(:value AS jsonb)) AS n""")
                .bind("service", service)
                .bind("name", name)
                .bind("path", path)
                .bind("value", value)
                .execute();
    }

    private static void remove(final Handle handle, final String service, final String name, final String path) {
        handle.createUpdate("DELETE FROM setting_override WHERE service = :service AND name = :name AND path = :path")
                .bind("service", service)
                .bind("name", name)
                .bind("path", path)
                .execute();
    }

    /** Sends the signal in the transaction of the change. */
    private static void signal(final Handle handle, final String service) {
        signal(handle, Channel.SETTINGS, service);
    }

    /** Sends the signal on {@code channel} in the transaction of the change. */
    private static void signal(final Handle handle, final Channel channel, final String service) {
        handle.createQuery("SELECT pg_notify(:channel, :service) IS NULL")
                .bind("channel", channel.sqlName())
                .bind("service", service)
                .mapTo(Boolean.class)
                .one();
    }

    private static Value valueOf(final ResultSet rows) throws SQLException {
        return new Value(
                rows.getString("service"), rows.getString("name"), rows.getString("path"), rows.getString("value"));
    }

    private static Group groupOf(final ResultSet rows) throws SQLException {
        final Array environment = rows.getArray("environment");
        return new Group(
                rows.getString("service"),
                rows.getString("name"),
                rows.getString("schema"),
                rows.getString("defaults"),
                List.of((String[]) environment.getArray()),
                rows.getBoolean("live"),
                rows.getString("problem"),
                rows.getTimestamp("published").toInstant());
    }
}
