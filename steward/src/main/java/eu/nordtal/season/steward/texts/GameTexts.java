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

    @Name("Add milestone")
    MessageRef milestonesAddMilestone();

    @Name("Add objective")
    MessageRef milestonesAddObjective();

    @Name("English name")
    MessageRef milestonesNameEn();

    @Name("German name")
    MessageRef milestonesNameDe();

    @Name("Technical key")
    MessageRef milestonesTechnicalKey();

    @Name("Technical key assigned on save")
    MessageRef milestonesTechnicalKeyAuto();

    @Name("Legacy name fallback note")
    MessageRef milestonesLegacyNameNote();

    @Name("Open Translations")
    MessageRef milestonesOpenTranslations();

    @Name("Pending reload")
    MessageRef milestonesPendingReload();

    @Name("Server reload refused")
    MessageRef milestonesReloadRefused();

    @Name("Live progress unavailable")
    MessageRef milestonesLiveUnavailable();

    @Name("Retry live progress")
    MessageRef milestonesLiveRetry();

    @Name("Unmatched live rows heading")
    MessageRef milestonesUnmatchedSection();

    @Name("Unmatched live rows note")
    MessageRef milestonesUnmatchedNote();

    @Name("Read-only live row notice")
    MessageRef milestonesReadOnlyNotice();

    @Name("Remove stored row reason")
    MessageRef milestonesRemoveStoredReason();

    @Name("Remove unavailable without live read")
    MessageRef milestonesRemoveLiveUnreadReason();

    @Name("Open objective type frozen")
    MessageRef milestonesOpenTypeFrozen();

    @Name("Completed objective editable note")
    MessageRef milestonesCompletedEditableNote();

    @Name("Configured season totals")
    MessageRef milestonesConfiguredTotals();

    @Name("No objectives")
    MessageRef milestonesNoObjectives();

    @Name("Objective progress")
    MessageRef milestonesObjectiveProgress(
            @Arg("amount") @Example("40") int amount, @Arg("target") @Example("64") int target);

    @Name("Completed")
    MessageRef milestonesCompleted();

    @Name("Milestone track list label")
    MessageRef milestonesTrackList();

    @Name("Close milestone details")
    MessageRef milestonesCloseInspector();

    @Name("Participation gate missing")
    MessageRef milestonesParticipationGateMissing();

    @Name("Participation gate multiple")
    MessageRef milestonesParticipationGateMultiple();

    @Name("Unlocked milestone order")
    MessageRef milestonesUnlockedOrder();

    @Name("Consecutive empty milestones")
    MessageRef milestonesConsecutiveEmpty();

    @Name("Border region in use")
    MessageRef milestonesBorderRegionInUse(@Arg("region") @Example("ring-1") String region);

    @Name("Saved key immutable")
    MessageRef milestonesKeyImmutable();

    @Name("Counted blocks subject label")
    MessageRef milestonesSubjectsBlocks();

    @Name("Counted items subject label")
    MessageRef milestonesSubjectsItems();

    @Name("Counted entity types subject label")
    MessageRef milestonesSubjectsEntities();

    @Name("Remove question")
    MessageRef removeAsk(@Arg("name") @Example("Mine 64 diamonds") String name);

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

    @Name("Name of a new area")
    MessageRef polygonName();

    @Name("New area")
    MessageRef newPolygon();

    @Name("Area draft failed")
    MessageRef areaDraftFailed();

    @Name("New area in the game")
    MessageRef newAreaInGame();

    @Name("No areas in this world yet")
    MessageRef noAreasInWorld();

    @Name("Apply to draft")
    MessageRef applyToDraft();

    @Name("Discard game draft")
    MessageRef discardGameDraft();

    @Name("Close game draft")
    MessageRef closeGameDraft();

    @Name("Discard capture")
    MessageRef discardCapture();

    @Name("Create area action")
    MessageRef createAreaAction();

    @Name("Game draft applied")
    MessageRef gameDraftApplied();

    @Name("Game draft still open")
    MessageRef gameDraftStillOpen();

    @Name("Game draft read failed")
    MessageRef gameDraftReadFailed();

    @Name("Game draft close failed")
    MessageRef gameDraftCloseFailed();

    @Name("Game draft locked")
    MessageRef gameDraftLocked();

    @Name("Game draft wrong world")
    MessageRef gameDraftWrongWorld(
            @Arg("playerWorld") @Example("nordtal_nether") String playerWorld,
            @Arg("world") @Example("nordtal") String world);

    @Name("Game draft wrong world existing")
    MessageRef gameDraftWrongWorldExisting(
            @Arg("playerWorld") @Example("nordtal_nether") String playerWorld,
            @Arg("world") @Example("nordtal") String world);

    @Name("Game draft retry")
    MessageRef gameDraftRetry();

    @Name("Game draft changed")
    MessageRef gameDraftChanged();

    @Name("Game draft seed changed")
    MessageRef gameDraftSeedChanged();

    @Name("Game draft other tab")
    MessageRef gameDraftOtherTab(@Arg("world") @Example("nordtal") String world);

    @Name("Game draft other purpose")
    MessageRef gameDraftOtherPurpose(
            @Arg("purpose") @Example("Border") String purpose, @Arg("world") @Example("nordtal") String world);

    @Name("Game draft unidentified")
    MessageRef gameDraftUnidentified(@Arg("world") @Example("nordtal") String world);

    @Name("Game draft open topic")
    MessageRef gameDraftOpenTopic(@Arg("topic") @Example("Border") String topic);

    @Name("Game draft ended")
    MessageRef gameDraftEnded();

    @Name("Game draft live")
    MessageRef gameDraftLive();

    @Name("Game draft height")
    MessageRef gameDraftHeight(@Arg("bottom") @Example("-64") int bottom, @Arg("top") @Example("320") int top);

    @Name("Game draft player")
    MessageRef gameDraftPlayer();

    @Name("Area self intersects")
    MessageRef areaSelfIntersects();

    @Name("Area outside map")
    MessageRef areaOutsideMap(@Arg("x") @Example("-10") int x, @Arg("z") @Example("12000") int z);

    @Name("Area inverted height")
    MessageRef areaInvertedHeight(@Arg("bottom") @Example("120") int bottom, @Arg("top") @Example("60") int top);

    @Name("Game draft hotbar full")
    MessageRef gameDraftHotbarFull();

    @Name("Game draft unloaded world")
    MessageRef gameDraftUnloadedWorld(@Arg("world") @Example("nordtal") String world);

    @Name("Game draft busy")
    MessageRef gameDraftBusy(@Arg("mode") @Example("spawn exception selection") String mode);

    @Name("Game draft close confirm title")
    MessageRef gameDraftCloseConfirmTitle();

    @Name("Game draft close confirm body")
    MessageRef gameDraftCloseConfirmBody(@Arg("world") @Example("nordtal") String world);

    @Name("Game draft discard page title")
    MessageRef gameDraftDiscardPageTitle();

    @Name("Game draft discard page body")
    MessageRef gameDraftDiscardPageBody();

    @Name("Game draft discard page confirm")
    MessageRef gameDraftDiscardPageConfirm();

    @Name("Capture mode label")
    MessageRef captureMode(@Arg("mode") CaptureKind mode);

    @Name("Area purpose label")
    MessageRef areaPurpose(@Arg("purpose") AreaPurpose purpose);

    @Name("Edit collection in the game")
    MessageRef editCollectionInGame(@Arg("collection") @Example("Arenas") String collection);

    @Name("New collection area in the game")
    MessageRef newCollectionAreaInGame(@Arg("collection") @Example("Arenas") String collection);

    @Name("Spawn exceptions save areas first")
    MessageRef spawnExceptionsSaveAreasFirst();

    @Name("Spawn exceptions not applied")
    MessageRef spawnExceptionsNotApplied();

    @Name("Spawn exceptions reload failed")
    MessageRef spawnExceptionsReloadFailed();

    @Name("Spawn exceptions areas changed")
    MessageRef spawnExceptionsAreasChanged();

    @Name("Spawn exceptions locked")
    MessageRef spawnExceptionsLocked();

    @Name("Area near the map edge")
    MessageRef areaNearEdge(
            @Arg("name") @Example("Spawn") String name,
            @Arg("distance") @Example("120") int distance,
            @Arg("margin") @Example("160") int margin);

    @Name("Corner")
    MessageRef corner(@Arg("index") @Example("1") int index);

    @Name("Waiting for game")
    MessageRef captureWaiting();

    @Name("Resource pack")
    MessageRef pack();

    @Name("Map pack")
    MessageRef packMap();

    @Name("Resource pack building")
    MessageRef packBuilding(@Arg("at") @Example("14:30") String at);

    @Name("Resource pack active")
    MessageRef packActive(
            @Arg("size") @Example("12.4 MB") String size, @Arg("at") @Example("23 Oct 2026 14:30") String at);

    @Name("Resource pack built at")
    MessageRef packBuiltAt(@Arg("at") @Example("23 Oct 2026 14:30") String at);

    @Name("Resource pack build failed")
    MessageRef packFailed(@Arg("reason") @Example("missing texture") String reason);

    @Name("Resource pack input error")
    MessageRef packInputError(@Arg("reason") @Example("connection refused") String reason);

    @Name("No resource pack build")
    MessageRef packNone();

    @Name("Try pack build again")
    MessageRef packAgain();

    @Name("Pack build requested")
    MessageRef packAgainSent();

    @Name("Pack build request failed")
    MessageRef packAgainFailed();

    @Name("Apply resource pack")
    MessageRef packSwap();

    @Name("Apply resource pack question")
    MessageRef packSwapAsk();

    @Name("Apply resource pack note")
    MessageRef packSwapNote();

    @Name("Apply resource pack countdown")
    MessageRef packSwapCountdown(@Arg("duration") @Example("30 s") String duration);

    @Name("Apply resource pack map")
    MessageRef packSwapMap();

    @Name("Apply resource pack hold")
    MessageRef packSwapHold();

    @Name("Apply resource pack changed")
    MessageRef packSwapChanged();

    @Name("Apply resource pack lost")
    MessageRef packSwapLost(@Arg("reason") @Example("SMP is not running.") String reason);

    @Name("Apply resource pack published")
    MessageRef packPublished();

    @Name("Apply resource pack shortcut")
    MessageRef packShortcut();

    @Name("Apply resource pack blocked reason")
    MessageRef packBlockReason(@Arg("reason") PackBlockReason reason);

    @Name("Pack offer unresolved heading")
    MessageRef packOfferUnresolved();

    @Name("Pack offer audience unknown")
    MessageRef packOfferAudienceUnknown();

    @Name("Pack offer paused players")
    MessageRef packOfferPausedPlayers(@Arg("count") @Example("2") int count);

    @Name("Pack offer counts")
    MessageRef packOfferCounts(
            @Arg("loaded") @Example("5") int loaded,
            @Arg("sent") @Example("6") int sent,
            @Arg("failed") @Example("1") int failed,
            @Arg("unresolved") @Example("0") int unresolved);

    @Name("Pack offer zero proved")
    MessageRef packOfferZeroProved();

    @Name("Clear pack offer guard")
    MessageRef packOfferResolve();

    @Name("Clear pack offer guard question")
    MessageRef packOfferResolveAsk();

    @Name("Clear pack offer guard note")
    MessageRef packOfferResolveNote();

    @Name("Pack offer guard cleared")
    MessageRef packOfferResolved();

    @Name("Clear pack offer guard failed")
    MessageRef packOfferResolveFailed();

    @Name("Enchantment")
    MessageRef enchantment(@Arg("name") @Example("Sharpness") String name, @Arg("level") @Example("V") String level);

    @Name("Attribute")
    MessageRef attribute(
            @Arg("amount") @Example("+3") String amount, @Arg("attribute") @Example("Attack damage") String attribute);

    @Name("Attribute worn")
    MessageRef attributeWorn(
            @Arg("amount") @Example("+3") String amount,
            @Arg("attribute") @Example("Armor") String attribute,
            @Arg("slot") ItemSlot slot);

    @Name("Unbreakable")
    MessageRef unbreakable();

    @Name("Damaged")
    MessageRef damaged(@Arg("damage") @Example("42") int damage);

    @Name("Dyed")
    MessageRef dyed(@Arg("colour") @Example("#3c44aa") String colour);

    @Name("Item model")
    MessageRef itemModel(@Arg("model") @Example("nordtal:key") String model);

    @Name("Custom model data")
    MessageRef customModelData(@Arg("values") @Example("12") String values);

    @Name("Component")
    MessageRef component(@Arg("name") @Example("Rarity") String name, @Arg("value") @Example("epic") String value);

    @Name("More enchantments")
    MessageRef moreEnchantments(@Arg("count") @Example("2") int count);

    @Name("Item")
    MessageRef item();

    @Name("Kit")
    MessageRef kit();

    @Name("Numbered kit")
    MessageRef kitNumbered(@Arg("index") @Example("2") int index);

    @Name("No kits")
    MessageRef noKits();

    @Name("Kits full")
    MessageRef kitsFull(@Arg("most") @Example("4") int most);

    @Name("No loadout")
    MessageRef noLoadout();

    @Name("Loadout line")
    MessageRef loadoutLine(@Arg("amount") @Example("16") int amount, @Arg("name") @Example("Golden Apple") String name);

    @Name("Item data updated")
    MessageRef itemDataChanged(@Arg("name") @Example("Diamond Sword") String name);

    @Name("Select spawn exceptions")
    MessageRef selectSpawnExceptions();

    @Name("Starting capture")
    MessageRef startingCapture();

    @Name("Selecting spawn exceptions")
    MessageRef selectingSpawnExceptions();

    @Name("Spawn exceptions capture failed")
    MessageRef spawnExceptionsCaptureFailed();

    @Name("Spawn exceptions capture timeout")
    MessageRef spawnExceptionsCaptureTimeout();

    @Name("No spawn exceptions")
    MessageRef noSpawnExceptions();

    @Name("Door")
    MessageRef door();

    @Name("Trapdoor")
    MessageRef trapdoor();

    @Name("Label placeholder")
    MessageRef labelPlaceholder();

    @Name("Side both")
    MessageRef sideBoth();

    @Name("Side none")
    MessageRef sideNone();

    @Name("Side north")
    MessageRef sideNorth();

    @Name("Side south")
    MessageRef sideSouth();

    @Name("Side east")
    MessageRef sideEast();

    @Name("Side west")
    MessageRef sideWest();

    @Name("Side top")
    MessageRef sideTop();

    @Name("Side bottom")
    MessageRef sideBottom();

    /** Active in-game capture mode named when another capture is already open. */
    enum CaptureKind {
        AREA_EDITOR,
        SPAWN_EXCEPTIONS,
        ITEM_TAKE_IN,
        POSITION_TAKE
    }

    /** Area collection purpose named when a draft belongs to another topic or collection. */
    enum AreaPurpose {
        BORDER,
        SPAWN_PROTECTED,
        DUELS_NEGOTIATION,
        DUELS_ARENA
    }

    /** Typed eligibility block reasons for resource pack apply and retry actions. */
    enum PackBlockReason {
        NO_PUBLISHED_PACK,
        BUILD_RUNNING,
        RUN_OPEN,
        AGENT_UNAVAILABLE,
        SMP_NOT_RUNNING,
        SMP_HELD,
        SMP_GENERATION_MISSING,
        SMP_GENERATION_INCOMPATIBLE,
        RECOVERY_GUARD,
        NO_FAILED_BUILD,
        RETRY_QUEUED,
        FAILED_ATTEMPT_SUPERSEDED
    }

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
