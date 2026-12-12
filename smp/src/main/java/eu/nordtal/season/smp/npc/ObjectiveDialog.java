package eu.nordtal.season.smp.npc;

import eu.nordtal.season.database.document.AppliedDocuments;
import eu.nordtal.season.messagerendering.GameDocument;
import eu.nordtal.season.messagerendering.GameLines;
import eu.nordtal.season.messagerendering.MessageRenderer;
import eu.nordtal.season.messages.Viewer;
import eu.nordtal.season.messages.document.DocumentSpec;
import eu.nordtal.season.messages.document.Slot;
import eu.nordtal.season.messages.value.Example;
import eu.nordtal.season.messages.value.GameContent;
import eu.nordtal.season.packrendering.ui.BodyColumn;
import eu.nordtal.season.packrendering.ui.BodyLine;
import eu.nordtal.season.packrendering.ui.Colours;
import eu.nordtal.season.packrendering.ui.DialogCanvas;
import eu.nordtal.season.packrendering.ui.DialogPanel;
import eu.nordtal.season.packrendering.ui.DialogTitle;
import eu.nordtal.season.packrendering.ui.FocusRing;
import eu.nordtal.season.packrendering.ui.Letters;
import eu.nordtal.season.packrendering.ui.Look;
import eu.nordtal.season.packrendering.ui.Pen;
import eu.nordtal.season.packrendering.ui.ScrollState;
import eu.nordtal.season.packrendering.ui.Symbol;
import eu.nordtal.season.packrendering.ui.Tooltip;
import eu.nordtal.season.papercommon.dialog.Dialogs;
import eu.nordtal.season.smp.TakenItems;
import eu.nordtal.season.smp.milestone.Milestone;
import eu.nordtal.season.smp.milestone.MilestoneNames;
import eu.nordtal.season.smp.milestone.MilestoneTrack;
import eu.nordtal.season.smp.milestone.Objective;
import eu.nordtal.season.smp.milestone.ObjectiveRow;
import eu.nordtal.season.smp.milestone.ObjectiveType;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * The spawn NPC's objectives dialog: milestone rail, sunken spins badge, and full-width 16 px item objective rows.
 * Shows a vertical scroll column on the right when more than three objectives are active.
 */
public final class ObjectiveDialog {

    record Count(
            @Example("120") long amount, @Example("256") long target) {}

    record OwnAmount(@Example("41") long amount) {}

    record ShareLine(
            @Example("2") long spins, @Example("20") long budget) {}

    record RewardHover(
            @Example("Mine deepslate diamond ore") String title,
            @Example("Finished") String detail,
            @Example("1") int amount,

            @Example("item.minecraft.buried_ancient_city_map")
            GameContent item,

            boolean hasHint,
            @Example("Hand in items") String hint) {}

    static final DocumentSpec<RewardHover> REWARD_HOVER = DocumentSpec.game(
                    "smp", "objective-reward-hover", "Menus", DocumentSpec.Shape.CHAT, RewardHover.class)
            .titled("Objective reward tooltip");

    static final DocumentSpec<DocumentSpec.None> DOCUMENT = DocumentSpec.menu(
                    "smp",
                    "objectives",
                    "Menus",
                    DocumentSpec.None.class,
                    1,
                    Slot.label("finished"),
                    Slot.label("progress-hand-in", Count.class),
                    Slot.label("progress-counted", Count.class),
                    Slot.label("own-amount", OwnAmount.class),
                    Slot.label("own-done"),
                    Slot.label("hand-in-button"),
                    Slot.label("share-expected", ShareLine.class),
                    Slot.label("share-unlinked"),
                    Slot.label("scroll-up"),
                    Slot.label("scroll-down"),
                    Slot.label("not-started"),
                    Slot.label("none"),
                    Slot.label("all"),
                    Slot.label("close"))
            .titled("Objectives");

