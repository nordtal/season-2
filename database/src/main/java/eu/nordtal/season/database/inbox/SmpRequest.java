package eu.nordtal.season.database.inbox;

import eu.nordtal.season.common.id.DiscordId;
import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.mode.ModeStateStore.Captured;
import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.database.npc.Npc;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.spec.Display;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A request to the SMP from another process. Each record is one kind. */
public sealed interface SmpRequest
        permits SmpRequest.CompleteObjective,
                SmpRequest.UnlockMilestone,
                SmpRequest.SetAura,
                SmpRequest.SetSpins,
                SmpRequest.PreviewMessage,
                SmpRequest.PreviewDocument,
                SmpRequest.PreviewNpc,
                SmpRequest.CheckSettings,
                SmpRequest.StoreModeState,
                SmpRequest.RemoveStack,
                SmpRequest.OpenInventory,
                SmpRequest.TakeInItem,
                SmpRequest.TakePosition,
                SmpRequest.EditAreas,
                SmpRequest.AreaDraft,
                SmpRequest.EditSpawnExceptions,
                SmpRequest.SpawnExceptionDraft,
                SmpRequest.SendPack {

    InboxTable<SmpRequest> TABLE = InboxTable.of("smp_inbox", Channel.SERVER, SmpRequest.class)
            .withOutcome()
            .withRows(
                    CompleteObjective.class,
                    UnlockMilestone.class,
                    SetAura.class,
                    SetSpins.class,
                    StoreModeState.class,
                    RemoveStack.class,
                    OpenInventory.class,
                    TakeInItem.class,
                    TakePosition.class,
                    PreviewMessage.class,
                    PreviewDocument.class,
                    SendPack.class);

    /** Closes one objective of the named milestone and track generation by hand and pays out what was collected. */
    record CompleteObjective(
            String key,
            @Nullable String milestoneKey,
            @Nullable Long resetGeneration) implements SmpRequest {

        public CompleteObjective {
            Objects.requireNonNull(key, "key");
        }

        public CompleteObjective(final String key) {
            this(key, null, null);
        }
    }

    /** Unlocks the named active milestone for the given track generation by hand. */
    record UnlockMilestone(String key, @Nullable Long resetGeneration) implements SmpRequest {

        public UnlockMilestone {
            Objects.requireNonNull(key, "key");
        }

        public UnlockMilestone(final String key) {
            this(key, null);
        }
    }

    /** Sets a person's aura and records the difference as the asker's change. */
    record SetAura(DiscordId person, int aura) implements SmpRequest {

        public SetAura {
            Objects.requireNonNull(person, "person");
        }
    }

    /** Sets the extra spins a person has left, beside the free spin of each day. */
    record SetSpins(DiscordId person, int spins) implements SmpRequest {

        public SetSpins {
            Objects.requireNonNull(person, "person");
            if (spins < 0) {
                throw new IllegalArgumentException("spins are never below zero, not " + spins);
            }
        }
    }

    /** Shows a text that an admin tries to the admin's player. Refused while the player is not on the server. */
    record PreviewMessage(
            PlayerId player,
            String key,
            String language,
            String text,
            Display shown,
            String service,
            List<MessagePreview.Example> examples)
            implements SmpRequest {

        public PreviewMessage {
            Objects.requireNonNull(player, "player");
            examples = new MessagePreview(key, language, text, shown, service, examples).examples();
        }

        public PreviewMessage(final PlayerId player, final MessagePreview preview) {
            this(
                    player,
                    preview.key(),
                    preview.language(),
                    preview.text(),
                    preview.shown(),
                    preview.service(),
                    preview.examples());
        }

        /** Returns the tried text. */
        public MessagePreview preview() {
            return new MessagePreview(key, language, text, shown, service, examples);
        }
    }

    /** Shows a drafted document to the admin's player. Refused while the player is not on the server. */
    record PreviewDocument(
            PlayerId player, String namespace, String name, String language, Display shown, Document document)
            implements SmpRequest {

        public PreviewDocument {
            Objects.requireNonNull(player, "player");
            document = new DocumentPreview(namespace, name, language, shown, document).document();
        }

        public PreviewDocument(final PlayerId player, final DocumentPreview preview) {
            this(player, preview.namespace(), preview.name(), preview.language(), preview.shown(), preview.document());
        }

        /** Returns the drafted document. */
        public DocumentPreview preview() {
            return new DocumentPreview(namespace, name, language, shown, document);
        }
    }

    /** Plays an NPC draft for the admin's linked player. Refused while the player is not on the server. */
    record PreviewNpc(PlayerId player, Npc npc, String language) implements SmpRequest {

        public PreviewNpc {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(npc, "npc");
            Objects.requireNonNull(language, "language");
        }
    }

    /**
     * Tries a change to one setting group and optional paired companion groups before Steward saves them.
     * Refused when the server would not start with the merged pair.
     */
    record CheckSettings(SettingsChange change, List<SettingsChange> paired) implements SmpRequest {

        public CheckSettings {
            Objects.requireNonNull(change, "change");
            paired = paired == null ? List.of() : List.copyOf(paired);
        }

        public CheckSettings(final SettingsChange change) {
            this(change, List.of());
        }

        /** The server registry identity that validated this settings trial. */
        public record Answer(String registryIdentity) {

            public Answer {
                Objects.requireNonNull(registryIdentity, "registryIdentity");
            }
        }
    }

    /** Stores a copy of the state the player holds, so Steward shows it as it is. */
    record StoreModeState(PlayerId player, @Nullable Mode mode) implements SmpRequest {

        public StoreModeState {
            Objects.requireNonNull(player, "player");
        }

        /** The database revision and saved time that the server actually committed. */
        public record Answer(
                @Nullable Mode capturedMode,
                @Nullable UUID revision,
                @Nullable Instant saved) {
            public Answer(final Captured captured) {
                this(captured.mode(), captured.revision(), captured.saved());
            }

            public Optional<Captured> capture() {
                if (capturedMode == null || revision == null || saved == null) {
                    return Optional.empty();
                }
                return Optional.of(new Captured(capturedMode, revision, saved));
            }
        }
    }

    /**
     * Removes the stack Steward showed in a slot of the state the player holds.
     * Refused while the player is not on the server, holds the other mode, or the slot holds another stack.
     */
    record RemoveStack(PlayerId player, Mode mode, Container container, int slot, String item, int amount)
            implements SmpRequest {

        public RemoveStack {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(container, "container");
            Objects.requireNonNull(item, "item");
        }
    }

    /**
     * Opens an editor of the player's Survival {@code container} on this server for the admin, who is on it.
     * Refused while the admin is not on the server or the state is not here to edit.
     */
    record OpenInventory(PlayerId admin, PlayerId player, Container container) implements SmpRequest {

        public OpenInventory {
            Objects.requireNonNull(admin, "admin");
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(container, "container");
        }
    }

    /**
     * Opens a window for the admin's player, who puts in one item that Steward copies whole for {@code purpose}.
     * It stays running while the window is open and is refused while the player is not on the server.
     */
    record TakeInItem(PlayerId player, TakeInPurpose purpose) implements SmpRequest {

        public TakeInItem {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(purpose, "purpose");
        }

        /**
         * The item put into the window, or none when it was closed empty.
         *
         * @param item the namespaced id of the item's material, null if the window closed empty
         * @param data the whole stack as Base64 of its serialised bytes, null if the window closed empty
         */
        public record Answer(
                @Nullable String item, @Nullable String data) {

            public Answer {
                if ((item == null) != (data == null)) {
                    throw new IllegalArgumentException("an item comes with its data, and none without");
                }
            }

            /** Returns the answer of a window closed empty. */
            public static Answer none() {
                return new Answer(null, null);
            }
        }
    }

    /**
     * Asks where an admin's player is, which Steward puts into a position in a setting.
     *
     * @param block whether the answer is the block the player looks at, else the place the player stands on
     */
    record TakePosition(PlayerId player, boolean block) implements SmpRequest {

        public TakePosition {
            Objects.requireNonNull(player, "player");
        }

        /**
         * The player's world, place and facing.
         * A block's place is its corner, in whole numbers. Like every answer it checks nothing: its row is read first.
         *
         * @param yaw the facing, from -180 to 180 degrees, where 0 faces south
         * @param pitch the look up or down, from -90 to 90 degrees, where 0 faces ahead
         */
        public record Answer(String world, double x, double y, double z, float yaw, float pitch) {}
    }

    /**
     * Gives the admin's player the area editor with a private draft of {@code shapes} in {@code world}.
     * A draft the player held before is dropped. Refused while the player is not on the server.
     *
     * @param heights whether each shape has a bottom and a top, which the editor shows as handles of their own
     */
    record EditAreas(PlayerId player, String world, boolean heights, List<AreaShape> shapes) implements SmpRequest {

        public EditAreas {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(world, "world");
            shapes = List.copyOf(shapes);
        }
    }

    /**
     * Acts on the draft of the admin's player's area editor and answers with the draft as it is after the step.
     * Supports ID-bound {@link Step#OPEN}, {@link Step#ADD}, {@link Step#READ}, and {@link Step#CLOSE}.
     */
    record AreaDraft(
            PlayerId player,
            AreaDraft.Step step,
            String name,
            @Nullable String draftId,
            @Nullable String opId,
            @Nullable Long expectedRevision,
            @Nullable String requestId,
            @Nullable String purpose,
            @Nullable String mode,
            @Nullable String world,
            @Nullable Boolean heights,
            @Nullable List<AreaShape> shapes)
            implements SmpRequest {

        public AreaDraft {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(step, "step");
            Objects.requireNonNull(name, "name");
            shapes = shapes == null ? null : List.copyOf(shapes);
        }

        /** Legacy 3-argument constructor for simple ADD/READ/CLOSE without a draft ID. */
        public AreaDraft(final PlayerId player, final AreaDraft.Step step, final String name) {
            this(player, step, name, null, null, null, null, null, null, null, null, null);
        }

        /** Opens an ID-bound area editor session with explicit purpose, mode and initial shapes. */
        public static AreaDraft open(
                final PlayerId player,
                final @Nullable String requestId,
                final String purpose,
                final String mode,
                final String world,
                final boolean heights,
                final List<AreaShape> shapes) {
            return new AreaDraft(
                    player,
                    AreaDraft.Step.OPEN,
                    "",
                    null,
                    null,
                    null,
                    requestId,
                    Objects.requireNonNull(purpose, "purpose"),
                    Objects.requireNonNull(mode, "mode"),
                    Objects.requireNonNull(world, "world"),
                    heights,
                    List.copyOf(shapes));
        }

        /** Creates a step against an existing or probed area draft. */
        public static AreaDraft step(
                final PlayerId player,
                final AreaDraft.Step step,
                final String name,
                final @Nullable String draftId,
                final @Nullable String opId,
                final @Nullable Long expectedRevision) {
            return new AreaDraft(
                    player, step, name, draftId, opId, expectedRevision, null, null, null, null, null, null);
        }

        /** What a draft step does. */
        public enum Step {
            /** Starts an ID-bound area editor session and returns its metadata. */
            OPEN,
            /** Adds a shape around the player. */
            ADD,
            /** Reads the current draft or probes for an active one. */
            READ,
            /** Takes the editor away and drops the draft when the revision matches. */
            CLOSE
        }

        /** The draft outcome, metadata, revision and shapes returned in {@code smp_inbox.outcome}. */
        public record Answer(
                String status,
                @Nullable String draftId,
                @Nullable String purpose,
                @Nullable String mode,
                String world,
                boolean heights,
                long revision,
                List<AreaShape> shapes,
                @Nullable String activeMode,
                @Nullable String playerWorld) {

            public Answer {
                status = status == null ? "ok" : status;
                world = world == null ? "" : world;
                shapes = shapes == null ? List.of() : List.copyOf(shapes);
            }

            /** Legacy 2-argument constructor returning an active {@code ok} draft snapshot. */
            public Answer(final String world, final List<AreaShape> shapes) {
                this("ok", null, null, null, Objects.requireNonNull(world, "world"), false, 1L, shapes, null, null);
            }

            /** Returns a non-ok area draft protocol outcome without shapes. */
            public static Answer statusOnly(
                    final String status,
                    final @Nullable String draftId,
                    final @Nullable String activeMode,
                    final @Nullable String playerWorld) {
                return new Answer(status, draftId, null, null, "", false, 0L, List.of(), activeMode, playerWorld);
            }
        }
    }

    /**
     * Starts spawn exception capture for the admin's player with {@code entries} as the initial draft.
     * Refused while the player is not on the server or already holds an active capture session.
     */
    record EditSpawnExceptions(PlayerId player, List<SpawnExceptionBlock> entries) implements SmpRequest {

        public EditSpawnExceptions {
            Objects.requireNonNull(player, "player");
            entries = List.copyOf(entries);
        }
    }

    /**
     * Opens, reads or closes the admin's spawn exception capture draft and answers with its entries and status.
     */
    record SpawnExceptionDraft(
            PlayerId player,
            SpawnExceptionDraft.Step step,
            @Nullable String draftId,
            @Nullable String opId,
            @Nullable Long expectedRevision,
            @Nullable String requestId,
            @Nullable String areasFingerprint,
            @Nullable List<SpawnExceptionBlock> entries)
            implements SmpRequest {

        public SpawnExceptionDraft {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(step, "step");
            entries = entries == null ? null : List.copyOf(entries);
        }

        /** Legacy 2-argument constructor for simple READ/CLOSE without a draft ID. */
        public SpawnExceptionDraft(final PlayerId player, final SpawnExceptionDraft.Step step) {
            this(player, step, null, null, null, null, null, null);
        }

        /** Opens an ID-bound spawn exception capture session gated by {@code areasFingerprint}. */
        public static SpawnExceptionDraft open(
                final PlayerId player,
                final @Nullable String requestId,
                final @Nullable String areasFingerprint,
                final List<SpawnExceptionBlock> entries) {
            return new SpawnExceptionDraft(
                    player,
                    SpawnExceptionDraft.Step.OPEN,
                    null,
                    null,
                    null,
                    requestId,
                    areasFingerprint,
                    List.copyOf(entries));
        }

        /** Reads or closes an existing or probed spawn exception capture session. */
        public static SpawnExceptionDraft step(
                final PlayerId player,
                final SpawnExceptionDraft.Step step,
                final @Nullable String draftId,
                final @Nullable String opId,
                final @Nullable Long expectedRevision) {
            return new SpawnExceptionDraft(player, step, draftId, opId, expectedRevision, null, null, null);
        }

        /** What a spawn exception draft step does. */
        public enum Step {
            /** Starts an ID-bound capture session gated by applied protected areas. */
            OPEN,
            /** Reads the current draft or probes for an active session. */
            READ,
            /** Ends the session when the revision matches and returns the draft. */
            CLOSE
        }

        /** The outcome, metadata, revision and blocks currently selected in the draft. */
        public record Answer(
                String status,
                @Nullable String draftId,
                long revision,
                List<SpawnExceptionBlock> entries,
                @Nullable String activeMode) {

            public Answer {
                status = status == null ? "ok" : status;
                entries = entries == null ? List.of() : List.copyOf(entries);
            }

            /** Legacy 1-argument constructor returning an {@code ok} snapshot. */
            public Answer(final List<SpawnExceptionBlock> entries) {
                this("ok", null, 1L, entries, null);
            }

            /** Returns a non-ok spawn exception protocol outcome without entries. */
            public static Answer statusOnly(
                    final String status, final @Nullable String draftId, final @Nullable String activeMode) {
                return new Answer(status, draftId, 0L, List.of(), activeMode);
            }
        }
    }

    /**
     * Sends an exact main resource pack and optional map pack to eligible players on the SMP.
     * Each player stands still and takes no damage while loading, keyed by offer-specific protocol UUIDs.
     *
     * @param sha1 the SHA-1 of the main pack zip in lower-case hex
     * @param mapUrl the map pack's URL, or {@code null} with {@code mapSha1} when no map pack is included
     */
    record SendPack(
            String url,
            String sha1,
            @Nullable String mapUrl,
            @Nullable String mapSha1,
            @Nullable UUID offerId,
            @Nullable UUID mainProtocolId,
            @Nullable UUID mapProtocolId,
            @Nullable UUID targetGeneration,
            @Nullable Instant deadline,
            @Nullable Integer effectVersion)
            implements SmpRequest {

        public SendPack {
            Objects.requireNonNull(url, "url");
            requireSha1(sha1);
            if ((mapUrl == null) != (mapSha1 == null)) {
                throw new IllegalArgumentException("a map pack has both a URL and a SHA-1, or neither");
            }
            if (mapSha1 != null) {
                requireSha1(mapSha1);
            }
            if (offerId != null) {
                Objects.requireNonNull(mainProtocolId, "mainProtocolId");
                Objects.requireNonNull(deadline, "deadline");
                if ((mapUrl == null) != (mapProtocolId == null)) {
                    throw new IllegalArgumentException("a map pack offer needs a map protocol id");
                }
            }
        }

        /** Legacy 4-argument constructor without offer binding metadata. */
        public SendPack(
                final String url, final String sha1, final @Nullable String mapUrl, final @Nullable String mapSha1) {
            this(url, sha1, mapUrl, mapSha1, null, null, null, null, null, null);
        }

        private static void requireSha1(final @Nullable String sha1) {
            if (sha1 == null || !sha1.matches("[0-9a-f]{40}")) {
                throw new IllegalArgumentException("a pack's SHA-1 is 40 lower-case hex characters, not " + sha1);
            }
        }
    }
}
