package eu.nordtal.season.smp.protect;

import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.Cancel;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.PolygonRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.Redo;
import eu.nordtal.season.areaprotocol.AreaProtocol.Region;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionAdd;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionBatch;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionRemove;
import eu.nordtal.season.areaprotocol.AreaProtocol.RegionsClear;
import eu.nordtal.season.areaprotocol.AreaProtocol.SessionMode;
import eu.nordtal.season.areaprotocol.AreaProtocol.ToggleBlock;
import eu.nordtal.season.areaprotocol.AreaProtocol.Undo;
import eu.nordtal.season.areaprotocol.Corner;
import eu.nordtal.season.database.inbox.Inbox;
import eu.nordtal.season.database.inbox.Outcome;
import eu.nordtal.season.database.inbox.ServerRefusal;
import eu.nordtal.season.database.inbox.SmpRequest;
import eu.nordtal.season.database.inbox.SpawnExceptionBlock;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Sent;
import eu.nordtal.season.messages.feedback.Feedback;
import eu.nordtal.season.papercommon.command.Answer;
import eu.nordtal.season.papercommon.time.PaperScheduler;
import eu.nordtal.season.settings.ProtectedAreasFingerprint;
import eu.nordtal.season.smp.area.AreaChannel;
import eu.nordtal.season.smp.capture.CaptureFeedback;
import eu.nordtal.season.smp.capture.CaptureMode;
import eu.nordtal.season.smp.capture.CaptureSessions;
import eu.nordtal.season.smp.region.PolygonArea;
import eu.nordtal.season.smp.region.PolygonAreas;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * In-game capture session for selecting spawn exception doors and trapdoors.
 * Right-clicking toggles a hand-openable door or trapdoor inside spawn without toggling the block itself.
 */
public final class SpawnExceptionCapture implements Listener {

    public static final DocumentSpec<DocumentSpec.None> HOW = DocumentSpec.game(
                    "smp", "spawn-exceptions-how", "Spawn exceptions", DocumentSpec.Shape.ACTION_BAR)
            .titled("How spawn exception selection works");

    public static final DocumentSpec<DocumentSpec.None> ADDED = DocumentSpec.game(
                    "smp", "spawn-exceptions-added", "Spawn exceptions", DocumentSpec.Shape.ACTION_BAR)
            .titled("Spawn exception added");

    public static final DocumentSpec<DocumentSpec.None> REMOVED = DocumentSpec.game(
                    "smp", "spawn-exceptions-removed", "Spawn exceptions", DocumentSpec.Shape.ACTION_BAR)
            .titled("Spawn exception removed");

    public static final DocumentSpec<DocumentSpec.None> OUTSIDE = DocumentSpec.game(
                    "smp", "spawn-exceptions-outside", "Spawn exceptions", DocumentSpec.Shape.ACTION_BAR)
            .titled("Block outside spawn");

    public static final DocumentSpec<DocumentSpec.None> INVALID = DocumentSpec.game(
                    "smp", "spawn-exceptions-invalid", "Spawn exceptions", DocumentSpec.Shape.ACTION_BAR)
            .titled("Invalid spawn exception block");

    private static final long WAIT_SECONDS = 5;

    private static final int MAX_REMEMBERED = 64;
    private static final int MAX_HISTORY = 128;

    private final Plugin plugin;
    private final Inbox<SmpRequest> inbox;
    private final Supplier<PolygonAreas> regions;
    private final CaptureSessions captureSessions;
    private final CaptureFeedback feedback;
    private final AreaChannel channel;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final List<Consumer<Player>> sessionListeners = new ArrayList<>();
    private final Map<String, SmpRequest.SpawnExceptionDraft.Answer> openOutcomes = boundedMap();
    private final Map<String, SmpRequest.SpawnExceptionDraft.Answer> opOutcomes = boundedMap();
    private final Map<String, Boolean> closedIds = boundedMap();

