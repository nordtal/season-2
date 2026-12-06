package eu.nordtal.season.steward;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.JournalDetail;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.access.AccessDirectory;
import eu.nordtal.season.database.access.AccessSource;
import eu.nordtal.season.database.access.MemberState;
import eu.nordtal.season.database.alert.Alert;
import eu.nordtal.season.database.alert.AlertBook;
import eu.nordtal.season.database.alert.DiscordRole;
import eu.nordtal.season.database.audit.JournalAction;
import eu.nordtal.season.database.mode.ModeStateStore;
import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import eu.nordtal.season.database.mode.ModeStateStore.Stack;
import eu.nordtal.season.database.mode.ModeStateStore.State;
import eu.nordtal.season.database.payment.Bookings;
import eu.nordtal.season.database.payment.PaymentMatch;
import eu.nordtal.season.database.payment.PaymentRequest;
import eu.nordtal.season.database.payment.PaymentRequestStatus;
import eu.nordtal.season.database.payment.PaymentRequests;
import eu.nordtal.season.database.payment.TabRefusal;
import eu.nordtal.season.database.payment.Tiers;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.steward.StewardPreviewNbt.StoredItem;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

/** Seeds users, linked Minecraft profiles, player inventories, Ender Chests and payment requests. */
final class StewardPreviewPeople {

    static final DiscordId ROOT_ADMIN = DiscordId.of("200000000000000001");
    static final DiscordId ACTIVE_PLAYER = DiscordId.of("200000000000000002");
    static final DiscordId SUPPORTER = DiscordId.of("200000000000000003");
    static final DiscordId OPEN_PAYER = DiscordId.of("200000000000000004");
    static final DiscordId OVERDUE_PAYER = DiscordId.of("200000000000000005");
    static final DiscordId EXPIRED_PAYER = DiscordId.of("200000000000000006");
    static final DiscordId CANCELLED_PAYER = DiscordId.of("200000000000000007");

    static final UUID ROOT_MC = UUID.fromString("8a3b4c5d-0001-4000-8000-000000000001");
    static final UUID ACTIVE_MC = UUID.fromString("8a3b4c5d-0002-4000-8000-000000000002");
    static final UUID SUPPORTER_MC = UUID.fromString("8a3b4c5d-0003-4000-8000-000000000003");

    private StewardPreviewPeople() {}

    /** Seeds users, Minecraft links, inventories, SMP stats and payment requests idempotently. */
    static void seed(final TestDatabase postgres, final String adminId, final Instant now) throws SQLException {
        final DataSource owner = postgres.dataSource();
        final AccessDirectory access = AccessDirectory.using(owner, Clock.systemUTC());
        if (!access.people(1).isEmpty()) {
            return;
        }
        seedUsers(postgres, access, adminId);
        seedSmpStats(owner);
        seedInventories(postgres.dataSourceAs(DatabaseRole.SMP));
        seedPayments(owner, adminId, now);
        seedRoleAlert(owner);
    }

    private static void seedUsers(final TestDatabase postgres, final AccessDirectory access, final String adminId)
            throws SQLException {
        final ZoneId berlin = ZoneId.of("Europe/Berlin");
        final DiscordId previewAdmin = DiscordId.of(adminId);
        registerMember(access, previewAdmin, "preview", "Preview", Locale.ENGLISH, "de", "flag_de", berlin, 0L);
        registerMember(access, ROOT_ADMIN, "hmtill", "Till", Locale.GERMAN, "de", "flag_de", berlin, 42 * 3600L);
        access.link(ROOT_ADMIN, ROOT_MC);
        access.setMinecraftName(ROOT_MC, "hmtill");
        makeRootAdmin(postgres.dataSource(), ROOT_ADMIN);

        registerMember(access, ACTIVE_PLAYER, "oheffi", "Effi", Locale.ENGLISH, "de", "flag_de", berlin, 18 * 3600L);
        access.link(ACTIVE_PLAYER, ACTIVE_MC);
        access.setMinecraftName(ACTIVE_MC, "ohEffi");

        registerMember(access, SUPPORTER, "lars_k", "Lars", Locale.GERMAN, "at", "flag_at", berlin, 9 * 3600L);
        access.link(SUPPORTER, SUPPORTER_MC);
        access.setMinecraftName(SUPPORTER_MC, "LarsK");
        access.grantAccess(SUPPORTER, 30, AccessSource.ADMIN, null);

        registerMember(access, OPEN_PAYER, "mika_dev", "Mika", Locale.ENGLISH, "ch", "flag_ch", berlin, 0L);
        registerMember(access, OVERDUE_PAYER, "sara_b", "Sara", Locale.GERMAN, "de", "flag_de", berlin, 3 * 3600L);
        registerMember(access, EXPIRED_PAYER, "nico_m", "Nico", Locale.ENGLISH, null, null, null, 0L);
        access.setMemberState(EXPIRED_PAYER, MemberState.LEFT);
        registerMember(access, CANCELLED_PAYER, "finn_w", "Finn", Locale.ENGLISH, "nl", "flag_nl", berlin, 2 * 3600L);
    }

