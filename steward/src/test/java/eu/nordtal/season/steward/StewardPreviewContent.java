package eu.nordtal.season.steward;

import eu.nordtal.season.common.id.Actor;
import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.database.DatabaseRole;
import eu.nordtal.season.database.TestDatabase;
import eu.nordtal.season.database.command.CommandTree;
import eu.nordtal.season.database.command.CommandTreeStore;
import eu.nordtal.season.database.document.DocumentStore;
import eu.nordtal.season.database.game.GameCatalogue;
import eu.nordtal.season.database.game.GameDataStore;
import eu.nordtal.season.database.guild.GuildChannel;
import eu.nordtal.season.database.guild.GuildChannels;
import eu.nordtal.season.database.message.AdminBlockStore;
import eu.nordtal.season.database.message.MessageOverrideStore;
import eu.nordtal.season.database.npc.Dialogue;
import eu.nordtal.season.database.npc.Dialogue.Answer;
import eu.nordtal.season.database.npc.Dialogue.Step;
import eu.nordtal.season.database.npc.Dialogue.Words;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.npc.Npc.Place;
import eu.nordtal.season.database.npc.Npc.Plate;
import eu.nordtal.season.database.npc.Npc.PlateColour;
import eu.nordtal.season.database.npc.Npc.PlateIcon;
import eu.nordtal.season.database.npc.Npc.Pose;
import eu.nordtal.season.database.npc.NpcMenu;
import eu.nordtal.season.database.npc.NpcMenuStore;
import eu.nordtal.season.database.npc.NpcSkin.SkinModel;
import eu.nordtal.season.database.npc.NpcStore;
import eu.nordtal.season.internalapi.agent.Topology;
import eu.nordtal.season.messages.AdminBlock;
import eu.nordtal.season.messages.document.Document;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;

/** Seeds NPCs, menus, translations, building blocks, game catalogues, command trees and Discord channels. */
final class StewardPreviewContent {

    private static final UUID GUIDE_NPC = UUID.fromString("11111111-1111-4111-8111-111111111101");
    private static final UUID WHEEL_NPC = UUID.fromString("11111111-1111-4111-8111-111111111102");
    private static final UUID STATION_NPC = UUID.fromString("11111111-1111-4111-8111-111111111103");

    private StewardPreviewContent() {}

    /** Seeds content, game data and Discord channel fixtures idempotently. */
    static void seed(final TestDatabase postgres, final String adminId) {
        final Actor admin = Actor.person(DiscordId.of(adminId));
        final DataSource steward = postgres.dataSourceAs(DatabaseRole.STEWARD);
        final DataSource smp = postgres.dataSourceAs(DatabaseRole.SMP);
        final DataSource bot = postgres.dataSourceAs(DatabaseRole.DISCORD_BOT);

        seedNpcMenus(smp);
        seedNpcs(steward, admin);
        seedTranslations(steward, admin);
        seedGameCatalogue(smp);
        seedCommandTrees(postgres);
        seedGuildChannels(bot);
    }

    private static void seedNpcMenus(final DataSource smp) {
        NpcMenuStore.using(smp)
                .publish(
                        Topology.SMP,
                        List.of(
                                new NpcMenu("wheel", new Words("Opens the daily prize wheel", "wheel-menu-de")),
                                new NpcMenu("milestones", new Words("Opens the milestone track", "milestones-menu-de")),
                                new NpcMenu("stations", new Words("Opens the rail station directory", "stations-de"))));
    }

    private static void seedNpcs(final DataSource steward, final Actor admin) {
        final NpcStore npcs = NpcStore.using(steward);
        if (npcs.npc(GUIDE_NPC).isPresent()) {
            return;
        }
        final Npc guide = guideNpc();
        npcs.save(guide, admin);
        // Second save gives the NPC version history in the editor.
        npcs.save(guide.withLook(new Plate(PlateColour.BLUE, PlateIcon.STAR), null), admin);
        npcs.save(wheelNpc(), admin);
        npcs.save(stationNpc(), admin);
    }