    /** Content width of the 280 by 161 panel (7 px margin on each side). */
    static final int WIDTH = DialogPanel.WIDE_161.contentWidth();

    /** Number of visible objective rows at once. */
    static final int VISIBLE_ROWS = 3;

    /** Text rows of the top header band (35 px high), covering the header, rail and spins counter. */
    static final int HEADER_ROWS = 3;

    /** Text rows of each non-final objective row (26 px high), keeping line advances well under wrap width. */
    static final int ROW_TEXT_ROWS = 2;

    /** Size of each objective's rendered item on the left of its row. */
    static final int ITEM_SIZE = 16;

    /** Vertical inset of the 16 px item inside a 26 px row so every row aligns its item at rowY + 5. */
    static final int ITEM_INSET = 5;

    /** Width of the description box right of the 16 px item and 2 px client gap (248 px). */
    static final int DESC_WIDTH = WIDTH - ITEM_SIZE - 2;

    /** Panel y where row 0's body starts (35 px header band plus 10 px DialogScreen body spacing). */
    static final int ROW_TOP = 45;

    /** Vertical pitch between consecutive objective rows (26 px two-row box plus 10 px spacing). */
    static final int ROW_PITCH = 36;

    /** Horizontal gap between the milestone rail and the spins counter badge. */
    private static final int RAIL_SPINS_GAP = 10;

    private static final int MIN_SPINS_WIDTH = 34;
    private static final int MAX_SPINS_WIDTH = 56;

    /** Width of the hand-in button plate on an open hand-in objective row. */
    private static final int HAND_IN_PLATE_WIDTH = 62;

    private static final int TEXT_TOP = 50;
    private static final int ROW_STEP = 9;
    private static final int BOX_PADDING = 8;

    private final @Nullable MessageRenderer renderer;
    private final @Nullable AppliedDocuments documents;
    private final Dialogs dialogs;
    private final Locale locale;
    private final Milestone milestone;
    private final long resetGeneration;
    private final String appliedRevision;
    private final int totalMilestones;
    private final int currentMilestone;
    private final List<ObjectiveRow> rows;
    private final OwnShare.Summary share;
    private final BiConsumer<Player, HandInGui> confirm;
    private final Consumer<Runnable> nextTick;
    private final GameDocument document;
    private final Function<Objective, String> objectiveName;
    private final Function<NamespacedKey, @Nullable Material> advancementIcon;
    private final boolean readOnly;
    private final Runnable onClose;

    public ObjectiveDialog(
            final MessageRenderer renderer,
            final AppliedDocuments documents,
            final Dialogs dialogs,
            final Locale locale,
            final Milestone milestone,
            final long resetGeneration,
            final String appliedRevision,
            final int totalMilestones,
            final int currentMilestone,
            final List<ObjectiveRow> rows,
            final OwnShare.Summary share,
            final BiConsumer<Player, HandInGui> confirm,
            final Consumer<Runnable> nextTick,
            final Runnable onClose) {
        this(
                renderer,
                documents,
                dialogs,
                locale,
                milestone,
                resetGeneration,
                appliedRevision,
                totalMilestones,
                currentMilestone,
                rows,
                share,
                confirm,
                nextTick,
                document(renderer, documents, locale),
                objective -> MilestoneNames.objective(renderer, locale, milestone.key(), objective),
                ObjectiveIcons::advancementIconMaterial,
                false,
                onClose);
    }

    public ObjectiveDialog(
            final MessageRenderer renderer,
            final AppliedDocuments documents,
            final Dialogs dialogs,
            final Locale locale,
            final Milestone milestone,
            final int totalMilestones,
            final int currentMilestone,
            final List<ObjectiveRow> rows,
            final OwnShare.Summary share,
            final BiConsumer<Player, HandInGui> confirm,
            final Consumer<Runnable> nextTick) {
        this(
                renderer,
                documents,
                dialogs,
                locale,
                milestone,
                0L,
                "",
                totalMilestones,
                currentMilestone,
                rows,
                share,
                confirm,
                nextTick,
                () -> {});
    }

