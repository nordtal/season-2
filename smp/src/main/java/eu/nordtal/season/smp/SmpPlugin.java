package eu.nordtal.season.smp;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import eu.nordtal.season.common.Sha256;
import eu.nordtal.season.common.time.ProcessScheduler;
import eu.nordtal.season.database.Jdbis;
import eu.nordtal.season.database.game.TrackLock;
import eu.nordtal.season.database.game.TrackStateStore;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.inbox.SettingsChange;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.database.npc.NpcStore;
import eu.nordtal.season.database.setting.SettingStore;
import eu.nordtal.season.displaytags.DisplayTags;
import eu.nordtal.season.displaytags.config.spec.NameTagConfigurationSpec;
import eu.nordtal.season.messagerendering.Names;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.papercommon.command.Answer;
import eu.nordtal.season.papercommon.command.PaperUser;
import eu.nordtal.season.papercommon.command.Replies;
import eu.nordtal.season.papercommon.npc.NpcDialogues;
import eu.nordtal.season.papercommon.plugin.NordtalPlugin;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import eu.nordtal.season.papercommon.world.Distances;
import eu.nordtal.season.settings.Group;
import eu.nordtal.season.settings.Setting;
import eu.nordtal.season.settings.SettingRefused;
import eu.nordtal.season.settings.network.NetworkSettings;
import eu.nordtal.season.settings.network.NpcDialogueSpec;
import eu.nordtal.season.settings.network.SoundsSpec;
import eu.nordtal.season.smp.area.AreaChannel;
import eu.nordtal.season.smp.area.AreaEditor;
import eu.nordtal.season.smp.area.AreaOverlay;
import eu.nordtal.season.smp.aura.AuraDao;
import eu.nordtal.season.smp.board.Boards;
import eu.nordtal.season.smp.command.SmpAdmin;
import eu.nordtal.season.smp.config.AdvancementAwardsSpec;
import eu.nordtal.season.smp.config.BoardsSpec;
import eu.nordtal.season.smp.config.BorderSpec;
import eu.nordtal.season.smp.config.CustomBorderSpec;
import eu.nordtal.season.smp.config.DeathsSpec;
import eu.nordtal.season.smp.config.DuelsSpec;
import eu.nordtal.season.smp.config.MilestonesSpec;
import eu.nordtal.season.smp.config.RailsSpec;
import eu.nordtal.season.smp.config.SmpSettings;
import eu.nordtal.season.smp.config.SpawnExceptionsSpec;
import eu.nordtal.season.smp.config.SpawnSpec;
import eu.nordtal.season.smp.config.TunnelMinerSpec;
import eu.nordtal.season.smp.config.WheelSpec;
import eu.nordtal.season.smp.config.WorldsSpec;
import eu.nordtal.season.smp.duel.Duels;
import eu.nordtal.season.smp.eye.MapPortals;
import eu.nordtal.season.smp.feedback.SmpSounds;
import eu.nordtal.season.smp.grave.Graves;
import eu.nordtal.season.smp.item.CustomItems;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.ObjectiveRow;
import eu.nordtal.season.smp.milestone.TrackDao;
import eu.nordtal.season.smp.milestone.TrackNames;
import eu.nordtal.season.smp.milestone.TrackSnapshot;
import eu.nordtal.season.smp.pack.PackSwap;
import eu.nordtal.season.smp.player.PlayerSurfacesListener;
import eu.nordtal.season.smp.prestige.PrestigeColours;
import eu.nordtal.season.smp.progress.GateHolders;
import eu.nordtal.season.smp.progress.ObjectiveEngine;
import eu.nordtal.season.smp.progress.StatisticPoller;
import eu.nordtal.season.smp.protect.SpawnExceptionCapture;
import eu.nordtal.season.smp.protect.SpawnExceptions;
import eu.nordtal.season.smp.region.ConfigAreas;
import eu.nordtal.season.smp.region.PolygonAreas;
import eu.nordtal.season.smp.stage.BukkitCinematics;
import eu.nordtal.season.smp.state.SeasonState;
import eu.nordtal.season.smp.takein.ItemTakeIn;
import eu.nordtal.season.smp.takein.PositionTake;
import eu.nordtal.season.smp.tunnel.TunnelMiner;
import eu.nordtal.season.smp.wall.BorderWall;
import eu.nordtal.season.smp.wheel.ExplorerMaps;
import eu.nordtal.season.smp.wheel.ItemHandout;
import eu.nordtal.season.smp.wheel.SpinDao;
import eu.nordtal.season.smp.wheel.Wheel;
import eu.nordtal.season.smp.world.Datapacks;
import eu.nordtal.season.smp.world.WorldRole;
import eu.nordtal.season.smp.world.Worlds;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

