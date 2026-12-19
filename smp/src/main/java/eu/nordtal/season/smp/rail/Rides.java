package eu.nordtal.season.smp.rail;

import eu.nordtal.season.messages.feedback.Feedback;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import eu.nordtal.season.smp.config.RailsSpec;
import eu.nordtal.season.smp.feedback.SmpSounds;
import io.papermc.paper.entity.TeleportFlag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Rail;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;

/**
 * Drives minecarts with a player in them to the station they picked, moving each cart itself every tick.
 * It switches a junction set the wrong way, holds the chunks ahead loaded, plans again when the networks change
 * and lets driven carts pass through everything. At the station the rider gets out with the cart in their pocket.
 */
public final class Rides implements Listener {

    /** How far before a gap or a chunk still loading a cart stops, in blocks. */
    private static final double MARGIN = 0.5;

    /** How many ticks a cart stopped before a gap waits for the networks to be walked again. */
    private static final int PATIENCE = 100;

    /** How many ticks a cart waits for a chunk ahead that does not load. */
    private static final int LOADING_PATIENCE = 600;

    /** How far beyond its stopping distance a cart reads the rails ahead and holds their chunks, in blocks. */
    private static final double LOOKOUT = 48;

    /** The vanilla top speed of a minecart, in blocks a tick, which a cart gets back when its ride ends. */
    private static final double VANILLA_MAX_SPEED = 0.4;

    private final PaperScheduler scheduler;
    private final RailNetworks networks;
    private final ChunkTickets tickets;
    private final Supplier<RailsSpec> settings;
    private final SmpSounds sounds;
    private final Map<UUID, Ride> rides = new HashMap<>();
    /** The cart that holds each junction it is about to pass or switch, until it has ridden over it. */
    private final Map<Claim, UUID> claims = new HashMap<>();

    private Consumer<Player> stranded = _ -> {};
    private Consumer<Location> switched = _ -> {};
    private RideWatch watch = RideWatch.NONE;
    private DrivenCarts carts = DrivenCarts.NONE;

    /** One cart on its way: the line it follows, how far along it is and how fast it goes. */
    private static final class Ride {

        private final RideableMinecart cart;
        private final Player rider;
        private final World world;
        private final Set<Long> held = new HashSet<>();
        private final Set<Long> loading = ConcurrentHashMap.newKeySet();
        private final JunctionStops.Junctions junctions;
        private JunctionStops stops = new JunctionStops();
        private UUID destination;
        private @Nullable RidePath path;
        private Map<Integer, RailShape> switches = Map.of();
        private double along;
        private double speed;
        private double end;
        private @Nullable RailGraph graph;
        private boolean standingPlanDue;
        private int waited;

        Ride(
                final RideableMinecart cart,
                final Player rider,
                final UUID destination,
                final JunctionStops.Junctions junctions) {
            this.cart = cart;
            this.rider = rider;
            this.world = cart.getWorld();
            this.destination = destination;
            this.junctions = junctions;
        }
    }

    private record Claim(UUID world, RailPos rail) {}

    public Rides(
            final PaperScheduler scheduler,
            final RailNetworks networks,
            final ChunkTickets tickets,
            final Supplier<RailsSpec> settings,
            final SmpSounds sounds) {
        this.scheduler = scheduler;
        this.networks = networks;
        this.tickets = tickets;
        this.settings = settings;
        this.sounds = sounds;
    }

    private RidePath.Motion motion() {
        final RailsSpec now = settings.get();
        return RidePath.Motion.of(now.acceleration(), now.topSpeed());
    }

    /** Runs {@code told} for a rider whose cart stopped for good before reaching the station. */
    void whenStranded(final Consumer<Player> told) {
        this.stranded = told;
    }

    /** Runs {@code shown} at the centre of every junction switched for a ride. */
    public void whenSwitched(final Consumer<Location> shown) {
        this.switched = shown;
    }

    /** Reports every ride to {@code watching}. */
    public void watch(final RideWatch watching) {
        this.watch = watching;
    }