    private static Npc guideNpc() {
        final Dialogue dialogue = new Dialogue(
                "intro",
                List.of(
                        new Step(
                                "intro",
                                40,
                                80,
                                List.of(
                                        new Words("Welcome to Nordtal Spawn!", "spawn-welcome-de"),
                                        new Words("Pick a topic to get started.", "spawn-topic-de")),
                                List.of(
                                        new Answer(new Words("Show milestones", "milestones-choice-de"), "track"),
                                        new Answer(new Words("Tell me about spawn", "spawn-choice-de"), "about"),
                                        new Answer(new Words("Goodbye", "goodbye-choice-de"), null)),
                                null,
                                null),
                        new Step(
                                "track",
                                320,
                                40,
                                List.of(new Words("Opening the milestone track.", "track-open-de")),
                                List.of(),
                                null,
                                "milestones"),
                        new Step(
                                "about",
                                320,
                                180,
                                List.of(new Words("Spawn is protected and connects all rail lines.", "about-de")),
                                List.of(),
                                "intro",
                                null)));
        return new Npc(
                GUIDE_NPC,
                new Words("Spawn Guide", "spawn-guide-de"),
                new Place("world", 0.5, 65.0, -12.5, 180.0f),
                Pose.STAND,
                1.0f,
                Map.of(),
                dialogue,
                null,
                SkinModel.CLASSIC,
                new Plate(PlateColour.TEAL, PlateIcon.PIN),
                null);
    }

    private static Npc wheelNpc() {
        final Dialogue dialogue = new Dialogue(
                "greet",
                List.of(
                        new Step(
                                "greet",
                                40,
                                80,
                                List.of(new Words("Ready to spin the daily prize wheel?", "wheel-greet-de")),
                                List.of(
                                        new Answer(new Words("Spin now", "wheel-spin-de"), "open"),
                                        new Answer(new Words("Later", "wheel-later-de"), null)),
                                null,
                                null),
                        new Step(
                                "open",
                                300,
                                80,
                                List.of(new Words("Good luck on your spin!", "wheel-luck-de")),
                                List.of(),
                                null,
                                "wheel")));
        return new Npc(
                WHEEL_NPC,
                new Words("Wheel Keeper", "wheel-keeper-de"),
                new Place("world", 14.5, 65.0, 4.5, -90.0f),
                Pose.STAND,
                1.15f,
                Map.of(),
                dialogue,
                null,
                SkinModel.SLIM,
                new Plate(PlateColour.AMBER, PlateIcon.WHEEL),
                null);
    }

    private static Npc stationNpc() {
        final Dialogue dialogue = new Dialogue(
                "hello",
                List.of(
                        new Step(
                                "hello",
                                40,
                                80,
                                List.of(new Words("All rail lines depart from here.", "station-hello-de")),
                                List.of(
                                        new Answer(new Words("Open stations", "station-open-de"), "board"),
                                        new Answer(new Words("Just looking", "station-look-de"), null)),
                                null,
                                null),
                        new Step(
                                "board",
                                300,
                                80,
                                List.of(new Words("Choose your destination.", "station-dest-de")),
                                List.of(),
                                null,
                                "stations")));
        return new Npc(
                STATION_NPC,
                new Words("Station Master", "station-master-de"),
                new Place("world", -18.5, 64.0, 22.5, 45.0f),
                Pose.SIT,
                0.9f,
                Map.of(),
                dialogue,
                null,
                SkinModel.CLASSIC,
                new Plate(PlateColour.GREEN, PlateIcon.RAIL),
                null);
    }

    private static void seedTranslations(final DataSource steward, final Actor admin) {
        final AdminBlockStore blocks = AdminBlockStore.using(steward);
        if (blocks.blocks().isEmpty()) {
            blocks.save(
                    new AdminBlock(
                            "snippets.support-hint",
                            "Support hint",
                            List.of(),
                            Map.of("en", "Ask in #help if anything looks wrong.", "de", "support-hint-de")),
                    admin);
            blocks.save(
                    new AdminBlock(
                            "snippets.server-address",
                            "Server address",
                            List.of(new AdminBlock.Parameter("host", "text", "play.nordtal.eu")),
                            Map.of("en", "Connect at {host}.", "de", "connect-de {host}.")),
                    admin);
        }
        final MessageOverrideStore overrides = MessageOverrideStore.using(steward);
        if (overrides.overrides(List.of("smp")).isEmpty()) {
            overrides.change(
                    "smp", "motd", "en", List.of("Nordtal Season 2 Preview"), List.of("Nordtal Season 2"), admin);
        }
        final DocumentStore docs = DocumentStore.using(steward);
        if (docs.documents(List.of("discord")).isEmpty()) {
            final Document edited = Document.decode("""
                    {"parts":[
                      {"type":"CONTAINER","accent":"#345ab4","parts":[
                        {"type":"TEXT","lines":[{"text":{"en":"Welcome {player} to Nordtal!","de":"welcome-de {player}"},"style":"TITLE"}]}]},
                      {"type":"ROW","items":[{"slot":"join","label":{"en":"Join now","de":"join-de"}}]}]}
                    """);
            docs.change(new DocumentStore.StoredDocument("discord", "welcome", edited, "0".repeat(64)), admin);
        }
    }

