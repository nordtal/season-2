package eu.nordtal.season.proxy.config;

import eu.nordtal.season.settings.rule.Positive;
import eu.nordtal.season.spec.annotation.ConfigSpec;
import eu.nordtal.season.spec.annotation.Explain;
import eu.nordtal.season.spec.annotation.Key;
import eu.nordtal.season.spec.annotation.Name;
import eu.nordtal.season.spec.annotation.Order;

/** How fast the waiting room lets players onto {@code smp}. It applies while the proxy runs. */
@ConfigSpec
public interface QueueSpec {

    /** The seconds between two players let onto {@code smp}. */
    @Order(1)
    @Name("Delay between admissions to SMP")
    @Key("smp-interval-seconds")
    @Explain("A short delay can cause lag when many players return. A long delay makes players wait longer.")
    @Positive
    default int smpIntervalSeconds() {
        return 3;
    }
}
