package eu.nordtal.season.smp.grave;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class GravesCreateTest {

    @Test
    void databaseFailureRecoversItemsAndExperienceOnTheMainThread() {
        final List<Runnable> mainQueue = new ArrayList<>();
        final AtomicBoolean drew = new AtomicBoolean();
        final List<RuntimeException> errors = new ArrayList<>();
        final List<Material> dropped = new ArrayList<>();
        final AtomicInteger spawnedXp = new AtomicInteger();

        final World world = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[] {World.class},
                (_, method, args) -> switch (method.getName()) {
                    case "dropItemNaturally" -> {
                        dropped.add(((ItemStack) args[1]).getType());
                        yield null;
                    }
                    case "spawn" -> {
                        @SuppressWarnings("unchecked")
                        final Consumer<ExperienceOrb> init = (Consumer<ExperienceOrb>) args[2];
                        final ExperienceOrb orb = (ExperienceOrb) Proxy.newProxyInstance(
                                ExperienceOrb.class.getClassLoader(),
                                new Class<?>[] {ExperienceOrb.class},
                                (_, oMethod, oArgs) -> {
                                    if ("setExperience".equals(oMethod.getName())) {
                                        spawnedXp.set((int) oArgs[0]);
                                        return null;
                                    }
                                    throw new UnsupportedOperationException("ExperienceOrb." + oMethod.getName());
                                });
                        init.accept(orb);
                        yield orb;
                    }
                    default -> throw new UnsupportedOperationException("World." + method.getName());
                });
        final Location at = new Location(world, 10.5, 64, 20.5);
        final ItemStack[] contents = new ItemStack[] {
            fakeStack(Material.DIAMOND_SWORD), null, fakeStack(Material.AIR), fakeStack(Material.GOLDEN_APPLE)
        };

        Graves.createAsync(
                Runnable::run,
                mainQueue::add,
                () -> {
                    throw new IllegalStateException("db down");
                },
                _ -> drew.set(true),
                () -> Graves.dropAt(at, contents, 42),
                errors::add);

        assertFalse(drew.get());
        assertEquals(1, errors.size());
        assertEquals(1, mainQueue.size(), "recovery is scheduled on the main thread");

        mainQueue.forEach(Runnable::run);

        assertEquals(List.of(Material.DIAMOND_SWORD, Material.GOLDEN_APPLE), dropped);
        assertEquals(42, spawnedXp.get());
    }

    @Test
    void successfulWriteDrawsGraveWithoutRunningRecovery() {
        final AtomicBoolean drew = new AtomicBoolean();
        final AtomicBoolean recovered = new AtomicBoolean();
        final GraveRow expected = new GraveRow(
                UUID.randomUUID(), "owner", UUID.randomUUID(), "world", 1, 64, 2, new byte[0], 10, Instant.EPOCH);

        Graves.createAsync(
                Runnable::run,
                Runnable::run,
                () -> expected,
                row -> drew.set(row.equals(expected)),
                () -> recovered.set(true),
                _ -> recovered.set(true));

        assertTrue(drew.get());
        assertFalse(recovered.get());
    }

    private static ItemStack fakeStack(final Material type) {
        return new ItemStack() {
            @Override
            public Material getType() {
                return type;
            }
        };
    }
}
