package eu.nordtal.season.map;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.time.NetworkTime;
import eu.nordtal.season.database.access.AdminTree;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Standalone entry point for the Nordtal world map service. */
public final class MapMain {

    private static final Logger log = LoggerFactory.getLogger(MapMain.class);

    private MapMain() {}

    /** Starts the map HTTP server with a read-only PostgreSQL pool. */
    public static void main(final String[] args) {
        final MapConfig config = MapConfig.fromEnv(System.getenv());
        final @Nullable HikariDataSource dataSource = openReadOnlyPool(config);
        final Predicate<DiscordId> isAdmin = dataSource == null ? id -> false : AdminTree.using(dataSource)::isAdmin;

        final MapServer server = new MapServer(config, dataSource, isAdmin, NetworkTime.clock());
        server.start();
        Runtime.getRuntime()
                .addShutdownHook(new Thread(
                        () -> {
                            server.close();
                            if (dataSource != null) {
                                dataSource.close();
                            }
                        },
                        "map-shutdown"));
    }

    private static @Nullable HikariDataSource openReadOnlyPool(final MapConfig config) {
        if (config.databaseUrl().isBlank()) {
            log.warn("DATABASE_URL is empty, starting map server without database connection");
            return null;
        }
        final HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(config.databaseUrl());
        if (!config.databaseUser().isBlank()) {
            hikari.setUsername(config.databaseUser());
        }
        if (!config.databasePassword().isBlank()) {
            hikari.setPassword(config.databasePassword());
        }
        hikari.setReadOnly(true);
        hikari.setMaximumPoolSize(4);
        hikari.setMinimumIdle(1);
        hikari.setPoolName("nordtal-map-ro");
        return new HikariDataSource(hikari);
    }
}
