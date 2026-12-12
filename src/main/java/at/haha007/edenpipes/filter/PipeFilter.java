package at.haha007.edenpipes.filter;

import org.bukkit.inventory.ItemStack;

import java.util.BitSet;
import java.util.function.ToIntFunction;

/**
 * Parsed sign filter (§4.2): bitsets over ItemType registry indices.
 * Type-only matching; meta/NBT never consulted. Empty include = pass-all.
 */
public final class PipeFilter {

    public static final PipeFilter PASS_ALL = new PipeFilter(new BitSet(), new BitSet(), null);

    private final BitSet includeTypes;
    private final BitSet excludeTypes;
    private final ToIntFunction<ItemStack> stackTypeIndex; // nullable in tests / PASS_ALL

    public PipeFilter(BitSet includeTypes, BitSet excludeTypes, ToIntFunction<ItemStack> stackTypeIndex) {
        this.includeTypes = includeTypes;
        this.excludeTypes = excludeTypes;
        this.stackTypeIndex = stackTypeIndex;
    }

    public boolean passesIndex(int itemTypeIndex) {
        if (itemTypeIndex < 0) return includeTypes.isEmpty();
        if (!includeTypes.isEmpty() && !includeTypes.get(itemTypeIndex)) return false;
        return !excludeTypes.get(itemTypeIndex);
    }

    public boolean passesStack(ItemStack stack) {
        int idx = stackTypeIndex != null ? stackTypeIndex.applyAsInt(stack) : -1;
        return passesIndex(idx);
    }

    public BitSet includeTypes() { return includeTypes; }
    public BitSet excludeTypes() { return excludeTypes; }

}
