package eu.nordtal.season.proxy.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import com.velocitypowered.api.proxy.server.ServerInfo;
import eu.nordtal.season.common.season.SeasonState;
import eu.nordtal.season.common.time.ManualScheduler;
import eu.nordtal.season.database.access.AccessState;
import eu.nordtal.season.database.pack.PublishedPackStore;
import eu.nordtal.season.database.season.SeasonDirectory;
import eu.nordtal.season.limboprotocol.LimboProtocol;
import eu.nordtal.season.limboprotocol.WaitReason;
import eu.nordtal.season.proxy.MutableClock;
import eu.nordtal.season.proxy.NetworkServers;
import eu.nordtal.season.proxy.ProxyRenderer;
import eu.nordtal.season.proxy.ProxyRole;
import eu.nordtal.season.proxy.config.PackSpec;
import eu.nordtal.season.proxy.gate.BackendHealth;
import eu.nordtal.season.proxy.gate.LoginRoster;
import eu.nordtal.season.proxy.routing.SeasonRouting;
import eu.nordtal.season.proxy.season.SeasonWatch;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

/** A change of the active pack is offered at once to every player already in the waiting room. */
class PackChangeOfferTest {

    private static final String OLD = "a".repeat(40);
    private static final String NEW = "b".repeat(40);
    private static final String MAP = "d".repeat(40);
    private static final String NEW_MAP = "e".repeat(40);
    private static final NetworkServers SERVERS = new NetworkServers("limbo", "limbo-standby", "hunger-games", "smp");

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-14T03:29:08Z"));
    private final AtomicReference<PackConfig> spec = new AtomicReference<>(pack(OLD, true));
    /** The one instance the station reads, whose values change like those of a running setting. */
    private final PackSpec live = live(spec);

    private final WaitingBook book = new WaitingBook(
            () -> spec.get().spec().enabled(),
            () -> Duration.ofSeconds(180),
            Duration.ofSeconds(5),
            ProxyRole.LIVE,
            new AccessQueue("smp", () -> Duration.ofSeconds(3), clock),
            clock);
    private final LoginRoster roster = new LoginRoster();
    private final List<FakePlayer> online = new ArrayList<>();
    private final PackStation station = new PackStation(
            fake(ProxyServer.class, (method, arguments) -> switch (method) {
                case "getAllPlayers" -> online.stream().map(FakePlayer::player).toList();
                case "createResourcePackBuilder" -> new FakeBuilder((String) arguments[0]).builder();
                case "getServer" -> Optional.empty();
                default -> throw new UnsupportedOperationException(method);
            }),
            NOPLogger.NOP_LOGGER,
            new SeasonRouting(SERVERS),
            new SeasonWatch(
                    fake(SeasonDirectory.class, (method, arguments) -> SeasonState.UNREAD),
                    new ManualScheduler(),
                    clock,
                    NOPLogger.NOP_LOGGER,
                    (previous, current) -> {}),
            roster,
            new PackMessages(ProxyRenderer.RENDERER),
            () -> live,
            () -> spec.get().published(),
            book,
            new BackendHealth(clock));

