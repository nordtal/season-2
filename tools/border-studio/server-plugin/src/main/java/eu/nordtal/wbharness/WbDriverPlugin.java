package eu.nordtal.wbharness;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;

/** Drives the SMP border wall from RCON commands and prepares the test terrain and players. */
public final class WbDriverPlugin extends JavaPlugin implements Listener {

    private @Nullable WbSmp smp;
    private @Nullable Object activeSpec;
    private WbShapes.Shape activeShape = WbShapes.preset("square");

    private boolean borderEnabled = false;
    private volatile boolean adminBypass = true;
    private volatile double expansionSpeed = 1.0;
    private String currentShape = "square";
    private Set<String> currentRegions = activeShape.regions();
    private long overworldTime = 6000L;
    private int owMeadowY = 72;
    private final AtomicInteger pushCount = new AtomicInteger();

    @Override
    public void onEnable() {
        try {
            final String smpJar = System.getProperty("wb.smpJar");
            if (smpJar == null || smpJar.isBlank()) {
                throw new IllegalStateException("Missing -Dwb.smpJar system property");
            }
            final Consumer<Runnable> nextTick = r -> Bukkit.getScheduler().runTaskLater(this, r, 1L);
            smp = new WbSmp(
                    Path.of(smpJar),
                    getClass().getClassLoader(),
                    nextTick,
                    this::logPush,
                    p -> adminBypass,
                    () -> expansionSpeed);
            activeSpec = smp.spec(activeShape);
            Bukkit.getPluginManager().registerEvents(smp.listener(), this);
            Bukkit.getPluginManager().registerEvents(this, this);
            Bukkit.getScheduler().runTaskTimer(this, this::tickWall, 1L, 1L);
            configureWorlds();
            WbCommands.register(this);
            getLogger().info("WbDriverPlugin ready with smpJar=" + smpJar);
        } catch (final Exception e) {
            throw new RuntimeException("Failed to initialize WbDriverPlugin", e);
        }
    }

    @Override
    public void onDisable() {
        try {
            if (smp != null) {
                smp.stop(Bukkit.getOnlinePlayers());
                smp.close();
            }
        } catch (final Exception ignored) {
            // The server is stopping, so a wall that fails to stop has nothing left to show.
        }
    }

    @EventHandler
    public void onJoin(final PlayerJoinEvent event) {
        final Player p = event.getPlayer();
        p.setGameMode(GameMode.CREATIVE);
        p.setAllowFlight(true);
        p.setInvulnerable(true);
        configureWorlds();
    }

    private WbSmp smp() {
        return Objects.requireNonNull(smp, "WbDriverPlugin is not enabled");
    }

    /** Ticks the wall only while the border is on, so a disabled border never redraws from a pending expansion. */
    private void tickWall() {
        if (!borderEnabled) {
            return;
        }
        try {
            smp().tick(Bukkit.getOnlinePlayers());
        } catch (final Exception e) {
            getLogger().warning("BorderWall.tick failed: " + e);
        }
    }

    private void logPush(final Player p) {
        final int c = pushCount.incrementAndGet();
        final Location l = p.getLocation();
        final Vector v = p.getVelocity();
        getLogger()
                .info(String.format(
                        "[WB-PUSH] #%d player=%s pos=%.2f,%.2f,%.2f vel=%.3f,%.3f,%.3f gliding=%s",
                        c, p.getName(), l.getX(), l.getY(), l.getZ(), v.getX(), v.getY(), v.getZ(), p.isGliding()));
    }

    private void configureWorlds() {
        for (final World w : Bukkit.getWorlds()) {
            if (w.getEnvironment() == World.Environment.NORMAL) {
                w.setTime(overworldTime);
                w.setStorm(false);
                w.setThundering(false);
                w.setWeatherDuration(1000000);
            }
            w.getWorldBorder().setSize(100000.0);
            try {
                w.setGameRule(GameRules.ADVANCE_TIME, false);
                w.setGameRule(GameRules.ADVANCE_WEATHER, false);
                w.setGameRule(GameRules.SPAWN_MOBS, false);
                w.setGameRule(GameRules.RANDOM_TICK_SPEED, 0);
            } catch (final Throwable ignored) {
                // A game rule that this Paper build does not know cannot change the test.
            }
        }
    }