    private ObjectiveDialog(
            final @Nullable MessageRenderer renderer,
            final @Nullable AppliedDocuments documents,
            final Dialogs dialogs,
            final Locale locale,
            final Milestone milestone,
            final long resetGeneration,
            final String appliedRevision,
            final int totalMilestones,
            final int currentMilestone,
            final List<ObjectiveRow> rows,
            final OwnShare.Summary share,
            final BiConsumer<Player, HandInGui> confirm,
            final Consumer<Runnable> nextTick,
            final GameDocument document,
            final Function<Objective, String> objectiveName,
            final Function<NamespacedKey, @Nullable Material> advancementIcon,
            final boolean readOnly,
            final Runnable onClose) {
        this.renderer = renderer;
        this.documents = documents;
        this.dialogs = dialogs;
        this.locale = locale;
        this.milestone = milestone;
        this.resetGeneration = resetGeneration;
        this.appliedRevision = appliedRevision;
        this.totalMilestones = totalMilestones;
        this.currentMilestone = currentMilestone;
        this.rows = List.copyOf(rows);
        this.share = share;
        this.confirm = confirm;
        this.nextTick = nextTick;
        this.document = document;
        this.objectiveName = objectiveName;
        this.advancementIcon = advancementIcon;
        this.readOnly = readOnly;
        this.onClose = onClose;
    }

    private static GameDocument document(
            final MessageRenderer renderer, final AppliedDocuments documents, final Locale locale) {
        return new GameDocument(renderer, documents.applied(DOCUMENT), Viewer.of(locale), new DocumentSpec.None());
    }

    /** Why the menu has no objectives to show. */
    public enum Empty {
        /** The first milestone, which has no objectives, is not unlocked yet. */
        NOT_STARTED("not-started"),
        /** No milestone is active, though some are left. */
        NONE("none"),
        /** Every milestone is finished. */
        ALL("all");

        private final String label;

        Empty(final String label) {
            this.label = label;
        }

        /**
         * Returns why the menu shows no objectives, or nothing when {@code active} has objectives to show.
         * A milestone without objectives waits for an admin unlock. The first one's unlock starts the season.
         */
        public static Optional<Empty> of(
                final MilestoneTrack track, final List<String> completed, final @Nullable Milestone active) {
            if (active == null) {
                if (track.size() > 0 && track.next(completed).isEmpty()) {
                    return Optional.of(ALL);
                }
                return Optional.of(completed.isEmpty() ? NOT_STARTED : NONE);
            }
            if (active.objectives().isEmpty()) {
                return Optional.of(completed.isEmpty() ? NOT_STARTED : NONE);
            }
            return Optional.empty();
        }
    }

    /** Shows that no objectives run, and why. */
    public static Dialog empty(
            final MessageRenderer renderer, final AppliedDocuments documents, final Locale locale, final Empty why) {
        return empty(renderer, documents, null, locale, why, () -> {});
    }

    /** Shows that no objectives run, and why, notifying {@code onClose} on Esc or Close when {@code dialogs} is set. */
    public static Dialog empty(
            final MessageRenderer renderer,
            final AppliedDocuments documents,
            final @Nullable Dialogs dialogs,
            final Locale locale,
            final Empty why,
            final Runnable onClose) {
        final GameDocument document = document(renderer, documents, locale);
        final var type = dialogs == null
                ? Dialogs.bodyOnly()
                : Dialogs.bodyOnly(
                        BodyLine.normalButton(document.label("close")),
                        BodyLine.NATIVE_BUTTON,
                        dialogs.send().action((player, response) -> {
                            player.closeDialog();
                            onClose.run();
                        }));
        return Dialog.create(builder -> builder.empty()
                .base(Dialogs.base(DialogTitle.of(DialogPanel.OBJECTIVES_33, TEXT_TOP)
                                .header(Symbol.FLAG, Dialogs.plain(document.title()), List.of())
                                .centred(BodyColumn.PANEL_TO_CONTENT, document.label(why.label), Colours.SOFT)
                                .build())
                        .build())
                .type(type));
    }