    @Test
    void aPlayerInTheWaitingRoomIsOfferedTheNewPackAndLosesOnlyTheOldOneOnceApplied() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);

        spec.set(pack(NEW, true));
        assertEquals(1, station.packChanged());

        assertEquals(1, alex.offers.size());
        final ResourcePackInfo offer = alex.offers.getFirst();
        assertEquals(PackOffer.idOf(NEW), offer.getId());
        assertEquals("https://pack.nordtal.eu/" + NEW + ".zip", offer.getUrl());
        assertEquals(List.of(), alex.removed, "nothing is removed before the client answers");

        station.onPackStatus(status(alex, NEW, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));
        assertEquals(List.of(PackOffer.idOf(OLD)), alex.removed);
        assertEquals(0, alex.disconnects);
    }

    @Test
    void aChangeAfterAnEarlierOfferIsOfferedWithTheNewPack() {
        final FakePlayer early = online("Alex", "limbo", false);
        assertEquals(1, station.packChanged());
        assertEquals(PackOffer.idOf(OLD), early.offers.getFirst().getId());

        spec.set(pack(NEW, true));
        final FakePlayer late = online("Kai", "limbo", false);
        assertEquals(2, station.packChanged());

        assertEquals(PackOffer.idOf(NEW), early.offers.getLast().getId());
        assertEquals(PackOffer.idOf(NEW), late.offers.getLast().getId());
        assertEquals(
                "https://pack.nordtal.eu/" + NEW + ".zip", late.offers.getLast().getUrl());
    }

    @Test
    void exemptPlayersAndPlayersWithoutAServerAreLeftAlone() {
        final FakePlayer exempt = online("Steve", "limbo", true);
        final FakePlayer joining = online("Kai", null, false);

        spec.set(pack(NEW, true));
        assertEquals(0, station.packChanged());

        assertEquals(List.of(), exempt.offers);
        assertEquals(List.of(), joining.offers);
    }

    @Test
    void playersOnTheSmpAndInHungerGamesKeepTheirPack() {
        final FakePlayer miner = online("Alex", "smp", false);
        final FakePlayer fighter = online("Kai", "hunger-games", false);
        applied(miner, OLD);
        applied(fighter, OLD);

        spec.set(pack(NEW, true));
        assertEquals(0, station.packChanged());

        assertEquals(List.of(), miner.offers);
        assertEquals(List.of(), fighter.offers);
    }

    @Test
    void aPlayerWhoHasTheNewPackIsNotOfferedItAgain() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, NEW);

        spec.set(pack(NEW, true));
        assertEquals(0, station.packChanged());
        assertEquals(List.of(), alex.offers);
    }

    @Test
    void aPackTheProxyAlreadyCountsAsAppliedIsNotOfferedAgain() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);
        alex.velocityApplied.add(packInfo(NEW));

        spec.set(pack(NEW, true));
        assertEquals(0, station.packChanged());
        assertEquals(List.of(), alex.offers);
        assertEquals(List.of(PackOffer.idOf(OLD)), alex.removed, "the pack it replaced goes");
    }

    @Test
    void aPendingOfferThatTheChangeReplacedIsRemovedOnceTheClientAppliesIt() {
        final FakePlayer alex = online("Alex", "limbo", false);
        assertTrue(book.claimOffer(alex.uuid, PackKind.LANGUAGE, OLD));

        spec.set(pack(NEW, true));
        assertEquals(1, station.packChanged());
        station.onPackStatus(status(alex, OLD, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));
        station.onPackStatus(status(alex, NEW, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));

        assertEquals(List.of(PackOffer.idOf(OLD)), alex.removed);
        assertEquals(0, alex.disconnects);
    }

    @Test
    void everyPendingOfferThatTwoChangesReplacedIsRemovedOnceApplied() {
        final String latest = "c".repeat(40);
        final FakePlayer alex = online("Alex", "limbo", false);
        assertTrue(book.claimOffer(alex.uuid, PackKind.LANGUAGE, OLD));
        spec.set(pack(NEW, true));
        station.packChanged();
        spec.set(pack(latest, true));
        station.packChanged();

        station.onPackStatus(status(alex, OLD, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));
        station.onPackStatus(status(alex, NEW, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));

        assertEquals(List.of(PackOffer.idOf(OLD), PackOffer.idOf(NEW)), alex.removed);
    }

    @Test
    void aPackChangedBackToTheAppliedOneReplacesThePendingOffer() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);
        spec.set(pack(NEW, true));
        assertEquals(1, station.packChanged());

        spec.set(pack(OLD, true));
        assertEquals(0, station.packChanged());
        station.onPackStatus(status(alex, NEW, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));

        assertEquals(List.of(PackOffer.idOf(NEW)), alex.removed, "the pending pack goes, the active one stays");
        assertEquals(Optional.of(OLD), book.offeredSha1(alex.uuid, PackKind.LANGUAGE));
    }

    @Test
    void aPackThatTheProxyDidNotOfferStaysWhenApplied() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);

        station.onPackStatus(new PlayerResourcePackStatusEvent(
                alex.player(), UUID.randomUUID(), PlayerResourcePackStatusEvent.Status.SUCCESSFUL, null));

        assertEquals(List.of(), alex.removed);
    }

    @Test
    void aPlayerInTheWaitingRoomIsHeldForTheNewPackAtOnce() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);
        book.entered(alex.uuid);

        spec.set(pack(NEW, true));
        assertEquals(1, station.packChanged());

        assertEquals(
                Optional.of(WaitReason.PACK),
                LimboProtocol.decode(alex.limbo.getLast()).map(LimboProtocol.Message::reason));
    }

    @Test
    void aPlayerInTheWaitingRoomWhoDeclinesTheNewPackIsDisconnected() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);

        spec.set(pack(NEW, true));
        station.packChanged();
        station.onPackStatus(status(alex, NEW, PlayerResourcePackStatusEvent.Status.DECLINED));

        assertEquals(1, alex.disconnects);
        assertEquals(List.of(), alex.removed);
    }

    @Test
    void thePackALiveSwapSentOnTheSmpCountsAsAppliedAndTheOldOneGoes() {
        final FakePlayer miner = online("Alex", "smp", false);
        applied(miner, OLD);
        spec.set(pack(NEW, true));
        station.packChanged();

        station.onPackStatus(status(miner, NEW, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));

        assertEquals(List.of(PackOffer.idOf(OLD)), miner.removed);
        assertEquals(0, miner.disconnects);
    }

    @Test
    void aPlayerOnTheSmpWhoDeclinesTheLiveSwapIsDisconnectedAsAtJoin() {
        final FakePlayer miner = online("Alex", "smp", false);
        applied(miner, OLD);
        spec.set(pack(NEW, true));
        station.packChanged();

        station.onPackStatus(status(miner, NEW, PlayerResourcePackStatusEvent.Status.DECLINED));

        assertEquals(1, miner.disconnects);
        assertEquals(List.of(), miner.removed);
    }

    @Test
    void aPlayerOnTheSmpWhoseClientCannotLoadTheLiveSwapIsDisconnectedAsAtJoin() {
        for (final PlayerResourcePackStatusEvent.Status failure : List.of(
                PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD,
                PlayerResourcePackStatusEvent.Status.FAILED_RELOAD)) {
            spec.set(pack(OLD, true));
            final FakePlayer miner = online("Alex", "smp", false);
            applied(miner, OLD);
            spec.set(pack(NEW, true));
            station.packChanged();

            station.onPackStatus(status(miner, NEW, failure));

            assertEquals(1, miner.disconnects, failure.name());
        }
    }

    @Test
    void thePackALiveSwapAppliedIsNotOfferedAgainInTheWaitingRoom() {
        final FakePlayer miner = online("Alex", "smp", false);
        applied(miner, OLD);
        spec.set(pack(NEW, true));
        station.packChanged();
        station.onPackStatus(status(miner, NEW, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));

        miner.server = Optional.of(connection("limbo", miner.player(), miner.limbo));
        assertEquals(0, station.packChanged());
        assertEquals(List.of(), miner.offers);
    }

    @Test
    void aDisabledPackIsOfferedToNobody() {
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);

        spec.set(pack(NEW, false));
        assertEquals(0, station.packChanged());
        assertTrue(alex.offers.isEmpty());
    }

    // the map pack beside the language pack

    @Test
    void aPlayerInTheWaitingRoomIsOfferedTheLanguagePackAndTheMapPack() {
        spec.set(pack(OLD, true, MAP));
        final FakePlayer alex = online("Alex", "limbo", false);

        assertEquals(1, station.packChanged());

        assertEquals(
                List.of(PackOffer.idOf(OLD), PackOffer.idOf(MAP)),
                alex.offers.stream().map(ResourcePackInfo::getId).toList());
        assertEquals(
                "https://pack.nordtal.eu/" + MAP + ".zip", alex.offers.getLast().getUrl());
    }

    @Test
    void aNewMapPackIsOfferedAloneAndReplacesOnlyTheOldMapPack() {
        spec.set(pack(OLD, true, MAP));
        final FakePlayer alex = online("Alex", "limbo", false);
        applied(alex, OLD);
        assertTrue(book.claimOffer(alex.uuid, PackKind.MAP, MAP));
        book.packApplied(alex.uuid, PackKind.MAP, MAP);

        spec.set(pack(OLD, true, NEW_MAP));
        assertEquals(1, station.packChanged());
        station.onPackStatus(status(alex, NEW_MAP, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));

        assertEquals(
                List.of(PackOffer.idOf(NEW_MAP)),
                alex.offers.stream().map(ResourcePackInfo::getId).toList());
        assertEquals(List.of(PackOffer.idOf(MAP)), alex.removed, "the language pack stays");
    }

    @Test
    void aPlayerWaitsInTheWaitingRoomUntilTheMapPackIsAppliedToo() {
        spec.set(pack(OLD, true, MAP));
        final FakePlayer alex = online("Alex", "limbo", false);
        book.entered(alex.uuid);
        book.ready(alex.uuid);
        station.packChanged();

        station.onPackStatus(status(alex, OLD, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));
        assertEquals(
                Optional.of(WaitReason.PACK),
                LimboProtocol.decode(alex.limbo.getLast()).map(LimboProtocol.Message::reason));
        assertTrue(book.isWaiting(alex.uuid));

        station.onPackStatus(status(alex, MAP, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));
        assertNotEquals(
                Optional.of(WaitReason.PACK),
                LimboProtocol.decode(alex.limbo.getLast()).map(LimboProtocol.Message::reason),
                "both packs applied, only the missing backend holds the player");
    }

    @Test
    void aPlayerWhoDeclinesTheMapPackIsDisconnected() {
        spec.set(pack(OLD, true, MAP));
        final FakePlayer alex = online("Alex", "limbo", false);
        station.packChanged();

        station.onPackStatus(status(alex, MAP, PlayerResourcePackStatusEvent.Status.DECLINED));

        assertEquals(1, alex.disconnects);
    }

    @Test
    void theMapPackALiveSwapSentOnTheSmpCountsAsAppliedAndTheOldOneGoes() {
        spec.set(pack(OLD, true, MAP));
        final FakePlayer miner = online("Alex", "smp", false);
        applied(miner, OLD);
        assertTrue(book.claimOffer(miner.uuid, PackKind.MAP, MAP));
        book.packApplied(miner.uuid, PackKind.MAP, MAP);
        spec.set(pack(OLD, true, NEW_MAP));

        station.onPackStatus(status(miner, NEW_MAP, PlayerResourcePackStatusEvent.Status.SUCCESSFUL));

        assertEquals(List.of(PackOffer.idOf(MAP)), miner.removed);
        miner.server = Optional.of(connection("limbo", miner.player(), miner.limbo));
        assertEquals(0, station.packChanged(), "the swapped map pack is not offered again");
    }

    private void applied(final FakePlayer player, final String sha1) {
        assertTrue(book.claimOffer(player.uuid, PackKind.LANGUAGE, sha1));
        book.packApplied(player.uuid, PackKind.LANGUAGE, sha1);
    }

    private FakePlayer online(final String name, final String server, final boolean exempt) {
        final FakePlayer player = new FakePlayer(name, server);
        roster.remember(player.uuid, state(player.uuid, exempt));
        online.add(player);
        return player;
    }

    private static AccessState state(final UUID uuid, final boolean exempt) {
        return new AccessState(
                uuid,
                new eu.nordtal.season.common.id.DiscordId("1"),
                null,
                true,
                null,
                false,
                false,
                exempt,
                0,
                Locale.ENGLISH,
                null,
                SeasonState.UNREAD);
    }

    private static ResourcePackInfo packInfo(final String sha1) {
        final byte[] hash = HexFormat.of().parseHex(sha1);
        return fake(ResourcePackInfo.class, (method, arguments) -> switch (method) {
            case "getHash" -> hash;
            default -> throw new UnsupportedOperationException(method);
        });
    }

    private static PlayerResourcePackStatusEvent status(
            final FakePlayer player, final String sha1, final PlayerResourcePackStatusEvent.Status status) {
        return new PlayerResourcePackStatusEvent(player.player(), PackOffer.idOf(sha1), status, null);
    }

    private record PackConfig(
            PackSpec spec, java.util.Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack> published) {}

    private static PackSpec live(final AtomicReference<PackConfig> current) {
        return new PackSpec() {
            @Override
            public boolean enabled() {
                return current.get().spec().enabled();
            }

            @Override
            public boolean force() {
                return current.get().spec().force();
            }

            @Override
            public int applyTimeoutSeconds() {
                return current.get().spec().applyTimeoutSeconds();
            }
        };
    }

    private static PackConfig pack(final String sha1, final boolean enabled) {
        return pack(sha1, enabled, "");
    }

    private static PackConfig pack(final String sha1, final boolean enabled, final String mapSha1) {
        final java.util.Map<PublishedPackStore.Kind, PublishedPackStore.PublishedPack> published =
                new java.util.EnumMap<>(PublishedPackStore.Kind.class);
        if (!sha1.isEmpty()) {
            published.put(
                    PublishedPackStore.Kind.MAIN,
                    new PublishedPackStore.PublishedPack(
                            PublishedPackStore.Kind.MAIN,
                            "https://pack.nordtal.eu/" + sha1 + ".zip",
                            sha1,
                            Instant.EPOCH));
        }
        if (!mapSha1.isEmpty()) {
            published.put(
                    PublishedPackStore.Kind.MAP,
                    new PublishedPackStore.PublishedPack(
                            PublishedPackStore.Kind.MAP,
                            "https://pack.nordtal.eu/" + mapSha1 + ".zip",
                            mapSha1,
                            Instant.EPOCH));
        }
        return new PackConfig(
                new PackSpec() {
                    @Override
                    public boolean enabled() {
                        return enabled;
                    }
                },
                java.util.Map.copyOf(published));
    }

    private static final class FakePlayer {

        private final String name;
        private final UUID uuid = UUID.randomUUID();
        private Optional<ServerConnection> server = Optional.empty();
        private final List<ResourcePackInfo> offers = new ArrayList<>();
        private final List<UUID> removed = new ArrayList<>();
        private final List<ResourcePackInfo> velocityApplied = new ArrayList<>();
        private final List<byte[]> limbo = new ArrayList<>();
        private int disconnects;
        private final Player player;

        FakePlayer(final String name, final String server) {
            this.name = name;
            this.player = fake(Player.class, (method, arguments) -> switch (method) {
                case "getUniqueId" -> uuid;
                case "getUsername" -> this.name;
                case "getCurrentServer" -> this.server;
                case "getAppliedResourcePacks" -> List.copyOf(velocityApplied);
                case "sendResourcePackOffer" -> {
                    offers.add((ResourcePackInfo) arguments[0]);
                    yield null;
                }
                case "removeResourcePacks" -> {
                    removed.add((UUID) arguments[0]);
                    removed.addAll(Arrays.asList((UUID[]) arguments[1]));
                    yield null;
                }
                case "disconnect" -> {
                    disconnects++;
                    yield null;
                }
                default -> throw new UnsupportedOperationException(method);
            });
            this.server = server == null ? Optional.empty() : Optional.of(connection(server, player, limbo));
        }

        Player player() {
            return player;
        }
    }

    private static ServerConnection connection(final String name, final Player player, final List<byte[]> sent) {
        final ServerInfo info = new ServerInfo(name, InetSocketAddress.createUnresolved(name, 25565));
        return fake(ServerConnection.class, (method, arguments) -> switch (method) {
            case "getServerInfo" -> info;
            case "getPlayer" -> player;
            case "sendPluginMessage" -> sent.add((byte[]) arguments[1]);
            default -> throw new UnsupportedOperationException(method);
        });
    }

    /** Builds a pack offer that keeps what the station set. */
    private static final class FakeBuilder {

        private final String url;
        private UUID id;
        private byte[] hash;
        private ResourcePackInfo.Builder builder;

        FakeBuilder(final String url) {
            this.url = url;
            this.builder = fake(ResourcePackInfo.Builder.class, (method, arguments) -> {
                switch (method) {
                    case "setId" -> id = (UUID) arguments[0];
                    case "setHash" -> hash = (byte[]) arguments[0];
                    case "setShouldForce", "setPrompt" -> {}
                    case "build" -> {
                        return info();
                    }
                    default -> throw new UnsupportedOperationException(method);
                }
                return this.builder;
            });
        }

        ResourcePackInfo.Builder builder() {
            return builder;
        }

        private ResourcePackInfo info() {
            final UUID packId = id;
            final byte[] packHash = hash;
            return fake(ResourcePackInfo.class, (method, arguments) -> switch (method) {
                case "getId" -> packId;
                case "getUrl" -> url;
                case "getHash" -> packHash;
                default -> throw new UnsupportedOperationException(method);
            });
        }
    }

    @FunctionalInterface
    private interface Answer {
        Object answer(String method, Object[] arguments);
    }

    private static <T> T fake(final Class<T> type, final Answer answer) {
        return type.cast(Proxy.newProxyInstance(
                PackChangeOfferTest.class.getClassLoader(),
                new Class<?>[] {type},
                (self, method, arguments) -> switch (method.getName()) {
                    case "toString" -> type.getSimpleName();
                    default -> answer.answer(method.getName(), arguments == null ? new Object[0] : arguments);
                }));
    }
}
