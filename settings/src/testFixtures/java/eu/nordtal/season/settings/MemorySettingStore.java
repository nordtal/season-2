package eu.nordtal.season.settings;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.database.setting.SettingStore;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jdbi.v3.core.Handle;
import org.jspecify.annotations.Nullable;
import org.slf4j.LoggerFactory;

/**
 * A settings store in memory, for a test that loads settings the way its process does.
 *
 * A published schema and its defaults come back with their object keys in jsonb's order, as the database returns them.
 */
public final class MemorySettingStore implements SettingStore {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private final Map<String, Group> groups = new TreeMap<>();
    private final Map<String, Map<String, List<EnvOverride>>> consumerEnv = new TreeMap<>();
    private final Map<String, Map<String, String>> consumerProblems = new TreeMap<>();
    private final Map<String, Value> values = new TreeMap<>();
    private final Map<String, Actor> actors = new TreeMap<>();

    /** Returns the settings of {@code service} in this store, with an environment that sets nothing. */
    public DatabaseSettings settings(final String service) {
        return settings(service, Environment.of("NORDTAL_TEST").reading(variable -> null));
    }

    public DatabaseSettings settings(final String service, final Environment environment) {
        return DatabaseSettings.over(this, service, environment, LoggerFactory.getLogger(MemorySettingStore.class));
    }

    /** Stores {@code value} at a path as an admin would, as JSON. A string that is JSON is stored as it is. */
    public synchronized MemorySettingStore set(
            final String service, final String group, final String path, final Object value) {
        final String json = value instanceof final String text && looksLikeJson(text) ? text : GSON.toJson(value);
        values.put(key(service, group, path), new Value(service, group, path, json));
        actors.put(key(service, group, path), Actor.STEWARD);
        return this;
    }

    /**
     * Returns {@code group} of {@code service} loaded from {@code values}.
     * The values are stored as an admin would store them.
     *
     * @throws SettingsException with the reason the check refused them. A process would only record
     *     it.
     */
    public <T> T checked(
            final String service, final eu.nordtal.season.settings.Group<T> group, final Map<String, ?> values)
            throws SettingsException {
        final String owner = group.network() ? NETWORK : service;
        values.forEach((path, value) -> set(owner, group.name(), path, value));
        final T taken = settings(service).load(group).get();
        final @Nullable String problem = group.network()
                ? consumerProblems
                        .getOrDefault(owner + "/" + group.name(), Map.of())
                        .get(service)
                : group(owner, group.name()).map(Group::problem).orElse(null);
        if (problem != null) {
            throw new SettingsException(problem);
        }
        return taken;
    }

    /** Returns who stored the value at a path, or {@code null} when nothing is stored there. */
    public synchronized @Nullable Actor actorAt(final String service, final String group, final String path) {
        return actors.get(key(service, group, path));
    }

