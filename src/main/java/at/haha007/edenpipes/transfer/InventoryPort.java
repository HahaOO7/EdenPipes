package at.haha007.edenpipes.transfer;

import at.haha007.edenpipes.filter.PipeFilter;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * Inventory endpoint SPI (§3.3). Implementations work on the live inventory of the
 * block state, re-read slot contents immediately before mutating them, and never
 * void items: anything that cannot be placed is returned as a leftover.
 */
public interface InventoryPort {

    boolean matches(Block block);

    /**
     * Remove filter-passing stacks from the facing block.
     * @param oneStack true = exactly one full slot stack; false = all matching stacks.
     */
    List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack);

    /**
     * Insert stacks (manual merge loop, no Inventory.addItem).
     * @return leftover stacks that could not be placed (same objects, amounts reduced where merged).
     */
    List<ItemStack> put(Block facing, List<ItemStack> stacks);
}
