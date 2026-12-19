package eu.nordtal.season.bridgemod.area;

import eu.nordtal.season.areaprotocol.AreaProtocol;
import eu.nordtal.season.areaprotocol.AreaProtocol.BoxRegion;
import eu.nordtal.season.areaprotocol.AreaProtocol.Cancel;
import eu.nordtal.season.areaprotocol.AreaProtocol.Hello;
import eu.nordtal.season.areaprotocol.AreaProtocol.HelloAck;
import eu.nordtal.season.areaprotocol.AreaProtocol.Message;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayBatch;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayCategory;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayFilter;
import eu.nordtal.season.areaprotocol.AreaProtocol.OverlayRegion;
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
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

/**
 * Holds the client's {@code nordtal:areas} session state, handshake status and region lists.
 * Free of Minecraft client types so protocol flows can be verified directly in unit tests.
 */
public final class ServerLink {

    private final Consumer<Message> sender;
    private final Consumer<Set<OverlayCategory>> saveOverlayPreferences;
    private final EnumSet<OverlayCategory> overlayEnabled = EnumSet.noneOf(OverlayCategory.class);
    private boolean helloSent;
    private boolean connected;
    private boolean overlayAllowed;
    private SessionMode mode = SessionMode.NONE;
    private String world = "";
    private boolean canUndo;
    private boolean canRedo;
    private @Nullable AreaEditor editor;
    private List<AreaPolygon> contextPolygons = List.of();
    private List<BoxRegion> boxes = List.of();
    private int hoveredBox = -1;
    private String overlayWorld = "";
    private List<OverlayRegion> overlayRegions = List.of();
    private List<AreaPolygon> visibleOverlayPolygons = List.of();
    private List<AreaPolygon> visibleOverlayPolygonsWithoutSpawn = List.of();
    private List<BoxRegion> visibleOverlayBoxes = List.of();

    public ServerLink(final Consumer<Message> sender) {
        this(sender, Set.of(), ignored -> {});
    }

    public ServerLink(
            final Consumer<Message> sender,
            final Set<OverlayCategory> initialOverlay,
            final Consumer<Set<OverlayCategory>> saveOverlayPreferences) {
        this.sender = sender;
        this.saveOverlayPreferences = saveOverlayPreferences;
        this.overlayEnabled.addAll(initialOverlay);
    }

    /** Sends {@link Hello} once per connection when the server advertises {@code nordtal:areas}. */
    public void announce() {
        if (!helloSent) {
            helloSent = true;
            sender.accept(new Hello(AreaProtocol.VERSION));
        }
    }

    /** Resets handshake and session state when joining a server or switching backends behind a proxy. */
    public void onJoin() {
        resetConnection();
    }

    /** Resets all handshake, overlay and session state on server disconnect. */
    public void onDisconnect() {
        resetConnection();
    }

    private void resetConnection() {
        helloSent = false;
        connected = false;
        overlayAllowed = false;
        overlayWorld = "";
        overlayRegions = List.of();
        rebuildOverlayCache();
        clearSession();
    }

    /** Clears interaction state on a dimension switch; the server pushes new overlay regions. */
    public void onDimensionChanged() {
        if (editor != null) {
            editor.clearInteraction();
        }
        hoveredBox = -1;
    }

    /** Applies one server-to-client message decoded from {@code nordtal:areas}. */
    public void onMessage(final Message message) {
        switch (message) {
            case HelloAck ack -> {
                if (ack.protocolVersion() == AreaProtocol.VERSION) {
                    connected = true;
                    overlayAllowed = ack.overlayAllowed();
                    if (!overlayAllowed) {
                        overlayWorld = "";
                        overlayRegions = List.of();
                    } else if (!overlayEnabled.isEmpty()) {
                        sender.accept(new OverlayFilter(Set.copyOf(overlayEnabled)));
                    }
                    rebuildOverlayCache();
                }
            }
            case RegionBatch batch -> applyBatch(batch);
            case RegionAdd add -> applyAdd(add);
            case RegionRemove remove -> applyRemove(remove);
            case RegionsClear ignored -> clearSession();
            case OverlayBatch batch -> {
                overlayWorld = batch.world();
                overlayRegions = batch.regions();
                rebuildOverlayCache();
            }
            default -> {}
        }
    }