    /** Opens a read-only objectives dialog at its example state in {@code drafted}'s words for Steward's preview. */
    static void example(final GameDocument drafted, final Dialogs dialogs, final Locale locale, final Player reader) {
        example(drafted, dialogs, locale).show(reader, 0);
    }

    /** The read-only objectives dialog at its example state in {@code drafted}'s words. */
    static ObjectiveDialog example(final GameDocument drafted, final Dialogs dialogs, final Locale locale) {
        return example(drafted, dialogs, locale, 7, 3);
    }

    /** The read-only example objectives dialog with {@code total} milestones and {@code current} active. */
    static ObjectiveDialog example(
            final GameDocument drafted,
            final Dialogs dialogs,
            final Locale locale,
            final int total,
            final int current) {
        final boolean german = Locale.GERMAN.getLanguage().equals(locale.getLanguage());
        final Function<Objective, String> names = objective -> ObjectiveExamples.objectiveName(objective.key(), german);
        return new ObjectiveDialog(
                null,
                null,
                dialogs,
                locale,
                ObjectiveExamples.milestone(),
                0L,
                "",
                total,
                current,
                ObjectiveExamples.rows(),
                ObjectiveExamples.share(),
                (p, g) -> {},
                Runnable::run,
                drafted,
                names,
                key -> Material.ENDER_PEARL,
                true,
                () -> {});
    }

    public void show(final Player player, final int rowOffset) {
        player.showDialog(dialog(rowOffset));
    }

    Dialog dialog(final int rowOffset) {
        final Dialogs.Send send = dialogs.send();
        final DialogTitle title =
                DialogTitle.of(DialogPanel.WIDE_161).header(Symbol.FLAG, Dialogs.plain(document.title()), List.of());
        final List<Card> cards = cards();
        final ScrollState scroll = ScrollState.of(cards.size(), VISIBLE_ROWS, rowOffset);
        final List<DialogBody> body = new ArrayList<>(VISIBLE_ROWS + 1);
        if (cards.isEmpty()) {
            body.add(Dialogs.line(emptyCanvas(), title));
        } else {
            body.add(Dialogs.line(headerCanvas(), title));
            final int end = Math.min(cards.size(), scroll.offset() + VISIBLE_ROWS);
            final int count = end - scroll.offset();
            for (int index = 0; index < count; index++) {
                final Card card = cards.get(scroll.offset() + index);
                final boolean last = index == count - 1;
                final int rowY = ROW_TOP + index * ROW_PITCH;
                final int remaining = DialogPanel.WIDE_161.height() - rowY;
                final int descRows = last ? (remaining - BOX_PADDING) / ROW_STEP : ROW_TEXT_ROWS;
                final int itemHeight = last ? remaining - 2 * ITEM_INSET : ITEM_SIZE;
                final Component desc = rowDescription(index, last, descRows, card, scroll, send);
                body.add(Dialogs.item(
                        displayItem(card), ITEM_SIZE, itemHeight, true, DialogBody.plainMessage(desc, DESC_WIDTH)));
            }
        }
        final var close = send.action((player, response) -> {
            player.closeDialog();
            onClose.run();
        });
        return Dialog.create(builder -> builder.empty()
                .base(Dialogs.base(title.build()).body(body).build())
                .type(Dialogs.bodyOnly(BodyLine.normalButton(document.label("close")), BodyLine.NATIVE_BUTTON, close)));
    }

    /** The top header band carrying the panel, milestone rail and spins badge. */
    DialogCanvas headerCanvas() {
        final DialogCanvas canvas = DialogCanvas.header(DialogPanel.WIDE_161, HEADER_ROWS);
        placeRailAndSpins(canvas);
        return canvas;
    }

