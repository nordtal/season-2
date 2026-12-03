package eu.nordtal.season.packbuilder.wheel;

import eu.nordtal.season.packbuilder.json.Json;
import eu.nordtal.season.packbuilder.png.Png;
import eu.nordtal.season.packbuilder.vanilla.VanillaFacts;
import eu.nordtal.season.packbuilder.wheel.WheelSpin.DiscAt;
import eu.nordtal.season.packbuilder.wheel.WheelSpin.OverlayAt;
import eu.nordtal.season.packbuilder.wheel.WheelSpin.PrizeAt;
import eu.nordtal.season.packbuilder.wheel.WheelSpin.Run;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import org.jspecify.annotations.Nullable;

/**
 * The wheel's pack files and the plugin's timetable.
 * They come from the prize list and the vanilla facts. {@link #items} and {@link #statics} map each path in the pack
 * to its bytes.
 */
public final class WheelPack {

    /** The variant string's value while the dialog waits for the press. */
    static final String OPEN = "open";

    /** The key of a place whose prize the other prize body draws. */
    static final String NONE = "-";

    static final int COUNT_OFFSET = WheelLayout.PLACES;
    static final int VARIANT = 2 * WheelLayout.PLACES;
    static final int PARITY = VARIANT + 1;

    private static final double ANCHOR_Z = -1.5;
    private static final double SHADOW_Z = -1.4;
    private static final double STAND_Z = -1.3;
    private static final double DISC_Z = -1.2;
    private static final double WINNER_Z = -1.1;
    private static final double OVERLAY_Z = 1.0;

    private static final Map<String, Object> EMPTY = Map.of("type", "minecraft:empty");

    private static final System.Logger LOG = System.getLogger(WheelPack.class.getName());

    private final WheelVanilla vanilla;
    private final List<Integer> amounts;
    private final List<Group> groups = new ArrayList<>();
    private final List<Member> mixed = new ArrayList<>();
    private final Map<String, Json.Raw> leafJson = new HashMap<>();
    private final List<Map<String, Object>> countCases = new ArrayList<>();

    /** A prize on the pack's list: its {@link #key} and the amount the wheel hands out. */
    public record Prize(String key, int amount) {}

    private record Member(String key, Map<String, Object> leaf) {}

    private static final class Group {
        private final double[] display;
        private final List<Member> members;

        Group(final double[] display, final List<Member> members) {
            this.display = display;
            this.members = members;
        }

        double[] display() {
            return display;
        }

        List<Member> members() {
            return members;
        }
    }

    public WheelPack(final VanillaFacts facts, final List<Prize> prizes, final Map<String, String> labels) {
        this.vanilla = new WheelVanilla(facts);
        this.amounts = amounts(prizes);
        final Map<String, Group> byDisplay = new LinkedHashMap<>();
        final LinkedHashSet<String> keys = new LinkedHashSet<>();
        prizes.forEach(prize -> keys.add(prize.key()));
        for (final String key : keys) {
            final Optional<Map<?, ?>> found = vanilla.definition(key);
            if (found.isEmpty()) {
                LOG.log(System.Logger.Level.WARNING, "wheel prize item unknown, placeholder selected: item={0}", key);
                continue;
            }
            final Map<?, ?> definition = found.get();
            final Map<String, Object> leaf = WheelVanilla.leaf(definition);
            final Map<String, double[]> displays = new LinkedHashMap<>();
            for (final String ref : WheelVanilla.refs(leaf)) {
                final double[] display = vanilla.display(ref);
                displays.putIfAbsent(tag(display), display);
            }
            if (displays.isEmpty()) {
                LOG.log(
                        System.Logger.Level.WARNING,
                        "wheel prize item has no slot display, placeholder selected: item={0}",
                        key);
                continue;
            }
            if (displays.size() == 1) {
                final Map.Entry<String, double[]> only =
                        displays.entrySet().iterator().next();
                byDisplay
                        .computeIfAbsent(only.getKey(), t -> new Group(only.getValue(), new ArrayList<>()))
                        .members()
                        .add(new Member(key, leaf));
            } else {
                mixed.add(new Member(key, leaf));
            }
        }
        groups.addAll(byDisplay.values());
        for (final int amount : amounts) {
            countCases.add(map(
                    "when",
                    String.valueOf(amount),
                    "model",
                    map("type", "minecraft:model", "model", model("count_" + amount))));
        }
    }

