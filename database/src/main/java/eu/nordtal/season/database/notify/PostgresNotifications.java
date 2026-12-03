package eu.nordtal.season.database.notify;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;

/**
 * An unpooled JDBC connection with a {@code LISTEN} per channel, polled with {@code getNotifications}.
 * A {@code socketTimeout} turns a dead peer into a {@link SQLException}.
 */
public final class PostgresNotifications implements Notifications {

    /** The time the liveness check after a quiet interval may take. */
    private static final int LIVENESS_CHECK_SECONDS = 5;

    private final Connection connection;
    private final PGConnection pg;
    private final Set<Channel> channels;
    private final Map<String, Channel> bySqlName;

    private PostgresNotifications(final Connection connection, final Set<Channel> channels) throws SQLException {
        this.connection = connection;
        this.pg = connection.unwrap(PGConnection.class);
        this.channels = channels;
        final Map<String, Channel> names = new HashMap<>(channels.size());
        for (final Channel channel : channels) {
            names.put(channel.sqlName(), channel);
        }
        this.bySqlName = Map.copyOf(names);
    }

    /**
     * Returns a connector that opens one dedicated connection per call.
     *
     * @param password the database password, null counts as empty
     * @param socketTimeoutSeconds the time after which a peer that vanished without closing fails
     * @param applicationName the name in {@code pg_stat_activity}
     */
    public static Connector connector(
            final String jdbcUrl,
            final String username,
            final String password,
            final int socketTimeoutSeconds,
            final String applicationName) {
        Objects.requireNonNull(jdbcUrl, "jdbcUrl");
        Objects.requireNonNull(username, "username");
        Objects.requireNonNull(applicationName, "applicationName");

        return channels -> {
            final Set<Channel> listenOn = Set.copyOf(channels);
            if (listenOn.isEmpty()) {
                throw new IllegalArgumentException("a connection with no channel would park forever");
            }
            final Properties properties = new Properties();
            properties.setProperty("user", username);
            properties.setProperty("password", password == null ? "" : password);
            properties.setProperty("socketTimeout", String.valueOf(socketTimeoutSeconds));
            properties.setProperty("tcpKeepAlive", "true");
            properties.setProperty("ApplicationName", applicationName);

            final Connection connection = DriverManager.getConnection(jdbcUrl, properties);
            try {
                try (Statement statement = connection.createStatement()) {
                    for (final Channel channel : listenOn) {
                        statement.execute("LISTEN " + channel.sqlName());
                    }
                }
                return new PostgresNotifications(connection, listenOn);
            } catch (final SQLException failure) {
                try {
                    connection.close();
                } catch (final SQLException ignored) {
                    // The connection already fails, and the caller retries.
                }
                throw failure;
            }
        };
    }

    /**
     * {@inheritDoc}
     *
     * A liveness check follows every timeout, as a dead peer also returns null.
     */
    @Override
    public Set<Channel> awaitNotification(final Duration timeout) throws SQLException {
        final PGNotification[] notifications = pg.getNotifications((int) Math.max(1L, timeout.toMillis()));
        if (notifications != null && notifications.length > 0) {
            final EnumSet<Channel> arrived = EnumSet.noneOf(Channel.class);
            for (final PGNotification notification : notifications) {
                final Channel channel = bySqlName.get(notification.getName());
                if (channel != null) {
                    arrived.add(channel);
                }
            }
            return arrived.isEmpty() ? channels : arrived;
        }
        if (!connection.isValid(LIVENESS_CHECK_SECONDS)) {
            throw new SQLException("The listening connection for "
                    + channels.stream().map(Channel::sqlName).sorted().collect(Collectors.joining(", "))
                    + " is no longer valid");
        }
        return Set.of();
    }

    @Override
    public void close() {
        try {
            connection.close();
        } catch (final SQLException ignored) {
            // The reconnect opens a new connection.
        }
    }
}