/** A refusal at start stops the server. */
public final class SmpPlugin extends NordtalPlugin {

    /** Applies at the next start: a running server keeps the worlds and datapacks it loaded. */
    private Setting<WorldsSpec> worldsSettings;

    Setting<BorderSpec> borderSettings;
    Setting<WheelSpec> wheelSettings;
    Setting<AdvancementAwardsSpec> awardSettings;
    Setting<DuelsSpec> duelSettings;
    Setting<BoardsSpec> boardSettings;
    Setting<NpcDialogueSpec> npcDialogueSettings;
    Setting<SpawnSpec> spawnSettings;
    Setting<SpawnExceptionsSpec> spawnExceptionsSettings;
    Setting<DeathsSpec> deathSettings;
    Setting<RailsSpec> railSettings;
    Setting<CustomBorderSpec> customBorderSettings;
    Setting<TunnelMinerSpec> tunnelMinerSettings;

    /** The protected areas of the spawn, rebuilt when the spawn group changes. */
    volatile PolygonAreas protectedAreas;

    /** A group of its own, so a reload can read it again. */
    private Setting<SoundsSpec> soundSettings;

    /** Reloaded in place by {@code reloadOwn}. */
    SmpSounds sounds;

    /** A group of its own that applies while the server runs. A change redraws every name tag. */
    private Setting<NameTagConfigurationSpec> nameTagSettings;

    DisplayTags nameTags;

    volatile PrestigeColours prestigeColours;

    TrackDao trackRows;
    AuraDao aura;

    private SmpAdmin admin;
    private TrackCoordinator trackCoordinator;
    private Group<MilestonesSpec> milestonesGroup;
    private Group<CustomBorderSpec> customBorderGroup;
    /** The problems of the last track reload, or empty when the reload took the track. */
    private volatile List<String> trackProblems = List.of();

    /** A reload replaces the track atomically through {@link #trackCoordinator}. */
    volatile MilestoneTrack track;

    TrackSnapshot appliedSnapshot() {
        final TrackCoordinator.Applied active = trackCoordinator.applied();
        return new TrackSnapshot(active.track(), active.resetGeneration(), active.trackRevision());
    }

    CustomBorderSpec appliedBorder() {
        return trackCoordinator.applied().border();
    }

    Worlds worlds;
    final SeasonState season = new SeasonState();

    @Nullable
    Boards boards;

    ObjectiveEngine engine;

    @Nullable
    StatisticPoller poller;

    GateHolders gates;
    Graves graves;
    SmpStart.@Nullable Rails rails;

    @Nullable
    MapPortals portals;

    @Nullable
    BorderWall borderWall;

    @Nullable
    TunnelMiner tunnelMiner;

    @Nullable
    CustomItems customItems;

    @Nullable
    AreaChannel areaChannel;

    @Nullable
    AreaOverlay areaOverlay;

    @Nullable
    AreaEditor areaEditor;

    @Nullable
    SpawnExceptions spawnExceptions;

    @Nullable
    SpawnExceptionCapture spawnExceptionCapture;

    @Nullable
    Duels duels;

    @Nullable
    ItemHandout handout;

    @Nullable
    Wheel wheel;

    final ProcessScheduler itemWork = new ProcessScheduler(
            "smp-items",
            failure ->
                    getLogger().log(java.util.logging.Level.WARNING, "item task failed: plugin=" + getName(), failure));

    @Nullable
    NpcDialogues npcDialogues;

    @Nullable
    BukkitCinematics cinematics;

    @Nullable
    PackSwap packSwap;

    private PlayerSurfacesListener presence;

    WorldsSpec worldsSpec() {
        return worldsSettings.get();
    }

    @Override
    protected String settingsPrefix() {
        return "NORDTAL_SMP";
    }