    void setBorder(final boolean on, final CommandSender sender) {
        try {
            borderEnabled = on;
            if (on) {
                smp().regions(currentRegions, Bukkit.getOnlinePlayers());
                smp().apply(Objects.requireNonNull(activeSpec), Bukkit.getOnlinePlayers());
            } else {
                smp().stop(Bukkit.getOnlinePlayers());
            }
            sender.sendMessage("wb border=" + (on ? "ON" : "OFF"));
        } catch (final Exception e) {
            sender.sendMessage("wb error: " + e);
            getLogger().severe("setBorder failed: " + e);
        }
    }

    /** Selects a preset. While the border is off the new shape waits for the next wb on. */
    void applyShape(final String preset, final CommandSender sender) {
        try {
            final WbShapes.Shape shape = WbShapes.preset(preset);
            activeShape = shape;
            activeSpec = smp().spec(shape);
            currentShape = preset;
            currentRegions = shape.regions();
            if (borderEnabled) {
                smp().regions(currentRegions, Bukkit.getOnlinePlayers());
                smp().apply(Objects.requireNonNull(activeSpec), Bukkit.getOnlinePlayers());
            }
            sender.sendMessage("wb shape=" + preset + " regions=" + currentRegions);
        } catch (final Exception e) {
            sender.sendMessage("wb error: " + e);
        }
    }

    /** Selects regions of the overworld. While the border is off the selection waits for the next wb on. */
    void applyRegions(final Set<String> regions, final CommandSender sender) {
        if (regions.isEmpty()) {
            sender.sendMessage("wb error: no region given");
            return;
        }
        final Set<String> known = new LinkedHashSet<>();
        activeShape.overworld().forEach(poly -> known.add(poly.name()));
        for (final String name : regions) {
            if (!known.contains(name)) {
                sender.sendMessage("wb error: unknown region " + name + " known=" + known);
                return;
            }
        }
        try {
            currentRegions = Set.copyOf(regions);
            if (borderEnabled) {
                smp().regions(currentRegions, Bukkit.getOnlinePlayers());
            }
            sender.sendMessage("wb regions=" + currentRegions + (borderEnabled ? "" : " pending until wb on"));
        } catch (final Exception e) {
            sender.sendMessage("wb error: " + e);
        }
    }

    /** Opens a region on the live wall. It is refused while the border is off, because the wall would reappear. */
    void openRegion(final String region, final CommandSender sender) {
        if (!borderEnabled) {
            sender.sendMessage("wb error: the border is off, run wb on first");
            return;
        }
        try {
            smp().open(region, Bukkit.getOnlinePlayers());
            sender.sendMessage("wb opened=" + region);
        } catch (final Exception e) {
            sender.sendMessage("wb error: " + e);
        }
    }

    void setGameMode(final GameMode gm, final CommandSender sender) {
        for (final Player p : Bukkit.getOnlinePlayers()) {
            p.setGameMode(gm);
            p.setAllowFlight(gm == GameMode.CREATIVE);
            if (gm == GameMode.SURVIVAL) {
                p.setFlying(false);
                p.setInvulnerable(true);
                p.setHealth(20.0);
                p.setFoodLevel(20);
            }
        }
        sender.sendMessage("wb gamemode=" + gm);
    }

    void equipElytra(final CommandSender sender) {
        final StringBuilder rep = new StringBuilder("wb equip_elytra");
        for (final Player p : Bukkit.getOnlinePlayers()) {
            p.setGameMode(GameMode.SURVIVAL);
            p.setAllowFlight(false);
            p.setFlying(false);
            p.setInvulnerable(true);
            p.getInventory().clear();
            p.getInventory().setItem(EquipmentSlot.CHEST, ItemStack.of(Material.ELYTRA));
            p.getInventory().setItem(0, ItemStack.of(Material.FIREWORK_ROCKET, 64));
            p.getInventory().setHeldItemSlot(0);
            p.updateInventory();
            rep.append(" ")
                    .append(p.getName())
                    .append("=")
                    .append(p.getInventory().getChestplate());
        }
        sender.sendMessage(rep.toString());
    }

    void giveBlocks(final CommandSender sender) {
        for (final Player p : Bukkit.getOnlinePlayers()) {
            p.getInventory().setItem(0, new ItemStack(Material.COBBLESTONE, 64));
            p.getInventory().setHeldItemSlot(0);
        }
        sender.sendMessage("wb give_blocks ok");
    }

    void resetPushes(final CommandSender sender) {
        pushCount.set(0);
        sender.sendMessage("wb pushes=0");
    }

