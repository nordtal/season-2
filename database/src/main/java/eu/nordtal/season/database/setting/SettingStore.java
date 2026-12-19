package eu.nordtal.season.database.setting;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.PackSaveReceipt;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;

/**
 * Stores the groups that each process publishes and the values that an admin changed.
 *
 * A value is JSON text at a dotted path of its group. A list is one value.
 */
public interface SettingStore {

    /** The service whose groups every process loads besides its own. */
    String NETWORK = "network";

    /** The sole service that publishes {@link #NETWORK} rows in {@code setting_group}. */
    String STEWARD = "steward";

    /** One changed value of a group. {@code value} is JSON text. */
    record Value(String service, String group, String path, String value) {}

    /** One environment override of a group. {@code value} is JSON text, or {@code null} for a secret. */
    record EnvOverride(
            String path, String variable, @Nullable String value) {}

    /**
     * A group as its process last published it.
     *
     * @param schema the schema tree of the spec, as JSON text
     * @param defaults the values the process runs with where nothing is overridden, as JSON text
     * @param environment the paths that the process's environment holds, never their values
     * @param live whether a change applies without a restart
     * @param problem why the process refused the stored values, null if it took them
     * @param environmentOverrides variable names and non-secret values for environment-pinned paths
     */
    record Group(
            String service,
            String name,
            String schema,
            String defaults,
            List<String> environment,
            boolean live,
            @Nullable String problem,
            Instant published,
            List<EnvOverride> environmentOverrides) {

        public Group {
            environment = List.copyOf(environment);
            environmentOverrides = List.copyOf(environmentOverrides);
        }

        public Group(
                final String service,
                final String name,
                final String schema,
                final String defaults,
                final List<String> environment,
                final boolean live,
                final @Nullable String problem,
                final Instant published) {
            this(service, name, schema, defaults, environment, live, problem, published, List.of());
        }
    }

    /** Returns a store that borrows {@code dataSource}. */
    static SettingStore using(final DataSource dataSource) {
        return new JdbiSettingStore(dataSource);
    }

    /** Publishes the shape and defaults of a group, replaces those of the last start and clears its problem. */
    void publish(String service, String name, String schema, String defaults, List<String> environment, boolean live);

    /** Publishes a group with detailed environment overrides (variable name and non-secret JSON value). */
    default void publishDetailed(
            final String service,
            final String name,
            final String schema,
            final String defaults,
            final List<EnvOverride> environmentOverrides,
            final boolean live) {
        publish(
                service,
                name,
                schema,
                defaults,
                environmentOverrides.stream().map(EnvOverride::path).toList(),
                live);
    }

    /** Records why the process refused its stored values. Null clears it. */
    void problem(String service, String name, @Nullable String problem);

    /** Records a consumer's environment-locked paths on a shared group and clears its consumer problem. */
    void reportConsumer(String service, String name, String consumer, List<String> environment);

    /** Records a consumer's detailed environment overrides on a shared group and clears its consumer problem. */
    default void reportConsumerDetailed(
            final String service,
            final String name,
            final String consumer,
            final List<EnvOverride> environmentOverrides) {
        reportConsumer(
                service,
                name,
                consumer,
                environmentOverrides.stream().map(EnvOverride::path).toList());
    }

    /** Records why a consumer refused a shared group's stored values. Null clears it. */
    void consumerProblem(String service, String name, String consumer, @Nullable String problem);

    List<Value> overrides(Collection<String> services);

    List<Group> groups();

    Optional<Group> group(String service, String name);

    /** Returns the services reported as consumers of {@code service}/{@code name}, sorted alphabetically. */
    default List<String> consumers(final String service, final String name) {
        return List.of();
    }

    /** One group's changes and revision guard inside {@link #changeAll}. */
    record BatchChange(
            String service, String name, Map<String, @Nullable String> values, Predicate<List<Value>> current) {}

    /** Result of {@link #changeAllWithReceipt}: either a conflicting group or the committed save receipt. */
    record BatchResult(@Nullable String conflict, @Nullable PackSaveReceipt receipt) {}

    /**
     * Sets and removes values of one group in one transaction if {@code current} holds. The group may be unpublished.
     *
     * @param values JSON text by path, null removes the value of the path
     * @param current asked with the group's values under a lock. False changes nothing
     * @return whether anything was written, which signals the service
     */
    boolean change(
            String service,
            String name,
            Map<String, @Nullable String> values,
            Actor actor,
            Predicate<List<Value>> current);

    /** Locked view of setting groups and overrides inside {@link #changeAllIf}. */
    interface LockedTransaction {

        /** Returns the active transaction handle for extra locks or reads, or {@code null} for in-memory stores. */
        @Nullable
        Handle handle();

        /** Returns the current published group metadata for {@code service}/{@code name}. */
        Optional<Group> group(String service, String name);

        /** Returns the current override rows for {@code service}/{@code name}. */
        List<Value> overrides(String service, String name);
    }

    /**
     * Applies {@link #change} and returns the transaction save receipt when the write commits.
     *
     * @return the save receipt on commit, or empty when {@code current} rejected the write
     */
    default Optional<PackSaveReceipt> changeWithReceipt(
            final String service,
            final String name,
            final Map<String, @Nullable String> values,
            final Actor actor,
            final Predicate<List<Value>> current) {
        return change(service, name, values, actor, current)
                ? Optional.of(new PackSaveReceipt("0", null, null))
                : Optional.empty();
    }

    /**
     * Applies every group change in {@code batch} in one transaction.
     *
     * @return empty when all changes commit, or {@code service/name} of the first group whose revision check failed
     */
    Optional<String> changeAll(List<BatchChange> batch, Actor actor);

    /** Applies {@link #changeAll} and returns either the conflicting group name or the transaction save receipt. */
    default BatchResult changeAllWithReceipt(final List<BatchChange> batch, final Actor actor) {
        final Optional<String> conflict = changeAll(batch, actor);
        return conflict.map(name -> new BatchResult(name, null))
                .orElseGet(() -> new BatchResult(null, batch.isEmpty() ? null : new PackSaveReceipt("0", null, null)));
    }

    /**
     * Locks all batch and extra groups in sorted order and commits only when {@code verify} returns empty.
     * The check runs inside the same transaction with every group locked.
     */
    <T> Optional<T> changeAllIf(
            List<BatchChange> batch,
            Collection<String> extraLockedGroups,
            Actor actor,
            Function<LockedTransaction, Optional<T>> verify);
}
