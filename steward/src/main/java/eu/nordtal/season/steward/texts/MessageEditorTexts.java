package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Display;
import eu.nordtal.season.messages.spec.Name;

/** The texts of the message editor with its two views, its tools and the fallback override. */
@Name("Message editor")
public interface MessageEditorTexts {

    @Name("As it looks")
    MessageRef asItLooks();

    @Name("Source")
    MessageRef source();

    @Name("A member in a Discord preview")
    MessageRef member();

    @Name("Variant")
    MessageRef variant();

    @Name("Add variant")
    MessageRef addVariant();

    @Name("Remove variant")
    MessageRef removeVariant();

    @Name("A plural's heading")
    MessageRef byNumber();

    @Name("A choice's heading")
    MessageRef byValue();

    @Name("Add case")
    MessageRef addCase();

    @Name("New case")
    MessageRef newCase();

    @Name("A plural's exact number")
    MessageRef exactNumber();

    @Name("Remove case")
    MessageRef removeCase();

    @Name("The number")
    MessageRef theNumber();

    @Name("Empty")
    MessageRef empty();

    @Name("Placeholder")
    MessageRef placeholder();

    @Name("Insert")
    MessageRef insert();

    @Name("Search values and blocks")
    MessageRef searchInsert();

    @Name("Local placeholders section")
    MessageRef sectionLocal();

    @Name("Building blocks section")
    MessageRef sectionBlocks();

    @Name("Button labels section")
    MessageRef sectionSlots();

    @Name("Network and server section")
    MessageRef sectionGlobals();

    @Name("Placed state")
    MessageRef placed();

    @Name("Unused state")
    MessageRef unused();

    @Name("No insert matches")
    MessageRef noMatches();

    @Name("Configure block")
    MessageRef configureBlock();

    @Name("Capitalise first word")
    MessageRef capitalFirst();

    @Name("Custom value")
    MessageRef customValue();

    @Name("Insert block")
    MessageRef insertBlock();

    @Name("Back")
    MessageRef back();

    @Name("Glyph")
    MessageRef glyph();

    @Name("Line break")
    MessageRef lineBreak();

    @Name("Value style")
    MessageRef valueStyle();

    @Name("Default style")
    MessageRef defaultStyle();

    @Name("Colour")
    MessageRef colour();

    @Name("Tone")
    MessageRef tone();

    @Name("Gradient")
    MessageRef gradient();

    @Name("No colour")
    MessageRef noColour();

    @Name("Add colour")
    MessageRef addColour();

    @Name("Remove colour")
    MessageRef removeColour();

    @Name("Hex colour")
    MessageRef hexColour();

    @Name("Bold")
    MessageRef bold();

    @Name("Italic")
    MessageRef italic();

    @Name("Underlined")
    MessageRef underlined();

    @Name("Strikethrough")
    MessageRef strikethrough();

    @Name("Obfuscated")
    MessageRef obfuscated();

    @Name("Code")
    MessageRef code();

    @Name("Clear formatting")
    MessageRef clearFormatting();

    @Name("Hover")
    MessageRef hover();

    @Name("Click")
    MessageRef click();

    @Name("Click value")
    MessageRef clickValue();

    @Name("Open URL")
    MessageRef openUrl();

    @Name("Run command")
    MessageRef runCommand();

    @Name("Suggest command")
    MessageRef suggestCommand();

    @Name("Copy to clipboard")
    MessageRef copyToClipboard();

    @Name("Link")
    MessageRef link();

    @Name("Action")
    MessageRef action();

    @Name("Apply")
    MessageRef apply();

    @Name("Remove")
    MessageRef remove();

    @Name("Fallback used")
    MessageRef fallenBack();

    @Name("Packaged then")
    MessageRef packagedThen();

    @Name("Packaged now")
    MessageRef packagedNow();

    @Name("Override")
    MessageRef override();

    @Name("Edit saved override")
    MessageRef takeOver();

    @Name("Show in game")
    MessageRef showInGame();

    @Name("Send in Discord")
    MessageRef sendInDiscord();

    @Name("Place")
    MessageRef place(@Arg("place") Display place);
}