    private void applyBatch(final RegionBatch batch) {
        if (batch.mode() == SessionMode.NONE) {
            clearSession();
            return;
        }
        mode = batch.mode();
        world = batch.world();
        canUndo = batch.canUndo();
        canRedo = batch.canRedo();
        hoveredBox = -1;
        final List<AreaPolygon> editable = new ArrayList<>();
        final List<AreaPolygon> context = new ArrayList<>();
        final List<BoxRegion> boxList = new ArrayList<>();
        for (final Region region : batch.regions()) {
            switch (region) {
                case PolygonRegion polygon -> {
                    if (polygon.editable()) {
                        editable.add(AreaPolygon.from(polygon));
                    } else {
                        context.add(AreaPolygon.from(polygon));
                    }
                }
                case BoxRegion box -> boxList.add(box);
            }
        }
        contextPolygons = List.copyOf(context);
        boxes = List.copyOf(boxList);
        if (mode == SessionMode.POLYGON_EDITOR) {
            if (editor == null) {
                editor = new AreaEditor(editable, sender);
            }
            editor.sync(editable, canUndo, canRedo);
        } else {
            editor = null;
        }
    }

    private void applyAdd(final RegionAdd add) {
        canUndo = add.canUndo();
        canRedo = add.canRedo();
        switch (add.region()) {
            case PolygonRegion polygon -> {
                if (polygon.editable() && editor != null) {
                    editor.upsert(AreaPolygon.from(polygon), canUndo, canRedo);
                } else {
                    contextPolygons = upsertPolygon(contextPolygons, AreaPolygon.from(polygon));
                }
            }
            case BoxRegion box -> boxes = upsertBox(boxes, box);
        }
    }

    private void applyRemove(final RegionRemove remove) {
        canUndo = remove.canUndo();
        canRedo = remove.canRedo();
        if (editor != null) {
            editor.removeById(remove.id(), canUndo, canRedo);
        }
        contextPolygons = contextPolygons.stream()
                .filter(polygon -> !polygon.id().equals(remove.id()))
                .toList();
        boxes = boxes.stream().filter(box -> !box.id().equals(remove.id())).toList();
        hoveredBox = -1;
    }

    private void clearSession() {
        mode = SessionMode.NONE;
        world = "";
        canUndo = false;
        canRedo = false;
        editor = null;
        contextPolygons = List.of();
        boxes = List.of();
        hoveredBox = -1;
    }

    /** Sends an authoritative undo request to the server. */
    public void undo() {
        if (canUndo()) {
            sender.accept(new Undo());
        }
    }

    /** Sends an authoritative redo request to the server. */
    public void redo() {
        if (canRedo()) {
            sender.accept(new Redo());
        }
    }

    /** Sends a cancel request to the server and clears local session state immediately. */
    public void cancel() {
        if (mode != SessionMode.NONE) {
            clearSession();
            sender.accept(new Cancel());
        }
    }

    /** Sends a spawn-exception block toggle at {@code x}, {@code y}, {@code z}. */
    public void toggleBlock(final int x, final int y, final int z) {
        if (mode == SessionMode.SPAWN_EXCEPTIONS) {
            sender.accept(new ToggleBlock(x, y, z));
        }
    }

    public boolean connected() {
        return connected;
    }

    public boolean overlayAllowed() {
        return overlayAllowed;
    }

    /** Whether {@code category} is currently toggled on in the local overlay preferences. */
    public boolean isOverlayEnabled(final OverlayCategory category) {
        return overlayEnabled.contains(category);
    }