    private static final class Session {
        private final String draftId;
        private final String startFingerprint;
        private long revision = 1L;
        private final Map<SpawnExceptions.BlockPos, SpawnExceptionBlock> draft = new LinkedHashMap<>();
        private final Map<SpawnExceptions.BlockPos, BlockDisplay> highlights = new HashMap<>();
        private final Deque<Map<SpawnExceptions.BlockPos, SpawnExceptionBlock>> undo = new ArrayDeque<>();
        private final Deque<Map<SpawnExceptions.BlockPos, SpawnExceptionBlock>> redo = new ArrayDeque<>();

        private Session(final String draftId, final String startFingerprint) {
            this.draftId = draftId;
            this.startFingerprint = startFingerprint;
        }

        private void recordUndo() {
            undo.push(new LinkedHashMap<>(draft));
            while (undo.size() > MAX_HISTORY) {
                undo.removeLast();
            }
            redo.clear();
        }

        private boolean canUndo() {
            return !undo.isEmpty();
        }

        private boolean canRedo() {
            return !redo.isEmpty();
        }

        private boolean undo() {
            if (undo.isEmpty()) {
                return false;
            }
            redo.push(new LinkedHashMap<>(draft));
            draft.clear();
            draft.putAll(undo.pop());
            revision++;
            return true;
        }

        private boolean redo() {
            if (redo.isEmpty()) {
                return false;
            }
            undo.push(new LinkedHashMap<>(draft));
            draft.clear();
            draft.putAll(redo.pop());
            revision++;
            return true;
        }
    }

    /** Computes the canonical protected-areas fingerprint of {@code areas}. */
    public static String fingerprintOf(final PolygonAreas areas) {
        final List<ProtectedAreasFingerprint.Area> normalized = areas.all().stream()
                .map(SpawnExceptionCapture::toFingerprintArea)
                .toList();
        return ProtectedAreasFingerprint.of(normalized);
    }

    private static ProtectedAreasFingerprint.Area toFingerprintArea(final PolygonArea area) {
        return new ProtectedAreasFingerprint.Area(
                area.name(),
                area.world(),
                area.minY(),
                area.maxY(),
                area.corners().stream()
                        .map(c -> new ProtectedAreasFingerprint.Corner(c.x(), c.z()))
                        .toList());
    }