    private static void seedGameCatalogue(final DataSource smp) {
        final Map<String, List<GameCatalogue.Entry>> registries = new LinkedHashMap<>();
        addCoreRegistries(registries);
        addExtraRegistries(registries);

        final Map<String, List<GameCatalogue.Tag>> tags = Map.of(
                "damage_type",
                List.of(new GameCatalogue.Tag("minecraft:is_fire", List.of("minecraft:in_fire", "minecraft:lava"))),
                "item",
                List.of(new GameCatalogue.Tag("minecraft:logs", List.of("minecraft:oak_log"))));

        GameDataStore.using(smp)
                .publish(
                        Topology.SMP,
                        new GameCatalogue(
                                "26.3",
                                List.of("vanilla", "nordtal"),
                                registries,
                                tags,
                                List.of("world", "world_nether", "world_the_end")));
    }

    private static void addCoreRegistries(final Map<String, List<GameCatalogue.Entry>> registries) {
        registries.put(
                "damage_type",
                List.of(
                        GameCatalogue.Entry.named("minecraft:fall", null, "Fall"),
                        GameCatalogue.Entry.named("minecraft:lava", null, "Lava"),
                        GameCatalogue.Entry.named("minecraft:drown", null, "Drowning"),
                        GameCatalogue.Entry.named("minecraft:in_fire", null, "In fire"),
                        GameCatalogue.Entry.named("minecraft:mob_attack", null, "Mob attack"),
                        GameCatalogue.Entry.named("minecraft:player_attack", null, "Player attack"),
                        GameCatalogue.Entry.named("minecraft:arrow", null, "Arrow"),
                        GameCatalogue.Entry.named("minecraft:explosion", null, "Explosion"),
                        GameCatalogue.Entry.named("minecraft:cramming", null, "Cramming"),
                        GameCatalogue.Entry.named("minecraft:out_of_world", null, "Void")));
        registries.put(
                "item",
                List.of(
                        GameCatalogue.Entry.named(
                                "minecraft:netherite_pickaxe", "item.minecraft.netherite_pickaxe", "Netherite Pickaxe"),
                        GameCatalogue.Entry.named(
                                "minecraft:netherite_sword", "item.minecraft.netherite_sword", "Netherite Sword"),
                        GameCatalogue.Entry.named(
                                "minecraft:diamond_chestplate",
                                "item.minecraft.diamond_chestplate",
                                "Diamond Chestplate"),
                        GameCatalogue.Entry.named("minecraft:elytra", "item.minecraft.elytra", "Elytra"),
                        GameCatalogue.Entry.named(
                                "minecraft:firework_rocket", "item.minecraft.firework_rocket", "Firework Rocket"),
                        GameCatalogue.Entry.named(
                                "minecraft:golden_carrot", "item.minecraft.golden_carrot", "Golden Carrot"),
                        GameCatalogue.Entry.named(
                                "minecraft:shulker_box", "block.minecraft.shulker_box", "Shulker Box"),
                        GameCatalogue.Entry.named("minecraft:diamond", "item.minecraft.diamond", "Diamond"),
                        GameCatalogue.Entry.named("minecraft:oak_log", "block.minecraft.oak_log", "Oak Log"),
                        GameCatalogue.Entry.named(
                                "minecraft:ender_pearl", "item.minecraft.ender_pearl", "Ender Pearl")));
        registries.put(
                "block",
                List.of(
                        GameCatalogue.Entry.named("minecraft:stone", "block.minecraft.stone", "Stone"),
                        GameCatalogue.Entry.named("minecraft:oak_log", "block.minecraft.oak_log", "Oak Log"),
                        GameCatalogue.Entry.named("minecraft:chest", "block.minecraft.chest", "Chest"),
                        GameCatalogue.Entry.named("minecraft:rail", "block.minecraft.rail", "Rail"),
                        GameCatalogue.Entry.named(
                                "minecraft:powered_rail", "block.minecraft.powered_rail", "Powered Rail")));
    }

