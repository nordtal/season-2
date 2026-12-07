package eu.nordtal.season.steward.texts;

import eu.nordtal.season.database.setting.SettingRule;
import eu.nordtal.season.messages.MessageRef;
import eu.nordtal.season.messages.spec.Arg;
import eu.nordtal.season.messages.spec.Name;
import eu.nordtal.season.messages.value.Example;

/** The texts of the settings and translations editor for files, fields, texts, and the list and reference controls. */
@Name("Settings")
public interface SettingsEditor {

    @Name("Applies after a restart")
    MessageRef appliesAfterRestart();

    @Name("Plugin files")
    MessageRef pluginFiles();

    @Name("Files")
    MessageRef files();

    @Name("No files")
    MessageRef noFiles();

    @Name("Back to the files")
    MessageRef backToFiles();

    @Name("No such file")
    MessageRef noSuchFile();

    @Name("Not readable")
    MessageRef notReadable();

    @Name("Read-only")
    MessageRef readOnly();

    @Name("Wrap lines")
    MessageRef lineWrap();

    @Name("Syntax error")
    MessageRef syntaxError();

    @Name("Syntax errors")
    MessageRef syntaxErrors(@Arg("count") @Example("2") int count);

    @Name("Changed")
    MessageRef changed();

    @Name("Changed settings of a topic")
    MessageRef changedCount(@Arg("count") @Example("3") int count);

    @Name("No match")
    MessageRef noMatch();

    @Name("Back to the top")
    MessageRef backToTop();

    @Name("Texts saved")
    MessageRef textsSaved(@Arg("count") @Example("3") int count);

    @Name("Settings saved")
    MessageRef settingsSaved(@Arg("count") @Example("3") int count);

    @Name("Not of the field's type")
    MessageRef notOfType(@Arg("expected") StewardTexts.Expected expected);

    @Name("A broken rule")
    MessageRef breach(
            @Arg("setting") @Example("Duel kits") String setting,
            @Arg("rule") @Example("most-entries") SettingRule rule,
            @Arg("value") @Example("5") String value);

    @Name("No worlds reported")
    MessageRef noWorlds(@Arg("service") @Example("smp") String service);

    @Name("No game data published")
    MessageRef noGameData();

    @Name("File saved")
    MessageRef fileSaved(@Arg("file") @Example("server.properties") String file);

    @Name("Not in bundle")
    MessageRef notInBundle();

    @Name("Undo")
    MessageRef undo();

    @Name("Reset to packaged")
    MessageRef resetToPackaged();

    @Name("Refused")
    MessageRef refused(@Arg("problem") @Example("view-distance must be between 2 and 32") String problem);

    @Name("Environment override")
    MessageRef envOverride();

    @Name("Environment override with variable")
    MessageRef envOverrideVar(@Arg("variable") @Example("NORDTAL_SMP_VIEW_DISTANCE") String variable);

    @Name("Environment override with variable and saved value")
    MessageRef envOverrideSaved(
            @Arg("variable") @Example("NORDTAL_SMP_VIEW_DISTANCE") String variable,
            @Arg("saved") @Example("10") String saved);

    @Name("Environment override tip")
    MessageRef envOverrideTip();

    @Name("Environment override variable tip")
    MessageRef envOverrideVarTip(@Arg("variable") @Example("NORDTAL_SMP_VIEW_DISTANCE") String variable);

    @Name("Environment override saved value tip")
    MessageRef envOverrideSavedTip(
            @Arg("variable") @Example("NORDTAL_SMP_VIEW_DISTANCE") String variable,
            @Arg("saved") @Example("10") String saved);

    @Name("Environment override badge")
    MessageRef envShort();

    @Name("Environment overrides of a group")
    MessageRef envPinnedCount(@Arg("count") @Example("2") int count);

    @Name("Pinned by environment variable")
    MessageRef pinned(@Arg("variable") @Example("NORDTAL_SMP_WORLDS_WORLD_NETHER") String variable);

    @Name("Pick a colour")
    MessageRef pickColour();

    @Name("Preview")
    MessageRef preview(@Arg("shown") boolean shown);

    @Name("Preview on")
    MessageRef previewOn();

    @Name("No colour")
    MessageRef noColour();

    @Name("Add to")
    MessageRef addTo(@Arg("what") @Example("Rewards") String what);

    @Name("None")
    MessageRef none();

    @Name("Search in")
    MessageRef searchIn(@Arg("what") @Example("Rewards") String what);

    @Name("Search")
    MessageRef search();

    @Name("Clear the search")
    MessageRef clearSearch();

    @Name("Filters")
    MessageRef filters();

    @Name("All")
    MessageRef all();

    @Name("Every tag")
    MessageRef everyTag();

    @Name("Tag")
    MessageRef tag();

    @Name("Add")
    MessageRef add();

    @Name("Add entry")
    MessageRef addEntry();

    @Name("Add region")
    MessageRef addCountry();

    @Name("Invalid time")
    MessageRef invalidTime();

    @Name("Invalid colour")
    MessageRef invalidColour();

    @Name("Invalid euros")
    MessageRef invalidEuros();

    @Name("Choose an option")
    MessageRef chooseOne();

    @Name("Choose a reference")
    MessageRef chooseWhat(@Arg("what") @Example("Item") String what);

    @Name("Details for a reference")
    MessageRef detailsFor(@Arg("name") @Example("Oak Log") String name);

    @Name("Clear selection")
    MessageRef clearChoice();

    @Name("Unknown game reference")
    MessageRef unknownReference(
            @Arg("id") @Example("minecraft:gone") String id, @Arg("registry") @Example("item") String registry);

    @Name("Game registry label")
    MessageRef referenceRegistry(@Arg("registry") GameRegistry registry);

    /** Minecraft registries whose entries Steward resolves and explains. */
    enum GameRegistry {
        ITEM,
        BLOCK,
        ENTITY_TYPE,
        ADVANCEMENT,
        STATISTIC,
        ENCHANTMENT,
        BIOME,
        MOB_EFFECT,
        SOUND_EVENT,
        DAMAGE_TYPE
    }
}
