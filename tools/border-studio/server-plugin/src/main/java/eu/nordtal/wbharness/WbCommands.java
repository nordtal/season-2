package eu.nordtal.wbharness;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.bukkit.GameMode;
import org.bukkit.command.CommandSender;

/** Registers the wb command tree and forwards each command to the driver plugin. */
final class WbCommands {

    private final WbDriverPlugin plugin;

    private WbCommands(final WbDriverPlugin plugin) {
        this.plugin = plugin;
    }

    /** One command body with the sender already resolved. */
    private interface Action {
        void run(CommandContext<CommandSourceStack> ctx, CommandSender sender);
    }

    static void register(final WbDriverPlugin plugin) {
        final WbCommands commands = new WbCommands(plugin);
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            final LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("wb");
            commands.addBorderCommands(root);
            commands.addPlayerCommands(root);
            commands.addWorldCommands(root);
            event.registrar().register(root.build());
        });
    }

    private static Command<CommandSourceStack> run(final Action action) {
        return ctx -> {
            action.run(ctx, ctx.getSource().getSender());
            return Command.SINGLE_SUCCESS;
        };
    }

    private static LiteralArgumentBuilder<CommandSourceStack> literal(final String name) {
        return Commands.literal(name);
    }

    private void addBorderCommands(final LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(literal("on").executes(run((ctx, sender) -> plugin.setBorder(true, sender))));
        root.then(literal("off").executes(run((ctx, sender) -> plugin.setBorder(false, sender))));
        root.then(literal("bypass")
                .then(Commands.argument("enabled", BoolArgumentType.bool())
                        .executes(run(
                                (ctx, sender) -> plugin.setBypass(BoolArgumentType.getBool(ctx, "enabled"), sender)))));
        root.then(literal("speed")
                .then(Commands.argument("bps", DoubleArgumentType.doubleArg(0.1, 50.0))
                        .executes(run(
                                (ctx, sender) -> plugin.setSpeed(DoubleArgumentType.getDouble(ctx, "bps"), sender)))));
        root.then(literal("shape")
                .then(Commands.argument("preset", StringArgumentType.word())
                        .executes(run((ctx, sender) ->
                                plugin.applyShape(StringArgumentType.getString(ctx, "preset"), sender)))));
        root.then(literal("regions")
                .then(Commands.argument("csv", StringArgumentType.greedyString())
                        .executes(run((ctx, sender) ->
                                plugin.applyRegions(regionNames(StringArgumentType.getString(ctx, "csv")), sender)))));
        root.then(literal("open")
                .then(Commands.argument("region", StringArgumentType.word())
                        .executes(run((ctx, sender) ->
                                plugin.openRegion(StringArgumentType.getString(ctx, "region"), sender)))));
        root.then(literal("reset_pushes").executes(run((ctx, sender) -> plugin.resetPushes(sender))));
        root.then(literal("status").executes(run((ctx, sender) -> plugin.status(sender))));
    }

    private void addPlayerCommands(final LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(literal("gamemode")
                .then(Commands.argument("mode", StringArgumentType.word()).executes(run((ctx, sender) -> {
                    final String mode =
                            StringArgumentType.getString(ctx, "mode").toUpperCase(Locale.ROOT);
                    plugin.setGameMode(GameMode.valueOf(mode), sender);
                }))));
        root.then(literal("equip_elytra").executes(run((ctx, sender) -> plugin.equipElytra(sender))));
        root.then(literal("give_blocks").executes(run((ctx, sender) -> plugin.giveBlocks(sender))));
        root.then(literal("pillar")
                .then(Commands.argument("x", IntegerArgumentType.integer())
                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                .then(Commands.argument("height", IntegerArgumentType.integer(0, 40))
                                        .executes(run((ctx, sender) -> plugin.buildPillar(
                                                IntegerArgumentType.getInteger(ctx, "x"),
                                                IntegerArgumentType.getInteger(ctx, "z"),
                                                IntegerArgumentType.getInteger(ctx, "height"),
                                                sender)))))));
        root.then(tpCommand());
    }

    private void addWorldCommands(final LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(literal("preload")
                .then(Commands.argument("world", StringArgumentType.word())
                        .then(Commands.argument("cx", IntegerArgumentType.integer())
                                .then(Commands.argument("cz", IntegerArgumentType.integer())
                                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, 20))
                                                .executes(run((ctx, sender) -> plugin.preloadChunks(
                                                        StringArgumentType.getString(ctx, "world"),
                                                        IntegerArgumentType.getInteger(ctx, "cx"),
                                                        IntegerArgumentType.getInteger(ctx, "cz"),
                                                        IntegerArgumentType.getInteger(ctx, "radius"),
                                                        sender))))))));
        root.then(literal("prep_world").executes(run((ctx, sender) -> plugin.prepWorld(sender))));
        root.then(literal("time")
                .then(Commands.argument("ticks", LongArgumentType.longArg(0L, 2400000L))
                        .executes(
                                run((ctx, sender) -> plugin.setTime(LongArgumentType.getLong(ctx, "ticks"), sender)))));
        root.then(literal("ground")
                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                        .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                .executes(run((ctx, sender) -> plugin.ground(
                                        DoubleArgumentType.getDouble(ctx, "x"),
                                        DoubleArgumentType.getDouble(ctx, "z"),
                                        sender))))));
        root.then(standCommand());
    }

    /** The tp command takes world, x, y, z, yaw, pitch and flying in that order. */
    private LiteralArgumentBuilder<CommandSourceStack> tpCommand() {
        return literal("tp")
                .then(Commands.argument("world", StringArgumentType.word())
                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("yaw", FloatArgumentType.floatArg())
                                                        .then(Commands.argument("pitch", FloatArgumentType.floatArg())
                                                                .then(Commands.argument(
                                                                                "flying", BoolArgumentType.bool())
                                                                        .executes(run(this::teleport)))))))));
    }

    /** The stand command takes world, feature x and z, target x and z, and the distance, in that order. */
    private LiteralArgumentBuilder<CommandSourceStack> standCommand() {
        return literal("stand")
                .then(Commands.argument("world", StringArgumentType.word())
                        .then(Commands.argument("fx", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("fz", DoubleArgumentType.doubleArg())
                                        .then(Commands.argument("tx", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("tz", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument(
                                                                        "distance",
                                                                        DoubleArgumentType.doubleArg(
                                                                                4.0, WbShapes.MAX_STAND_DISTANCE))
                                                                .executes(run(this::stand))))))));
    }

    private void teleport(final CommandContext<CommandSourceStack> ctx, final CommandSender sender) {
        plugin.teleportAll(
                StringArgumentType.getString(ctx, "world"),
                DoubleArgumentType.getDouble(ctx, "x"),
                DoubleArgumentType.getDouble(ctx, "y"),
                DoubleArgumentType.getDouble(ctx, "z"),
                FloatArgumentType.getFloat(ctx, "yaw"),
                FloatArgumentType.getFloat(ctx, "pitch"),
                BoolArgumentType.getBool(ctx, "flying"),
                sender);
    }

    private void stand(final CommandContext<CommandSourceStack> ctx, final CommandSender sender) {
        plugin.stand(
                StringArgumentType.getString(ctx, "world"),
                DoubleArgumentType.getDouble(ctx, "fx"),
                DoubleArgumentType.getDouble(ctx, "fz"),
                DoubleArgumentType.getDouble(ctx, "tx"),
                DoubleArgumentType.getDouble(ctx, "tz"),
                DoubleArgumentType.getDouble(ctx, "distance"),
                sender);
    }

    /** Splits a comma separated list into trimmed, non-empty region names. */
    private static Set<String> regionNames(final String csv) {
        final Set<String> names = new LinkedHashSet<>();
        for (final String part : csv.split(",")) {
            final String name = part.trim();
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names;
    }
}