    private static void addExtraRegistries(final Map<String, List<GameCatalogue.Entry>> registries) {
        registries.put(
                "entity_type",
                List.of(
                        GameCatalogue.Entry.named("minecraft:zombie", "entity.minecraft.zombie", "Zombie"),
                        GameCatalogue.Entry.named("minecraft:skeleton", "entity.minecraft.skeleton", "Skeleton"),
                        GameCatalogue.Entry.named("minecraft:creeper", "entity.minecraft.creeper", "Creeper"),
                        GameCatalogue.Entry.named("minecraft:villager", "entity.minecraft.villager", "Villager")));
        registries.put(
                "enchantment",
                List.of(
                        GameCatalogue.Entry.named(
                                "minecraft:efficiency", "enchantment.minecraft.efficiency", "Efficiency"),
                        GameCatalogue.Entry.named(
                                "minecraft:unbreaking", "enchantment.minecraft.unbreaking", "Unbreaking"),
                        GameCatalogue.Entry.named("minecraft:mending", "enchantment.minecraft.mending", "Mending"),
                        GameCatalogue.Entry.named("minecraft:fortune", "enchantment.minecraft.fortune", "Fortune"),
                        GameCatalogue.Entry.named(
                                "minecraft:sharpness", "enchantment.minecraft.sharpness", "Sharpness"),
                        GameCatalogue.Entry.named(
                                "minecraft:protection", "enchantment.minecraft.protection", "Protection")));
        registries.put(
                "advancement",
                List.of(new GameCatalogue.Entry(
                        "minecraft:story/mine_diamond",
                        null,
                        "Diamonds!",
                        "minecraft:story/iron_tools",
                        "Acquire diamonds",
                        "task",
                        "minecraft:diamond",
                        false,
                        null)));
        registries.put(
                "sound_event",
                List.of(
                        GameCatalogue.Entry.named("minecraft:entity.experience_orb.pickup", null, null),
                        GameCatalogue.Entry.named("minecraft:ui.button.click", null, null)));
        registries.put(
                "biome",
                List.of(
                        GameCatalogue.Entry.named("minecraft:plains", "biome.minecraft.plains", "Plains"),
                        GameCatalogue.Entry.named("minecraft:taiga", "biome.minecraft.taiga", "Taiga")));
        registries.put("statistic", List.of());
        registries.put("mob_effect", List.of());
    }

    private static void seedCommandTrees(final TestDatabase postgres) {
        final CommandTree smpTree = new CommandTree(List.of(
                new CommandTree.Node("", null, null, List.of(1, 2, 3), null),
                new CommandTree.Node("list", null, true, null, null),
                new CommandTree.Node("save-all", null, true, null, null),
                new CommandTree.Node("whitelist", null, null, List.of(4, 5), null),
                new CommandTree.Node("list", null, true, null, null),
                new CommandTree.Node("reload", null, true, null, null)));
        CommandTreeStore.using(postgres.dataSourceAs(DatabaseRole.SMP)).publish(Topology.SMP, smpTree);
        CommandTreeStore.using(postgres.dataSourceAs(DatabaseRole.PROXY))
                .publish(
                        Topology.PROXY,
                        new CommandTree(List.of(
                                new CommandTree.Node("", null, null, List.of(1, 2), null),
                                new CommandTree.Node("glist", null, true, null, null),
                                new CommandTree.Node("velocity", null, null, List.of(3), null),
                                new CommandTree.Node("info", null, true, null, null))));
    }

    private static void seedGuildChannels(final DataSource bot) {
        GuildChannels.using(bot)
                .publish(
                        StandInDiscord.GUILD,
                        List.of(
                                new GuildChannel("100000000000000009", "Announcements", 4),
                                new GuildChannel("100000000000000010", "announcements-en", 0),
                                new GuildChannel("100000000000000011", "announcements-de", 0),
                                new GuildChannel("100000000000000012", "general", 0),
                                new GuildChannel("100000000000000013", "help", 0),
                                new GuildChannel("100000000000000014", "ops-alerts", 0),
                                new GuildChannel("100000000000000015", "start-here", 0),
                                new GuildChannel("100000000000000016", "Voice Lounge", 2)));
    }
}
