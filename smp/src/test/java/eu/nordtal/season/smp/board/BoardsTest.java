package eu.nordtal.season.smp.board;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import eu.nordtal.season.packrendering.board.BoardSheet;
import eu.nordtal.season.smp.aura.AuraRow;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BoardsTest {

    @Test
    void boardLocaleNormalizesToGermanOrEnglish() {
        assertEquals(Locale.GERMAN, Boards.boardLocale(Locale.GERMAN));
        assertEquals(Locale.GERMAN, Boards.boardLocale(Locale.GERMANY));
        assertEquals(Locale.ENGLISH, Boards.boardLocale(Locale.ENGLISH));
        assertEquals(Locale.ENGLISH, Boards.boardLocale(Locale.US));
        assertEquals(Locale.ENGLISH, Boards.boardLocale(Locale.FRENCH));
    }

    @Test
    void syncVisibilitySharesOneLocalePoolAndSwitchesOnLanguageChange() {
        final Plugin plugin = fakePlugin();
        final TextDisplay deDisplay = fakeDisplay("de-0");
        final TextDisplay enDisplay = fakeDisplay("en-0");
        final Map<Locale, Boards.Written> pools = Map.of(
                Locale.GERMAN, new Boards.Written(List.of(), List.of(deDisplay)),
                Locale.ENGLISH, new Boards.Written(List.of(), List.of(enDisplay)));

        final FakeViewer germanOne = new FakeViewer();
        final FakeViewer germanTwo = new FakeViewer();
        final FakeViewer englishOne = new FakeViewer();

        Boards.syncVisibility(
                plugin,
                pools,
                Map.of(
                        Locale.GERMAN, List.of(germanOne.player, germanTwo.player),
                        Locale.ENGLISH, List.of(englishOne.player)));

        assertEquals(Set.of(deDisplay), germanOne.visible);
        assertEquals(Set.of(deDisplay), germanTwo.visible);
        assertEquals(Set.of(enDisplay), englishOne.visible);
        assertEquals(1, germanOne.showCalls.get());
        assertEquals(0, germanOne.hideCalls.get());

        // A second pass with unchanged locales sends no extra show or hide calls.
        Boards.syncVisibility(
                plugin,
                pools,
                Map.of(
                        Locale.GERMAN, List.of(germanOne.player, germanTwo.player),
                        Locale.ENGLISH, List.of(englishOne.player)));
        assertEquals(1, germanOne.showCalls.get());
        assertEquals(0, germanOne.hideCalls.get());

        // Switching germanOne to English hides the German pool and shows the English pool.
        Boards.syncVisibility(
                plugin,
                pools,
                Map.of(
                        Locale.GERMAN, List.of(germanTwo.player),
                        Locale.ENGLISH, List.of(englishOne.player, germanOne.player)));
        assertEquals(Set.of(enDisplay), germanOne.visible);
        assertEquals(2, germanOne.showCalls.get());
        assertEquals(1, germanOne.hideCalls.get());
    }

    @Test
    void resolveNameDoesNotCacheUuidFallbackAndUpdatesWhenNameArrives() {
        final UUID id = UUID.fromString("12345678-1234-1234-1234-1234567890ab");
        final Map<UUID, String> cache = new HashMap<>();

        final String fallback = Boards.resolveName(cache, new AuraRow(id, null, 10), null);
        assertEquals("12345678", fallback);
        assertFalse(cache.containsKey(id), "fallback UUID prefix must not be permanently cached");

        final String fromDb = Boards.resolveName(cache, new AuraRow(id, "Alice", 10), null);
        assertEquals("Alice", fromDb);
        assertTrue(cache.containsKey(id));

        assertEquals("Alice", Boards.resolveName(cache, new AuraRow(id, null, 10), null));
        assertEquals("AliceNew", Boards.resolveName(cache, new AuraRow(id, "AliceNew", 15), null));
        assertEquals("AliceNew", cache.get(id));
    }

    @Test
    @SuppressWarnings("ReferenceEquality")
    void configureTextDisplaySetsSheetBrightnessAndDisablesShadow() {
        final AtomicReference<Display.@Nullable Brightness> brightness = new AtomicReference<>();
        final AtomicBoolean shadowed = new AtomicBoolean(true);
        final TextDisplay display = (TextDisplay) Proxy.newProxyInstance(
                TextDisplay.class.getClassLoader(),
                new Class<?>[] {TextDisplay.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setBrightness" -> {
                        brightness.set((Display.Brightness) args[0]);
                        yield null;
                    }
                    case "setShadowed" -> {
                        shadowed.set((Boolean) args[0]);
                        yield null;
                    }
                    case "setVisibleByDefault",
                            "setBillboard",
                            "setSeeThrough",
                            "setPersistent",
                            "setViewRange",
                            "setDefaultBackground",
                            "setLineWidth",
                            "setBackgroundColor",
                            "setAlignment",
                            "setTransformation",
                            "text" -> null;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakeConfiguredTextDisplay";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        final BoardSheet.Cell cell = new BoardSheet.Cell(
                0, 2.0, 0.0745, Component.text("Aura Top 10"), 0.5f, 0.5f, BoardSheet.Align.CENTER, 0);

        Boards.configureTextDisplay(display, cell);

        assertEquals(BoardScenery.SHEET_BRIGHTNESS, brightness.get());
        assertFalse(shadowed.get());
    }

    @SuppressWarnings("ReferenceEquality")
    private static Plugin fakePlugin() {
        return (Plugin) Proxy.newProxyInstance(
                Plugin.class.getClassLoader(),
                new Class<?>[] {Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "smp";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakePlugin";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @SuppressWarnings("ReferenceEquality")
    private static TextDisplay fakeDisplay(final String label) {
        return (TextDisplay) Proxy.newProxyInstance(
                TextDisplay.class.getClassLoader(),
                new Class<?>[] {TextDisplay.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isValid" -> true;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> label;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @SuppressWarnings("ReferenceEquality")
    private static final class FakeViewer {
        final Set<Entity> visible = new HashSet<>();
        final AtomicInteger showCalls = new AtomicInteger();
        final AtomicInteger hideCalls = new AtomicInteger();
        final Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "canSee" -> visible.contains((Entity) args[0]);
                    case "showEntity" -> {
                        showCalls.incrementAndGet();
                        visible.add((Entity) args[1]);
                        yield null;
                    }
                    case "hideEntity" -> {
                        hideCalls.incrementAndGet();
                        visible.remove((Entity) args[1]);
                        yield null;
                    }
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> "FakePlayer";
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
