package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the settings kit and of the dedicated settings topics built on it. */
@Name("Settings kit")
public interface SettingsKit {

    @Name("Topic gameplay")
    MessageRef topicGameplay();

    @Name("Topic awards")
    MessageRef topicAwards();

    @Name("Topic border")
    MessageRef topicBorder();

    @Name("Section world")
    MessageRef sectionWorld();

    @Name("Section play")
    MessageRef sectionPlay();

    @Name("Section rewards")
    MessageRef sectionRewards();

    @Name("Section appearance")
    MessageRef sectionAppearance();

    @Name("Section season")
    MessageRef sectionSeason();

    @Name("Section service")
    MessageRef sectionService();

    @Name("Reset")
    MessageRef reset(@Arg("setting") @Example("Top speed") String setting);

    @Name("Restart band")
    MessageRef restartBand(@Arg("service") @Example("SMP") String service);

    @Name("Not published")
    MessageRef notPublished(@Arg("service") @Example("SMP") String service);

    @Name("Duplicate")
    MessageRef duplicate(@Arg("name") @Example("Spawn") String name);

    @Name("Position")
    MessageRef position();

    @Name("Row actions")
    MessageRef rowActions();

    @Name("Plan view")
    MessageRef planView();

    @Name("Plan zoom in")
    MessageRef planZoomIn();

    @Name("Plan zoom out")
    MessageRef planZoomOut();

    @Name("Plan fit")
    MessageRef planFit();

    @Name("Plan corner")
    MessageRef planCorner(
            @Arg("index") @Example("2") int index,
            @Arg("area") @Example("Spawn") String area,
            @Arg("x") @Example("120") int x,
            @Arg("z") @Example("-340") int z);

    @Name("Unit aura")
    MessageRef unitAura();

    @Name("Unit hours")
    MessageRef unitHours();

    @Name("Unit blocks")
    MessageRef unitBlocks();

    @Name("Unit blocks per second")
    MessageRef unitBlocksPerSecond();

    @Name("Unit blocks per second squared")
    MessageRef unitBlocksPerSecondSquared();

    @Name("Unit degrees")
    MessageRef unitDegrees();

    @Name("Gameplay deaths")
    MessageRef gameplayDeaths();

    @Name("Gameplay rails")
    MessageRef gameplayRails();

    @Name("Gameplay tunnel miner")
    MessageRef gameplayTunnelMiner();

    @Name("Gameplay set station")
    MessageRef gameplaySetStation();

    @Name("Gameplay add board")
    MessageRef gameplayAddBoard();

    @Name("Gameplay no boards")
    MessageRef gameplayNoBoards();

    @Name("Gameplay board at")
    MessageRef gameplayBoardAt(
            @Arg("world") @Example("nordtal") String world,
            @Arg("x") @Example("120") double x,
            @Arg("y") @Example("64") double y,
            @Arg("z") @Example("-340") double z);

    @Name("Border vanilla")
    MessageRef borderVanilla();

    @Name("Border wall")
    MessageRef borderWall(@Arg("world") @Example("nordtal") String world);

    @Name("Border plan")
    MessageRef borderPlan(@Arg("world") @Example("nordtal") String world);

    @Name("Border add world")
    MessageRef borderAddWorld();

    @Name("Border no worlds")
    MessageRef borderNoWorlds();

    @Name("Border add area")
    MessageRef borderAddArea();

    @Name("Border corners")
    MessageRef borderCorners(@Arg("count") @Example("4") int count);

    @Name("Border no corners")
    MessageRef borderNoCorners();

    @Name("Border add corners")
    MessageRef borderAddCorners();

    @Name("Border corner axis")
    MessageRef borderCornerAxis(@Arg("index") @Example("2") int index, @Arg("axis") @Example("X") String axis);
}