    @Override
    public synchronized void publish(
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
    public synchronized void publishDetailed(
            final String service,
            final String name,
            final String schema,
            final String defaults,
            final List<EnvOverride> environmentOverrides,
            final boolean live) {
        groups.put(
                service + "/" + name,
                new Group(
                        service,
                        name,
                        asJsonb(schema),
                        asJsonb(defaults),
                        environmentOverrides.stream().map(EnvOverride::path).toList(),
                        live,
                        null,
                        Instant.EPOCH,
                        environmentOverrides));
    }

    @Override
    public synchronized void problem(final String service, final String name, final @Nullable String problem) {
        final Group group = groups.get(service + "/" + name);
        if (group != null) {
            groups.put(
                    service + "/" + name,
                    new Group(
                            service,
                            name,
                            group.schema(),
                            group.defaults(),
                            group.environment(),
                            group.live(),
                            problem,
                            group.published(),
                            group.environmentOverrides()));
        }
    }

    @Override
    public synchronized void reportConsumer(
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
    public synchronized void reportConsumerDetailed(
            final String service,
            final String name,
            final String consumer,
            final List<EnvOverride> environmentOverrides) {
        final String key = service + "/" + name;
        consumerEnv.computeIfAbsent(key, ignored -> new TreeMap<>()).put(consumer, List.copyOf(environmentOverrides));
        final Map<String, String> problems = consumerProblems.get(key);
        if (problems != null) {
            problems.remove(consumer);
        }
    }

    @Override
    public synchronized void consumerProblem(
            final String service, final String name, final String consumer, final @Nullable String problem) {
        final String key = service + "/" + name;
        if (problem == null) {
            final Map<String, String> problems = consumerProblems.get(key);
            if (problems != null) {
                problems.remove(consumer);
            }
        } else {
            consumerProblems.computeIfAbsent(key, ignored -> new TreeMap<>()).put(consumer, problem);
        }
    }

    @Override
    public synchronized List<Value> overrides(final Collection<String> services) {
        return values.values().stream()
                .filter(value -> services.contains(value.service()))
                .toList();
    }

    @Override
    public synchronized List<Group> groups() {
        return groups.values().stream().map(this::withConsumers).toList();
    }

    @Override
    public synchronized Optional<Group> group(final String service, final String name) {
        return Optional.ofNullable(groups.get(service + "/" + name)).map(this::withConsumers);
    }

    @Override
    public synchronized List<String> consumers(final String service, final String name) {
        final String key = service + "/" + name;
        final java.util.Set<String> names = new java.util.TreeSet<>();
        names.addAll(consumerEnv.getOrDefault(key, Map.of()).keySet());
        names.addAll(consumerProblems.getOrDefault(key, Map.of()).keySet());
        return List.copyOf(names);
    }

    private Group withConsumers(final Group group) {
        final String key = group.service() + "/" + group.name();
        final Map<String, List<EnvOverride>> envMap = consumerEnv.getOrDefault(key, Map.of());
        final Map<String, String> problemMap = consumerProblems.getOrDefault(key, Map.of());
        if (envMap.isEmpty() && problemMap.isEmpty()) {
            return group;
        }
        final Map<String, EnvOverride> mergedOverrides = new TreeMap<>();
        group.environmentOverrides().forEach(override -> mergedOverrides.put(override.path(), override));
        envMap.values()
                .forEach(list -> list.forEach(override -> mergedOverrides.putIfAbsent(override.path(), override)));
        final java.util.Set<String> mergedEnv = new java.util.TreeSet<>(group.environment());
        mergedEnv.addAll(mergedOverrides.keySet());
        final java.util.List<String> allProblems = new java.util.ArrayList<>();
        if (group.problem() != null && !group.problem().isBlank()) {
            allProblems.add(group.problem());
        }
        problemMap.forEach((consumer, problem) -> allProblems.add(consumer + ": " + problem));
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
                List.copyOf(mergedOverrides.values()));
    }

    @Override
    public synchronized boolean change(
            final String service,
            final String name,
            final Map<String, @Nullable String> changes,
            final Actor actor,
            final Predicate<List<Value>> current) {
        final List<Value> mine = values.values().stream()
                .filter(value ->
                        value.service().equals(service) && value.group().equals(name))
                .toList();
        if (!current.test(mine)) {
            return false;
        }
        changes.forEach((path, value) -> {
            if (value == null) {
                values.remove(key(service, name, path));
                actors.remove(key(service, name, path));
            } else {
                values.put(key(service, name, path), new Value(service, name, path, value));
                actors.put(key(service, name, path), actor);
            }
        });
        return true;
    }

    @Override
    public synchronized Optional<String> changeAll(final List<BatchChange> batch, final Actor actor) {
        for (final BatchChange item : batch) {
            final List<Value> mine = values.values().stream()
                    .filter(value -> value.service().equals(item.service())
                            && value.group().equals(item.name()))
                    .toList();
            if (!item.current().test(mine)) {
                return Optional.of(item.service() + "/" + item.name());
            }
        }
        for (final BatchChange item : batch) {
            item.values().forEach((path, value) -> {
                if (value == null) {
                    values.remove(key(item.service(), item.name(), path));
                    actors.remove(key(item.service(), item.name(), path));
                } else {
                    values.put(
                            key(item.service(), item.name(), path),
                            new Value(item.service(), item.name(), path, value));
                    actors.put(key(item.service(), item.name(), path), actor);
                }
            });
        }
        return Optional.empty();
    }

    @Override
    public synchronized <T> Optional<T> changeAllIf(
            final List<BatchChange> batch,
            final Collection<String> extraLockedGroups,
            final Actor actor,
            final Function<LockedTransaction, Optional<T>> verify) {
        final LockedTransaction view = new LockedTransaction() {
            @Override
            public @Nullable Handle handle() {
                return null;
            }

            @Override
            public Optional<Group> group(final String service, final String name) {
                return MemorySettingStore.this.group(service, name);
            }

            @Override
            public List<Value> overrides(final String service, final String name) {
                return values.values().stream()
                        .filter(value ->
                                value.service().equals(service) && value.group().equals(name))
                        .toList();
            }
        };
        final Optional<T> rejected = verify.apply(view);
        if (rejected.isPresent()) {
            return rejected;
        }
        for (final BatchChange item : batch) {
            item.values().forEach((path, value) -> {
                if (value == null) {
                    values.remove(key(item.service(), item.name(), path));
                    actors.remove(key(item.service(), item.name(), path));
                } else {
                    values.put(
                            key(item.service(), item.name(), path),
                            new Value(item.service(), item.name(), path, value));
                    actors.put(key(item.service(), item.name(), path), actor);
                }
            });
        }
        return Optional.empty();
    }

    private static String key(final String service, final String group, final String path) {
        return service + "/" + group + "/" + path;
    }

    /** Returns {@code json} with every object's keys as jsonb keeps them: shorter keys first, then by their bytes. */
    private static String asJsonb(final String json) {
        return GSON.toJson(jsonbOrdered(JsonParser.parseString(json)));
    }

    private static JsonElement jsonbOrdered(final JsonElement element) {
        if (element instanceof final JsonArray array) {
            final JsonArray ordered = new JsonArray();
            array.forEach(item -> ordered.add(jsonbOrdered(item)));
            return ordered;
        }
        if (element instanceof final JsonObject object) {
            final JsonObject ordered = new JsonObject();
            object.keySet().stream()
                    .sorted(Comparator.comparingInt((String key) -> key.getBytes(StandardCharsets.UTF_8).length)
                            .thenComparing(key -> key.getBytes(StandardCharsets.UTF_8), Arrays::compareUnsigned))
                    .forEach(key -> ordered.add(key, jsonbOrdered(object.get(key))));
            return ordered;
        }
        return element;
    }

    private static boolean looksLikeJson(final String text) {
        try {
            final JsonElement parsed = JsonParser.parseString(text);
            return parsed.isJsonArray() || parsed.isJsonObject();
        } catch (final RuntimeException notJson) {
            return false;
        }
    }
}
