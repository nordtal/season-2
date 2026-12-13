package eu.nordtal.wbharness;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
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

public final class WbDriverPlugin extends JavaPlugin implements Listener {

    private URLClassLoader smpLoader;
    private Object borderWall;
    private Object activeSpec;
    private Class<?> specClass;
    private Class<?> worldSpecClass;
    private Class<?> polySpecClass;
    private Class<?> cornerSpecClass;
    private Method mApply;
    private Method mRegions;
    private Method mOpen;
    private Method mStop;
    private Method mTick;

    private boolean borderEnabled = false;
    private volatile boolean adminBypass = true;
    private volatile double expansionSpeed = 1.0;
    private String currentShape = "square";
    private Set<String> currentRegions = Set.of("bench");
    private long overworldTime = 6000L;
    private int owMeadowY = 72;
    private final AtomicInteger pushCount = new AtomicInteger();

    @Override
    public void onEnable() {
        try {
            String smpJar = System.getProperty("wb.smpJar");
            if (smpJar == null || smpJar.isBlank()) {
                throw new IllegalStateException("Missing -Dwb.smpJar system property");
            }
            smpLoader = new URLClassLoader(
                    new URL[] {Path.of(smpJar).toUri().toURL()},
                    getClass().getClassLoader());
            Class<?> borderWallClass = smpLoader.loadClass("eu.nordtal.season.smp.wall.BorderWall");
            specClass = smpLoader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec");
            worldSpecClass = smpLoader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec$World");
            polySpecClass = smpLoader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec$Polygon");
            cornerSpecClass = smpLoader.loadClass("eu.nordtal.season.smp.config.CustomBorderSpec$Corner");

            Constructor<?> ctor = borderWallClass.getConstructor(
                    Clock.class,
                    Consumer.class,
                    Consumer.class,
                    Predicate.class,
                    String.class,
                    DoubleSupplier.class);

            Consumer<Runnable> nextTick = r -> Bukkit.getScheduler().runTaskLater(this, r, 1L);
            Consumer<Player> pushSound = p -> {
                int c = pushCount.incrementAndGet();
                Location l = p.getLocation();
                Vector v = p.getVelocity();
                getLogger().info(String.format(
                        "[WB-PUSH] #%d player=%s pos=%.2f,%.2f,%.2f vel=%.3f,%.3f,%.3f gliding=%s",
                        c, p.getName(), l.getX(), l.getY(), l.getZ(), v.getX(), v.getY(), v.getZ(), p.isGliding()));
            };
            Predicate<Player> admin = p -> adminBypass;
            DoubleSupplier speed = () -> expansionSpeed;

            borderWall = ctor.newInstance(Clock.systemUTC(), nextTick, pushSound, admin, "world", speed);
            mApply = borderWallClass.getMethod("apply", specClass, Collection.class);
            mRegions = borderWallClass.getMethod("regions", Set.class, Collection.class);
            mOpen = borderWallClass.getMethod("open", Collection.class, Collection.class);
            mStop = borderWallClass.getMethod("stop", Collection.class);
            mTick = borderWallClass.getMethod("tick", Collection.class);

            activeSpec = buildPresetSpec("square");
            mRegions.invoke(borderWall, currentRegions, Bukkit.getOnlinePlayers());

            Bukkit.getPluginManager().registerEvents((Listener) borderWall, this);
            Bukkit.getPluginManager().registerEvents(this, this);

            Bukkit.getScheduler().runTaskTimer(this, () -> {
                try {
                    mTick.invoke(borderWall, Bukkit.getOnlinePlayers());
                } catch (Exception e) {
                    getLogger().warning("BorderWall.tick failed: " + e);
                }
            }, 1L, 1L);

            configureWorlds();
            registerCommands();
            getLogger().info("WbDriverPlugin ready with smpJar=" + smpJar);
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize WbDriverPlugin", e);
        }
    }

