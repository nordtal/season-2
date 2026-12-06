package eu.nordtal.season.settings;

import eu.nordtal.season.database.setting.SettingRule;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Pure validation rules for {@code smp/worlds}, shared by SMP and Steward. */
public final class WorldsCheck {

    /** The characters a world name may hold, as Minecraft's resource paths allow them. */
    private static final Pattern WORLD_NAME = Pattern.compile("[a-z0-9_.-]{1,64}");

    /** A control character, or whitespace other than the plain space, which no datapack name holds. */
    private static final Pattern ODD_SPACE =
            Pattern.compile("[\\p{Cntrl}\\p{Z}&&[^ ]]", Pattern.UNICODE_CHARACTER_CLASS);

    private WorldsCheck() {}

    /**
     * Validates core worlds, extra worlds and required datapacks, throwing {@link SettingRefused} on a bad entry.
     * Refuses names Minecraft cannot hold, duplicate core worlds, an extra world repeating a core world, and datapack
     * names with surrounding, control or unusual whitespace.
     */
    public static void check(
            final String worldNordtal,
            final String worldNether,
            final String worldEnd,
            final List<String> extraWorlds,
            final List<String> requiredDatapacks) {
        final Map<String, String> cores = new LinkedHashMap<>();
        cores.put("world-nordtal", worldNordtal);
        cores.put("world-nether", worldNether);
        cores.put("world-end", worldEnd);
        final Set<String> seen = new HashSet<>();
        for (final Map.Entry<String, String> core : cores.entrySet()) {
            checkWorldName(core.getKey(), core.getValue());
            if (!seen.add(core.getValue())) {
                throw new SettingRefused(
                        core.getKey(), SettingRule.UNIQUE, core.getValue(), core.getValue() + " names two core worlds");
            }
        }
        final Set<String> extras = new HashSet<>();
        for (final String extra : extraWorlds) {
            checkWorldName("extra-worlds", extra);
            if (seen.contains(extra)) {
                throw new SettingRefused("extra-worlds", SettingRule.UNIQUE, extra, extra + " is already a core world");
            }
            if (!extras.add(extra)) {
                throw new SettingRefused("extra-worlds", SettingRule.UNIQUE, extra, extra + " is listed twice");
            }
        }
        for (final String pack : requiredDatapacks) {
            if (pack.isEmpty()
                    || !pack.strip().equals(pack)
                    || ODD_SPACE.matcher(pack).find()) {
                throw new SettingRefused(
                        "required-datapacks",
                        SettingRule.VALID,
                        "a datapack name holds no surrounding, control or unusual whitespace");
            }
        }
    }

    private static void checkWorldName(final String setting, final String name) {
        if (!WORLD_NAME.matcher(name).matches() || name.equals(".") || name.equals("..")) {
            throw new SettingRefused(
                    setting,
                    SettingRule.VALID,
                    "a world name uses 1 to 64 of a to z, 0 to 9, underscore, dot and hyphen: " + name);
        }
    }
}
