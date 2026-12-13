package eu.nordtal.season.smp.wall;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.feedback.WorldEffects;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;

/**
 * The custom border: shows each player the wall near them, by packet, and pushes back whoever walks through it.
 * Runs on the main thread.
 */
public final class BorderWall implements Listener {

    public static final DocumentSpec<DocumentSpec.None> LIMIT = DocumentSpec.game(
                    "smp", "border-limit", "Border", DocumentSpec.Shape.ACTION_BAR)
            .titled("World border");
    private final Predicate<Player> admin;
    private final Map<UUID, Location> lastInside = new HashMap<>();
    private final Map<UUID, Location> mounts = new HashMap<>();
    private final Map<UUID, Long> outside = new HashMap<>();

    /** Since when each player whom the last save left outside drifts back in. */
    private final Map<UUID, Long> drifting = new HashMap<>();

    private final Map<UUID, Long> bounced = new HashMap<>();
    private final Map<UUID, Long> walkPushed = new HashMap<>();
    private final Set<EnderPearl> pearls = new HashSet<>();

    private final WallDisplay display;
    private final Clock clock;

    /** Runs a task one tick later, after the client has cleared its entities on a respawn or a world change. */
    private final Consumer<Runnable> nextTick;

    /** Plays the push back's sound to the player it pushed. */
    private final Consumer<Player> pushSound;

    private Map<String, Walls.Drawn> walls = Map.of();
    private final Map<UUID, Long> pushed = new HashMap<>();

    /** The world whose regions open with milestones. */
    private final String overworld;

    /** How far a front travels, in blocks per second. */
    private final DoubleSupplier speed;

    private @Nullable CustomBorderSpec spec;

    /** The overworld's regions that are fully playable. */
    private Set<String> open = Set.of();

    /** The overworld's openings whose front still spreads, in their order. */
    private List<Front.Stage> stages = List.of();

    /** Whether the initial open regions have been loaded. */
    private boolean loaded;

    /** When the walls were last read, in milliseconds. */
    private long readAt;

    public BorderWall(
            final Clock clock,
            final Consumer<Runnable> nextTick,
            final Consumer<Player> pushSound,
            final Predicate<Player> admin,
            final String overworld,
            final DoubleSupplier speed) {
        this.admin = admin;
        this.clock = clock;
        this.nextTick = nextTick;
        this.pushSound = pushSound;
        this.overworld = overworld;
        this.speed = speed;
        this.display = new WallDisplay(clock, nextTick);
    }

    /**
     * Takes the settings and draws the wall again for every player.
     * A player the new wall leaves outside drifts slowly back in instead of being teleported.
     */
    public void apply(final CustomBorderSpec spec, final Collection<? extends Player> online) {
        this.spec = spec;
        redraw(online);
    }

    /**
     * Synchronises the overworld's open regions with the track.
     * Sets at once on startup or reset, and opens newly added regions through a moving front after startup.
     */
    public void regions(final Set<String> regions, final Collection<? extends Player> online) {
        final Set<String> known = new HashSet<>(open);
        stages.forEach(stage -> known.addAll(stage.regions()));
        if (!loaded || !regions.containsAll(known)) {
            loaded = true;
            if (regions.equals(open) && stages.isEmpty()) {
                return;
            }
            open = Set.copyOf(regions);
            stages = List.of();
            redraw(online);
            return;
        }
        final Set<String> fresh = new HashSet<>(regions);
        fresh.removeAll(known);
        if (!fresh.isEmpty()) {
            open(fresh, online);
        }
    }

    /** Opens {@code regions} of the overworld, which a front from the area playable now reaches at the set speed. */
    public void open(final Collection<String> regions, final Collection<? extends Player> online) {
        loaded = true;
        final Set<String> fresh = new HashSet<>(regions);
        fresh.removeAll(open);
        stages.forEach(stage -> fresh.removeAll(stage.regions()));
        if (fresh.isEmpty()) {
            return;
        }
        final List<Front.Stage> more = new ArrayList<>(stages);
        more.add(new Front.Stage(fresh, clock.millis()));
        stages = List.copyOf(more);
        readOverworld();
        showOverworld(online);
    }