    /**
     * Every amount above 1 on the list.
     * The overlay repeats the count's select at each place and step, so an amount not on the list would only grow it.
     */
    static List<Integer> amounts(final List<Prize> prizes) {
        final TreeSet<Integer> out = new TreeSet<>();
        prizes.forEach(prize -> out.add(prize.amount()));
        out.removeIf(a -> a < 2);
        return List.copyOf(out);
    }

    private static String tag(final double[] m) {
        final List<String> out = new ArrayList<>(m.length);
        for (final double v : m) {
            out.add(String.format(Locale.ROOT, "%.5f", v));
        }
        return String.join(",", out);
    }

    private static String model(final String name) {
        return "nordtal:item/wheel/" + name;
    }

    /** A map in the order of its keys and values {@code kv}. */
    private static Map<String, Object> map(final Object... kv) {
        final Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            out.put((String) kv[i], kv[i + 1]);
        }
        return out;
    }

    /** A part of the art: model {@code name}'s 16 x 16 square stretched over w x h at (x, y) on the disc canvas. */
    private static Map<String, Object> part(
            final String name, final int x, final int y, final int w, final int h, final int body, final double z) {
        final int[] c = WheelLayout.canvas(body);
        return map(
                "type", "minecraft:model",
                "model", model(name),
                "transformation", WheelMath.list(box(c[0] + x, c[1] + y, w, h, z)));
    }

    private static Map<String, Object> anchor(final int body, final int[] rect) {
        return part("anchor", rect[0], rect[1], rect[2] - rect[0], rect[3] - rect[1], body, ANCHOR_Z);
    }

    private static double[] move(final int body, final int x, final int y, final double z) {
        final int[] c = WheelLayout.canvas(body);
        final double s = WheelLayout.SCALE;
        return WheelMath.times(WheelMath.translate((c[0] + x) / 16.0, -(c[1] + y) / 16.0, z), WheelMath.scale(s, s, s));
    }

    private static double[] moveCount(final int body, final int x, final int y, final double z) {
        final int[] c = WheelLayout.canvas(body);
        final double s = WheelLayout.SCALE;
        return WheelMath.times(
                WheelMath.translate(0.5 + (c[0] + x) / 16.0, 0.5 - (c[1] + y) / 16.0, 0.5 + z),
                WheelMath.scale(s, s, 1.0),
                WheelMath.translate(-0.5, -0.5, -0.5));
    }

    private static Map<String, Object> select(
            final int index,
            final List<Map<String, Object>> cases,
            final Object fallback,
            final double @Nullable [] transformation) {
        final Map<String, Object> out = map(
                "type", "minecraft:select",
                "property", "minecraft:custom_model_data",
                "index", index,
                "cases", cases,
                "fallback", fallback);
        if (transformation != null) {
            out.put("transformation", WheelMath.list(transformation));
        }
        return out;
    }

    /** The unit square of a flat model stretched over w x h at (x0, y0) from a slot's origin. */
    static double[] box(final int x0, final int y0, final int w, final int h, final double z) {
        return WheelMath.times(
                WheelMath.translate(0.5 + (x0 - 8) / 16.0, 0.5 + (8 - (y0 + h)) / 16.0, 0.5 + z),
                WheelMath.scale(w / 16.0, h / 16.0, 1.0));
    }

    private Json.Raw leafOf(final String key, final Map<String, Object> leaf) {
        return leafJson.computeIfAbsent(key, k -> new Json.Raw(Json.write(leaf)));
    }

    /** A prize body's picture: every place's prize, each drawn from the key at its own index of the body's strings. */
    private String prizesNode(final int body, final List<Optional<PrizeAt>> picture) {
        final List<Object> models = new ArrayList<>();
        for (int b = 0; b < picture.size(); b++) {
            final Optional<PrizeAt> at = picture.get(b);
            if (at.isPresent()) {
                models.add(prizeNode(body, b, at.get()));
            }
        }
        return Json.write(models.isEmpty() ? EMPTY : map("type", "minecraft:composite", "models", models));
    }

    /**
     * One prize's picture: a select on the key at {@code index}, each display group moved by its own L.
     * A place whose prize glints in the other prize body holds no key here, and so draws nothing.
     */
    private Map<String, Object> prizeNode(final int body, final int index, final PrizeAt at) {
        final double[] m = move(body, at.x(), at.y(), 0.0);
        final List<Map<String, Object>> cases = new ArrayList<>();
        for (final Group group : groups) {
            final double[] local = WheelVanilla.local(group.display(), m);
            final Object node;
            if (group.members().size() == 1) {
                final Map<String, Object> leaf =
                        new LinkedHashMap<>(group.members().getFirst().leaf());
                final Object transformation = leaf.get("transformation");
                final double[] own =
                        transformation == null ? WheelMath.identity() : WheelMath.transformation(transformation);
                leaf.put("transformation", WheelMath.list(WheelMath.times(local, own)));
                node = leaf;
            } else {
                final List<Map<String, Object>> members = new ArrayList<>();
                for (final Member member : group.members()) {
                    members.add(map("when", member.key(), "model", leafOf(member.key(), member.leaf())));
                }
                node = select(index, members, EMPTY, local);
            }
            cases.add(map("when", group.members().stream().map(Member::key).toList(), "model", node));
        }
        for (final Member member : mixed) {
            cases.add(map("when", member.key(), "model", vanilla.moved(member.leaf(), m, WheelMath.identity())));
        }
        cases.add(map("when", NONE, "model", EMPTY));
        final int unknownSize = (int) Math.round(16 * WheelLayout.SCALE);
        final int inset = (16 - unknownSize) / 2;
        return select(
                index,
                cases,
                part("unknown", at.x() + inset, at.y() + inset, unknownSize, unknownSize, body, 0.0),
                null);
    }

    /** The disc's texture for {@code at}: its frame. */
    static String discTexture(final DiscAt at) {
        return String.format(Locale.ROOT, "disc_%02d", at.frame());
    }

    private static String discNode(final DiscAt at) {
        final int body = WheelLayout.BASE_BODY;
        final int size = WheelLayout.DISC;
        final List<Object> models = new ArrayList<>();
        models.add(part("shadow", 0, 0, size + 1, size + 1, body, SHADOW_Z));
        models.add(part("stand", 0, 0, size, WheelLayout.STAND_HEIGHT, body, STAND_Z));
        models.add(part(discTexture(at), 0, 0, size, size, body, DISC_Z));
        if (at.mark()) {
            models.add(part("winner", 0, 0, size, size, body, WINNER_Z));
        }
        return Json.write(map("type", "minecraft:composite", "models", models));
    }

    private String overlayNode(final OverlayAt at) {
        final int body = WheelLayout.BASE_BODY;
        final List<Object> models = new ArrayList<>();
        models.add(part(
                at.pointer().texture(),
                WheelLayout.POINTER[0],
                WheelLayout.POINTER[1],
                WheelLayout.POINTER_SIZE,
                WheelLayout.POINTER_SIZE,
                body,
                OVERLAY_Z));
        addCounts(models, body, at.counts());
        return Json.write(map("type", "minecraft:composite", "models", models));
    }

    private String countsNode(final int body, final List<Optional<PrizeAt>> counts) {
        final List<Object> models = new ArrayList<>();
        addCounts(models, body, counts);
        return Json.write(models.isEmpty() ? EMPTY : map("type", "minecraft:composite", "models", models));
    }

    private void addCounts(final List<Object> models, final int body, final List<Optional<PrizeAt>> counts) {
        if (countCases.isEmpty()) {
            return;
        }
        for (int b = 0; b < counts.size(); b++) {
            final Optional<PrizeAt> count = counts.get(b);
            if (count.isPresent()) {
                models.add(select(
                        COUNT_OFFSET + b,
                        countCases,
                        EMPTY,
                        moveCount(body, count.get().x(), count.get().y(), OVERLAY_Z)));
            }
        }
    }

    /** A range on the cooldown over {@code runs}, with {@code fallback} once the last has passed. */
    private static <K> Map<String, Object> range(
            final List<Run<K>> runs, final int cooldown, final Function<K, Json.Raw> raw, final Object fallback) {
        final List<Map<String, Object>> entries = new ArrayList<>();
        for (final Run<K> run : runs) {
            entries.add(map("threshold", WheelSpin.threshold(run.last(), cooldown), "model", raw.apply(run.picture())));
        }
        Collections.reverse(entries);
        return map(
                "type",
                "minecraft:range_dispatch",
                "property",
                "minecraft:cooldown",
                "entries",
                entries,
                "fallback",
                fallback);
    }

    /** How one body's picture is drawn: before the press, while it turns and at rest. */
    private record Pictures<K>(
            IntFunction<K> popIn,
            K waiting,
            BiFunction<WheelSpin, Integer, K> spin,
            Function<WheelSpin, K> rest,
            Function<K, String> node) {}

    /**
     * One body's pictures for the variants {@code offsets}, each with a direct and a rebound ending.
     * "open" plays the pop-in and waits; a variant plays the shared start, then its own ticks, and rests.
     */
    private static <K> Map<String, Object> body(final int index, final List<Integer> offsets, final Pictures<K> p) {
        final Map<K, Json.Raw> memo = new HashMap<>();
        final Function<K, Json.Raw> raw =
                k -> memo.computeIfAbsent(k, key -> new Json.Raw(p.node().apply(key)));
        final List<K> popIn = new ArrayList<>();
        for (int t = 0; t < WheelTurn.OPEN_TICKS; t++) {
            popIn.add(p.popIn().apply(t));
        }
        final Map<String, Object> open =
                range(WheelSpin.runs(popIn, p.waiting(), 0), WheelTurn.OPEN_TICKS, raw, raw.apply(p.waiting()));
        final int cooldown = WheelTurn.COOLDOWN;
        final WheelSpin first = new WheelSpin(offsets.getFirst(), WheelTurn.Ending.DIRECT);
        final List<K> start = new ArrayList<>();
        for (int t = 0; t < WheelTurn.SHARED; t++) {
            start.add(p.spin().apply(first, t));
        }
        final List<Map<String, Object>> cases = new ArrayList<>();
        final int firstOffset = offsets.getFirst();
        final Map<String, Object> fallback = placeBranch(index, firstOffset, cooldown, p, raw);
        for (int i = 1; i < offsets.size(); i++) {
            final int e = offsets.get(i);
            cases.add(map(
                    "when",
                    List.of(variantKey(e, WheelTurn.Ending.DIRECT), variantKey(e, WheelTurn.Ending.REBOUND)),
                    "model",
                    placeBranch(index, e, cooldown, p, raw)));
        }
        final Map<String, Object> variants = select(index, cases, fallback, null);
        return select(
                index,
                List.of(map("when", OPEN, "model", open)),
                range(WheelSpin.runs(start, 0), cooldown, raw, variants),
                null);
    }

    /** One place's shared approach from {@link WheelTurn#SHARED} to its split, then its direct or rebound tail. */
    private static <K> Map<String, Object> placeBranch(
            final int index, final int e, final int cooldown, final Pictures<K> p, final Function<K, Json.Raw> raw) {
        final int split = WheelTurn.split(e);
        final WheelSpin direct = new WheelSpin(e, WheelTurn.Ending.DIRECT);
        final WheelSpin rebound = new WheelSpin(e, WheelTurn.Ending.REBOUND);
        final List<K> approach = new ArrayList<>();
        for (int t = WheelTurn.SHARED; t < split; t++) {
            approach.add(p.spin().apply(direct, t));
        }
        final Map<String, Object> directTail = endingTail(direct, split, cooldown, p, raw);
        final Map<String, Object> reboundTail = endingTail(rebound, split, cooldown, p, raw);
        final Map<String, Object> endings = select(
                index,
                List.of(map("when", variantKey(e, WheelTurn.Ending.REBOUND), "model", reboundTail)),
                directTail,
                null);
        return range(WheelSpin.runs(approach, WheelTurn.SHARED), cooldown, raw, endings);
    }

    private static <K> Map<String, Object> endingTail(
            final WheelSpin spin,
            final int from,
            final int cooldown,
            final Pictures<K> p,
            final Function<K, Json.Raw> raw) {
        final List<K> pictures = new ArrayList<>();
        for (int t = from; t < cooldown; t++) {
            pictures.add(p.spin().apply(spin, t));
        }
        final K rest = p.rest().apply(spin);
        return range(WheelSpin.runs(pictures, rest, from), cooldown, raw, raw.apply(rest));
    }

    /** The variant string the plugin writes into custom model data for place {@code e} and {@code ending}. */
    static String variantKey(final int e, final WheelTurn.Ending ending) {
        return ending == WheelTurn.Ending.REBOUND ? e + "r" : String.valueOf(e);
    }

    private static Map<String, Object> disc(final int parity, final List<Integer> offsets) {
        return body(
                VARIANT,
                offsets,
                new Pictures<>(
                        t -> WheelSpin.waitingDisc(parity),
                        WheelSpin.waitingDisc(parity),
                        (s, t) -> s.disc(parity, t),
                        s -> s.discRest(parity),
                        WheelPack::discNode));
    }

    /** The prizes' pictures from body {@code body}'s origin: the plain or the glinting prizes. */
    private Map<String, Object> prizes(final List<Integer> offsets, final int body) {
        return body(
                VARIANT,
                offsets,
                new Pictures<List<Optional<PrizeAt>>>(
                        WheelSpin::popIns,
                        WheelSpin.waitings(),
                        WheelSpin::prizes,
                        WheelSpin::prizesRest,
                        at -> prizesNode(body, at)));
    }

    /** The stack counts for body {@code body}'s glinting prizes, drawn in front of them. */
    private Map<String, Object> counts(final List<Integer> offsets, final int body) {
        return body(
                VARIANT,
                offsets,
                new Pictures<List<Optional<PrizeAt>>>(
                        WheelSpin::popIns,
                        WheelSpin.waitings(),
                        WheelSpin::prizes,
                        WheelSpin::prizesRest,
                        at -> countsNode(body, at)));
    }

    private Map<String, Object> overlay(final List<Integer> offsets) {
        return body(
                VARIANT,
                offsets,
                new Pictures<>(
                        WheelSpin::popInOverlay,
                        WheelSpin.waitingOverlay(),
                        (s, t) -> s.overlay(t),
                        WheelSpin::overlayRest,
                        this::overlayNode));
    }

    private static byte[] item(final int body, final List<Object> nodes, final int[] rect) {
        final List<Object> models = new ArrayList<>(nodes.size() + 1);
        models.addAll(nodes);
        models.add(anchor(body, rect));
        return Json.bytes(map("model", map("type", "minecraft:composite", "models", models), "oversized_in_gui", true));
    }

    /** The two item definitions for the turn variants {@code offsets}: the base art and the glinting prizes. */
    public Map<String, byte[]> items(final List<Integer> offsets) {
        final Map<String, byte[]> out = new LinkedHashMap<>();
        final Map<String, Object> disc =
                select(PARITY, List.of(map("when", "1", "model", disc(1, offsets))), disc(0, offsets), null);
        out.put(
                "assets/nordtal/items/wheel/base.json",
                item(
                        WheelLayout.BASE_BODY,
                        List.of(disc, prizes(offsets, WheelLayout.BASE_BODY), overlay(offsets)),
                        WheelLayout.ANCHOR));
        out.put(
                "assets/nordtal/items/wheel/foil.json",
                item(
                        WheelLayout.FOIL_BODY,
                        List.of(prizes(offsets, WheelLayout.FOIL_BODY), counts(offsets, WheelLayout.FOIL_BODY)),
                        WheelLayout.ANCHOR));
        return out;
    }

    /** The flat models and the textures the pack draws: digits, counts and the placeholder. */
    public Map<String, byte[]> statics() {
        final Map<String, byte[]> out = new LinkedHashMap<>();
        final List<String> flats = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            flats.add(String.format(Locale.ROOT, "disc_%02d", i));
        }
        flats.addAll(
                List.of("shadow", "stand", "winner", "pointer", "pointer_tick1", "pointer_tick2", "anchor", "unknown"));
        for (final String name : flats) {
            out.put("assets/nordtal/models/item/wheel/" + name + ".json", flat(name.equals("anchor") ? "clear" : name));
        }
        for (final int n : amounts) {
            out.put("assets/nordtal/models/item/wheel/count_" + n + ".json", count(n));
        }
        final BufferedImage ascii = vanilla.ascii();
        final String textures = "assets/nordtal/textures/item/wheel/";
        out.put(textures + "clear.png", Png.png(WheelArt.clear()));
        for (int d = 0; d <= 9; d++) {
            out.put(textures + "digit_" + d + ".png", Png.png(WheelArt.digit(ascii, d)));
        }
        out.put(textures + "unknown.png", Png.png(WheelArt.unknown(ascii)));
        return out;
    }

    private static byte[] flat(final String texture) {
        final String t = model(texture);
        final Map<String, Object> element = map(
                "from", List.of(0, 0, 8),
                "to", List.of(16, 16, 8),
                "faces", map("south", map("uv", List.of(0, 0, 16, 16), "texture", "#t")));
        return Json.bytes(
                map("gui_light", "front", "textures", map("t", t, "particle", t), "elements", List.of(element)));
    }

    /** A stack's count as vanilla draws it: digit k of n at x 17-6n+6k, y 9, each 6 x 8 with its shadow. */
    private static byte[] count(final int n) {
        final String digits = String.valueOf(n);
        final Map<String, Object> textures = new LinkedHashMap<>();
        final List<Object> elements = new ArrayList<>();
        for (int k = 0; k < digits.length(); k++) {
            final char d = digits.charAt(k);
            textures.put("d" + d, model("digit_" + d));
            final int x = 17 - 6 * digits.length() + 6 * k;
            elements.add(map(
                    "from", List.of(x, -1, 8),
                    "to", List.of(x + 6, 7, 8),
                    "faces", map("south", map("uv", List.of(0, 0, 16, 16), "texture", "#d" + d))));
        }
        textures.put("particle", model("digit_" + digits.charAt(0)));
        return Json.bytes(map("gui_light", "front", "textures", textures, "elements", elements));
    }

    /**
     * The plugin's timetable, in cooldown ticks: the cooldown, the pop-in, each variant's clicks and end.
     * It also holds the dialog's rows: their sizes, the plate's place in the description and each prize's hover.
     */
    public static String timetable(final List<Integer> offsets) {
        final StringBuilder out = new StringBuilder();
        out.append("# Written by the build from the wheel's turn; the plugin reads it.\n");
        out.append("cooldown=").append(WheelTurn.COOLDOWN).append('\n');
        out.append("open=").append(WheelTurn.OPEN_TICKS).append('\n');
        final List<String> pops = new ArrayList<>();
        for (int b = 0; b < WheelLayout.PLACES; b++) {
            pops.add(String.valueOf(WheelTurn.POP_STEP * b));
        }
        out.append("pops=").append(String.join(",", pops)).append('\n');
        out.append("variants=").append(joined(offsets)).append('\n');
        for (final int e : offsets) {
            out.append("clicks.")
                    .append(e)
                    .append('=')
                    .append(joined(WheelTurn.clicks(e, WheelTurn.Ending.DIRECT)))
                    .append('\n');
            out.append("clicks.")
                    .append(e)
                    .append(".rebound=")
                    .append(joined(WheelTurn.clicks(e, WheelTurn.Ending.REBOUND)))
                    .append('\n');
        }
        for (final int e : offsets) {
            out.append("end.")
                    .append(e)
                    .append('=')
                    .append(WheelTurn.length(e, WheelTurn.Ending.DIRECT))
                    .append('\n');
            out.append("end.")
                    .append(e)
                    .append(".rebound=")
                    .append(WheelTurn.length(e, WheelTurn.Ending.REBOUND))
                    .append('\n');
        }
        out.append("heights=").append(joined(WheelLayout.HEIGHTS)).append('\n');
        out.append("lines=").append(WheelLayout.LINES).append('\n');
        out.append("row-width=").append(WheelLayout.ROW_WIDTH).append('\n');
        out.append("item-width=").append(WheelLayout.ITEM_WIDTH).append('\n');
        out.append("lone-item=").append(WheelLayout.LONE_ITEM).append('\n');
        out.append("plate-x=").append(WheelLayout.plateX()).append('\n');
        out.append("plate-y=").append(WheelLayout.plateY()).append('\n');
        for (int place = 0; place < WheelLayout.PLACES; place++) {
            out.append("hover.")
                    .append(place)
                    .append('=')
                    .append(WheelLayout.hoverX(place))
                    .append(',')
                    .append(WheelLayout.hoverY(place))
                    .append('\n');
        }
        return out.toString();
    }

    private static String joined(final List<Integer> numbers) {
        return String.join(",", numbers.stream().map(String::valueOf).toList());
    }

    /** The variants of {@code count}, spread over the twelve places as evenly as whole places allow. */
    public static List<Integer> offsets(final int count) {
        return WheelSpin.offsets(count);
    }

    /** The prize list, a JSON list of {@code item} and {@code amount}, each keyed by {@link #key}. */
    public static List<Prize> prizes(final Object json) {
        final List<Prize> out = new ArrayList<>();
        for (final Object each : (List<?>) json) {
            final Map<?, ?> prize = (Map<?, ?>) each;
            out.add(new Prize(key((String) required(prize, "item")), ((Number) required(prize, "amount")).intValue()));
        }
        return out;
    }

    /** The key the plugin selects a prize by: the item id without {@code minecraft:} and without its components. */
    public static String key(final String item) {
        final int components = item.indexOf('[');
        return WheelVanilla.shortId(components < 0 ? item : item.substring(0, components));
    }

    /** The {@code spin-button} label per language of the wheel's text document, German first. */
    public static Map<String, String> labels(final Object document) {
        final List<Map<?, ?>> parts = ((List<?>) required((Map<?, ?>) document, "parts"))
                .stream()
                        .<Map<?, ?>>map(p -> (Map<?, ?>) p)
                        .filter(p -> "spin-button".equals(p.get("slot")))
                        .toList();
        if (parts.size() != 1) {
            throw new IllegalArgumentException("the wheel's document has " + parts.size() + " spin buttons");
        }
        final List<?> lines = (List<?>) required(parts.getFirst(), "lines");
        if (lines.size() != 1) {
            throw new IllegalArgumentException("the spin button has " + lines.size() + " lines");
        }
        final Map<?, ?> text = (Map<?, ?>) required((Map<?, ?>) lines.getFirst(), "text");
        final List<Map.Entry<String, String>> entries = new ArrayList<>();
        text.forEach((lang, label) -> entries.add(Map.entry((String) lang, firstLabel(lang, label))));
        entries.sort((a, b) -> sortKey(a.getKey()).compareTo(sortKey(b.getKey())));
        final Map<String, String> out = new LinkedHashMap<>();
        entries.forEach(entry -> out.put(entry.getKey(), entry.getValue()));
        return out;
    }

    private static String firstLabel(final Object lang, final Object label) {
        if (label instanceof final String single) {
            return single;
        }
        if (label instanceof final List<?> variants
                && !variants.isEmpty()
                && variants.getFirst() instanceof final String first) {
            return first;
        }
        throw new IllegalArgumentException("the spin button label in " + lang + " must be text, was " + label);
    }

    private static Object required(final Map<?, ?> map, final String key) {
        return WheelMath.required(map, key, "a wheel entry");
    }

    private static String sortKey(final String lang) {
        return lang.equals("de") ? "" : lang;
    }
}
