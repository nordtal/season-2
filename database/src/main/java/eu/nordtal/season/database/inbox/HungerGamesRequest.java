package eu.nordtal.season.database.inbox;

import eu.nordtal.season.common.id.PlayerId;
import eu.nordtal.season.database.mode.ModeStateStore.Captured;
import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Mode;
import eu.nordtal.season.database.notify.Channel;
import eu.nordtal.season.messages.document.Document;
import eu.nordtal.season.messages.spec.Display;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** A request to the Hunger Games server from another process. Each record is one kind. */
public sealed interface HungerGamesRequest
        permits HungerGamesRequest.StartGame,
                HungerGamesRequest.PreviewMessage,
                HungerGamesRequest.PreviewDocument,
                HungerGamesRequest.CheckSettings,
                HungerGamesRequest.StoreModeState,
                HungerGamesRequest.RemoveStack,
                HungerGamesRequest.OpenInventory {

    InboxTable<HungerGamesRequest> TABLE = InboxTable.of("hunger_games_inbox", Channel.SERVER, HungerGamesRequest.class)
            .withRows(
                    StartGame.class,
                    StoreModeState.class,
                    RemoveStack.class,
                    OpenInventory.class,
                    PreviewMessage.class,
                    PreviewDocument.class);

    /**
     * Starts the registered game.
     *
     * @param confirmed whether the asker has seen the numbers, which a start below the recommended minimum needs
     */
    record StartGame(boolean confirmed) implements HungerGamesRequest {}

    /** Shows a text that an admin tries to the admin's player. Refused while the player is not on the server. */
    record PreviewMessage(
            PlayerId player,
            String key,
            String language,
            String text,
            Display shown,
            String service,
            List<MessagePreview.Example> examples)
            implements HungerGamesRequest {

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
            implements HungerGamesRequest {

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

    /** Tries a change to the settings before Steward saves it. Refused when the server would not start with it. */
    record CheckSettings(SettingsChange change) implements HungerGamesRequest {

        public CheckSettings {
            Objects.requireNonNull(change, "change");
        }
    }

    /** Stores a copy of the state the player holds, so Steward shows it as it is. */
    record StoreModeState(PlayerId player, @Nullable Mode mode) implements HungerGamesRequest {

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
            implements HungerGamesRequest {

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
    record OpenInventory(PlayerId admin, PlayerId player, Container container) implements HungerGamesRequest {

        public OpenInventory {
            Objects.requireNonNull(admin, "admin");
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(container, "container");
        }
    }
}