    private static void registerMember(
            final AccessDirectory access,
            final DiscordId id,
            final String username,
            final String displayName,
            final Locale locale,
            final @org.jspecify.annotations.Nullable String country,
            final @org.jspecify.annotations.Nullable String flag,
            final @org.jspecify.annotations.Nullable ZoneId zone,
            final long playtimeSeconds) {
        access.ensureUser(id);
        access.setMemberState(id, MemberState.MEMBER);
        access.setDiscordProfile(id, username, displayName, "");
        access.setLocale(id, locale);
        if (country != null) {
            access.setCountry(id, country, flag, zone);
        }
        if (playtimeSeconds > 0) {
            access.setPlaytimeSeconds(id, playtimeSeconds);
        }
    }

    private static void makeRootAdmin(final DataSource owner, final DiscordId id) throws SQLException {
        try (Connection connection = owner.getConnection();
                PreparedStatement stmt = connection.prepareStatement(
                        "UPDATE discord_user SET admin = true, admin_granted_at = now() WHERE discord_id = ?")) {
            stmt.setString(1, id.value());
            stmt.executeUpdate();
        }
    }

    private static void seedSmpStats(final DataSource owner) throws SQLException {
        try (Connection connection = owner.getConnection();
                PreparedStatement player = connection.prepareStatement(
                        "INSERT INTO smp_player (discord_id, aura) VALUES (?, ?) ON CONFLICT (discord_id) DO NOTHING");
                PreparedStatement spin =
                        connection.prepareStatement("INSERT INTO smp_spin (discord_id, granted, used) VALUES (?, ?, ?) "
                                + "ON CONFLICT (discord_id) DO NOTHING")) {
            writeStats(player, spin, ROOT_ADMIN, 2450, 7, 3);
            writeStats(player, spin, ACTIVE_PLAYER, 1320, 5, 2);
            writeStats(player, spin, SUPPORTER, 640, 3, 1);
        }
    }

    private static void writeStats(
            final PreparedStatement player,
            final PreparedStatement spin,
            final DiscordId id,
            final int aura,
            final int granted,
            final int used)
            throws SQLException {
        player.setString(1, id.value());
        player.setInt(2, aura);
        player.executeUpdate();
        spin.setString(1, id.value());
        spin.setInt(2, granted);
        spin.setInt(3, used);
        spin.executeUpdate();
    }

    private static void seedInventories(final DataSource smp) {
        final ModeStateStore store = ModeStateStore.using(smp);
        final PlayerId till = PlayerId.of(ROOT_MC);
        store.leave(Topology.SMP, till, Mode.SURVIVAL, new State(42, 0.68f, survivalStacks()));
        store.swap(Topology.SMP, till, Mode.CREATIVE, new State(42, 0.68f, creativeStacks()), Mode.SURVIVAL);

        final PlayerId effi = PlayerId.of(ACTIVE_MC);
        store.leave(Topology.SMP, effi, Mode.SURVIVAL, new State(27, 0.35f, secondarySurvivalStacks()));
    }

    private static List<Stack> survivalStacks() {
        final java.util.List<Stack> all = new java.util.ArrayList<>(inventoryStacks());
        all.addAll(enderChestStacks());
        return List.copyOf(all);
    }