    @Override
    protected String commandRoot() {
        return "smp";
    }

    @Override
    protected boolean playersUseCommandRoot() {
        return true;
    }

    @Override
    protected void commands(final LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(Commands.literal("items")
                        .requires(source -> source.getSender() instanceof final Player player
                                && identities().of(player).admin())
                        .executes(context -> SmpStart.openAdminItems(
                                this, context.getSource().getSender())))
                .then(console("access")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(this::showAccess)))
                .then(console("objective")
                        .then(Commands.literal("complete")
                                .then(Commands.argument("key", StringArgumentType.word())
                                        // Suggests the objectives of the active milestone. Any other key is refused.
                                        .suggests((context, builder) -> suggest(
                                                builder,
                                                season.active().objectives().stream()
                                                        .map(ObjectiveRow::key)
                                                        .toList()))
                                        .executes(this::confirmFirst)
                                        .then(Commands.literal("confirm")
                                                .executes(context -> run(
                                                        context,
                                                        () -> admin.completeObjective(
                                                                StringArgumentType.getString(context, "key"))))))))
                .then(console("nametags").then(Commands.literal("redraw").executes(this::redrawNameTags)))
                .then(console("milestone")
                        .then(Commands.literal("unlock")
                                .then(Commands.argument("key", StringArgumentType.word())
                                        .suggests((context, builder) -> suggest(builder, track.keys()))
                                        .executes(this::confirmFirst)
                                        .then(Commands.literal("confirm")
                                                .executes(context -> run(
                                                        context,
                                                        () -> admin.unlockMilestone(
                                                                StringArgumentType.getString(context, "key"))))))));
    }

    @Override
    protected List<String> bundles() {
        return List.of("messages/smp");
    }

    @Override
    protected Distances distanceDefaults() {
        return new Distances(32, 10);
    }

    @Override
    protected void prepare() {
        worldsSettings = setting(Group.of("worlds", WorldsSpec.class).checkedBy(SmpSettings::checkWorlds));
        borderSettings = setting(Group.of("border", BorderSpec.class).whileRunning());
        wheelSettings = setting(Group.of("wheel", WheelSpec.class)
                .checkedBy(spec -> SmpSettings.checkWheel(spec, ExplorerMaps::knowsTag))
                .whileRunning());
        awardSettings = setting(
                Group.of("advancement-awards", AdvancementAwardsSpec.class).whileRunning());
        final String nordtal = worldsSettings.get().worldNordtal();
        duelSettings = setting(SmpSettings.duelsGroup(nordtal));
        boardSettings = setting(Group.of("boards", BoardsSpec.class).whileRunning());
        npcDialogueSettings = setting(NetworkSettings.NPC_DIALOGUE);
        spawnSettings = setting(SmpSettings.spawnGroup(nordtal));
        spawnExceptionsSettings = setting(SmpSettings.spawnExceptionsGroup());
        deathSettings = setting(Group.of("deaths-and-graves", DeathsSpec.class).whileRunning());
        railSettings = setting(Group.of("rails", RailsSpec.class).whileRunning());
        customBorderGroup = SmpSettings.customBorderGroup(nordtal);
        customBorderSettings = setting(customBorderGroup);
        tunnelMinerSettings = setting(SmpSettings.tunnelMinerGroup());
        milestonesGroup = Group.of("milestones", MilestonesSpec.class)
                .checkedBy(spec -> SmpSettings.checkMilestones(spec, ExplorerMaps::knowsTag, reward -> {
                    final var stack = TakenItems.one(reward.item(), reward.data());
                    return stack != null && !stack.isEmpty();
                }))
                .whileRunning();
        setting(milestonesGroup);
        soundSettings = setting(eu.nordtal.season.settings.network.NetworkSettings.SOUNDS);
        nameTagSettings = setting(Group.of("nametags", NameTagConfigurationSpec.class)
                .checkedBy(DisplayTags::check)
                .whileRunning());
        trackCoordinator = new TrackCoordinator(
                Jdbis.over(pool()),
                SettingStore.using(pool()),
                databaseSettings(),
                milestonesGroup,
                customBorderGroup,
                TrackNames.Server.running(),
                getLogger(),
                nordtal,
                this::registryIdentity);
        worlds = bootstrapWorlds(worldsSettings.get(), spawnSettings.get());
        loadMilestoneTrack();
        loadFeedbackPalettes();
    }

    @Override
    protected boolean refusesWithoutIdentity() {
        // A player that the plugin cannot identify would lose progress, so the login is refused.
        return true;
    }

    @Override
    protected PaperUser.Chime chime() {
        return sounds::play;
    }

    @Override
    protected void enable() {
        getServer().getPluginManager().registerEvents(new PlayerTextListener(), this);
        protectedAreas = ConfigAreas.ofSpawn(spawnSettings.get().protectedAreas());
        trackRows = jdbi().onDemand(TrackDao.class);
        aura = jdbi().onDemand(AuraDao.class);

        nameTags = DisplayTags.start(this, nameTagSettings.get());
        final SmpStart.Surfaces wired = SmpStart.wireEffectsAndSurfaces(this);
        // A name with an identity gets the chat prefix: flag, prestige colour and crest.
        composeNames((name, reader) -> identities()
                .held(name.player())
                .map(identity -> wired.composition().chatPrefix(name.name(), identity))
                .orElseGet(() -> Names.BARE.draw(name, reader)));
        boards = wired.boards();
        final SmpStart.Presence inputs = SmpStart.wirePresenceInputs(this, wired);
        cinematics = inputs.cinematics();
        presence = SmpStart.registerSurfaceListener(this, wired, inputs);

        final SmpStart.Activities activities = SmpStart.wireActivities(this, wired.effects());
        graves = activities.graves();
        graves.examples(this::example);
        duels = activities.duels();
        handout = activities.handout();
        wheel = activities.wheel();

        final SmpStart.Progress progress = SmpStart.wireProgressEngine(this, wired.effects(), handout);
        engine = progress.engine();
        poller = progress.poller();
        gates = progress.gates();
        // The start sweeps with the engine, so it is scheduled once the engine exists.
        PaperScheduler.of(this).execute(this::loadSeasonStateAndSweep);
        SmpStart.registerActivityListeners(this, activities);
        npcDialogues = SmpStart.wireNpc(this);
        SmpStart.wireCapturesAndProtect(this, wired);
        applyCustomLimit();
        admin = admin();
        hub().on(Channel.SMP, "the track reset", this::startTrackOverIfDue);
        hub().on(Channel.SMP, "the boards and HUD", this::refreshSurfaceData);
        getLogger()
                .info("track loaded: milestones=" + track.size() + " protected_areas="
                        + protectedAreas.all().size());
    }

    /** Carries out what Steward asks of smp, each request by its kind. */
    void answerRequests(
            final ItemTakeIn takeIn,
            final PositionTake positions,
            final PackSwap packSwap,
            final AreaEditor editor,
            final SpawnExceptionCapture exceptionCapture) {
        answer(SmpRequest.TABLE, request -> switch (request.payload()) {
            case SmpRequest.CompleteObjective complete ->
                admin.completeObjective(complete.milestoneKey(), complete.key(), complete.resetGeneration());
            case SmpRequest.UnlockMilestone unlock -> admin.unlockMilestone(unlock.key(), unlock.resetGeneration());
            case SmpRequest.SetAura set -> admin.setAura(set.person(), set.aura(), request.actor());
            case SmpRequest.SetSpins set -> admin.setSpins(set.person(), set.spins());
            case SmpRequest.PreviewMessage preview -> preview(preview.player(), preview.preview());
            case SmpRequest.PreviewDocument preview -> preview(preview.player(), preview.preview());
            case SmpRequest.PreviewNpc preview -> previewNpc(preview);
            case SmpRequest.CheckSettings check -> checkSettings(check.change(), check.paired());
            case SmpRequest.StoreModeState store ->
                storeModeState(store.player(), store.mode(), SmpRequest.StoreModeState.Answer::new);
            case SmpRequest.OpenInventory open -> openEditor(open.admin(), open.player(), open.container());
            case SmpRequest.TakeInItem take -> takeIn.open(request.id(), take.player(), take.purpose());
            case SmpRequest.TakePosition take -> positions.take(request.id(), take.player(), take.block());
            case SmpRequest.SendPack send -> packSwap.send(request.id(), send);
            case SmpRequest.EditAreas edit -> editor.open(edit);
            case SmpRequest.AreaDraft step -> editor.step(request.id(), step);
            case SmpRequest.EditSpawnExceptions edit -> exceptionCapture.open(edit);
            case SmpRequest.SpawnExceptionDraft step -> exceptionCapture.step(request.id(), step);
            case SmpRequest.RemoveStack ignored -> Answer.refused(ServerRefusal.LIVE_REMOVAL_UNAVAILABLE.with());
        });
    }

    private Answer previewNpc(final SmpRequest.PreviewNpc preview) {
        final NpcDialogues dialogues = npcDialogues;
        if (dialogues == null || getServer().getPlayer(preview.player().value()) == null) {
            return Answer.refused(ServerRefusal.NOT_HERE.with());
        }
        // A skin the active pack does not hold yet would draw as a missing texture.
        final Npc draft = NpcStore.shown(preview.npc(), NpcStore.using(pool()).packed());
        PaperScheduler.of(this).onMain(() -> {
            final Player current = getServer().getPlayer(preview.player().value());
            if (current != null && !dialogues.preview(current, draft, Locale.forLanguageTag(preview.language()))) {
                getLogger()
                        .warning(
                                "npc preview not playable: npc=" + preview.npc().id());
            }
        });
        return Answer.done(Sent.of(Replies.PREVIEW_SHOWN));
    }

    @Override
    protected void languageKnown(final Player player) {
        presence.languageKnown(player);
    }

    @Override
    protected void documentsChanged() {
        PaperScheduler.of(this).onMain(() -> {
            if (boards != null) {
                boards.stop();
            }
        });
    }

    private void loadMilestoneTrack() {
        try {
            track = trackCoordinator.activateAtStart().track();
        } catch (final RuntimeException refused) {
            throw fatal("smp not starting, milestones refused: cause=" + refused.getMessage());
        }
    }

    @Override
    protected @Nullable Answer checkPairedSettings(final SettingsChange change, final List<SettingsChange> paired) {
        final String group = change.group();
        final boolean involvesTrackPair = TrackStateStore.GROUP_MILESTONES.equals(group)
                || TrackStateStore.GROUP_CUSTOM_BORDER.equals(group)
                || paired.stream()
                        .anyMatch(item -> TrackStateStore.GROUP_MILESTONES.equals(item.group())
                                || TrackStateStore.GROUP_CUSTOM_BORDER.equals(item.group()));
        if (!involvesTrackPair) {
            return null;
        }
        final SettingRefused refusal = trackCoordinator.trialPair(change, paired);
        if (refusal != null) {
            return refusedSettings(refusal);
        }
        return new Answer.Done(
                Sent.of(Replies.SETTINGS_TAKEN), new SmpRequest.CheckSettings.Answer(registryIdentity()));
    }

    private String registryIdentity() {
        final List<String> worlds = loadedWorldNames().stream().sorted().toList();
        return Sha256.hex(Bukkit.getMinecraftVersion() + "\n" + String.join(",", worlds));
    }

    private void loadFeedbackPalettes() {
        // An invalid sound key silences its category and does not refuse the start.
        sounds = SmpSounds.of(soundSettings.get(), getLogger()::warning);
        prestigeColours = prestigeColours();
    }

    private PrestigeColours prestigeColours() {
        return PrestigeColours.parse(
                NetworkSettings.prestigeColours(prestigeSettings()),
                prestigeSettings().admin(),
                getLogger()::warning);
    }

    private Worlds bootstrapWorlds(final WorldsSpec config, final SpawnSpec spawn) {
        final Datapacks.Result packs = Datapacks.check(config.requiredDatapacks());
        if (!packs.ok()) {
            throw fatal("smp not starting, datapacks missing: cause=" + packs.describe());
        }

        final Worlds candidate = new Worlds(config, borderSettings.get());
        final World nordtal = candidate.bootstrap(getLogger()).orElse(null);
        if (nordtal == null) {
            throw fatal("smp not starting, world missing: world=" + config.worldNordtal());
        }
        final String wrong = candidate.wrongWorld().orElse(null);
        if (wrong != null) {
            throw fatal("smp not starting, world check failed: " + wrong);
        }

        // A missing first-join world is a warning, not a refusal.
        if (Bukkit.getWorld(spawn.nordtalSpawn().world()) == null) {
            getLogger()
                    .warning("nordtal-spawn world missing: world="
                            + spawn.nordtalSpawn().world());
        }
        candidate.applyFixedBorders();
        return candidate;
    }

    @Override
    protected void disable() {
        stopQuietly("packSwap.stop", packSwap, PackSwap::stop);
        stopQuietly("cinematics.stop", cinematics, BukkitCinematics::stop);
        stopQuietly("npcDialogues.stop", npcDialogues, NpcDialogues::stop);
        stopQuietly("wheel.stop", wheel, Wheel::stop);
        // The duels refund through the hand-out, so they stop before it and before the item work closes.
        stopQuietly("duels.stop", duels, Duels::stop);
        stopQuietly("handout.stop", handout, ItemHandout::stop);
        quietly("itemWork.close", itemWork::close);
        stopQuietly("graves.stop", graves, Graves::stop);
        final SmpStart.Rails tracked = rails;
        if (tracked != null) {
            quietly("rides.stop", tracked.rides()::stop);
            quietly("riderCartPackets.stop", tracked.packets()::stop);
            quietly("rails.stop", tracked.networks()::stop);
        }
        stopQuietly("areaEditor.stop", areaEditor, AreaEditor::stop);
        stopQuietly("spawnExceptionCapture.stop", spawnExceptionCapture, SpawnExceptionCapture::stop);
        stopQuietly("areaOverlay.stop", areaOverlay, AreaOverlay::stop);
        stopQuietly("areaChannel.stop", areaChannel, AreaChannel::stop);
        stopQuietly("spawnExceptions.stop", spawnExceptions, SpawnExceptions::stop);
        stopQuietly("borderWall.stop", borderWall, wall -> wall.stop(getServer().getOnlinePlayers()));
        stopQuietly(
                "tunnelMiner.stop", tunnelMiner, miner -> miner.stop(getServer().getOnlinePlayers()));
        stopQuietly("portals.stop", portals, MapPortals::stop);
        stopQuietly("poller.stop", poller, StatisticPoller::stop);
        stopQuietly("boards.stop", boards, Boards::stop);
        stopQuietly("nameTags.stop", nameTags, DisplayTags::stop);
    }

    private <T> void stopQuietly(
            final String label, final @Nullable T target, final java.util.function.Consumer<T> action) {
        if (target != null) {
            quietly(label, () -> action.accept(target));
        }
    }

    /** Returns the admin actions of the console and the inbox. */
    private SmpAdmin admin() {
        return new SmpAdmin(
                trackRows,
                aura,
                jdbi().onDemand(SpinDao.class),
                new SmpAdmin.Track() {
                    // null: no player completed it.
                    @Override
                    public void finishObjective(final String milestone, final ObjectiveRow objective) {
                        engine.finishObjective(milestone, objective, null);
                    }

                    @Override
                    public void unlockMilestone(final String milestone) {
                        engine.unlockMilestone(milestone, null);
                    }

                    @Override
                    public Answer finishObjectiveGuarded(
                            final @Nullable String milestoneKey,
                            final String objectiveKey,
                            final @Nullable Long resetGeneration) {
                        return engine.finishObjectiveGuarded(milestoneKey, objectiveKey, resetGeneration);
                    }

                    @Override
                    public Answer unlockMilestoneGuarded(
                            final String milestoneKey, final @Nullable Long resetGeneration) {
                        return engine.unlockMilestoneGuarded(milestoneKey, resetGeneration);
                    }
                },
                access(),
                getLogger());
    }

    private int redrawNameTags(final CommandContext<CommandSourceStack> context) {
        nameTags.reload(nameTagSettings.get());
        tell(context.getSource().getSender(), Answer.done(Sent.of(SmpAdmin.NAME_TAGS_REDRAWN)));
        return Command.SINGLE_SUCCESS;
    }

    /** Reports whether an online player is linked, has access and is paying. */
    private int showAccess(final CommandContext<CommandSourceStack> context) {
        final Player player = Bukkit.getPlayerExact(StringArgumentType.getString(context, "player"));
        if (player == null) {
            tell(context.getSource().getSender(), Answer.failed(Sent.of(SmpAdmin.PLAYER_OFFLINE)));
            return Command.SINGLE_SUCCESS;
        }
        final org.bukkit.command.CommandSender sender = context.getSource().getSender();
        final PaperUser console = PaperUser.console(this, sender, renderer(), this::colours);
        final java.util.UUID id = player.getUniqueId();
        final String name = player.getName();
        PaperScheduler.of(this).execute(() -> {
            try {
                admin.showAccess(console, id, name);
            } catch (final RuntimeException failure) {
                getLogger().log(java.util.logging.Level.WARNING, "access not read: player=" + name, failure);
                tell(sender, Answer.failed(Replies.FAILED.with(Replies.Failure.of(failure))));
            }
        });
        return Command.SINGLE_SUCCESS;
    }

    private static java.util.concurrent.CompletableFuture<Suggestions> suggest(
            final SuggestionsBuilder builder, final java.util.Collection<String> keys) {
        final String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
        keys.stream()
                .filter(key -> key.toLowerCase(Locale.ROOT).startsWith(typed))
                .forEach(builder::suggest);
        return builder.buildFuture();
    }

    /** Starts the track over if Steward asked for a reset that is not applied yet. */
    void startTrackOverIfDue() {
        trackCoordinator.startTrackOverIfDue().ifPresent(reset -> {
            track = reset.track();
            getLogger().info("milestone track reset: generation=" + reset.resetGeneration());
            reconcileAppliedBorderAndSeason(reset);
        });
    }

    /** Reads the data of the surfaces on the thread of the signal hub. */
    void refreshSurfaceData() {
        try {
            engine.reconcileFollowUp(null);
            final TrackCoordinator.Applied snapshot = trackCoordinator.applied();
            track = snapshot.track();
            java.util.Optional<String> active = trackRows.activeMilestoneKey();
            final List<String> completed = trackRows.completedMilestoneKeys();
            if (!completed.equals(season.completedKeys())
                    || (active.isEmpty() && snapshot.track().next(completed).isPresent())) {
                loadSeasonState();
                active = trackRows.activeMilestoneKey();
            }
            active.ifPresentOrElse(
                    key -> season.refreshActive(key, trackRows.objectivesOf(key)),
                    () -> season.refreshActive(null, java.util.List.of()));
            Objects.requireNonNull(poller).setActiveMilestone(active);
            gates.setActiveMilestone(active);
            Objects.requireNonNull(boards).setLeaderboard(aura.topAura(10));
        } catch (final RuntimeException exception) {
            // The surfaces keep their last data.
            getLogger().warning("boards and hud not refreshed: cause=" + exception);
        }
    }

    /** Reads the track progress, resumes pending milestone completion, then finishes objectives at target. */
    private void loadSeasonStateAndSweep() {
        startTrackOverIfDue();
        engine.reconcileFollowUp(null);
        loadSeasonState();
        completeWhateverTheNewTargetsAlreadyReach();
    }

    /** Finishes every objective of the active milestone whose amount reaches its reloaded target. */
    private void completeWhateverTheNewTargetsAlreadyReach() {
        final TrackSnapshot snapshot = appliedSnapshot();
        engine.sweepReachedTargets(snapshot.resetGeneration(), snapshot.appliedRevision());
    }

    /** Sets the vanilla border of Nordtal again when the custom border starts or stops holding it. Main thread only. */
    void applyCustomLimit() {
        if (worlds.customBorder(Objects.requireNonNull(borderWall).active(worlds.nameOf(WorldRole.NORDTAL)))) {
            worlds.applyFixedBorders();
        }
    }

    @Override
    protected List<String> reloadOwn() {
        // Each group fails on its own, except custom-border and milestones which activate together.
        final List<String> problems = new ArrayList<>();
        final PaperScheduler scheduler = PaperScheduler.of(this);
        SmpSettingsReload.reload(problems, "the sounds", soundSettings, () -> sounds.reload(soundSettings.get()));
        SmpSettingsReload.reloadNameTags(problems, nameTagSettings, scheduler.mainThread(), nameTags::reload);
        SmpSettingsReload.reload(
                problems, "the border", borderSettings, () -> scheduler.onMain(worlds::applyFixedBorders));
        // The boards draw themselves again on the next refresh.
        SmpSettingsReload.reload(
                problems, "the boards", boardSettings, () -> scheduler.onMain(Objects.requireNonNull(boards)::stop));
        SmpSettingsReload.reload(problems, "the NPC dialogues", npcDialogueSettings, () -> {});
        SmpSettingsReload.reload(problems, "the spawn", spawnSettings, () -> {
            protectedAreas = ConfigAreas.ofSpawn(spawnSettings.get().protectedAreas());
            refreshAreaOverlay();
        });
        SmpSettingsReload.reload(
                problems,
                "the spawn exceptions",
                spawnExceptionsSettings,
                () -> scheduler.onMain(() -> {
                    Objects.requireNonNull(spawnExceptions).apply(spawnExceptionsSettings.get());
                    refreshAreaOverlayOnMain();
                }));
        SmpSettingsReload.reload(problems, "the wheel", wheelSettings, () -> {});
        SmpSettingsReload.reload(problems, "the advancement awards", awardSettings, () -> {});
        SmpSettingsReload.reload(problems, "the duels", duelSettings, () -> {
            Objects.requireNonNull(duels).reload();
            refreshAreaOverlay();
        });
        SmpSettingsReload.reload(problems, "the deaths and graves", deathSettings, () -> {});
        SmpSettingsReload.reload(problems, "the rails", railSettings, () -> {});
        SmpSettingsReload.reload(problems, "the tunnel miner", tunnelMinerSettings, () -> {});
        prestigeColours = prestigeColours();
        reloadMilestoneTrack();
        problems.addAll(trackProblems);
        return problems;
    }

    private void reloadMilestoneTrack() {
        try {
            final TrackCoordinator.ActivationResult result = trackCoordinator.reloadPair();
            if (!result.applied() || result.snapshot() == null) {
                trackProblems = result.problems();
                return;
            }
            trackProblems = List.of();
            track = result.snapshot().track();
            reconcileAppliedBorderAndSeason(result.snapshot());
            engine.reconcileFollowUp(null);
            completeWhateverTheNewTargetsAlreadyReach();
            getLogger().info("milestone track and border reloaded: milestones=" + track.size());
        } catch (final RuntimeException exception) {
            getLogger().severe("milestone track not reloaded, running track kept: cause=" + exception.getMessage());
            trackProblems = List.of(Objects.requireNonNullElse(exception.getMessage(), "reload failed"));
        }
    }

    private void reconcileAppliedBorderAndSeason(final TrackCoordinator.Applied snapshot) {
        final List<String> completed = jdbi().inTransaction(handle -> {
            TrackLock.acquire(handle);
            final TrackDao dao = handle.attach(TrackDao.class);
            final List<String> done = dao.completedMilestoneKeys();
            if (dao.activeMilestoneKey().isEmpty()) {
                snapshot.track().next(done).ifPresent(next -> dao.activateAfter(next.key(), done.size()));
            }
            return done;
        });
        season.refresh(completed, snapshot.track());
        PaperScheduler.of(this).onMain(() -> {
            if (borderWall != null) {
                borderWall.apply(snapshot.border(), getServer().getOnlinePlayers());
                borderWall.regions(season.borderRegions(), getServer().getOnlinePlayers());
                applyCustomLimit();
            }
            if (boards != null) {
                boards.stop();
            }
            refreshAreaOverlayOnMain();
        });
    }

    private void refreshAreaOverlay() {
        PaperScheduler.of(this).onMain(this::refreshAreaOverlayOnMain);
    }

    private void refreshAreaOverlayOnMain() {
        if (areaOverlay != null) {
            areaOverlay.refreshAll();
        }
    }

    /** Reads the track progress and sets the border of Nordtal from the completed milestones. */
    void loadSeasonState() {
        final TrackCoordinator.Applied snapshot = trackCoordinator.applied();
        track = snapshot.track();
        reconcileAppliedBorderAndSeason(snapshot);
        getLogger()
                .info("season state loaded: completed=" + season.completedKeys().size() + " unlocks=\""
                        + season.unlocked() + "\" regions=\"" + String.join(",", season.borderRegions()) + "\"");
    }
}