    /** Updates one overlay category toggle, persists it locally and notifies the server when permitted. */
    public void setOverlayCategory(final OverlayCategory category, final boolean enabled) {
        final boolean changed = enabled ? overlayEnabled.add(category) : overlayEnabled.remove(category);
        if (!changed) {
            return;
        }
        final Set<OverlayCategory> snapshot = Set.copyOf(overlayEnabled);
        rebuildOverlayCache();
        saveOverlayPreferences.accept(snapshot);
        if (connected && overlayAllowed) {
            sender.accept(new OverlayFilter(snapshot));
        }
    }

    /** Returns the visible read-only overlay polygons, optionally skipping {@link OverlayCategory#SPAWN}. */
    public List<AreaPolygon> visibleOverlayPolygons(final boolean excludeSpawn) {
        return excludeSpawn ? visibleOverlayPolygonsWithoutSpawn : visibleOverlayPolygons;
    }

    /** Returns the visible read-only overlay boxes (spawn exceptions). */
    public List<BoxRegion> visibleOverlayBoxes() {
        return visibleOverlayBoxes;
    }

    /** Whether any editing session or overlay region is currently visible for rendering. */
    public boolean hasVisuals() {
        return mode != SessionMode.NONE || !visibleOverlayPolygons.isEmpty() || !visibleOverlayBoxes.isEmpty();
    }

    private void rebuildOverlayCache() {
        if (!overlayAllowed || overlayEnabled.isEmpty() || overlayRegions.isEmpty()) {
            visibleOverlayPolygons = List.of();
            visibleOverlayPolygonsWithoutSpawn = List.of();
            visibleOverlayBoxes = List.of();
            return;
        }
        final List<AreaPolygon> allPolygons = new ArrayList<>();
        final List<AreaPolygon> nonSpawnPolygons = new ArrayList<>();
        final List<BoxRegion> boxesVisible = new ArrayList<>();
        for (final OverlayRegion entry : overlayRegions) {
            if (!overlayEnabled.contains(entry.category())) {
                continue;
            }
            switch (entry.region()) {
                case PolygonRegion polygon -> {
                    final AreaPolygon compiled = AreaPolygon.from(polygon);
                    allPolygons.add(compiled);
                    if (entry.category() != OverlayCategory.SPAWN) {
                        nonSpawnPolygons.add(compiled);
                    }
                }
                case BoxRegion box -> boxesVisible.add(box);
            }
        }
        visibleOverlayPolygons = List.copyOf(allPolygons);
        visibleOverlayPolygonsWithoutSpawn = List.copyOf(nonSpawnPolygons);
        visibleOverlayBoxes = List.copyOf(boxesVisible);
    }

    public String overlayWorld() {
        return overlayWorld;
    }

    public SessionMode mode() {
        return mode;
    }

    public String world() {
        return world;
    }

    public boolean canUndo() {
        return editor != null ? editor.canUndo() : canUndo;
    }

    public boolean canRedo() {
        return editor != null ? editor.canRedo() : canRedo;
    }

    public @Nullable AreaEditor editor() {
        return editor;
    }

    public List<AreaPolygon> contextPolygons() {
        return contextPolygons;
    }

    public List<BoxRegion> boxes() {
        return boxes;
    }

    public int hoveredBox() {
        return hoveredBox;
    }

    public void setHoveredBox(final int index) {
        this.hoveredBox = index;
    }

    private static List<AreaPolygon> upsertPolygon(final List<AreaPolygon> current, final AreaPolygon updated) {
        final List<AreaPolygon> next = new ArrayList<>(current);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(updated.id())) {
                next.set(i, updated);
                return List.copyOf(next);
            }
        }
        next.add(updated);
        return List.copyOf(next);
    }

    private static List<BoxRegion> upsertBox(final List<BoxRegion> current, final BoxRegion updated) {
        final List<BoxRegion> next = new ArrayList<>(current);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(updated.id())) {
                next.set(i, updated);
                return List.copyOf(next);
            }
        }
        next.add(updated);
        return List.copyOf(next);
    }
}