    /** Tells {@code told} which carts the rides drive and who rides each. */
    public void tell(final DrivenCarts told) {
        this.carts = told;
    }

    /** Returns whether a ride drives {@code cart} now. */
    boolean driving(final RideableMinecart cart) {
        return rides.containsKey(cart.getUniqueId());
    }

    /** Drives {@code cart} with {@code rider} in it to the station {@code station}; false when no way leads there. */
    boolean drive(final Player rider, final RideableMinecart cart, final UUID station) {
        final @Nullable Ride running = rides.get(cart.getUniqueId());
        if (running != null) {
            final UUID before = running.destination;
            running.destination = station;
            if (plan(running, running.speed == 0)) {
                return true;
            }
            if (running.speed > 0
                    && Route.between(graphUnder(running), railUnder(cart), null, stationPos(running))
                            .isPresent()) {
                // The way there turns back, so the cart stops first and sets off again from where it stands.
                running.end = Math.min(running.end, running.along + motion().stopping(running.speed));
                running.standingPlanDue = true;
                return true;
            }
            running.destination = before;
            return false;
        }
        final Ride ride = new Ride(cart, rider, station, junctions(cart.getWorld(), cart.getUniqueId()));
        if (!plan(ride, true)) {
            return false;
        }
        rides.put(cart.getUniqueId(), ride);
        carts.started(cart.getEntityId(), rider.getUniqueId());
        // The plugin moves the cart every tick, so vanilla gravity would only pull it off the line in between.
        cart.setGravity(false);
        // The cart keeps the velocity it rides at, for the client's riding sound; vanilla must not move it by that too.
        cart.setMaxSpeed(0);
        return true;
    }

    /** Whether {@code entity} is a cart that is being driven now. */
    boolean driven(final Entity entity) {
        return rides.containsKey(entity.getUniqueId());
    }

    private boolean ridesDriven(final Entity entity) {
        final @Nullable Entity vehicle = entity.getVehicle();
        return vehicle != null && driven(vehicle);
    }

    private RailGraph graphUnder(final Ride ride) {
        return networks.graph(ride.world.getName(), railUnder(ride.cart))
                .orElseGet(() -> new RailGraph(List.of(), List.of(), List.of()));
    }

    private RailPos stationPos(final Ride ride) {
        return networks.station(ride.world.getName(), ride.destination)
                .map(StationRow::pos)
                .orElse(railUnder(ride.cart));
    }

    private static RailPos railUnder(final Entity cart) {
        final Block at = cart.getLocation().getBlock();
        return RailNetworks.pos(at.getBlockData() instanceof Rail ? at : at.getRelative(BlockFace.DOWN));
    }

    /**
     * Plans the ride from where the cart is to its station, and returns whether a way leads there.
     *
     * @param standing whether the cart may set off either way; a moving cart keeps its direction
     */
    private boolean plan(final Ride ride, final boolean standing) {
        final @Nullable RidePath current = ride.path;
        final RailPos at;
        final @Nullable RailPos ahead;
        if (standing || current == null) {
            at = railUnder(ride.cart);
            ahead = null;
        } else {
            final int rail = current.railAt(ride.along);
            at = current.rails().get(rail);
            ahead = rail + 1 < current.rails().size() ? current.rails().get(rail + 1) : null;
        }
        final Optional<StationRow> station = networks.station(ride.world.getName(), ride.destination);
        final Optional<RailGraph> graph = networks.graph(ride.world.getName(), at);
        ride.graph = graph.orElse(null);
        if (station.isEmpty() || graph.isEmpty()) {
            return false;
        }
        if (at.equals(station.get().pos()) && current != null && !standing) {
            return true;
        }
        final Optional<Route> route =
                Route.between(graph.get(), at, ahead, station.get().pos());
        if (route.isEmpty()) {
            return false;
        }
        final Location location = ride.cart.getLocation();
        final RidePath path =
                RidePath.of(route.get().rails(), new RidePath.Point(location.getX(), location.getY(), location.getZ()));
        if (!standing && !motion().brakes(ride.speed, path.length())) {
            // A station too near to brake for is ridden to after the cart stopped and set off from there.
            return false;
        }
        ride.path = path;
        ride.switches = route.get().switches(graph.get().junctions());
        unclaim(ride);
        ride.stops = new JunctionStops();
        ride.along = 0;
        ride.end = ride.path.length();
        ride.standingPlanDue = false;
        ride.waited = 0;
        watch.planned(ride.rider, ride.destination, networks.nameOf(station.get()), path.length());
        return true;
    }