    private static List<Stack> inventoryStacks() {
        return List.of(
                new Stack(
                        Container.INVENTORY,
                        0,
                        "minecraft:netherite_sword",
                        1,
                        StewardPreviewNbt.item(
                                "Nordtal Blade",
                                Map.of("minecraft:sharpness", 5, "minecraft:unbreaking", 3, "minecraft:mending", 1),
                                List.of("Forged at Season 2 launch"),
                                48,
                                2031,
                                List.of())),
                new Stack(
                        Container.INVENTORY,
                        1,
                        "minecraft:netherite_pickaxe",
                        1,
                        StewardPreviewNbt.item(
                                "Deep Quarry",
                                Map.of("minecraft:efficiency", 5, "minecraft:fortune", 3, "minecraft:mending", 1),
                                List.of("Silk-free fortune tool"),
                                182,
                                2031,
                                List.of())),
                new Stack(Container.INVENTORY, 2, "minecraft:golden_carrot", 64, new byte[0]),
                new Stack(Container.INVENTORY, 3, "minecraft:firework_rocket", 48, new byte[0]),
                new Stack(Container.INVENTORY, 8, "minecraft:ender_pearl", 16, new byte[0]),
                new Stack(Container.INVENTORY, 9, "minecraft:oak_log", 64, new byte[0]),
                new Stack(Container.INVENTORY, 10, "minecraft:diamond", 23, new byte[0]),
                new Stack(
                        Container.INVENTORY,
                        38,
                        "minecraft:elytra",
                        1,
                        StewardPreviewNbt.item(
                                "Sky Glider",
                                Map.of("minecraft:unbreaking", 3, "minecraft:mending", 1),
                                List.of(),
                                64,
                                432,
                                List.of())),
                new Stack(Container.INVENTORY, 40, "minecraft:totem_of_undying", 1, new byte[0]));
    }

    private static List<Stack> enderChestStacks() {
        return List.of(
                new Stack(
                        Container.ENDER_CHEST,
                        0,
                        "minecraft:shulker_box",
                        1,
                        StewardPreviewNbt.item(
                                "Redstone Kit",
                                Map.of(),
                                List.of("Rails and repeaters"),
                                null,
                                null,
                                List.of(
                                        new StoredItem("minecraft:rail", 64),
                                        new StoredItem("minecraft:powered_rail", 32),
                                        new StoredItem("minecraft:repeater", 16)))),
                new Stack(
                        Container.ENDER_CHEST,
                        1,
                        "minecraft:shulker_box",
                        1,
                        StewardPreviewNbt.item(
                                "Building Blocks",
                                Map.of(),
                                List.of("Oak, spruce and stone"),
                                null,
                                null,
                                List.of(
                                        new StoredItem("minecraft:oak_log", 64),
                                        new StoredItem("minecraft:spruce_log", 48),
                                        new StoredItem("minecraft:stone", 64)))),
                new Stack(
                        Container.ENDER_CHEST,
                        2,
                        "minecraft:diamond_chestplate",
                        1,
                        StewardPreviewNbt.item(
                                null,
                                Map.of("minecraft:protection", 4, "minecraft:unbreaking", 3, "minecraft:mending", 1),
                                List.of(),
                                12,
                                528,
                                List.of())),
                new Stack(Container.ENDER_CHEST, 9, "minecraft:diamond", 64, new byte[0]));
    }

    private static List<Stack> creativeStacks() {
        return List.of(
                new Stack(Container.INVENTORY, 0, "minecraft:oak_log", 64, new byte[0]),
                new Stack(Container.INVENTORY, 1, "minecraft:powered_rail", 64, new byte[0]));
    }

    private static List<Stack> secondarySurvivalStacks() {
        return List.of(
                new Stack(
                        Container.INVENTORY,
                        0,
                        "minecraft:netherite_pickaxe",
                        1,
                        StewardPreviewNbt.item(
                                "Tunnel Runner",
                                Map.of("minecraft:efficiency", 5, "minecraft:unbreaking", 3),
                                List.of(),
                                310,
                                2031,
                                List.of())),
                new Stack(Container.INVENTORY, 1, "minecraft:golden_carrot", 32, new byte[0]),
                new Stack(Container.ENDER_CHEST, 0, "minecraft:diamond", 14, new byte[0]));
    }