    private DialogCanvas emptyCanvas() {
        final DialogCanvas canvas = DialogCanvas.of(DialogPanel.WIDE_161);
        placeRailAndSpins(canvas);
        return canvas;
    }

    private void placeRailAndSpins(final DialogCanvas canvas) {
        final String label = spinsLabel();
        final int spinsWidth = spinsWidth(label);
        final int railWidth = WIDTH - spinsWidth - RAIL_SPINS_GAP;
        canvas.rail(0, 3, railWidth, totalMilestones, currentMilestone);
        final Component tooltip = share.available()
                ? Tooltip.hover(
                        document.label("share-expected", new ShareLine(share.spins(), share.budget())), null, null)
                : Tooltip.hover(document.label("share-unlinked"), null, null);
        canvas.counterBadge(
                WIDTH - spinsWidth,
                0,
                spinsWidth,
                Symbol.WHEEL,
                Colours.ACCENT,
                label,
                Colours.TITLE,
                new BodyLine.Press(null, tooltip));
    }

    String spinsLabel() {
        return share.available() ? Integer.toString(share.spins()) : "-";
    }

    int spinsWidth(final String label) {
        final int measured = Symbol.BEFORE_TEXT + Letters.boldVisibleWidth(label) + 10;
        return Math.max(MIN_SPINS_WIDTH, Math.min(MAX_SPINS_WIDTH, measured));
    }

    /** The left-aligned description for visible row {@code index}, framed so its focus outline stays hidden. */
    Component rowDescription(
            final int index,
            final boolean last,
            final int descRows,
            final Card card,
            final ScrollState scroll,
            final Dialogs.Send send) {
        final int cardWidth =
                scroll.scrollable() ? DESC_WIDTH - ScrollState.COLUMN_WIDTH - BodyLine.SIDE_GAP : DESC_WIDTH;
        final Pen pen = Pen.start();
        drawCard(pen, cardWidth, card, send);
        if (scroll.scrollable()) {
            drawScrollControl(pen, index, scroll, send);
        }
        return FocusRing.frameBox(
                pen.build(0), DESC_WIDTH, descRows, last ? FocusRing.Ground.PANEL_FOOT : FocusRing.Ground.PANEL);
    }

    private void drawCard(final Pen pen, final int cardWidth, final Card card, final Dialogs.Send send) {
        final Objective objective = card.objective();
        final ObjectiveRow row = card.row();
        final String name = objectiveName.apply(objective);
        final boolean done = row.completed();
        final long capped = Math.min(Math.max(0L, row.amount()), row.target());
        final long ownMine =
                share.line(objective.key()).map(OwnShare.Line::mine).orElse(0L);
        final TextColor ink = done ? Colours.FAINT : Colours.INK;
        final TextColor soft = done ? Colours.FAINT : Colours.SOFT;
        final boolean isAdv = objective.type() == ObjectiveType.ADVANCEMENT;
        final Component hover = cardTooltip(objective, name, capped, row.target(), done, ownMine);

        final BodyLine plate = BodyLine.start(-7)
                .button(
                        new BodyLine.Press(null, hover),
                        part -> part.cardPlate(cardWidth, done ? Look.DISABLED : Look.NORMAL));
        pen.moveTo(0).append(plate.build(), plate.width());

        final int infoRight = cardWidth - 4 - HAND_IN_PLATE_WIDTH - 6;
        drawOwnContribution(pen, infoRight, isAdv, ownMine, soft);
        final int ownRoom = ownWidth(isAdv, ownMine);
        final int nameRoom = Math.max(0, infoRight - 5 - (ownRoom > 0 ? ownRoom + 6 : 0));
        pen.moveTo(5).text(-2, Letters.cut(name, nameRoom), ink);

        final String count = shortCount(capped, locale) + "/" + shortCount(row.target(), locale);
        final int countWidth = Letters.visibleWidth(count);
        final int countRoom = countWidth + (isAdv ? Symbol.BEFORE_TEXT : 0);
        final int barWidth = Math.max(0, infoRight - 5 - countRoom - 5);
        if (barWidth > 0) {
            final BodyLine bar = BodyLine.textRow(11).varBar(barWidth, row.ratio(), 0.0, done);
            pen.moveTo(5).append(bar.build(), bar.width());
        }
        final int countX = infoRight - countWidth;
        if (isAdv) {
            pen.moveTo(countX - Symbol.BEFORE_TEXT).symbol(10, Symbol.PEOPLE, soft);
        }
        pen.moveTo(countX).text(10, count, soft);
        drawCardAction(pen, cardWidth, objective, row, done, send);
    }