    void setBypass(final boolean enabled, final CommandSender sender) {
        adminBypass = enabled;
        sender.sendMessage("wb bypass=" + adminBypass);
    }

    void setSpeed(final double bps, final CommandSender sender) {
        expansionSpeed = bps;
        sender.sendMessage("wb speed=" + expansionSpeed);
    }

    void setTime(final long ticks, final CommandSender sender) {
        overworldTime = ticks;
        configureWorlds();
        sender.sendMessage("wb time=" + overworldTime);
    }

    void status(final CommandSender sender) {
        final StringBuilder sb = new StringBuilder("wb borderEnabled=" + borderEnabled
                + " shape=" + currentShape
                + " bypass=" + adminBypass
                + " speed=" + expansionSpeed
                + " pushes=" + pushCount.get());
        for (final Player p : Bukkit.getOnlinePlayers()) {
            final Location l = p.getLocation();
            final Vector v = p.getVelocity();
            sb.append(" player=")
                    .append(p.getName())
                    .append(" gm=")
                    .append(p.getGameMode())
                    .append(" world=")
                    .append(l.getWorld().getName())
                    .append(" pos=")
                    .append(String.format("%.2f,%.2f,%.2f", l.getX(), l.getY(), l.getZ()))
                    .append(" vel=")
                    .append(String.format("%.3f,%.3f,%.3f", v.getX(), v.getY(), v.getZ()))
                    .append(" yaw=")
                    .append(String.format("%.1f", l.getYaw()))
                    .append(" pitch=")
                    .append(String.format("%.1f", l.getPitch()))
                    .append(" flying=")
                    .append(p.isFlying())
                    .append(" gliding=")
                    .append(p.isGliding());
        }
        sender.sendMessage(sb.toString());
    }

    /** Replaces the column with cobblestone from the meadow level up to the height and fires the place events. */
    void buildPillar(final int x, final int z, final int height, final CommandSender sender) {
        final World ow = Bukkit.getWorld("world");
        if (ow == null) {
            sender.sendMessage("wb error: no world");
            return;
        }
        final int base = owMeadowY;
        final @Nullable Player actor =
                Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        for (int dy = 0; dy < 42; dy++) {
            final Block b = ow.getBlockAt(x, base + dy, z);
            if (!b.getType().isAir()) {
                b.setType(Material.AIR, false);
            }
        }
        for (int dy = 0; dy < height; dy++) {
            final Block b = ow.getBlockAt(x, base + dy, z);
            final Block against = ow.getBlockAt(x, base + dy - 1, z);
            final var replaced = b.getState();
            b.setType(Material.COBBLESTONE, false);
            if (actor != null) {
                Bukkit.getPluginManager()
                        .callEvent(new BlockPlaceEvent(
                                b,
                                replaced,
                                against,
                                new ItemStack(Material.COBBLESTONE),
                                actor,
                                true,
                                EquipmentSlot.HAND));
            }
        }
        sender.sendMessage("wb pillar ok x=" + x + " z=" + z + " topY=" + (base + height));
    }

    void prepWorld(final CommandSender sender) {
        final World ow = Bukkit.getWorld("world");
        final World nether = Bukkit.getWorld("world_nether");
        final World end = Bukkit.getWorld("world_the_end");
        if (ow == null || nether == null || end == null) {
            sender.sendMessage("wb error: missing worlds");
            return;
        }
        owMeadowY = WbTerrain.prepare(ow, nether, end);
        sender.sendMessage(
                "wb prep_world ok owY=" + owMeadowY + " nY=" + WbTerrain.NETHER_Y + " eY=" + WbTerrain.END_Y);
    }

    /** Reports the height at which a player stands on an overworld column. */
    void ground(final double x, final double z, final CommandSender sender) {
        final World ow = Bukkit.getWorld("world");
        if (ow == null) {
            sender.sendMessage("wb error: no world");
            return;
        }
        final int bx = (int) Math.floor(x);
        final int bz = (int) Math.floor(z);
        sender.sendMessage(
                "wb ground y=" + WbTerrain.standingY(ow, bx, bz) + " prepared=" + WbTerrain.isPrepared(bx, bz));
    }

