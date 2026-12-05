package eu.nordtal.season.smp.config;

import eu.nordtal.season.settings.rule.Between;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Help;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.Order;

/** The {@code tunnel-miner} group configures the Survival mining speed of the Tunnel Miner enchantment. */
@ConfigSpec
public interface TunnelMinerSpec {

    double MIN_TIME_FACTOR = 0.01;
    double MAX_TIME_FACTOR = 1.0;

    @Order(1)
    @Name("Mining time multiplier")
    @Key("time-factor")
    @Help("Multiplies the total time to break the blocks in the next tunnel step. Lower values mine faster.")
    @Between(least = MIN_TIME_FACTOR, most = MAX_TIME_FACTOR)
    default double timeFactor() {
        return 0.08;
    }
}