    @Nullable
    Wall wall(final String world) {
        final Walls.Drawn drawn = walls.get(world);
        return drawn == null ? null : drawn.wall();
    }

    boolean spreading() {
        return !stages.isEmpty();
    }

    /**
     * Reads the walls from the settings, the open regions and the fronts.
     * The regions of a stage the front fully reached open in full once every stage before it has too, so a later
     * stage never changes where an earlier one spreads from.
     */
    private void read() {
        readAt = clock.millis();
        if (spec == null) {
            walls = Map.of();
            return;
        }
        applyRead(Walls.read(spec, overworld, BorderWall::environment, open, stages, readAt, speed.getAsDouble()));
    }

    private void readOverworld() {
        readAt = clock.millis();
        if (spec == null) {
            walls = Map.of();
            return;
        }
        applyRead(Walls.readOverworld(
                spec, overworld, BorderWall::environment, walls, open, stages, readAt, speed.getAsDouble()));
    }

    /** The environment of the loaded world {@code name}, or the overworld's for a world that is not loaded. */
    private static World.Environment environment(final String name) {
        final World world = Bukkit.getServer() == null ? null : Bukkit.getWorld(name);
        return world == null ? World.Environment.NORMAL : world.getEnvironment();
    }

    private void applyRead(final Walls.Read read) {
        walls = read.walls();
        if (!read.overworldEvaluated()) {
            return;
        }
        final Set<String> settled = new HashSet<>(open);
        final List<Front.Stage> left = new ArrayList<>();
        for (final Front.Stage stage : stages) {
            if (left.isEmpty() && !read.spreading().contains(stage)) {
                settled.addAll(stage.regions());
            } else {
                left.add(stage);
            }
        }
        open = Set.copyOf(settled);
        stages = List.copyOf(left);
    }

    private static final long SPREAD_STEP_MS = WallPackets.SPREAD_INTERP_TICKS * 50L;

    // shortcut: Rebuilds the overworld wall on the main thread every 200 ms; move off-thread past 100+ corners.
    private void spread(final Collection<? extends Player> online) {
        final long now = clock.millis();
        if (stages.isEmpty() || now - readAt < SPREAD_STEP_MS) return;
        final long scheduled = readAt + SPREAD_STEP_MS;
        readOverworld();
        if (now - scheduled < SPREAD_STEP_MS) readAt = scheduled;
        display.clearGroundShapes(overworld);
        if (stages.isEmpty()) display.clearGrounds(overworld);
        showOverworld(online);
    }

    private void showOverworld(final Collection<? extends Player> online) {
        for (final Player player : online) {
            final Location at = Objects.requireNonNull(player.getLocation());
            if (at.getWorld().getName().equals(overworld)) {
                display.show(walls, player, at);
            }
        }
    }

    private void redraw(final Collection<? extends Player> online) {
        read();
        pearls.clear();
        for (final String name : walls.keySet()) {
            final World world = Bukkit.getServer() == null ? null : Bukkit.getWorld(name);
            if (world != null) {
                pearls.addAll(world.getEntitiesByClass(EnderPearl.class));
            }
        }
        display.clearGrounds();
        mounts.clear();
        lastInside.clear();
        outside.clear();
        drifting.clear();
        walkPushed.clear();
        for (final Player player : online) {
            display.clear(player);
            final Entity moving = Push.root(player);
            final Location at = Objects.requireNonNull(moving.getLocation());
            final Walls.Drawn drawn = walls.get(at.getWorld().getName());
            if (drawn != null && !bypass(player) && !drawn.wall().inside(at.getX(), at.getZ())) {
                drifting.put(player.getUniqueId(), clock.millis());
            }
            display.show(walls, player, Objects.requireNonNull(player.getLocation()));
        }
    }

    /** Takes every panel away from every player. */
    public void stop(final Collection<? extends Player> online) {
        for (final Player player : online) {
            display.clear(player);
        }
        walls = Map.of();
    }

    /** Returns whether {@code block} lies outside the custom border for {@code player}. */
    public boolean blocksEdit(final Player player, final Block block) {
        final Walls.Drawn drawn = walls.get(block.getWorld().getName());
        return drawn != null && !bypass(player) && outside(drawn.wall(), block.getX(), block.getZ());
    }