    /** Runs every tick: moves every driven cart one tick along its line. */
    public void tick() {
        final RidePath.Motion now = motion();
        // An arrival or a rider getting out ends a ride while the others still move, so this walks a copy.
        for (final Ride ride : List.copyOf(rides.values())) {
            final UUID cart = ride.cart.getUniqueId();
            if (rides.get(cart) != ride) {
                continue;
            }
            final boolean riding =
                    ride.cart.isValid() && ride.rider.isOnline() && ride.cart.equals(ride.rider.getVehicle());
            if (!riding || !advance(ride, now)) {
                end(ride);
            }
        }
    }

    /** Returns the junction movement limit and target speed of {@code ride}, from the settings now. */
    private JunctionStops.Limit junctionLimit(
            final Ride ride, final RidePath path, final double reach, final RidePath.Motion now) {
        final RailsSpec rails = settings.get();
        final double crawl = Math.min(now.top(), rails.crawlSpeed() / RidePath.TICKS_PER_SECOND);
        return ride.stops.limit(
                path, ride.switches, ride.along, ride.speed, reach, rails.junctionSwitch(), crawl, now, ride.junctions);
    }

    /** Moves {@code ride} one tick on, and returns false once it ended. */
    private boolean advance(final Ride ride, final RidePath.Motion now) {
        final @Nullable RailGraph planned = ride.graph;
        if (planned != null && !planned.current() && !plan(ride, ride.speed == 0)) {
            if (ride.speed == 0) {
                strand(ride);
                return false;
            }
            ride.end = Math.min(ride.end, ride.along + now.stopping(ride.speed));
            ride.standingPlanDue = true;
        }
        final RidePath path = ride.path;
        if (path == null) {
            return false;
        }
        final Lookout lookout = look(ride, path, now);
        final double reach = Math.min(lookout.clear(), ride.along + now.stopping(now.top()) + LOOKOUT);
        final JunctionStops.Limit junction = junctionLimit(ride, path, reach, now);
        final double limit = Math.max(ride.along, Math.min(junction.at(), Math.min(ride.end, lookout.clear())));
        final double target = junction.at() <= limit ? junction.speed() : 0;
        ride.speed = Math.min(path.next(ride.along, ride.speed, limit, now, target), limit - ride.along);
        ride.along += ride.speed;
        move(ride, path);
        watch.moved(ride.rider, path.length() - ride.along);
        if (ride.speed > 0 || ride.along < limit) {
            ride.waited = 0;
            return true;
        }
        if (ride.standingPlanDue && plan(ride, true)) {
            return true;
        }
        if (!ride.standingPlanDue && junction.at() < Math.min(ride.end, lookout.clear())) {
            // A junction set the wrong way held too long strands the cart, unless a cart that still rides holds it.
            if (!heldByRider(ride) && ++ride.waited > PATIENCE) {
                strand(ride);
                return false;
            }
            return true;
        }
        if (ride.end >= path.length() && lookout.clear() >= path.length()) {
            arrive(ride, path.rails().getLast(), path.direction(path.length()));
            return false;
        }
        if (ride.standingPlanDue) {
            endStanding(ride, path);
            return false;
        }
        if (lookout.clear() < ride.end && !lookout.gap()) {
            // A chunk ahead is still loading; one that never does strands the cart after a while.
            if (++ride.waited > LOADING_PATIENCE) {
                strand(ride);
                return false;
            }
            return true;
        }
        if (++ride.waited > PATIENCE) {
            strand(ride);
            return false;
        }
        return true;
    }

