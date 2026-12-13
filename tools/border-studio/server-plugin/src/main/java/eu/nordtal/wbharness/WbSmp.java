package eu.nordtal.wbharness;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.jspecify.annotations.Nullable;

/** Loads the border wall of the SMP jar by reflection and builds its border specs from shapes. */
final class WbSmp implements AutoCloseable {

    private final URLClassLoader loader;
    private final Object wall;
    private final Method apply;
    private final Method regions;
    private final Method open;
    private final Method stop;
    private final Method tick;
    private final Class<?> specClass;
    private final Class<?> worldSpecClass;
    private final Class<?> polySpecClass;
    private final Class<?> cornerSpecClass;

    WbSmp(
            final Path smpJar,
            final ClassLoader parent,
            final Consumer<Runnable> nextTick,
            final Consumer<Player> pushSound,
            final Predicate<Player> admin,
            final DoubleSupplier speed)
            throws ReflectiveOperationException, IOException {
        this.loader = new URLClassLoader(new URL[] {smpJar.toUri().toURL()}, parent);
        final Class<?> wallClass = loader.loadClass("eu.nordtal.season.smp.wall.BorderWall");
        this.specClass = loader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec");
        this.worldSpecClass = loader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec$World");
        this.polySpecClass = loader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec$Polygon");
        this.cornerSpecClass = loader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec$Corner");
        final Constructor<?> ctor = wallClass.getConstructor(
                Clock.class, Consumer.class, Consumer.class, Predicate.class, String.class, DoubleSupplier.class);
        this.wall = ctor.newInstance(Clock.systemUTC(), nextTick, pushSound, admin, "world", speed);
        this.apply = wallClass.getMethod("apply", specClass, Collection.class);
        this.regions = wallClass.getMethod("regions", Set.class, Collection.class);
        this.open = wallClass.getMethod("open", Collection.class, Collection.class);
        this.stop = wallClass.getMethod("stop", Collection.class);
        this.tick = wallClass.getMethod("tick", Collection.class);
    }

    Listener listener() {
        return (Listener) wall;
    }

    void apply(final Object spec, final Collection<? extends Player> online) throws Exception {
        invoke(apply, spec, online);
    }

    void regions(final Set<String> names, final Collection<? extends Player> online) throws Exception {
        invoke(regions, names, online);
    }

    void open(final String region, final Collection<? extends Player> online) throws Exception {
        invoke(open, List.of(region), online);
    }

    /**
     * Reads the overworld regions the wall has fully opened, which excludes a region its front is still reaching.
     * The wall exposes no getter, so this reads its private field and fails when the field is renamed.
     */
    Set<String> openRegions() throws ReflectiveOperationException {
        final Field field = wall.getClass().getDeclaredField("open");
        field.setAccessible(true);
        final Set<String> names = new HashSet<>();
        for (final Object name : (Set<?>) field.get(wall)) {
            names.add((String) name);
        }
        return names;
    }

    void stop(final Collection<? extends Player> online) throws Exception {
        invoke(stop, online);
    }

    void tick(final Collection<? extends Player> online) throws Exception {
        invoke(tick, online);
    }

    /** Builds a border spec whose worlds carry the polygons of the shape. */
    Object spec(final WbShapes.Shape shape) {
        final List<Object> worlds = List.of(
                world("world", shape.overworld()),
                world("world_nether", shape.nether()),
                world("world_the_end", shape.end()));
        return Proxy.newProxyInstance(loader, new Class<?>[] {specClass}, (proxy, method, args) -> {
            if (method.getName().equals("worlds")) {
                return worlds;
            }
            return defaultValue(method.getReturnType());
        });
    }

    @Override
    public void close() throws IOException {
        loader.close();
    }

    private void invoke(final Method method, final Object... args) throws Exception {
        try {
            method.invoke(wall, args);
        } catch (final InvocationTargetException e) {
            final Throwable cause = e.getCause();
            throw cause instanceof Exception ex ? ex : e;
        }
    }

    private Object world(final String name, final List<WbShapes.Poly> polys) {
        final List<Object> specs = polys.stream().map(this::polygon).toList();
        return Proxy.newProxyInstance(loader, new Class<?>[] {worldSpecClass}, (p, m, a) -> switch (m.getName()) {
            case "world" -> name;
            case "enabled" -> true;
            case "polygons" -> specs;
            default -> defaultValue(m.getReturnType());
        });
    }

    private Object polygon(final WbShapes.Poly poly) {
        final List<Object> corners = new ArrayList<>();
        for (int i = 0; i < poly.corners().length; i += 2) {
            corners.add(corner(poly.corners()[i], poly.corners()[i + 1]));
        }
        return Proxy.newProxyInstance(loader, new Class<?>[] {polySpecClass}, (p, m, a) -> switch (m.getName()) {
            case "name" -> poly.name();
            case "corners" -> corners;
            default -> defaultValue(m.getReturnType());
        });
    }

    private Object corner(final int x, final int z) {
        return Proxy.newProxyInstance(loader, new Class<?>[] {cornerSpecClass}, (p, m, a) -> switch (m.getName()) {
            case "x" -> x;
            case "z" -> z;
            default -> defaultValue(m.getReturnType());
        });
    }

    private static @Nullable Object defaultValue(final Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0.0;
        }
        if (type == float.class) {
            return 0f;
        }
        return null;
    }
}
