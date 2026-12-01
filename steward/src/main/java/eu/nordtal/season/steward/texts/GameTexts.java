package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the game panels: the Hunger Games round, the milestones and the game settings. */
@Name("Games")
public interface GameTexts {

    @Name("Round")
    MessageRef round();

    @Name("No round")
    MessageRef noRound();

    @Name("Registered")
    MessageRef registered(@Arg("count") @Example("14") int count);

    @Name("Counting down")
    MessageRef countingDown();

    @Name("Running")
    MessageRef running();

    @Name("Start round")
    MessageRef startRound();

    @Name("Start question")
    MessageRef startAsk(@Arg("anyway") boolean anyway);

    @Name("No way back")
    MessageRef noWayBack();

    @Name("Start")
    MessageRef start(@Arg("anyway") boolean anyway);

    @Name("Track")
    MessageRef track();

    @Name("No track")
    MessageRef noTrack();

    @Name("Milestones")
    MessageRef milestones();

    @Name("Unlock question")
    MessageRef unlockAsk(@Arg("name") @Example("The Nether") String name);

    @Name("Unlock")
    MessageRef unlock();

    @Name("Unlocked")
    MessageRef unlocked(@Arg("at") @Example("23 Oct 2026") String at);

    @Name("Active")
    MessageRef active();

    @Name("Locked")
    MessageRef locked();

    @Name("Objectives")
    MessageRef tasks(@Arg("finished") @Example("2") int finished, @Arg("total") @Example("5") int total);

    @Name("Progress")
    MessageRef progress(@Arg("name") @Example("The Nether") String name);

    @Name("Done at")
    MessageRef doneAt(@Arg("at") @Example("23 Oct 2026") String at);

    @Name("Complete question")
    MessageRef completeAsk(@Arg("name") @Example("Mine 64 diamonds") String name);

    @Name("Complete note")
    MessageRef completeNote(@Arg("amount") @Example("40") int amount, @Arg("target") @Example("64") int target);

    @Name("Reset track")
    MessageRef resetTrack();

    @Name("Reset question")
    MessageRef resetAsk();

    @Name("Reset note")
    MessageRef resetNote();

    @Name("Reset pending")
    MessageRef resetPending();

    @Name("Reason")
    MessageRef reason();

    @Name("Reason placeholder")
    MessageRef reasonPlaceholder();

    @Name("Complete")
    MessageRef complete();

    @Name("Remove question")
    MessageRef removeAsk(@Arg("name") @Example("Mine 64 diamonds") String name);

    @Name("Keep")
    MessageRef keep();

    @Name("Remove it")
    MessageRef removeIt();

    @Name("Move up")
    MessageRef moveUp(@Arg("name") @Example("Mine 64 diamonds") String name);

    @Name("Move down")
    MessageRef moveDown(@Arg("name") @Example("Mine 64 diamonds") String name);

    @Name("Advancement")
    MessageRef advancement();

    @Name("Import from game")
    MessageRef takeIn();

    @Name("Cancel take-in")
    MessageRef cancelTakeIn();

    @Name("Take-in failed")
    MessageRef takeInFailed();

    @Name("Advancements with an award")
    MessageRef awarded(@Arg("count") @Example("192") int count);

    @Name("Aura awarded")
    MessageRef auraAwarded(@Arg("total") @Example("1400") int total);

    @Name("Spins awarded")
    MessageRef spinsAwarded(@Arg("total") @Example("40") int total);

    @Name("No awards")
    MessageRef noAwards();

    @Name("Aura of")
    MessageRef auraOf(@Arg("name") @Example("The Nether") String name);

    @Name("Spins of")
    MessageRef spinsOf(@Arg("name") @Example("The Nether") String name);

    @Name("Numbered area")
    MessageRef areaNumbered(@Arg("index") @Example("2") int index);

    @Name("No world")
    MessageRef noWorld();

    @Name("Take my position")
    MessageRef takePosition();

    @Name("Take the block I look at")
    MessageRef takeBlock();

    @Name("Take a corner")
    MessageRef takeCorner(@Arg("index") @Example("1") int index);

    @Name("Cancel taking a position")
    MessageRef cancelTakePosition();

    @Name("Position not taken")
    MessageRef takePositionFailed();

    @Name("Edit areas in the game")
    MessageRef editAreas();

    @Name("Areas being edited")
    MessageRef editingAreas();

    @Name("World of the areas")
    MessageRef areaWorld();

    @Name("Name of a new polygon")
    MessageRef polygonName();

    @Name("New polygon")
    MessageRef newPolygon();

    @Name("Save the area draft")
    MessageRef saveAreas();

    @Name("Discard the area draft")
    MessageRef discardAreas();

    @Name("Area draft failed")
    MessageRef areaDraftFailed();

    @Name("Area near the map edge")
    MessageRef areaNearEdge(
            @Arg("name") @Example("Spawn") String name,
            @Arg("distance") @Example("120") int distance,
            @Arg("margin") @Example("160") int margin);

    @Name("Corner")
    MessageRef corner(@Arg("index") @Example("1") int index);

    @Name("Height")
    MessageRef height();

    @Name("Span")
    MessageRef span(@Arg("from") @Example("64") String from, @Arg("to") @Example("80") String to);

    @Name("Waiting for game")
    MessageRef captureWaiting();

    /** The slots an item's attribute applies in, as the game names them. */
    enum ItemSlot {
        MAINHAND,
        OFFHAND,
        HAND,
        HEAD,
        CHEST,
        LEGS,
        FEET,
        ARMOR,
        BODY,
        SADDLE
    }
}