    /**
     * What the cart sees ahead.
     *
     * @param clear the distance up to which the rails ahead are there and loaded
     * @param gap   whether a rail is missing at that distance, rather than a chunk still loading
     */
    private record Lookout(double clear, boolean gap) {}

    /** Reads the rails ahead of the cart, holds their chunks and finds a gap. */
    private Lookout look(final Ride ride, final RidePath path, final RidePath.Motion now) {
        final double reach = ride.along + now.stopping(now.top()) + LOOKOUT;
        final Set<Long> wanted = new HashSet<>();
        double clear = path.length();
        boolean gap = false;
        final List<RailPos> rails = path.rails();
        final int on = path.railAt(ride.along);
        for (int index = on; index < rails.size() && path.start(index) <= reach; index++) {
            final RailPos rail = rails.get(index);
            final int chunkX = rail.x() >> 4;
            final int chunkZ = rail.z() >> 4;
            final long key = Chunk.getChunkKey(chunkX, chunkZ);
            if (!ride.world.isChunkLoaded(chunkX, chunkZ)) {
                load(ride, chunkX, chunkZ);
                clear = path.start(index) - MARGIN;
                break;
            }
            wanted.add(key);
            final Block block = ride.world.getBlockAt(rail.x(), rail.y(), rail.z());
            if (!(block.getBlockData() instanceof Rail)) {
                if (index == on) {
                    // The rail under the cart went just now; the cart rides off it to the next one.
                    continue;
                }
                ride.end = Math.min(ride.end, path.start(index) - MARGIN);
                clear = ride.end;
                gap = true;
                break;
            }
        }
        for (final long key : wanted) {
            if (ride.held.add(key)) {
                tickets.hold(ride.world, (int) key, (int) (key >> 32));
            }
        }
        for (final Iterator<Long> held = ride.held.iterator(); held.hasNext(); ) {
            final long key = held.next();
            if (!wanted.contains(key)) {
                held.remove();
                tickets.release(ride.world, key);
            }
        }
        return new Lookout(clear, gap);
    }

    /**
     * Returns the junctions of {@code world} as the cart {@code cart} reads and holds them.
     * One in a chunk not loaded, or one that cannot take the shape, counts as set right.
     */
    private JunctionStops.Junctions junctions(final World world, final UUID cart) {
        return new JunctionStops.Junctions() {
            @Override
            public boolean claim(final RailPos rail) {
                return claims.putIfAbsent(new Claim(world.getUID(), rail), cart) == null
                        || cart.equals(claims.get(new Claim(world.getUID(), rail)));
            }

            @Override
            public void release(final RailPos rail) {
                claims.remove(new Claim(world.getUID(), rail), cart);
            }

            @Override
            public boolean wrong(final RailPos rail, final RailShape wanted) {
                final Rail.Shape target = Rail.Shape.valueOf(wanted.name());
                return world.isChunkLoaded(rail.x() >> 4, rail.z() >> 4)
                        && world.getBlockAt(rail.x(), rail.y(), rail.z()).getBlockData() instanceof Rail shape
                        && shape.getShape() != target
                        && shape.getShapes().contains(target);
            }

            @Override
            public void set(final RailPos rail, final RailShape wanted) {
                final Block block = world.getBlockAt(rail.x(), rail.y(), rail.z());
                if (block.getBlockData() instanceof Rail shape) {
                    shape.setShape(Rail.Shape.valueOf(wanted.name()));
                    block.setBlockData(shape, false);
                    sounds.playAt(block.getLocation().toCenterLocation(), Feedback.SWITCH);
                    switched.accept(block.getLocation().toCenterLocation());
                }
            }
        };
    }

    private void load(final Ride ride, final int chunkX, final int chunkZ) {
        final long key = Chunk.getChunkKey(chunkX, chunkZ);
        if (ride.loading.add(key)) {
            final CompletableFuture<Chunk> _ =
                    ride.world.getChunkAtAsync(chunkX, chunkZ, false).whenComplete((_, _) -> ride.loading.remove(key));
        }
    }