    public SpawnExceptionCapture(
            final Plugin plugin,
            final Inbox<SmpRequest> inbox,
            final Supplier<PolygonAreas> regions,
            final CaptureSessions captureSessions,
            final CaptureFeedback feedback,
            final AreaChannel channel) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.inbox = Objects.requireNonNull(inbox, "inbox");
        this.regions = Objects.requireNonNull(regions, "regions");
        this.captureSessions = Objects.requireNonNull(captureSessions, "captureSessions");
        this.feedback = Objects.requireNonNull(feedback, "feedback");
        this.channel = Objects.requireNonNull(channel, "channel");
        this.channel.onSync(this::syncConnected);
        this.channel.onMessage(this::handleProtocolMessage);
    }

    /** Registers a callback invoked whenever a capture session opens or closes for a player. */
    public void onSessionChanged(final Consumer<Player> listener) {
        sessionListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /** Whether {@code playerId} currently has an open spawn-exception capture session. */
    public boolean isEditing(final UUID playerId) {
        return sessions.containsKey(playerId);
    }

    private void notifySessionChanged(final Player admin) {
        for (final Consumer<Player> listener : sessionListeners) {
            listener.accept(admin);
        }
    }

    /** Starts a spawn exception capture session for {@code edit}'s player. Refused if offline or busy. */
    public Answer open(final SmpRequest.EditSpawnExceptions edit) {
        return onMain(() -> {
            final Player admin = plugin.getServer().getPlayer(edit.player().value());
            if (admin == null) {
                return Answer.refused(ServerRefusal.NOT_HERE.with());
            }
            if (!captureSessions.tryBegin(admin.getUniqueId(), CaptureMode.SPAWN_EXCEPTIONS)) {
                return Answer.refused(ServerRefusal.CAPTURE_ACTIVE.with());
            }
            final Session session = new Session(UUID.randomUUID().toString(), fingerprintOf(regions.get()));
            final boolean hasMod = channel.hasMod(admin.getUniqueId());
            for (final SpawnExceptionBlock entry : edit.entries()) {
                final SpawnExceptions.BlockPos pos =
                        new SpawnExceptions.BlockPos(entry.world(), entry.x(), entry.y(), entry.z());
                session.draft.put(pos, entry);
                if (!hasMod) {
                    spawnHighlight(admin, session, pos);
                }
            }
            sessions.put(admin.getUniqueId(), session);
            if (hasMod) {
                sendBatch(admin, session);
            }
            notifySessionChanged(admin);
            feedback.tell(admin, HOW, Feedback.SMALL_SUCCESS);
            return Answer.done(Sent.of(HOW));
        });
    }

    /** Opens, reads or closes the admin's spawn exception draft and settles {@code request} with its outcome. */
    public Answer step(final long request, final SmpRequest.SpawnExceptionDraft step) {
        final SmpRequest.SpawnExceptionDraft.Answer outcome = onMain(() -> executeStep(step));
        if (inbox.settle(request, Outcome.done(outcome)).isEmpty()) {
            plugin.getLogger()
                    .info("spawn exception draft request no longer running, draft not recorded: request=" + request);
        }
        return Answer.open();
    }

    private SmpRequest.SpawnExceptionDraft.Answer executeStep(final SmpRequest.SpawnExceptionDraft step) {
        final Player admin = plugin.getServer().getPlayer(step.player().value());
        if (admin == null) {
            return SmpRequest.SpawnExceptionDraft.Answer.statusOnly("not-here", step.draftId(), null);
        }
        return switch (step.step()) {
            case OPEN -> openStep(admin, step);
            case READ -> readStep(admin, step);
            case CLOSE -> closeStep(admin, step);
        };
    }

    private SmpRequest.SpawnExceptionDraft.Answer openStep(
            final Player admin, final SmpRequest.SpawnExceptionDraft step) {
        final UUID id = admin.getUniqueId();
        final @Nullable String reqKey =
                step.requestId() == null || step.requestId().isBlank() ? null : id + ":" + step.requestId();
        if (reqKey != null && openOutcomes.containsKey(reqKey)) {
            final SmpRequest.SpawnExceptionDraft.Answer cached = openOutcomes.get(reqKey);
            final @Nullable Session current = sessions.get(id);
            if (current != null && cached.draftId() != null && cached.draftId().equals(current.draftId)) {
                return ok(current);
            }
            final String status =
                    cached.draftId() != null && closedIds.containsKey(cached.draftId()) ? "closed" : "gone";
            return SmpRequest.SpawnExceptionDraft.Answer.statusOnly(status, cached.draftId(), null);
        }
        final String applied = fingerprintOf(regions.get());
        if (step.areasFingerprint() != null
                && !step.areasFingerprint().isBlank()
                && !step.areasFingerprint().equals(applied)) {
            return SmpRequest.SpawnExceptionDraft.Answer.statusOnly("not-applied", null, null);
        }
        if (!captureSessions.tryBegin(id, CaptureMode.SPAWN_EXCEPTIONS)) {
            return SmpRequest.SpawnExceptionDraft.Answer.statusOnly(
                    "capture-active",
                    null,
                    captureSessions.activeMode(id).map(Enum::name).orElse(null));
        }
        final Session session = new Session(UUID.randomUUID().toString(), applied);
        final boolean hasMod = channel.hasMod(id);
        final List<SpawnExceptionBlock> initial = step.entries() == null ? List.of() : step.entries();
        for (final SpawnExceptionBlock entry : initial) {
            final SpawnExceptions.BlockPos pos =
                    new SpawnExceptions.BlockPos(entry.world(), entry.x(), entry.y(), entry.z());
            session.draft.put(pos, entry);
            if (!hasMod) {
                spawnHighlight(admin, session, pos);
            }
        }
        sessions.put(id, session);
        if (hasMod) {
            sendBatch(admin, session);
        }
        notifySessionChanged(admin);
        feedback.tell(admin, HOW, Feedback.SMALL_SUCCESS);
        final SmpRequest.SpawnExceptionDraft.Answer answer = ok(session);
        if (reqKey != null) {
            openOutcomes.put(reqKey, answer);
        }
        return answer;
    }

    private SmpRequest.SpawnExceptionDraft.Answer readStep(
            final Player admin, final SmpRequest.SpawnExceptionDraft step) {
        final UUID id = admin.getUniqueId();
        final @Nullable Session session = sessions.get(id);
        final @Nullable String draftId = step.draftId();
        if (draftId == null || draftId.isBlank()) {
            if (session == null) {
                return SmpRequest.SpawnExceptionDraft.Answer.statusOnly(
                        "none",
                        null,
                        captureSessions.activeMode(id).map(Enum::name).orElse(null));
            }
            if (!session.startFingerprint.equals(fingerprintOf(regions.get()))) {
                return new SmpRequest.SpawnExceptionDraft.Answer(
                        "areas-changed", session.draftId, session.revision, List.copyOf(session.draft.values()), null);
            }
            return ok(session);
        }
        if (session != null && draftId.equals(session.draftId)) {
            if (!session.startFingerprint.equals(fingerprintOf(regions.get()))) {
                return new SmpRequest.SpawnExceptionDraft.Answer(
                        "areas-changed", session.draftId, session.revision, List.copyOf(session.draft.values()), null);
            }
            return ok(session);
        }
        final String status = closedIds.containsKey(draftId) ? "closed" : "gone";
        return SmpRequest.SpawnExceptionDraft.Answer.statusOnly(status, draftId, null);
    }

    private SmpRequest.SpawnExceptionDraft.Answer closeStep(
            final Player admin, final SmpRequest.SpawnExceptionDraft step) {
        final UUID id = admin.getUniqueId();
        final @Nullable String draftId = step.draftId();
        final @Nullable String opKey = step.opId() == null || step.opId().isBlank()
                ? null
                : id + ":" + (draftId == null ? "" : draftId) + ":" + step.opId();
        if (opKey != null && opOutcomes.containsKey(opKey)) {
            return opOutcomes.get(opKey);
        }
        final @Nullable Session session = sessions.get(id);
        if (draftId == null || draftId.isBlank()) {
            if (session == null) {
                return SmpRequest.SpawnExceptionDraft.Answer.statusOnly("closed", null, null);
            }
            final SmpRequest.SpawnExceptionDraft.Answer answer = ok(session);
            closedIds.put(session.draftId, Boolean.TRUE);
            close(admin);
            return answer;
        }
        if (session == null || !draftId.equals(session.draftId)) {
            final String status = closedIds.containsKey(draftId) ? "closed" : "gone";
            return SmpRequest.SpawnExceptionDraft.Answer.statusOnly(status, draftId, null);
        }
        if (step.expectedRevision() != null && step.expectedRevision() != session.revision) {
            return new SmpRequest.SpawnExceptionDraft.Answer(
                    "changed", session.draftId, session.revision, List.copyOf(session.draft.values()), null);
        }
        final SmpRequest.SpawnExceptionDraft.Answer answer = ok(session);
        closedIds.put(draftId, Boolean.TRUE);
        close(admin);
        if (opKey != null) {
            opOutcomes.put(opKey, answer);
        }
        return answer;
    }

    private static SmpRequest.SpawnExceptionDraft.Answer ok(final Session session) {
        return new SmpRequest.SpawnExceptionDraft.Answer(
                "ok", session.draftId, session.revision, List.copyOf(session.draft.values()), null);
    }

    private static <V> Map<String, V> boundedMap() {
        return new LinkedHashMap<>(MAX_REMEMBERED, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<String, V> eldest) {
                return size() > MAX_REMEMBERED;
            }
        };
    }

    /** Cleans up all active capture sessions on plugin disable. Main thread only. */
    public void stop() {
        for (final UUID id : List.copyOf(sessions.keySet())) {
            final Player admin = plugin.getServer().getPlayer(id);
            if (admin != null) {
                close(admin);
            } else {
                final Session removed = sessions.remove(id);
                if (removed != null) {
                    removed.highlights.values().forEach(BlockDisplay::remove);
                }
                captureSessions.end(id, CaptureMode.SPAWN_EXCEPTIONS);
            }
        }
    }

    @EventHandler
    public void onQuit(final PlayerQuitEvent event) {
        close(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(final PlayerInteractEvent event) {
        final Player admin = event.getPlayer();
        final Session session = sessions.get(admin.getUniqueId());
        if (session == null || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND || channel.hasMod(admin.getUniqueId())) {
            return;
        }
        toggleBlock(admin, session, event.getClickedBlock());
    }

    private void syncConnected(final Player admin) {
        final Session session = sessions.get(admin.getUniqueId());
        if (session == null) {
            return;
        }
        session.highlights.values().forEach(BlockDisplay::remove);
        session.highlights.clear();
        sendBatch(admin, session);
    }

    private void handleProtocolMessage(final Player admin, final Message message) {
        final Session session = sessions.get(admin.getUniqueId());
        if (session == null) {
            return;
        }
        switch (message) {
            case ToggleBlock toggle -> {
                final World world = admin.getWorld();
                if (world.isChunkLoaded(toggle.x() >> 4, toggle.z() >> 4)) {
                    toggleBlock(admin, session, world.getBlockAt(toggle.x(), toggle.y(), toggle.z()));
                }
            }
            case Undo ignored -> {
                if (session.undo()) {
                    sendBatch(admin, session);
                }
            }
            case Redo ignored -> {
                if (session.redo()) {
                    sendBatch(admin, session);
                }
            }
            case Cancel ignored -> {
                closedIds.put(session.draftId, Boolean.TRUE);
                close(admin);
            }
            default -> {}
        }
    }

    private void toggleBlock(final Player admin, final Session session, final Block clicked) {
        final Block anchor = SpawnExceptions.normalize(clicked);
        if (!regions.get().containsBlock(anchor.getWorld().getName(), anchor.getX(), anchor.getY(), anchor.getZ())) {
            feedback.tell(admin, OUTSIDE, Feedback.REFUSED);
            return;
        }
        if (!SpawnProtectionRules.isHandOpenableDoorOrTrapdoor(anchor.getType())) {
            feedback.tell(admin, INVALID, Feedback.REFUSED);
            return;
        }
        final SpawnExceptions.BlockPos pos = SpawnExceptions.positionOf(anchor);
        final boolean hasMod = channel.hasMod(admin.getUniqueId());
        session.recordUndo();
        if (session.draft.remove(pos) != null) {
            session.revision++;
            if (hasMod) {
                channel.send(admin, new RegionRemove(boxId(pos), session.canUndo(), session.canRedo()));
            } else {
                final BlockDisplay removed = session.highlights.remove(pos);
                if (removed != null) {
                    removed.remove();
                }
            }
            feedback.tell(admin, REMOVED, Feedback.SMALL_SUCCESS);
            return;
        }
        final SpawnExceptionBlock captured = capture(anchor);
        session.draft.put(pos, captured);
        session.revision++;
        if (hasMod) {
            channel.send(admin, new RegionAdd(boxRegion(captured), session.canUndo(), session.canRedo()));
        } else {
            spawnHighlight(admin, session, pos);
        }
        feedback.tell(admin, ADDED, Feedback.SMALL_SUCCESS);
    }

    private void sendBatch(final Player admin, final Session session) {
        final String world = admin.getWorld().getName();
        final List<Region> wire = new ArrayList<>();
        final List<PolygonArea> all = regions.get().all();
        for (int i = 0; i < all.size(); i++) {
            final PolygonArea area = all.get(i);
            if (area.world().equals(world)) {
                final List<Corner> corners = area.corners().stream()
                        .map(c -> new Corner(c.x(), c.z()))
                        .toList();
                wire.add(new PolygonRegion(
                        "spawn:" + i,
                        area.name(),
                        AreaChannel.COLOR_3D,
                        false,
                        true,
                        area.minY(),
                        area.maxY(),
                        corners));
            }
        }
        for (final SpawnExceptionBlock entry : session.draft.values()) {
            if (entry.world().equals(world)) {
                wire.add(boxRegion(entry));
            }
        }
        channel.send(
                admin,
                new RegionBatch(SessionMode.SPAWN_EXCEPTIONS, world, session.canUndo(), session.canRedo(), wire));
    }

    private static String boxId(final SpawnExceptions.BlockPos pos) {
        return pos.world() + ":" + pos.x() + ":" + pos.y() + ":" + pos.z();
    }

    private static BoxRegion boxRegion(final SpawnExceptionBlock entry) {
        final String id = entry.world() + ":" + entry.x() + ":" + entry.y() + ":" + entry.z();
        final int maxY = entry.kind() == SpawnExceptionBlock.Kind.DOOR ? entry.y() + 1 : entry.y();
        return new BoxRegion(
                id,
                entry.kind().name(),
                AreaChannel.COLOR_EXCEPTION,
                true,
                entry.x(),
                entry.y(),
                entry.z(),
                entry.x(),
                maxY,
                entry.z());
    }

    private static SpawnExceptionBlock capture(final Block anchor) {
        final SpawnExceptionBlock.Kind kind = SpawnProtectionRules.isHandOpenableDoor(anchor.getType())
                ? SpawnExceptionBlock.Kind.DOOR
                : SpawnExceptionBlock.Kind.TRAPDOOR;
        final BlockFace face = anchor.getBlockData() instanceof final Directional directional
                ? directional.getFacing()
                : BlockFace.NORTH;
        final SpawnExceptionBlock.Facing facing = switch (face) {
            case SOUTH -> SpawnExceptionBlock.Facing.SOUTH;
            case EAST -> SpawnExceptionBlock.Facing.EAST;
            case WEST -> SpawnExceptionBlock.Facing.WEST;
            default -> SpawnExceptionBlock.Facing.NORTH;
        };
        final boolean open = anchor.getBlockData() instanceof final Openable openable && openable.isOpen();
        return new SpawnExceptionBlock(
                anchor.getWorld().getName(), anchor.getX(), anchor.getY(), anchor.getZ(), kind, facing, open);
    }

    private void spawnHighlight(final Player admin, final Session session, final SpawnExceptions.BlockPos pos) {
        final World world = Bukkit.getWorld(pos.world());
        if (world == null || !world.isChunkLoaded(pos.x() >> 4, pos.z() >> 4)) {
            return;
        }
        final Location at = new Location(world, pos.x() + 0.5, pos.y() + 0.5, pos.z() + 0.5);
        final BlockDisplay display = world.spawn(at, BlockDisplay.class, block -> {
            block.setBlock(Material.LIME_STAINED_GLASS.createBlockData());
            block.setPersistent(false);
            block.setVisibleByDefault(false);
            block.setGlowing(true);
            block.setGlowColorOverride(Color.LIME);
            block.setBrightness(new Display.Brightness(15, 15));
            block.setTransformation(new Transformation(
                    new Vector3f(-0.25f, -0.25f, -0.25f),
                    new AxisAngle4f(),
                    new Vector3f(0.5f, 0.5f, 0.5f),
                    new AxisAngle4f()));
        });
        admin.showEntity(plugin, display);
        session.highlights.put(pos, display);
    }

    private void close(final Player admin) {
        final Session removed = sessions.remove(admin.getUniqueId());
        if (removed != null) {
            removed.highlights.values().forEach(BlockDisplay::remove);
            channel.send(admin, new RegionsClear());
            notifySessionChanged(admin);
        }
        captureSessions.end(admin.getUniqueId(), CaptureMode.SPAWN_EXCEPTIONS);
    }

    private <T> T onMain(final Supplier<T> work) {
        final CompletableFuture<T> done =
                CompletableFuture.supplyAsync(work, PaperScheduler.of(plugin).mainThread());
        try {
            return done.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (final ExecutionException | TimeoutException failed) {
            throw new IllegalStateException("spawn exception capture could not be reached", failed);
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
