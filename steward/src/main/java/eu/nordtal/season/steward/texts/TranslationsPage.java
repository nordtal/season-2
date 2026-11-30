package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the Translations page, which lists every text by area and section and has a filter and a search. */
@Name("Translations")
public interface TranslationsPage {

    @Name("Group")
    MessageRef group(@Arg("group") Group group);

    @Name("Service filter")
    MessageRef service();

    @Name("All services")
    MessageRef allServices();

    @Name("Search")
    MessageRef search();

    @Name("Shown in")
    MessageRef shownIn();

    @Name("No texts")
    MessageRef none();

    @Name("No item open")
    MessageRef noneOpen();

    @Name("Areas")
    MessageRef areas();

    @Name("Not translated")
    MessageRef untranslated();

    @Name("Uses count")
    MessageRef usesCount(@Arg("count") @Example("2") int count);

    @Name("Used in")
    MessageRef usedIn();

    @Name("Open a block")
    MessageRef openBlock();

    @Name("Shared parts")
    MessageRef sharedParts();

    @Name("Steward scope")
    MessageRef stewardScope();

    @Name("Surface filter label")
    MessageRef surfaceLabel();

    @Name("Kind filter")
    MessageRef kind(@Arg("kind") ItemKind kind);

    @Name("Kind filter label")
    MessageRef kindLabel();

    @Name("Status filter")
    MessageRef status(@Arg("status") ItemStatus status);

    @Name("Status filter label")
    MessageRef statusLabel();

    @Name("Clear filters")
    MessageRef clearFilters();

    @Name("Item count")
    MessageRef count(@Arg("count") @Example("298") int count);

    @Name("Open list")
    MessageRef openList();

    @Name("Preview")
    MessageRef preview();

    @Name("Editor")
    MessageRef editor();

    @Name("Live preview")
    MessageRef livePreview();

    @Name("Save and next")
    MessageRef saveAndNext();

    @Name("Shortcut search")
    MessageRef shortcutSearch();

    @Name("Shortcut next item")
    MessageRef shortcutNext();

    @Name("Shortcut previous item")
    MessageRef shortcutPrevious();

    @Name("Shortcut edit item")
    MessageRef shortcutEdit();

    @Name("Shortcut save and next")
    MessageRef shortcutSaveNext();

    @Name("Shortcut back to list")
    MessageRef shortcutBack();

    /** What kind of translation item a filter chip selects. */
    enum ItemKind {
        TEXT,
        DOCUMENT,
        BLOCK
    }

    /** Which translation status a filter chip selects. */
    enum ItemStatus {
        CHANGED,
        MISSING,
        IDENTICAL,
        FALLEN_BACK,
        DRAFT
    }

    /** The place where a text appears, or the building blocks. */
    enum Group {
        GAME,
        DISCORD,
        STEWARD,
        VALUES
    }
}