    /** Returns whether {@code entity} lies outside the custom border for {@code player}. */
    public boolean blocksEntity(final Player player, final Entity entity) {
        final Location at = Objects.requireNonNull(entity.getLocation());
        final Walls.Drawn drawn = walls.get(at.getWorld().getName());
        return drawn != null && !bypass(player) && outsideEntity(drawn.wall(), at.getX(), at.getZ());
    }

    /** Whether the block at {@code blockX}, {@code blockZ} lies outside {@code wall}, by its middle. */
    static boolean outside(final Wall wall, final int blockX, final int blockZ) {
        return !wall.inside(blockX + 0.5, blockZ + 0.5);
    }

    /** Whether an entity at {@code x}, {@code z} lies outside {@code wall}. */
    static boolean outsideEntity(final Wall wall, final double x, final double z) {
        return !wall.inside(x, z);
    }

    /** Refuses a block a player places outside the border, also from inside across an edge or a corner. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void placing(final BlockPlaceEvent event) {
        final Player player = event.getPlayer();
        final boolean refused = event instanceof BlockMultiPlaceEvent many
                ? many.getReplacedBlockStates().stream().anyMatch(state -> blocksEdit(player, state.getBlock()))
                : blocksEdit(player, event.getBlock());
        if (refused) {
            event.setCancelled(true);
            feedback(player);
        }
    }

    /** Refuses a block a player breaks outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void breaking(final BlockBreakEvent event) {
        refuseBlock(event, event.getPlayer(), event.getBlock());
    }

    /** Refuses a bucket a player empties outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void emptying(final PlayerBucketEmptyEvent event) {
        refuseBlock(event, event.getPlayer(), event.getBlock());
    }

    /** Refuses a bucket a player fills outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void filling(final PlayerBucketFillEvent event) {
        refuseBlock(event, event.getPlayer(), event.getBlock());
    }

    private void refuseBlock(final Cancellable event, final Player player, final Block block) {
        if (blocksEdit(player, block)) {
            event.setCancelled(true);
            feedback(player);
        }
    }

    /** Refuses right-clicking an entity outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void interactingEntity(final PlayerInteractEntityEvent event) {
        refuseEntity(event, event.getPlayer(), event.getRightClicked());
    }

    /** Refuses interacting at a point on an entity outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void interactingAtEntity(final PlayerInteractAtEntityEvent event) {
        refuseEntity(event, event.getPlayer(), event.getRightClicked());
    }

    /** Refuses manipulating an armor stand outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void manipulatingArmorStand(final PlayerArmorStandManipulateEvent event) {
        refuseEntity(event, event.getPlayer(), event.getRightClicked());
    }

    /** Refuses scooping an entity into a bucket outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void bucketingEntity(final PlayerBucketEntityEvent event) {
        refuseEntity(event, event.getPlayer(), event.getEntity());
    }

    /** Refuses placing an entity such as a boat, minecart or armor stand outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void placingEntity(final EntityPlaceEvent event) {
        refuseEntity(event, event.getPlayer(), event.getEntity());
    }

    /** Refuses placing a hanging entity such as an item frame or painting outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void placingHanging(final HangingPlaceEvent event) {
        refuseEntity(event, event.getPlayer(), event.getEntity());
    }

    /** Refuses breaking a hanging entity such as an item frame or painting outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void breakingHanging(final HangingBreakByEntityEvent event) {
        if (event.getRemover() instanceof final Player player) {
            refuseEntity(event, player, event.getEntity());
        }
    }

    /** Refuses a player directly attacking a vehicle such as a boat or minecart outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void damagingVehicle(final VehicleDamageEvent event) {
        if (event.getAttacker() instanceof final Player player) {
            refuseEntity(event, player, event.getVehicle());
        }
    }

    /** Refuses a player directly attacking an entity outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void damagingEntity(final EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof final Player player) {
            refuseEntity(event, player, event.getEntity());
        }
    }

    private void refuseEntity(final Cancellable event, final @Nullable Player player, final Entity entity) {
        if (player != null && blocksEntity(player, entity)) {
            event.setCancelled(true);
            feedback(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void blockPlaced(final BlockPlaceEvent event) {
        final Block block = event.getBlock();
        if (display.changed(walls, block)) {
            display.redrawNear(walls, block.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void blockBroken(final BlockBreakEvent event) {
        final Block block = event.getBlock();
        if (display.changed(walls, block)) {
            // The broken block is still in the world while its event runs.
            final Location at = block.getLocation();
            nextTick.accept(() -> display.redrawNear(walls, at));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void moved(final PlayerMoveEvent event) {
        final Location to = event.getTo();
        if (!event.hasChangedPosition()) {
            return;
        }
        final Player player = event.getPlayer();
        if (!to.getWorld().equals(event.getFrom().getWorld())) {
            // The world change event draws the wall of the new world.
            return;
        }
        if (event.hasChangedBlock()) {
            display.show(walls, player, to);
        }
    }

    private boolean bypass(final Player player) {
        return Push.bypass(player.getGameMode(), admin.test(player));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void crossing(final PlayerMoveEvent event) {
        final Player player = event.getPlayer();
        final Location from = event.getFrom();
        final Location to = event.getTo();
        final Walls.Drawn drawn = walls.get(to.getWorld().getName());
        if (drawn == null
                || !event.hasChangedPosition()
                || !from.getWorld().equals(to.getWorld())
                || bypass(player)
                || player.isInsideVehicle()) {
            return;
        }
        final Wall wall = drawn.wall();
        if (!wall.inside(from.getX(), from.getZ())) {
            return;
        }
        lastInside.put(player.getUniqueId(), from.clone());
        final double dx = to.getX() - from.getX();
        final double dz = to.getZ() - from.getZ();
        if (dx == 0 && dz == 0) {
            return;
        }
        final boolean crossed = Double.isFinite(wall.exit(from.getX(), from.getZ(), to.getX(), to.getZ()));
        if (player.isGliding()) {
            final double[] bounce = Push.glide(wall, from.getX(), from.getZ(), dx, dz);
            if (crossed) {
                event.setCancelled(true);
                WorldEffects.cancelBoost(player);
            }
            if (bounce != null) {
                WorldEffects.cancelBoost(player);
                player.setVelocity(
                        new Vector(bounce[0], Math.max(player.getVelocity().getY(), Push.LIFT), bounce[1]));
                bounced.put(player.getUniqueId(), clock.millis());
                feedback(player);
            }
        } else {
            final double[] walk = Push.walk(
                    wall, from.getX(), from.getZ(), dx, dz, player.getVelocity().getY());
            if (walk != null) {
                if (crossed && wall.inside(to.getX(), to.getZ())) {
                    event.setCancelled(true);
                }
                final long now = clock.millis();
                if (crossed || Push.walkDue(walkPushed.getOrDefault(player.getUniqueId(), Long.MIN_VALUE / 2), now)) {
                    walkPushed.put(player.getUniqueId(), now);
                    player.setVelocity(new Vector(walk[0], walk[1], walk[2]));
                    feedback(player);
                }
            }
        }
    }

    /** Refuses starting a firework boost while outside the border. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void boosting(final PlayerElytraBoostEvent event) {
        final Player player = event.getPlayer();
        final Location at = Objects.requireNonNull(player.getLocation());
        final Walls.Drawn drawn = walls.get(at.getWorld().getName());
        if (drawn != null && !bypass(player) && !drawn.wall().inside(at.getX(), at.getZ())) {
            event.setCancelled(true);
            feedback(player);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void collision(final EntityDamageEvent event) {
        if (event.getCause() == EntityDamageEvent.DamageCause.FLY_INTO_WALL
                && event.getEntity() instanceof Player player
                && clock.millis() - bounced.getOrDefault(player.getUniqueId(), Long.MIN_VALUE / 2) < 250) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void target(final PlayerTeleportEvent event) {
        final Location to = event.getTo();
        final Walls.Drawn drawn = walls.get(to.getWorld().getName());
        if (drawn != null && rejectsTeleport(drawn.wall(), to.getX(), to.getZ(), bypass(event.getPlayer()))) {
            event.setCancelled(true);
        }
    }

    static boolean rejectsTeleport(final Wall wall, final double x, final double z, final boolean bypass) {
        return !bypass && !wall.inside(x, z);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void portal(final PlayerPortalEvent event) {
        target(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void launched(final ProjectileLaunchEvent event) {
        if (event.getEntity() instanceof EnderPearl pearl
                && walls.containsKey(pearl.getWorld().getName())) {
            pearls.add(pearl);
            bounce(pearl);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void chunkLoaded(final ChunkLoadEvent event) {
        display.chunkLoaded(walls, event.getChunk());
    }

    @EventHandler
    public void loaded(final EntitiesLoadEvent event) {
        if (active(event.getWorld().getName())) {
            for (final var entity : event.getEntities()) {
                if (entity instanceof EnderPearl pearl) {
                    pearls.add(pearl);
                }
            }
        }
    }

    private void bounce(final EnderPearl pearl) {
        final Location at = pearl.getLocation();
        final Walls.Drawn drawn = walls.get(pearl.getWorld().getName());
        if (drawn == null || (pearl.getShooter() instanceof Player player && bypass(player))) {
            return;
        }
        final Vector v = pearl.getVelocity();
        final double[] reflected = drawn.wall().reflect(at.getX(), at.getZ(), v.getX(), v.getZ());
        if (reflected != null) {
            pearl.setVelocity(new Vector(reflected[0], v.getY(), reflected[1]));
        }
    }

    public boolean active(final String world) {
        return walls.containsKey(world);
    }

    public void tick(final Collection<? extends Player> players) {
        spread(players);
        if (walls.isEmpty()) {
            return;
        }
        pearls.removeIf(pearl -> !pearl.isValid());
        pearls.forEach(this::bounce);
        players.forEach(player -> display.tick(walls, player));
        final Set<UUID> seen = new HashSet<>();
        for (final Player player : players) {
            final Entity moving = Push.root(player);
            final Location at = Objects.requireNonNull(moving.getLocation());
            final Walls.Drawn drawn = walls.get(at.getWorld().getName());
            final UUID id = player.getUniqueId();
            if (drawn == null || bypass(player)) {
                lastInside.remove(id);
                outside.remove(id);
                drifting.remove(id);
                continue;
            }
            final boolean inside = drawn.wall().inside(at.getX(), at.getZ());
            if (inside) {
                drifting.remove(id);
            } else {
                final Long saved = drifting.get(id);
                if (saved != null && Push.drifts(clock.millis() - saved)) {
                    if (moving.equals(player) || seen.add(moving.getUniqueId())) {
                        drift(moving, moving.equals(player) && player.isGliding(), drawn.wall(), at);
                    }
                    continue;
                }
                drifting.remove(id);
            }
            if (!moving.equals(player)) {
                if (seen.add(moving.getUniqueId())) {
                    mounted(player, moving, at, drawn.wall());
                }
                continue;
            }
            if (inside) {
                outside.remove(id);
                continue;
            }
            final Location safe = lastInside.get(id);
            final long since = outside.computeIfAbsent(id, ignored -> clock.millis());
            if (safe == null
                    || !safe.getWorld().equals(at.getWorld())
                    || Push.fallback(drawn.wall().distance(at.getX(), at.getZ()), clock.millis() - since)) {
                player.teleport(
                        safe != null && safe.getWorld().equals(at.getWorld())
                                ? safe
                                : inside(at, drawn.wall().returnPoint(at.getX(), at.getZ())));
            } else {
                push(player, at);
            }
        }
        mounts.keySet().retainAll(seen);
    }

    private void mounted(final Player player, final Entity vehicle, final Location at, final Wall wall) {
        final UUID id = vehicle.getUniqueId();
        final Location last = mounts.get(id);
        final Location previous = last != null && last.getWorld().equals(at.getWorld()) ? last : null;
        final boolean onRail = vehicle instanceof Minecart
                && (Tag.RAILS.isTagged(at.getBlock().getType())
                        || Tag.RAILS.isTagged(
                                at.getBlock().getRelative(0, -1, 0).getType()));
        final Push.Mount response = Push.mount(
                wall,
                at.getX(),
                at.getZ(),
                previous == null ? 0 : at.getX() - previous.getX(),
                previous == null ? 0 : at.getZ() - previous.getZ(),
                vehicle.getWidth() / 2,
                vehicle.getVelocity().getY(),
                onRail);
        if (response != null && response.restore()) {
            final Location target = previous != null ? previous : inside(at, wall.returnPoint(at.getX(), at.getZ()));
            if (vehicle.teleport(target)) mounts.put(id, target);
        } else {
            mounts.put(id, at);
        }
        if (response != null) {
            vehicle.setVelocity(new Vector(response.x(), response.y(), response.z()));
            feedback(player);
        }
    }

    private static Location inside(final Location at, final Area.Point point) {
        final Location target = at.clone();
        target.setX(point.x());
        target.setZ(point.z());
        final BoundingBox body = new BoundingBox(
                point.x() - 0.3, target.getY(), point.z() - 0.3, point.x() + 0.3, target.getY() + 1.8, point.z() + 0.3);
        while (target.getY() < at.getWorld().getMaxHeight() && at.getWorld().hasCollisionsIn(body)) {
            target.add(0, 1, 0);
            body.shift(0, 1, 0);
        }
        return target;
    }

    /** A teleport has its own event, and the player stands at the target only after it. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleported(final PlayerTeleportEvent event) {
        final Player player = event.getPlayer();
        resetState(player.getUniqueId());
        nextTick.accept(() -> refresh(player));
    }

    @EventHandler
    public void joined(final PlayerJoinEvent event) {
        final Player player = event.getPlayer();
        resetState(player.getUniqueId());
        nextTick.accept(() -> refresh(player));
    }

    @EventHandler
    public void changedWorld(final PlayerChangedWorldEvent event) {
        final Player player = event.getPlayer();
        display.clear(player);
        resetState(player.getUniqueId());
        nextTick.accept(() -> refresh(player));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawned(final PlayerRespawnEvent event) {
        final Player player = event.getPlayer();
        // A respawn in the same world keeps the client's entities, so the old panels are removed.
        display.clear(player);
        resetState(player.getUniqueId());
        nextTick.accept(() -> refresh(player));
    }

    @EventHandler
    public void quit(final PlayerQuitEvent event) {
        final UUID id = event.getPlayer().getUniqueId();
        resetState(id);
        bounced.remove(id);
        display.removeViewer(id);
        pushed.remove(id);
    }

    private void resetState(final UUID id) {
        lastInside.remove(id);
        outside.remove(id);
        drifting.remove(id);
        walkPushed.remove(id);
    }

    private void refresh(final Player player) {
        if (player.isOnline()) {
            final Location at = Objects.requireNonNull(player.getLocation());
            final Walls.Drawn drawn = walls.get(at.getWorld().getName());
            if (drawn != null && !bypass(player) && !drawn.wall().inside(at.getX(), at.getZ())) {
                player.teleport(inside(at, drawn.wall().returnPoint(at.getX(), at.getZ())));
            }
            display.show(walls, player, Objects.requireNonNull(player.getLocation()));
        }
    }

    private void drift(final Entity moving, final boolean gliding, final Wall wall, final Location at) {
        final Vector current = moving.getVelocity();
        final double[] velocity = gliding
                ? Push.driftGlide(wall, at.getX(), at.getZ(), current.getX(), current.getZ())
                : Push.drift(wall, at.getX(), at.getZ());
        if (velocity != null) {
            moving.setVelocity(new Vector(velocity[0], current.getY(), velocity[1]));
        }
    }

    private void push(final Player player, final Location to) {
        final Walls.Drawn drawn = walls.get(to.getWorld().getName());
        if (drawn == null) {
            return;
        }
        if (player.isGliding()) {
            WorldEffects.cancelBoost(player);
        }
        final double[] velocity = Push.velocity(
                drawn.wall(),
                to.getX(),
                to.getZ(),
                player.isGliding(),
                player.getVelocity().getY());
        if (velocity == null) {
            return;
        }
        player.setVelocity(new Vector(velocity[0], velocity[1], velocity[2]));
        feedback(player);
    }

    private void feedback(final Player player) {
        final long now = clock.millis();
        if (!Push.due(pushed.getOrDefault(player.getUniqueId(), Long.MIN_VALUE / 2), now)) {
            return;
        }
        pushed.put(player.getUniqueId(), now);
        pushSound.accept(player);
    }
}
