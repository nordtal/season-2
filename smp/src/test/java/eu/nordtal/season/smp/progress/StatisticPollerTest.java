package eu.nordtal.season.smp.progress;

import static org.junit.jupiter.api.Assertions.assertEquals;

import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveType;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.Test;

class StatisticPollerTest {

    @Test
    void readResolvesAndCachesObjectiveStatisticAndSubjects() {
        final StatisticPoller poller = new StatisticPoller(null, () -> null, null, null);
        final Objective objective = new Objective(
                "mine-stone",
                ObjectiveType.STATISTIC,
                "",
                100,
                List.of(),
                "mine_block",
                List.of("minecraft:stone", "minecraft:deepslate"),
                "",
                0,
                0);
        final Player player = fakePlayer(UUID.randomUUID(), (stat, mat) -> {
            if (stat == Statistic.MINE_BLOCK && mat == Material.STONE) {
                return 7;
            }
            if (stat == Statistic.MINE_BLOCK && mat == Material.DEEPSLATE) {
                return 5;
            }
            return 0;
        });

        assertEquals(12L, poller.read(player, objective));
        assertEquals(1, poller.cachedObjectiveCount());
        assertEquals(12L, poller.read(player, objective));
        assertEquals(1, poller.cachedObjectiveCount());
    }

    @Test
    void onQuitForgetsPlayerBaseline() {
        final StatisticPoller poller = new StatisticPoller(null, () -> null, null, null);
        final UUID playerId = UUID.randomUUID();
        final Player player = fakePlayer(playerId, (_, _) -> 0);

        poller.onQuit(new PlayerQuitEvent(player, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED));

        assertEquals(0, poller.baselineCount());
    }

    @FunctionalInterface
    private interface MaterialStat {
        int get(Statistic statistic, Material material);
    }

    private static Player fakePlayer(final UUID id, final MaterialStat stats) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (_, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getStatistic" -> {
                        if (args.length == 2 && args[1] instanceof Material material) {
                            yield stats.get((Statistic) args[0], material);
                        }
                        yield 0;
                    }
                    default -> throw new UnsupportedOperationException("Player." + method.getName());
                });
    }
}