    private static void seedPayments(final DataSource owner, final String adminId, final Instant now)
            throws SQLException {
        final PaymentRequests requests = new PaymentRequests(owner);
        final Bookings bookings = new Bookings(owner);
        final Actor admin = Actor.person(DiscordId.of(adminId));

        final PaymentRequest paidOne = requests.open(ROOT_ADMIN, 90, 1200, 300, 24);
        requests.attachTab(paidOne.id(), 900101L, "https://bunq.me/nordtal/12.00/" + paidOne.reference());
        bookings.book(
                paidOne.id(),
                Bookings.Arrival.paid(500101L, 1200, PaymentMatch.TAB),
                order -> Optional.of(new Tiers.Settlement(90, 900, 300, false)),
                Actor.STEWARD);
        shiftPaymentTimes(owner, paidOne.id(), now.minus(Duration.ofDays(12)), now.minus(Duration.ofDays(11)));

        final PaymentRequest paidTwo = requests.open(ACTIVE_PLAYER, 30, 500, 0, 24);
        bookings.book(
                paidTwo.id(),
                Bookings.Arrival.byHand(500, "Bank transfer verified"),
                order -> Optional.of(new Tiers.Settlement(30, 500, 0, false)),
                admin);
        shiftPaymentTimes(owner, paidTwo.id(), now.minus(Duration.ofDays(5)), now.minus(Duration.ofDays(4)));

        final PaymentRequest open = requests.open(OPEN_PAYER, 30, 500, 100, 24);
        requests.attachTab(open.id(), 900102L, "https://bunq.me/nordtal/5.00/" + open.reference());

        final PaymentRequest overdue = requests.open(OVERDUE_PAYER, 30, 500, 0, 24);
        requests.attachTab(overdue.id(), 900103L, "https://bunq.me/nordtal/5.00/" + overdue.reference());
        shiftPaymentTimes(owner, overdue.id(), now.minus(Duration.ofHours(30)), now.minus(Duration.ofHours(6)));

        final PaymentRequest expired = requests.open(EXPIRED_PAYER, 30, 500, 0, 24);
        requests.closeAndRequestCancel(expired.id(), PaymentRequestStatus.EXPIRED, Actor.STEWARD);
        requests.recordCancelled(expired.id());
        shiftPaymentTimes(owner, expired.id(), now.minus(Duration.ofDays(4)), now.minus(Duration.ofDays(3)));

        final PaymentRequest cancelled = requests.open(CANCELLED_PAYER, 90, 900, 0, 24);
        requests.failTab(cancelled.id(), TabRefusal.UNREACHABLE);
        requests.closeAndRequestCancel(cancelled.id(), PaymentRequestStatus.CANCELLED, admin);
        shiftPaymentTimes(owner, cancelled.id(), now.minus(Duration.ofDays(2)), now.minus(Duration.ofDays(1)));
    }

    private static void shiftPaymentTimes(
            final DataSource owner, final UUID id, final Instant created, final Instant expires) throws SQLException {
        try (Connection connection = owner.getConnection();
                PreparedStatement stmt =
                        connection.prepareStatement("UPDATE payment_request SET created = ?, expires = ?, "
                                + "settled = CASE WHEN settled IS NOT NULL THEN CAST(? AS timestamptz) ELSE NULL END "
                                + "WHERE id = ?")) {
            stmt.setTimestamp(1, Timestamp.from(created));
            stmt.setTimestamp(2, Timestamp.from(expires));
            stmt.setTimestamp(3, Timestamp.from(created.plus(Duration.ofMinutes(12))));
            stmt.setObject(4, id);
            stmt.executeUpdate();
        }
    }

    private static void seedRoleAlert(final DataSource steward) {
        AlertBook.using(steward)
                .raise(
                        new Alert(
                                JournalAction.ROLE_NOT_CHANGED,
                                Alert.Level.WARN,
                                new JournalDetail.RoleNotChanged(
                                        DiscordRole.ACCESS, true, SUPPORTER, "Missing Permissions")),
                        Actor.BOT);
    }
}
