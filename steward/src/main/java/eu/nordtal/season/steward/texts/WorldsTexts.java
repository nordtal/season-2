package eu.nordtal.season.steward.texts;

import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the worlds topic: its world names, extra worlds and required datapacks. */
@Name("Worlds")
public interface WorldsTexts {

    @Name("World name refused")
    MessageRef worldName();

    @Name("World name is a core world")
    MessageRef coreWorld(@Arg("name") @Example("nordtal_nether") String name);

    @Name("No other worlds reported")
    MessageRef noOtherWorlds();

    @Name("Worlds from an earlier export")
    MessageRef worldsFrom(@Arg("date") @Example("5 Dec 2026, 12:00") String date);

    @Name("Loaded worlds unavailable")
    MessageRef worldsUnavailable();

    @Name("Removed world still in use")
    MessageRef removedInUse(
            @Arg("world") @Example("event_arena") String world,
            @Arg("count") @Example("1") int count,
            @Arg("where") @Example("Duels arena") String where);

    @Name("Pack name has unusual whitespace")
    MessageRef packSpace();

    @Name("Pack not enabled on SMP")
    MessageRef packMissing();

    @Name("Packs not enabled on SMP")
    MessageRef packsMissing(@Arg("packs") @Example("Incendium, Nullscape") String packs);

    @Name("Packs from an earlier export")
    MessageRef packsFrom(@Arg("date") @Example("5 Dec 2026, 12:00") String date);

    @Name("No pack export yet")
    MessageRef packsUnknown();

    @Name("Export lists no pack")
    MessageRef packsNone();

    @Name("Datapacks unavailable")
    MessageRef packsUnavailable();

    @Name("Retry loading catalogue")
    MessageRef retry();

    @Name("Missing datapacks confirmation title")
    MessageRef saveMissingPacksTitle();

    @Name("Missing datapacks confirmation message")
    MessageRef saveMissingPacksBody(
            @Arg("count") @Example("1") int count, @Arg("packs") @Example("Nullscape") String packs);

    @Name("Save anyway")
    MessageRef saveAnyway();
}
