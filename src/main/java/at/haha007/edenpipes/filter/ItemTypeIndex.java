package at.haha007.edenpipes.filter;

import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * ItemType registry indices (§4.2), built once at startup from Registry.ITEM.
 * Filters store ItemType indices only — never converted to Material (§1.4).
 * Stacks map Material -> ItemType -> index via a precomputed ordinal table.
 */
public final class ItemTypeIndex implements FilterParser.Resolver {

    private final Map<String, Integer> byPath = new HashMap<>();
    private final int[] byMaterialOrdinal;

    public ItemTypeIndex() {
        Map<ItemType, Integer> byType = new IdentityHashMap<>();
        int idx = 0;
        for (ItemType type : Registry.ITEM) {
            byPath.put(type.getKey().getKey(), idx);
            byType.put(type, idx);
            idx++;
        }
        byMaterialOrdinal = new int[Material.values().length];
        for (Material m : Material.values()) {
            ItemType type = m.asItemType();
            Integer i = type == null ? null : byType.get(type);
            byMaterialOrdinal[m.ordinal()] = i == null ? -1 : i;
        }
    }

    @Override
    public int indexOf(String path) {
        return byPath.getOrDefault(path, -1);
    }

    public int indexOf(Material material) {
        return byMaterialOrdinal[material.ordinal()];
    }

    public int indexOfStack(ItemStack stack) {
        return stack == null ? -1 : indexOf(stack.getType());
    }

    public int size() {
        return byPath.size();
    }
}