    private static void move(final Ride ride, final RidePath path) {
        final RidePath.Point point = path.at(ride.along);
        final double[] direction = path.direction(ride.along);
        moveTo(
                ride.cart,
                new Location(
                        ride.world,
                        point.x(),
                        point.y(),
                        point.z(),
                        (float) Math.toDegrees(Math.atan2(-direction[1], -direction[0])),
                        0f));
    }

    /**
     * Teleports {@code cart} to {@code to} and gives it the step it made as its velocity.
     * The teleport keeps the velocity it had, as one that zeroed it would mute the client's riding sound until the
     * next velocity reaches it, and the sound would stutter.
     */
    static void moveTo(final RideableMinecart cart, final Location to) {
        final Location from = cart.getLocation();
        cart.teleport(
                to,
                PlayerTeleportEvent.TeleportCause.PLUGIN,
                TeleportFlag.Relative.VELOCITY_X,
                TeleportFlag.Relative.VELOCITY_Y,
                TeleportFlag.Relative.VELOCITY_Z);
        cart.setVelocity(new Vector(to.getX() - from.getX(), 0, to.getZ() - from.getZ()));
    }

    /** Leaves {@code cart} standing, with vanilla physics moving it again. */
    static void standStill(final RideableMinecart cart) {
        cart.setVelocity(new Vector());
        cart.setMaxSpeed(VANILLA_MAX_SPEED);
        cart.setGravity(true);
    }

    /** Ends a ride whose cart stopped to set off anew from where it stands, and could not. */
    private void endStanding(final Ride ride, final RidePath path) {
        final RailPos under = railUnder(ride.cart);
        if (networks.station(ride.world.getName(), ride.destination)
                .filter(station -> station.pos().equals(under))
                .isPresent()) {
            // A station chosen too near to brake for may still have the cart stop on it.
            arrive(ride, under, path.direction(ride.along));
        } else {
            strand(ride);
        }
    }

    /** Sets the rider down on the station rail, facing the way they rode, and puts the cart away. */
    private void arrive(final Ride ride, final RailPos station, final double[] direction) {
        final Location down = new Location(
                ride.world,
                station.x() + 0.5,
                station.y(),
                station.z() + 0.5,
                (float) Math.toDegrees(Math.atan2(-direction[0], direction[1])),
                ride.rider.getPitch());
        end(ride);
        ride.cart.removePassenger(ride.rider);
        ride.rider.teleport(down);
        pocket(ride.cart, ride.rider);
        // Told last, so a display that fails cannot keep the rider in the cart.
        watch.arrived(
                ride.rider,
                ride.destination,
                networks.station(ride.world.getName(), ride.destination)
                        .map(networks::nameOf)
                        .orElse(""));
    }

    private void strand(final Ride ride) {
        end(ride);
        final Player rider = ride.rider;
        // The menu opens a tick on, once the ride has ended.
        scheduler.onMainAfter(PaperScheduler.TICK, () -> {
            if (rider.isOnline()) {
                stranded.accept(rider);
            }
        });
    }

    /** Whether the junction {@code ride} waits for is held by another cart that rides on and will let go of it. */
    private boolean heldByRider(final Ride ride) {
        final @Nullable RailPos junction = ride.stops.waitingFor();
        if (junction == null) {
            return false;
        }
        final @Nullable UUID holder = claims.get(new Claim(ride.world.getUID(), junction));
        final @Nullable Ride other = holder == null ? null : rides.get(holder);
        // Two carts that wait for each other's junction wait out their patience, so one of them gives way.
        return other != null && other != ride && other.stops.waitingFor() == null;
    }

    private void unclaim(final Ride ride) {
        claims.values().removeIf(ride.cart.getUniqueId()::equals);
    }

    private void end(final Ride ride) {
        if (rides.remove(ride.cart.getUniqueId(), ride)) {
            release(ride);
        }
    }

    private void release(final Ride ride) {
        watch.ended(ride.rider);
        carts.ended(ride.cart.getEntityId());
        unclaim(ride);
        standStill(ride.cart);
        ride.held.forEach(key -> tickets.release(ride.world, key));
        ride.held.clear();
    }