    private void drawOwnContribution(
            final Pen pen, final int right, final boolean isAdv, final long ownMine, final TextColor soft) {
        if (!share.available()) {
            pen.moveTo(right - Letters.visibleWidth("-")).text(-2, "-", soft);
        } else if (isAdv) {
            if (ownMine > 0) {
                pen.moveTo(right - Symbol.ADVANCE + 1).symbol(-2, Symbol.TICK, soft);
            }
        } else {
            final String text = shortCount(ownMine, locale);
            pen.moveTo(right - Letters.visibleWidth(text)).text(-2, text, soft);
        }
    }

    private int ownWidth(final boolean isAdv, final long ownMine) {
        if (!share.available()) {
            return Letters.visibleWidth("-");
        }
        if (isAdv) {
            return ownMine > 0 ? Symbol.ADVANCE : 0;
        }
        return Letters.visibleWidth(shortCount(ownMine, locale));
    }

    private void drawCardAction(
            final Pen pen,
            final int cardWidth,
            final Objective objective,
            final ObjectiveRow row,
            final boolean done,
            final Dialogs.Send send) {
        if (done) {
            pen.moveTo(cardWidth - 13).symbol(5, Symbol.TICK, Colours.FAINT);
        } else if (objective.type() == ObjectiveType.HAND_IN) {
            final BodyLine.Press handInPress = readOnly
                    ? BodyLine.Press.NONE
                    : new BodyLine.Press(send.click(player -> openHandIn(player, objective, row)), null);
            final BodyLine button = BodyLine.start(0)
                    .button(
                            handInPress,
                            part -> part.plate(
                                    HAND_IN_PLATE_WIDTH,
                                    Symbol.HANDIN,
                                    document.label("hand-in-button"),
                                    Look.PRIMARY));
            pen.moveTo(cardWidth - 4 - HAND_IN_PLATE_WIDTH).append(button.build(), button.width());
        }
    }

    private void drawScrollControl(final Pen pen, final int index, final ScrollState scroll, final Dialogs.Send send) {
        final int scrollX = DESC_WIDTH - ScrollState.COLUMN_WIDTH;
        if (index == 0) {
            final Look look = scroll.canScrollUp() ? Look.NORMAL : Look.DISABLED;
            final BodyLine.Press press = scroll.canScrollUp()
                    ? new BodyLine.Press(send.click(player -> show(player, scroll.stepUp())), null)
                    : BodyLine.Press.NONE;
            final BodyLine up = BodyLine.start(0).button(press, part -> {
                part.symbolPlate(Symbol.UP, look.ink(), look);
                part.words(document.label("scroll-up"));
            });
            pen.moveTo(scrollX).append(up.build(), up.width());
        } else if (index == 1) {
            drawCompactTrack(pen, scrollX, scroll, send);
        } else if (index == VISIBLE_ROWS - 1) {
            final Look look = scroll.canScrollDown() ? Look.NORMAL : Look.DISABLED;
            final BodyLine.Press press = scroll.canScrollDown()
                    ? new BodyLine.Press(send.click(player -> show(player, scroll.stepDown())), null)
                    : BodyLine.Press.NONE;
            final BodyLine down = BodyLine.start(0).button(press, part -> {
                part.symbolPlate(Symbol.DOWN, look.ink(), look);
                part.words(document.label("scroll-down"));
            });
            pen.moveTo(scrollX).append(down.build(), down.width());
        }
    }

