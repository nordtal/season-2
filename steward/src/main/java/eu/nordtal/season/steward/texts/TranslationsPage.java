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

    @Name("Search")
    MessageRef search();

    @Name("Shown in")
    MessageRef shownIn();

    @Name("No texts")
    MessageRef none();

    @Name("No item open")
    MessageRef noneOpen();

    @Name("Uses count")
    MessageRef usesCount(@Arg("count") @Example("2") int count);

    @Name("Used in")
    MessageRef usedIn();

    @Name("Open a block")
    MessageRef openBlock();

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

    @Name("Checking the text")
    MessageRef checking();

    @Name("Show all")
    MessageRef showAll();

    @Name("Clear filters")
    MessageRef clearFilters();

    @Name("Filters")
    MessageRef filters();

    @Name("Scope all")
    MessageRef scopeAll();

    @Name("Scope texts")
    MessageRef scopeTexts();

    @Name("Scope blocks")
    MessageRef scopeBlocks();

    @Name("Item count")
    MessageRef count(@Arg("count") @Example("298") int count);

    @Name("Open list")
    MessageRef openList();

    @Name("Preview")
    MessageRef preview();

    @Name("Resize list pane")
    MessageRef resizeList();

    @Name("Resize preview pane")
    MessageRef resizePreview();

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

    @Name("New building block")
    MessageRef newBlock();

    @Name("Custom building block")
    MessageRef customBlock();

    @Name("Building block key")
    MessageRef blockKey();

    @Name("Building block name")
    MessageRef blockName();

    @Name("Building block placeholders")
    MessageRef blockParameters();

    @Name("Add building block placeholder")
    MessageRef addParameter();

    @Name("Placeholder name")
    MessageRef parameterName();

    @Name("Placeholder kind")
    MessageRef parameterKind();

    @Name("Placeholder example")
    MessageRef parameterExample();

    @Name("Building block impact")
    MessageRef blockImpact();

    @Name("No building block impact")
    MessageRef blockImpactNone();

    @Name("Before")
    MessageRef blockImpactBefore();

    @Name("After")
    MessageRef blockImpactAfter();

    @Name("Delete building block")
    MessageRef blockDelete();

    @Name("Delete building block title")
    MessageRef blockDeleteConfirm(@Arg("block") @Example("snippets.notice") String block);

    @Name("Delete building block detail")
    MessageRef blockDeleteDetail();

    @Name("Building block deleted")
    MessageRef blockDeleted(@Arg("block") @Example("snippets.notice") String block);

    @Name("Building block saved")
    MessageRef blockSaved(@Arg("block") @Example("snippets.notice") String block);

    @Name("Building block in use")
    MessageRef blockInUse(@Arg("count") @Example("3") int count);

    @Name("Building block uses being checked")
    MessageRef blockChecking();

    @Name("Building block edit breaks a user")
    MessageRef blockBreaks(
            @Arg("consumer") @Example("Welcome") String consumer,
            @Arg("language") @Example("DE") String language,
            @Arg("issue") @Example("{name} is not a placeholder of this text.") String issue);

    @Name("Building block edit is broken")
    MessageRef blockBroken(@Arg("issue") @Example("snippets.notice includes itself in en.") String issue);

    @Name("Building block missing in a language")
    MessageRef blockMissingLanguage(@Arg("language") @Example("Deutsch") String language);

    @Name("Building block key invalid")
    MessageRef blockKeyInvalid();

    @Name("Building block name required")
    MessageRef blockNameRequired();

    @Name("Building block English required")
    MessageRef blockEnglishRequired();

    @Name("Announcement reference")
    MessageRef blockAnnouncement(@Arg("id") @Example("4") long id);

    @Name("Announcement template reference")
    MessageRef blockAnnouncementTemplate(@Arg("id") @Example("4") long id);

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