    /**
     * Puts the cart into the rider's inventory, or at their feet when it is full; in creative mode it is only removed.
     */
    static void pocket(final RideableMinecart cart, final Player rider) {
        if (rider.getGameMode() != GameMode.CREATIVE) {
            rider.getInventory()
                    .addItem(cart.getPickItemStack())
                    .values()
                    .forEach(left -> rider.getWorld().dropItem(rider.getLocation(), left));
        }
        cart.remove();
    }

    /** Whether {@code cart} stands on the track of a rail network. */
    boolean onNetwork(final Entity cart) {
        return networks.graph(cart.getWorld().getName(), railUnder(cart)).isPresent();
    }

    /**
     * Getting out of a cart on a network puts the cart away, and a rider who gets out on the way stays on the track.
     * A cart is on a network only while it is ridden.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
    public void onExit(final VehicleExitEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart cart)) {
            return;
        }
        final @Nullable Ride ride = rides.remove(cart.getUniqueId());
        if (ride != null) {
            release(ride);
        } else if (!onNetwork(cart)) {
            return;
        }
        if (!(event.getExited() instanceof Player rider)) {
            return;
        }
        // The rider leaves the cart only after the event.
        scheduler.onMainAfter(PaperScheduler.TICK, () -> {
            switch (leaving(
                    rider.isOnline() && cart.isValid() && cart.isEmpty(),
                    rider.isDead() || rider.isInsideVehicle(),
                    ride != null)) {
                case KEEP -> {}
                case DROP -> {
                    if (rider.getGameMode() != GameMode.CREATIVE) {
                        cart.getWorld().dropItem(cart.getLocation(), cart.getPickItemStack());
                    }
                    cart.remove();
                }
                case ON_TRACK -> {
                    final Location track = cart.getLocation();
                    track.setYaw(rider.getYaw());
                    track.setPitch(rider.getPitch());
                    rider.teleport(track);
                    pocket(cart, rider);
                }
                case POCKET -> pocket(cart, rider);
            }
        });
    }

    /** What becomes of a cart on a network a tick after its rider got out. */
    enum Leaving {
        /** The cart is left alone. */
        KEEP,
        /** The cart drops as an item where it stands. */
        DROP,
        /** The rider is set on the track and the cart goes into their inventory. */
        ON_TRACK,
        /** The cart goes into the rider's inventory. */
        POCKET
    }

    /**
     * Decides what becomes of a cart on a network once its rider got out.
     * A rider who logged out takes the cart along, and one who arrived has it in the inventory already.
     *
     * @param present whether the rider is online and the cart still there and empty
     * @param elsewhere whether the rider died or sits in another vehicle
     * @param riding whether the cart was driven to a station when the rider got out
     */
    static Leaving leaving(final boolean present, final boolean elsewhere, final boolean riding) {
        if (!present) {
            return Leaving.KEEP;
        }
        if (elsewhere) {
            return Leaving.DROP;
        }
        return riding ? Leaving.ON_TRACK : Leaving.POCKET;
    }

    /**
     * A driven cart passes through other carts, mobs and players, and neither pushes nor is pushed.
     * Its rider counts as the cart: vanilla lets a riding player push a cart it overlaps, and at speed the pushes on
     * the way in and out of a standing cart no longer cancel out.
     */
    @EventHandler(ignoreCancelled = true)
    public void onCollision(final VehicleEntityCollisionEvent event) {
        if (driven(event.getVehicle()) || driven(event.getEntity()) || ridesDriven(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(final VehicleDamageEvent event) {
        if (driven(event.getVehicle())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDestroy(final VehicleDestroyEvent event) {
        if (driven(event.getVehicle())) {
            event.setCancelled(true);
        }
    }

    /** Ends every ride where its cart is and lets go of every chunk the rides held. */
    public void stop() {
        final List<Ride> running = new ArrayList<>(rides.values());
        rides.clear();
        running.forEach(this::release);
    }
}