    /**
     * Finds a point at most the distance from the feature on the ray toward the target that lies inside the border.
     * The overworld answer includes the standing height.
     */
    void stand(
            final String worldName,
            final double featureX,
            final double featureZ,
            final double targetX,
            final double targetZ,
            final double distance,
            final CommandSender sender) {
        final List<WbShapes.Poly> polys = new ArrayList<>();
        switch (worldName) {
            case "world" -> {
                final Set<String> playable;
                try {
                    // With the wall on, only fully opened regions count, so a pending opening is not a standing point.
                    playable = borderEnabled ? smp().openRegions() : currentRegions;
                } catch (final ReflectiveOperationException e) {
                    sender.sendMessage("wb error: cannot read the opened regions: " + e);
                    return;
                }
                activeShape.overworld().stream()
                        .filter(poly -> playable.contains(poly.name()))
                        .forEach(polys::add);
            }
            case "world_nether" -> polys.addAll(activeShape.nether());
            case "world_the_end" -> polys.addAll(activeShape.end());
            default -> {
                sender.sendMessage("wb error: unknown world " + worldName);
                return;
            }
        }
        final WbShapes.Stand stand;
        try {
            stand = WbShapes.stand(polys, featureX, featureZ, targetX, targetZ, distance, 2.0);
        } catch (final IllegalArgumentException e) {
            sender.sendMessage("wb error: " + e.getMessage());
            return;
        }
        if (stand == null) {
            sender.sendMessage("wb error: no standing point inside the border");
            return;
        }
        final World w = Bukkit.getWorld(worldName);
        final int bx = (int) Math.floor(stand.x());
        final int bz = (int) Math.floor(stand.z());
        final String height = w != null && worldName.equals("world")
                ? " y=" + WbTerrain.standingY(w, bx, bz) + " prepared=" + WbTerrain.isPrepared(bx, bz)
                : "";
        sender.sendMessage(
                String.format("wb stand x=%.2f z=%.2f d=%.1f%s", stand.x(), stand.z(), stand.distance(), height));
    }

    /** Teleports every player and reports a refused teleport, such as one the border wall cancels, as an error. */
    void teleportAll(
            final String worldName,
            final double x,
            final double y,
            final double z,
            final float yaw,
            final float pitch,
            final boolean flying,
            final CommandSender sender) {
        final World w = Bukkit.getWorld(worldName);
        if (w == null) {
            sender.sendMessage("wb error: unknown world " + worldName);
            return;
        }
        configureWorlds();
        final Location loc = new Location(w, x, y, z, yaw, pitch);
        final List<String> moved = new ArrayList<>();
        final List<String> refused = new ArrayList<>();
        for (final Player p : Bukkit.getOnlinePlayers()) {
            prepareForTeleport(p, flying);
            if (p.teleport(loc)) {
                moved.add(p.getName());
                Bukkit.getScheduler().runTaskLater(this, () -> settleAfterTeleport(p, flying), 2L);
            } else {
                refused.add(p.getName());
            }
        }
        if (refused.isEmpty()) {
            sender.sendMessage("wb tp ok " + worldName + " " + x + " " + y + " " + z + " yaw=" + yaw + " pitch=" + pitch
                    + " flying=" + flying);
        } else {
            sender.sendMessage("wb error: tp refused for " + refused + " moved=" + moved);
        }
    }

    private static void prepareForTeleport(final Player p, final boolean flying) {
        if (flying && p.getGameMode() != GameMode.CREATIVE) {
            p.setGameMode(GameMode.CREATIVE);
        }
        if (p.getGameMode() == GameMode.CREATIVE) {
            p.setAllowFlight(true);
            p.setFlying(flying);
        }
        p.setVelocity(new Vector(0, 0, 0));
    }

    private static void settleAfterTeleport(final Player p, final boolean flying) {
        if (!p.isOnline()) {
            return;
        }
        if (p.getGameMode() == GameMode.CREATIVE) {
            p.setAllowFlight(true);
            p.setFlying(flying);
        }
        p.setVelocity(new Vector(0, 0, 0));
    }

    void preloadChunks(
            final String worldName, final int cx, final int cz, final int radius, final CommandSender sender) {
        final World w = Bukkit.getWorld(worldName);
        if (w == null) {
            sender.sendMessage("wb error: unknown world " + worldName);
            return;
        }
        int count = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                final Chunk c = w.getChunkAt(cx + dx, cz + dz);
                c.load(true);
                count++;
            }
        }
        sender.sendMessage("wb preload ok world=" + worldName + " chunks=" + count);
    }
}