    private void drawCompactTrack(final Pen pen, final int scrollX, final ScrollState scroll, final Dialogs.Send send) {
        final BodyLine track = BodyLine.start(-7).scrollTrack(ScrollState.COMPACT_TRACK_HEIGHT);
        pen.moveTo(scrollX).append(track.build(), track.width());
        final ScrollState.Strip strip = scroll.strip(ScrollState.COMPACT_TRACK_INNER);
        if (strip.top() > 0 && scroll.canScrollUp()) {
            drawTrackClicks(pen, scrollX + 2, -4, strip.top(), send.click(player -> show(player, scroll.pageUp())));
        }
        drawTrackStrip(pen, scrollX + 2, -4 + strip.top(), strip.height());
        final int below = ScrollState.COMPACT_TRACK_INNER - strip.bottom();
        if (below > 0 && scroll.canScrollDown()) {
            drawTrackClicks(
                    pen,
                    scrollX + 2,
                    -4 + strip.bottom(),
                    below,
                    send.click(player -> show(player, scroll.pageDown())));
        }
    }

    private static void drawTrackStrip(final Pen pen, final int x, final int startShift, final int stripHeight) {
        int rest = stripHeight;
        int shift = startShift;
        for (final int size : new int[] {16, 8, 4}) {
            while (rest >= size) {
                final BodyLine piece = BodyLine.start(shift).scrollStrip(size);
                pen.moveTo(x).append(piece.build(), piece.width());
                shift += size;
                rest -= size;
            }
        }
    }

    private static void drawTrackClicks(
            final Pen pen, final int x, final int startShift, final int span, final ClickEvent click) {
        final BodyLine.Press press = new BodyLine.Press(click, null);
        int rest = span;
        int shift = startShift;
        while (rest >= ScrollState.STRIP_STEP) {
            final BodyLine hit = BodyLine.textRow(shift).button(press, part -> part.gap(ScrollState.STRIP_WIDTH));
            pen.moveTo(x).append(hit.build(), hit.width());
            shift += ScrollState.STRIP_STEP;
            rest -= ScrollState.STRIP_STEP;
        }
    }

    private ItemStack displayItem(final Card card) {
        final Objective objective = card.objective();
        final ObjectiveRow row = card.row();
        final String name = objectiveName.apply(objective);
        final long capped = Math.min(Math.max(0L, row.amount()), row.target());
        final long ownMine =
                share.line(objective.key()).map(OwnShare.Line::mine).orElse(0L);
        final ItemStack stack =
                new ItemStack(ObjectiveIcons.material(objective, advancementIcon, ObjectiveIcons::isServerItem));
        stack.setData(
                DataComponentTypes.ITEM_NAME,
                Component.text(name, Colours.TOOLTIP_TITLE).decoration(TextDecoration.ITALIC, false));
        stack.setData(
                DataComponentTypes.LORE,
                ItemLore.lore(itemTooltipLines(objective, capped, row.target(), row.completed(), ownMine)));
        stack.setData(DataComponentTypes.TOOLTIP_STYLE, Tooltip.STYLE);
        stack.setData(
                DataComponentTypes.TOOLTIP_DISPLAY,
                TooltipDisplay.tooltipDisplay()
                        .addHiddenComponents(
                                DataComponentTypes.ATTRIBUTE_MODIFIERS,
                                DataComponentTypes.ENCHANTMENTS,
                                DataComponentTypes.STORED_ENCHANTMENTS,
                                DataComponentTypes.POTION_CONTENTS)
                        .build());
        return stack;
    }

