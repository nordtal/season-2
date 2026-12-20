package eu.nordtal.season.papercommon.player;

import eu.nordtal.season.database.mode.ModeStateStore.Container;
import eu.nordtal.season.database.mode.ModeStateStore.Stack;
import eu.nordtal.season.database.mode.ModeStateStore.State;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/** What a switch stores, copied so that a later change to the player shows as a difference. */
record ModeStateSnapshot(
        List<@Nullable ItemStack> inventory, List<@Nullable ItemStack> enderChest, int level, float experience) {

    static ModeStateSnapshot of(final Player player) {
        return new ModeStateSnapshot(
                copy(player.getInventory().getContents()),
                copy(player.getEnderChest().getContents()),
                player.getLevel(),
                player.getExp());
    }

    static List<@Nullable ItemStack> copy(final @Nullable ItemStack[] contents) {
        return Arrays.stream(contents)
                .map(stack -> stack == null || stack.isEmpty() ? null : stack.clone())
                .collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
    }

    State state() {
        final List<Stack> stacks = new ArrayList<>();
        add(stacks, Container.INVENTORY, inventory);
        add(stacks, Container.ENDER_CHEST, enderChest);
        return new State(level, experience, stacks);
    }

    static @Nullable Stack stack(final Container container, final int slot, final @Nullable ItemStack stack) {
        return stack == null
                ? null
                : new Stack(
                        container,
                        slot,
                        stack.getType().getKey().asString(),
                        stack.getAmount(),
                        stack.serializeAsBytes());
    }

    private static void add(
            final List<Stack> stacks, final Container container, final List<@Nullable ItemStack> contents) {
        for (int slot = 0; slot < contents.size(); slot++) {
            final Stack stored = stack(container, slot, contents.get(slot));
            if (stored != null) {
                stacks.add(stored);
            }
        }
    }
}