    @Override
    public void onDisable() {
        try {
            if (borderWall != null && mStop != null) {
                mStop.invoke(borderWall, Bukkit.getOnlinePlayers());
            }
            if (smpLoader != null) {
                smpLoader.close();
            }
        } catch (Exception ignored) {
        }
    }

    private void configureWorlds() {
        for (World w : Bukkit.getWorlds()) {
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
            } catch (Throwable ignored) {
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        p.setGameMode(GameMode.CREATIVE);
        p.setAllowFlight(true);
        p.setInvulnerable(true);
        configureWorlds();
    }

    private Object buildPresetSpec(String preset) {
        Object netherSquare = makeSquare("nether", -200, -200, 200, 200);
        Object endSquare = makeSquare("end", -200, -200, 200, 200);
        List<Object> owPolys;
        List<Object> netherPolys = List.of(netherSquare);
        List<Object> endPolys = List.of(endSquare);

        switch (preset) {
            case "square" -> {
                owPolys = List.of(makeSquare("bench", -200, -200, 200, 200));
                currentRegions = Set.of("bench");
            }
            case "corner_square" -> {
                // Square with NE corner right inside our flat meadow at (200, -6)
                owPolys = List.of(makeSquare("bench", 150, -6, 200, 44));
                currentRegions = Set.of("bench");
            }
            case "polygon_l" -> {
                // L-shaped polygon with crisp 90-degree concave notch at (195, 0) right in our flat meadow
                owPolys = List.of(makePoly("bench",
                        150, -14,
                        202, -14,
                        202, 0,
                        195, 0,
                        195, 14,
                        150, 14));
                currentRegions = Set.of("bench");
            }
            case "polygon_diag" -> {
                // Non-axis-aligned irregular polygon with diagonal non-integer edges + concave notch in meadow
                owPolys = List.of(makePoly("bench",
                        155, -15,
                        194, -15,
                        204, -5,
                        198, 2,
                        205, 11,
                        190, 16,
                        155, 15));
                netherPolys = List.of(makePoly("nether",
                        160, -12,
                        196, -12,
                        204, -2,
                        197, 4,
                        204, 12,
                        160, 12));
                endPolys = List.of(makePoly("end",
                        160, -12,
                        196, -12,
                        204, -2,
                        197, 4,
                        204, 12,
                        160, 12));
                currentRegions = Set.of("bench");
            }
            case "regions_concentric" -> {
                // Nordtal-style concentric spawn milestones around (185, 0):
                // departure: [173, -12]..[197, 12] -> east wall at x=197.5, NE corner at (197.5, -12.5)
                // foothold:  [160, -25]..[210, 25] -> expands 13 blocks outward in all directions!
                // settlement:[140, -45]..[230, 45]
                owPolys = List.of(
                        makeSquare("departure", 173, -12, 197, 12),
                        makeSquare("foothold", 160, -25, 210, 25),
                        makeSquare("settlement", 140, -45, 230, 45));
                currentRegions = Set.of("departure");
            }
            case "regions_adjacent" -> {
                // Adjacent polygons sharing an edge at x=196, plus diagonal wing
                owPolys = List.of(
                        makeSquare("base", 165, -12, 196, 12),
                        makePoly("east", 196, -12, 208, -6, 208, 6, 196, 12));
                currentRegions = Set.of("base");
            }
            default -> throw new IllegalArgumentException("Unknown shape preset: " + preset);
        }

        Object owWorld = makeWorld("world", true, owPolys);
        Object netherWorld = makeWorld("world_nether", true, netherPolys);
        Object endWorld = makeWorld("world_the_end", true, endPolys);
        return Proxy.newProxyInstance(smpLoader, new Class<?>[] {specClass}, (proxy, method, args) -> {
            if (method.getName().equals("worlds")) return List.of(owWorld, netherWorld, endWorld);
            return defaultValue(method.getReturnType());
        });
    }

    private void registerCommands() {
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            event.registrar().register(
                    Commands.literal("wb")
                            .then(Commands.literal("on").executes(ctx -> {
                                setBorder(true, ctx.getSource().getSender());
                                return Command.SINGLE_SUCCESS;
                            }))
                            .then(Commands.literal("off").executes(ctx -> {
                                setBorder(false, ctx.getSource().getSender());
                                return Command.SINGLE_SUCCESS;
                            }))
                            .then(Commands.literal("bypass")
                                    .then(Commands.argument("enabled", BoolArgumentType.bool()).executes(ctx -> {
                                        adminBypass = BoolArgumentType.getBool(ctx, "enabled");
                                        ctx.getSource().getSender().sendMessage("wb bypass=" + adminBypass);
                                        return Command.SINGLE_SUCCESS;
                                    })))
                            .then(Commands.literal("speed")
                                    .then(Commands.argument("bps", DoubleArgumentType.doubleArg(0.1, 50.0)).executes(ctx -> {
                                        expansionSpeed = DoubleArgumentType.getDouble(ctx, "bps");
                                        ctx.getSource().getSender().sendMessage("wb speed=" + expansionSpeed);
                                        return Command.SINGLE_SUCCESS;
                                    })))
                            .then(Commands.literal("shape")
                                    .then(Commands.argument("preset", StringArgumentType.word()).executes(ctx -> {
                                        String preset = StringArgumentType.getString(ctx, "preset");
                                        applyShape(preset, ctx.getSource().getSender());
                                        return Command.SINGLE_SUCCESS;
                                    })))
                            .then(Commands.literal("regions")
                                    .then(Commands.argument("csv", StringArgumentType.word()).executes(ctx -> {
                                        String csv = StringArgumentType.getString(ctx, "csv");
                                        Set<String> regs = new HashSet<>(Arrays.asList(csv.split(",")));
                                        applyRegions(regs, ctx.getSource().getSender());
                                        return Command.SINGLE_SUCCESS;
                                    })))
                            .then(Commands.literal("open")
                                    .then(Commands.argument("region", StringArgumentType.word()).executes(ctx -> {
                                        String region = StringArgumentType.getString(ctx, "region");
                                        openRegion(region, ctx.getSource().getSender());
                                        return Command.SINGLE_SUCCESS;
                                    })))
                            .then(Commands.literal("gamemode")
                                    .then(Commands.argument("mode", StringArgumentType.word()).executes(ctx -> {
                                        String m = StringArgumentType.getString(ctx, "mode").toUpperCase();
                                        GameMode gm = GameMode.valueOf(m);
                                        for (Player p : Bukkit.getOnlinePlayers()) {
                                            p.setGameMode(gm);
                                            p.setAllowFlight(gm == GameMode.CREATIVE);
                                            if (gm == GameMode.SURVIVAL) {
                                                p.setFlying(false);
                                                p.setInvulnerable(true);
                                                p.setHealth(20.0);
                                                p.setFoodLevel(20);
                                            }
                                        }
                                        ctx.getSource().getSender().sendMessage("wb gamemode=" + gm);
                                        return Command.SINGLE_SUCCESS;
                                    })))
                            .then(Commands.literal("equip_elytra").executes(ctx -> {
                                StringBuilder rep = new StringBuilder("wb equip_elytra");
                                for (Player p : Bukkit.getOnlinePlayers()) {
                                    p.setGameMode(GameMode.SURVIVAL);
                                    p.setAllowFlight(false);
                                    p.setFlying(false);
                                    p.setInvulnerable(true);
                                    p.getInventory().clear();
                                    p.getInventory().setItem(EquipmentSlot.CHEST, ItemStack.of(Material.ELYTRA));
                                    p.getInventory().setItem(0, ItemStack.of(Material.FIREWORK_ROCKET, 64));
                                    p.getInventory().setHeldItemSlot(0);
                                    p.updateInventory();
                                    rep.append(" ").append(p.getName()).append("=")
                                            .append(p.getInventory().getChestplate());
                                }
                                ctx.getSource().getSender().sendMessage(rep.toString());
                                return Command.SINGLE_SUCCESS;
                            }))
                            .then(Commands.literal("give_blocks").executes(ctx -> {
                                for (Player p : Bukkit.getOnlinePlayers()) {
                                    p.getInventory().setItem(0, new ItemStack(Material.COBBLESTONE, 64));
                                    p.getInventory().setHeldItemSlot(0);
                                }
                                ctx.getSource().getSender().sendMessage("wb give_blocks ok");
                                return Command.SINGLE_SUCCESS;
                            }))
                            .then(Commands.literal("pillar")
                                    .then(Commands.argument("x", IntegerArgumentType.integer())
                                            .then(Commands.argument("z", IntegerArgumentType.integer())
                                                    .then(Commands.argument("height", IntegerArgumentType.integer(0, 40)).executes(ctx -> {
                                                        int x = IntegerArgumentType.getInteger(ctx, "x");
                                                        int z = IntegerArgumentType.getInteger(ctx, "z");
                                                        int h = IntegerArgumentType.getInteger(ctx, "height");
                                                        buildPillar(x, z, h, ctx.getSource().getSender());
                                                        return Command.SINGLE_SUCCESS;
                                                    })))))
                            .then(Commands.literal("reset_pushes").executes(ctx -> {
                                pushCount.set(0);
                                ctx.getSource().getSender().sendMessage("wb pushes=0");
                                return Command.SINGLE_SUCCESS;
                            }))
                            .then(Commands.literal("status").executes(ctx -> {
                                CommandSender s = ctx.getSource().getSender();
                                StringBuilder sb = new StringBuilder("wb borderEnabled=" + borderEnabled
                                        + " shape=" + currentShape
                                        + " bypass=" + adminBypass
                                        + " speed=" + expansionSpeed
                                        + " pushes=" + pushCount.get());
                                for (Player p : Bukkit.getOnlinePlayers()) {
                                    Location l = p.getLocation();
                                    Vector v = p.getVelocity();
                                    sb.append(" player=").append(p.getName())
                                            .append(" gm=").append(p.getGameMode())
                                            .append(" world=").append(l.getWorld().getName())
                                            .append(" pos=").append(String.format("%.2f,%.2f,%.2f", l.getX(), l.getY(), l.getZ()))
                                            .append(" vel=").append(String.format("%.3f,%.3f,%.3f", v.getX(), v.getY(), v.getZ()))
                                            .append(" yaw=").append(String.format("%.1f", l.getYaw()))
                                            .append(" pitch=").append(String.format("%.1f", l.getPitch()))
                                            .append(" flying=").append(p.isFlying())
                                            .append(" gliding=").append(p.isGliding());
                                }
                                s.sendMessage(sb.toString());
                                return Command.SINGLE_SUCCESS;
                            }))
                            .then(Commands.literal("tp")
                                    .then(Commands.argument("world", StringArgumentType.word())
                                            .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                                    .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                            .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                                    .then(Commands.argument("yaw", FloatArgumentType.floatArg())
                                                                            .then(Commands.argument("pitch", FloatArgumentType.floatArg())
                                                                                    .then(Commands.argument("flying", BoolArgumentType.bool())
                                                                                            .executes(ctx -> {
                                                                                                String wn = StringArgumentType.getString(ctx, "world");
                                                                                                double x = DoubleArgumentType.getDouble(ctx, "x");
                                                                                                double y = DoubleArgumentType.getDouble(ctx, "y");
                                                                                                double z = DoubleArgumentType.getDouble(ctx, "z");
                                                                                                float yaw = FloatArgumentType.getFloat(ctx, "yaw");
                                                                                                float pitch = FloatArgumentType.getFloat(ctx, "pitch");
                                                                                                boolean flying = BoolArgumentType.getBool(ctx, "flying");
                                                                                                teleportAll(wn, x, y, z, yaw, pitch, flying, ctx.getSource().getSender());
                                                                                                return Command.SINGLE_SUCCESS;
                                                                                            })))))))))
                            .then(Commands.literal("preload")
                                    .then(Commands.argument("world", StringArgumentType.word())
                                            .then(Commands.argument("cx", IntegerArgumentType.integer())
                                                    .then(Commands.argument("cz", IntegerArgumentType.integer())
                                                            .then(Commands.argument("radius", IntegerArgumentType.integer(1, 20))
                                                                    .executes(ctx -> {
                                                                        String wn = StringArgumentType.getString(ctx, "world");
                                                                        int cx = IntegerArgumentType.getInteger(ctx, "cx");
                                                                        int cz = IntegerArgumentType.getInteger(ctx, "cz");
                                                                        int r = IntegerArgumentType.getInteger(ctx, "radius");
                                                                        preloadChunks(wn, cx, cz, r, ctx.getSource().getSender());
                                                                        return Command.SINGLE_SUCCESS;
                                                                    }))))))
                            .then(Commands.literal("prep_world").executes(ctx -> {
                                prepWorld(ctx.getSource().getSender());
                                return Command.SINGLE_SUCCESS;
                            }))
                            .then(Commands.literal("time")
                                    .then(Commands.argument("ticks", LongArgumentType.longArg(0L, 2400000L))
                                            .executes(ctx -> {
                                                overworldTime = LongArgumentType.getLong(ctx, "ticks");
                                                configureWorlds();
                                                ctx.getSource().getSender().sendMessage("wb time=" + overworldTime);
                                                return Command.SINGLE_SUCCESS;
                                            })))
                            .build());
        });
    }

    private void buildPillar(int x, int z, int height, CommandSender sender) {
        World ow = Bukkit.getWorld("world");
        if (ow == null) {
            sender.sendMessage("wb error: no world");
            return;
        }
        int base = owMeadowY;
        Player actor = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
        // Clear above base first
        for (int dy = 0; dy < 42; dy++) {
            Block b = ow.getBlockAt(x, base + dy, z);
            if (!b.getType().isAir()) {
                b.setType(Material.AIR, false);
            }
        }
        for (int dy = 0; dy < height; dy++) {
            Block b = ow.getBlockAt(x, base + dy, z);
            Block against = ow.getBlockAt(x, base + dy - 1, z);
            var replaced = b.getState();
            b.setType(Material.COBBLESTONE, false);
            if (actor != null) {
                BlockPlaceEvent ev = new BlockPlaceEvent(
                        b, replaced, against, new ItemStack(Material.COBBLESTONE), actor, true, EquipmentSlot.HAND);
                Bukkit.getPluginManager().callEvent(ev);
            }
        }
        sender.sendMessage("wb pillar ok x=" + x + " z=" + z + " topY=" + (base + height));
    }

    private void applyShape(String preset, CommandSender sender) {
        try {
            activeSpec = buildPresetSpec(preset);
            currentShape = preset;
            mRegions.invoke(borderWall, currentRegions, Bukkit.getOnlinePlayers());
            if (borderEnabled) {
                mApply.invoke(borderWall, activeSpec, Bukkit.getOnlinePlayers());
            }
            sender.sendMessage("wb shape=" + preset + " regions=" + currentRegions);
        } catch (Exception e) {
            sender.sendMessage("wb error: " + e);
        }
    }

    private void applyRegions(Set<String> regs, CommandSender sender) {
        try {
            currentRegions = Set.copyOf(regs);
            mRegions.invoke(borderWall, currentRegions, Bukkit.getOnlinePlayers());
            sender.sendMessage("wb regions=" + currentRegions);
        } catch (Exception e) {
            sender.sendMessage("wb error: " + e);
        }
    }

    private void openRegion(String region, CommandSender sender) {
        try {
            mOpen.invoke(borderWall, List.of(region), Bukkit.getOnlinePlayers());
            sender.sendMessage("wb opened=" + region);
        } catch (Exception e) {
            sender.sendMessage("wb error: " + e);
        }
    }

    private static boolean isFoliageOrTree(Material m) {
        if (m == Material.GLASS || m == Material.STONE_BRICKS || m == Material.COBBLESTONE) return true;
        String n = m.name();
        return n.endsWith("_LEAVES")
                || n.endsWith("_LOG")
                || n.endsWith("_WOOD")
                || n.contains("VINE")
                || n.contains("MUSHROOM")
                || n.contains("SAPLING")
                || n.contains("FLOWER")
                || (n.contains("GRASS") && !n.equals("GRASS_BLOCK"))
                || n.contains("FERN")
                || n.contains("BUSH")
                || n.contains("LEAF_LITTER")
                || n.contains("BAMBOO")
                || n.contains("SUGAR_CANE")
                || n.equals("SNOW")
                || n.equals("BEE_NEST");
    }

    private static int naturalGroundY(World w, int x, int z) {
        int top = w.getHighestBlockYAt(x, z);
        for (int y = top; y >= w.getMinHeight(); y--) {
            Material m = w.getBlockAt(x, y, z).getType();
            if (!m.isAir() && m.isSolid() && !isFoliageOrTree(m)) {
                return y;
            }
        }
        return 64;
    }

    private void prepWorld(CommandSender sender) {
        World ow = Bukkit.getWorld("world");
        World nether = Bukkit.getWorld("world_nether");
        World end = Bukkit.getWorld("world_the_end");
        if (ow == null || nether == null || end == null) {
            sender.sendMessage("wb error: missing worlds");
            return;
        }

        int owBaseY = naturalGroundY(ow, 186, 0);
        // Flat meadow plus long sightline corridor (x=105..220, z=-17..26) for near-to-far detail walks and pillaring.
        for (int x = 105; x <= 220; x++) {
            for (int z = -17; z <= 26; z++) {
                if (x < 155 && (z < -14 || z > 14)) {
                    continue;
                }
                for (int y = owBaseY - 4; y <= owBaseY - 1; y++) {
                    Material cur = ow.getBlockAt(x, y, z).getType();
                    if (cur.isAir() || cur == Material.WATER || isFoliageOrTree(cur)) {
                        ow.getBlockAt(x, y, z).setType(Material.DIRT, false);
                    }
                }
                ow.getBlockAt(x, owBaseY, z).setType(Material.GRASS_BLOCK, false);
                for (int y = owBaseY + 1; y <= owBaseY + 56; y++) {
                    if (!ow.getBlockAt(x, y, z).getType().isAir()) {
                        ow.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                }
            }
        }
        owMeadowY = owBaseY + 1;

        // Hill edge and high lookout hill along z=-56..-18:
        // Border ridge (x=196..220) rises smoothly 0..14 blocks from z=-18 to z=-36, plateauing to z=-52.
        // Inner lookout hill (x=176..195, z=-48..-28) rises up to +25 blocks above meadow (> FLOAT_START=22).
        for (int z = -56; z <= -18; z++) {
            int ridgeH;
            if (z >= -35) {
                ridgeH = (int) Math.round(14.0 * (-17 - z) / 18.0);
            } else if (z >= -50) {
                ridgeH = 14;
            } else {
                ridgeH = (int) Math.round(14.0 * (z + 57) / 7.0);
            }
            for (int x = 160; x <= 220; x++) {
                int h = ridgeH;
                if (x >= 174 && x <= 195 && z >= -50 && z <= -24) {
                    double dx = Math.max(0.0, Math.abs(x - 186.0) - 5.0) / 8.0;
                    double dz = Math.max(0.0, Math.abs(z + 38.0) - 6.0) / 8.0;
                    double r = Math.min(1.0, Math.hypot(dx, dz));
                    double extra = 11.0 * (1.0 - r * r * (3.0 - 2.0 * r));
                    h = Math.max(h, (int) Math.round(ridgeH + extra));
                } else if (x < 196) {
                    double fade = Math.max(0.0, (x - 160.0) / 36.0);
                    h = (int) Math.round(ridgeH * fade);
                }
                int topY = owBaseY + h;
                for (int y = owBaseY - 4; y <= topY - 1; y++) {
                    ow.getBlockAt(x, y, z).setType(y < topY - 3 ? Material.STONE : Material.DIRT, false);
                }
                ow.getBlockAt(x, topY, z).setType(Material.GRASS_BLOCK, false);
                for (int y = topY + 1; y <= owBaseY + 56; y++) {
                    if (!ow.getBlockAt(x, y, z).getType().isAir()) {
                        ow.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                }
            }
        }

        // Deep valley along z=27..86 across x=170..220: dips smoothly down 14 blocks at z=46..58, then rises +6 at z=74..86.
        for (int z = 27; z <= 86; z++) {
            int dy;
            if (z <= 45) {
                double t = (z - 26.0) / 19.0;
                dy = -(int) Math.round(14.0 * (t * t * (3.0 - 2.0 * t)));
            } else if (z <= 58) {
                dy = -14;
            } else if (z <= 76) {
                double t = (z - 58.0) / 18.0;
                dy = -14 + (int) Math.round(20.0 * (t * t * (3.0 - 2.0 * t)));
            } else {
                dy = 6;
            }
            for (int x = 170; x <= 220; x++) {
                int topY = owBaseY + dy;
                for (int y = topY - 4; y <= topY - 1; y++) {
                    ow.getBlockAt(x, y, z).setType(y < topY - 2 ? Material.STONE : Material.DIRT, false);
                }
                ow.getBlockAt(x, topY, z).setType(Material.GRASS_BLOCK, false);
                for (int y = topY + 1; y <= owBaseY + 56; y++) {
                    if (!ow.getBlockAt(x, y, z).getType().isAir()) {
                        ow.getBlockAt(x, y, z).setType(Material.AIR, false);
                    }
                }
            }
        }

        // Nether: clear open shelf, stepped ledges & lava chasm across x=145..215, z=-24..24 around y=64
        int nY = 64;
        for (int x = 145; x <= 215; x++) {
            for (int z = -24; z <= 24; z++) {
                for (int y = nY - 8; y <= nY + 18; y++) {
                    nether.getBlockAt(x, y, z).setType(Material.AIR, false);
                }
                nether.getBlockAt(x, nY - 9, z).setType(Material.NETHERRACK, false);
            }
        }
        for (int x = 146; x <= 214; x++) {
            for (int z = -23; z <= 23; z++) {
                nether.getBlockAt(x, nY - 8, z).setType(Material.LAVA, false);
            }
        }
        // Viewing bridge extending from x=150..192 so both near and far Nether views have clean sightlines.
        for (int x = 150; x <= 192; x++) {
            for (int z = -3; z <= 4; z++) {
                nether.getBlockAt(x, nY - 1, z).setType(Material.NETHER_BRICKS, false);
            }
        }
        // Stepped shelf and ledge crossing the border at x=191..208.
        for (int x = 191; x <= 208; x++) {
            for (int z = -16; z <= -1; z++) {
                int shelfY = z < -10 ? nY + 2 : nY - 1;
                nether.getBlockAt(x, shelfY, z).setType(Material.NETHERRACK, false);
                nether.getBlockAt(x, shelfY - 1, z).setType(Material.NETHERRACK, false);
            }
        }

        // End: viewing bridge (x=150..194) + island outcrop across x=195..207, z=-12..0
        int eY = 64;
        for (int x = 150; x <= 194; x++) {
            for (int z = -4; z <= 4; z++) {
                end.getBlockAt(x, eY - 1, z).setType(Material.END_STONE, false);
                for (int dy = 0; dy <= 8; dy++) {
                    end.getBlockAt(x, eY + dy, z).setType(Material.AIR, false);
                }
            }
        }
        for (int x = 195; x <= 207; x++) {
            for (int z = -12; z <= 0; z++) {
                end.getBlockAt(x, eY - 1, z).setType(Material.END_STONE, false);
                end.getBlockAt(x, eY - 2, z).setType(Material.END_STONE, false);
            }
        }

        sender.sendMessage("wb prep_world ok owY=" + owMeadowY + " nY=" + nY + " eY=" + eY);
    }

    private void setBorder(boolean on, CommandSender sender) {
        try {
            borderEnabled = on;
            if (on) {
                mRegions.invoke(borderWall, currentRegions, Bukkit.getOnlinePlayers());
                mApply.invoke(borderWall, activeSpec, Bukkit.getOnlinePlayers());
            } else {
                mStop.invoke(borderWall, Bukkit.getOnlinePlayers());
            }
            sender.sendMessage("wb border=" + (on ? "ON" : "OFF"));
        } catch (Exception e) {
            sender.sendMessage("wb error: " + e);
            getLogger().severe("setBorder failed: " + e);
        }
    }

    private void teleportAll(String worldName, double x, double y, double z, float yaw, float pitch, boolean flying, CommandSender sender) {
        World w = Bukkit.getWorld(worldName);
        if (w == null) {
            sender.sendMessage("wb error: unknown world " + worldName);
            return;
        }
        configureWorlds();
        Location loc = new Location(w, x, y, z, yaw, pitch);
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (flying && p.getGameMode() != GameMode.CREATIVE) {
                p.setGameMode(GameMode.CREATIVE);
            }
            if (p.getGameMode() == GameMode.CREATIVE) {
                p.setAllowFlight(true);
                p.setFlying(flying);
            }
            p.setVelocity(new Vector(0, 0, 0));
            p.teleport(loc);
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (p.isOnline()) {
                    if (p.getGameMode() == GameMode.CREATIVE) {
                        p.setAllowFlight(true);
                        p.setFlying(flying);
                    }
                    p.setVelocity(new Vector(0, 0, 0));
                }
            }, 2L);
        }
        sender.sendMessage("wb tp ok " + worldName + " " + x + " " + y + " " + z + " yaw=" + yaw + " pitch=" + pitch + " flying=" + flying);
    }

    private void preloadChunks(String worldName, int cx, int cz, int radius, CommandSender sender) {
        World w = Bukkit.getWorld(worldName);
        if (w == null) {
            sender.sendMessage("wb error: unknown world " + worldName);
            return;
        }
        int count = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                Chunk c = w.getChunkAt(cx + dx, cz + dz);
                c.load(true);
                count++;
            }
        }
        sender.sendMessage("wb preload ok world=" + worldName + " chunks=" + count);
    }

    private Object makeWorld(String name, boolean enabled, List<Object> polys) {
        return Proxy.newProxyInstance(smpLoader, new Class<?>[] {worldSpecClass}, (p, m, a) -> switch (m.getName()) {
            case "world" -> name;
            case "enabled" -> enabled;
            case "polygons" -> polys;
            default -> defaultValue(m.getReturnType());
        });
    }

    private Object makeSquare(String name, int minX, int minZ, int maxX, int maxZ) {
        return makePoly(name, minX, minZ, maxX, minZ, maxX, maxZ, minX, maxZ);
    }

    private Object makePoly(String name, int... coords) {
        List<Object> corners = new ArrayList<>();
        for (int i = 0; i < coords.length; i += 2) {
            corners.add(makeCorner(coords[i], coords[i + 1]));
        }
        return Proxy.newProxyInstance(smpLoader, new Class<?>[] {polySpecClass}, (p, m, a) -> switch (m.getName()) {
            case "name" -> name;
            case "corners" -> corners;
            default -> defaultValue(m.getReturnType());
        });
    }

    private Object makeCorner(int x, int z) {
        return Proxy.newProxyInstance(smpLoader, new Class<?>[] {cornerSpecClass}, (p, m, a) -> switch (m.getName()) {
            case "x" -> x;
            case "z" -> z;
            default -> defaultValue(m.getReturnType());
        });
    }

    private static Object defaultValue(Class<?> t) {
        if (t == boolean.class) return false;
        if (t == int.class) return 0;
        if (t == long.class) return 0L;
        if (t == double.class) return 0.0;
        if (t == float.class) return 0f;
        return null;
    }
}
