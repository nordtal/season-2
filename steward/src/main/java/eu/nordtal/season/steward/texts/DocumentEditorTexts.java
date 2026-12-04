package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.document.DocumentMerge;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the editor that opens beside a Discord document's card on the Translations page. */
@Name("Document editor")
public interface DocumentEditorTexts {

    @Name("Part")
    MessageRef part(@Arg("part") Part part);

    @Name("Add a part")
    MessageRef add();

    @Name("Add inside embed")
    MessageRef addInsideEmbed();

    @Name("Add a top-level part")
    MessageRef addTopLevel();

    @Name("A slot the code fills")
    MessageRef slot(@Arg("slot") @Example("welcome") String slot);

    @Name("Code mark")
    MessageRef code();

    @Name("Required by the code")
    MessageRef required();

    @Name("Move up")
    MessageRef moveUp();

    @Name("Move down")
    MessageRef moveDown();

    @Name("Remove")
    MessageRef remove();

    @Name("Accent")
    MessageRef accent();

    @Name("Clear accent")
    MessageRef clearAccent();

    @Name("Line style")
    MessageRef style(@Arg("style") Style style);

    @Name("Add a line")
    MessageRef addLine();

    @Name("Add a text block")
    MessageRef addText();

    @Name("Shown when")
    MessageRef when(@Arg("of") Of of);

    @Name("Add condition")
    MessageRef addCondition();

    @Name("Preview paused")
    MessageRef previewPaused();

    @Name("Condition")
    MessageRef condition(@Arg("condition") Condition condition);

    @Name("Constant")
    MessageRef constant();

    @Name("Image")
    MessageRef image();

    @Name("Upload")
    MessageRef upload();

    @Name("Add an image")
    MessageRef addImage();

    @Name("Label")
    MessageRef label();

    @Name("Placeholder")
    MessageRef placeholder();

    @Name("Option line")
    MessageRef option();

    @Name("Link")
    MessageRef link();

    @Name("Add a link button")
    MessageRef addLink();

    @Name("Beside")
    MessageRef beside(@Arg("part") Beside beside);

    @Name("Second language")
    MessageRef language();

    @Name("Component count")
    MessageRef components(@Arg("count") @Example("12") int count, @Arg("most") @Example("40") int most);

    @Name("Changed by an admin")
    MessageRef changed();

    @Name("English only")
    MessageRef englishOnly();

    @Name("Why English only")
    MessageRef englishOnlyNote();

    @Name("Release changed")
    MessageRef outdated();

    @Name("Compare with packaged")
    MessageRef comparePackaged();

    @Name("Hide comparison")
    MessageRef hideComparison();

    @Name("Reset to packaged")
    MessageRef resetPackaged();

    @Name("Keep my version")
    MessageRef keepVersion();

    @Name("Dismiss")
    MessageRef dismiss();

    @Name("Packaged and saved")
    MessageRef version(@Arg("version") Version version);

    @Name("Adapted to the release")
    MessageRef adaptations();

    @Name("One adaptation to the release")
    MessageRef adapted(@Arg("change") DocumentMerge.Change change);

    @Name("Save")
    MessageRef save();

    @Name("Discard")
    MessageRef discard();

    @Name("Saved")
    MessageRef saved(@Arg("document") @Example("rules") String document);

    @Name("Versions")
    MessageRef versions();

    @Name("Restore")
    MessageRef restore();

    @Name("Restore")
    MessageRef restoreDiscard();

    @Name("Live version")
    MessageRef live();

    @Name("Error count")
    MessageRef errorCount(@Arg("count") @Example("2") int count);

    /** A kind of part, as {@code Part.Type} names it. */
    enum Part {
        CONTAINER,
        TEXT,
        SECTION,
        SEPARATOR,
        GALLERY,
        FILE,
        ROW,
        LANGUAGES
    }

    /** How a line stands out, {@code PLAIN} for none. */
    enum Style {
        PLAIN,
        TITLE,
        HEADING
    }

    /** What a condition shows or hides. */
    enum Of {
        PART,
        LINE,
        ITEM
    }

    /** When a part, a line or a button shows. */
    enum Condition {
        ALWAYS,
        SET,
        UNSET,
        EQUALS
    }

    /** What stands beside a section's text blocks. */
    enum Beside {
        BUTTON,
        THUMBNAIL
    }

    enum Version {
        PACKAGED,
        SAVED
    }
}