    private List<Component> itemTooltipLines(
            final Objective objective, final long capped, final long target, final boolean done, final long ownMine) {
        final List<Component> lines = new ArrayList<>();
        final String progressLine = progressText(objective, capped, target, done);
        lines.add(Component.text(progressLine, Colours.TOOLTIP_TEXT).decoration(TextDecoration.ITALIC, false));
        final @Nullable String ownLine = ownText(objective, ownMine);
        if (ownLine != null) {
            lines.add(Component.text(ownLine, Colours.TOOLTIP_TEXT).decoration(TextDecoration.ITALIC, false));
        }
        return lines;
    }

    private String progressText(final Objective objective, final long capped, final long target, final boolean done) {
        if (done) {
            return document.label("finished");
        }
        return document.label(
                objective.type() == ObjectiveType.HAND_IN ? "progress-hand-in" : "progress-counted",
                new Count(capped, target));
    }

    private @Nullable String ownText(final Objective objective, final long ownMine) {
        if (!share.available()) {
            return document.label("share-unlinked");
        }
        if (objective.type() == ObjectiveType.ADVANCEMENT) {
            return ownMine > 0 ? document.label("own-done") : null;
        }
        return document.label("own-amount", new OwnAmount(ownMine));
    }

    private Component cardTooltip(
            final Objective objective,
            final String name,
            final long capped,
            final long target,
            final boolean done,
            final long ownMine) {
        final String progressLine = progressText(objective, capped, target, done);
        final @Nullable String ownLine = ownText(objective, ownMine);
        final String detail = ownLine == null ? progressLine : progressLine + "\n" + ownLine;
        return objectiveHover(objective, name, detail, null);
    }

    private Component objectiveHover(
            final Objective objective, final String name, final String detail, final @Nullable String hint) {
        final Objective.ItemReward reward = objective.itemReward();
        if (reward == null || renderer == null) {
            return Tooltip.hover(name, detail, hint);
        }
        final var displayed = TakenItems.one(reward.item(), reward.data());
        if (displayed == null) {
            return Tooltip.hover(name, detail, hint);
        }
        return renderer.format(
                locale,
                REWARD_HOVER.with(new RewardHover(
                        name,
                        detail,
                        reward.amount(),
                        GameLines.of(displayed.effectiveName()),
                        hint != null,
                        hint == null ? "" : hint)));
    }

    private void openHandIn(final Player player, final Objective objective, final ObjectiveRow row) {
        if (renderer == null || documents == null) {
            return;
        }
        new HandInGui(
                        renderer,
                        documents,
                        locale,
                        milestone.key(),
                        resetGeneration,
                        appliedRevision,
                        objective,
                        row.amount(),
                        row.target(),
                        row.completed(),
                        confirm,
                        nextTick)
                .open(player);
    }

    List<Card> cards() {
        final List<Card> cards = new ArrayList<>();
        for (final ObjectiveRow row : rows) {
            milestone.objective(row.key()).ifPresent(objective -> cards.add(new Card(objective, row)));
        }
        return List.copyOf(cards);
    }

    record Card(Objective objective, ObjectiveRow row) {}

    /**
     * Shortens counts from 1000 up in thousands, cut and never rounded up (8999 becomes 8.9k / 8,9k, never 9k).
     * Uses a comma in German and a dot in English.
     */
    static String shortCount(final long value, final Locale locale) {
        final long n = Math.max(0L, value);
        if (n < 1000L) {
            return Long.toString(n);
        }
        final long tenths = n / 100L;
        final long whole = tenths / 10L;
        final long frac = tenths % 10L;
        if (frac == 0L) {
            return whole + "k";
        }
        final char separator = Locale.GERMAN.getLanguage().equals(locale.getLanguage()) ? ',' : '.';
        return whole + String.valueOf(separator) + frac + "k";
    }
}
