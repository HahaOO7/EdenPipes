package at.haha007.edenpipes.api.event;

import org.bukkit.block.Block;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;


import java.util.List;

/** Fired after a source piston has taken stacks from its facing block (§1.6). Mutating the list replaces what travels; removed stacks return to the source. */
@SuppressWarnings("unused") // public API getters, consumed by event listeners
public final class PipeSuckEvent extends PipeEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Block sourceBlock;
    private final List<ItemStack> items;
    private boolean cancelled;

    public PipeSuckEvent(Block pistonBlock, Block sourceBlock, List<ItemStack> items) {
        super(pistonBlock);
        this.sourceBlock = sourceBlock;
        this.items = items;
    }

    public Block getSourceBlock() { return sourceBlock; }
    /** Live list of taken stacks; edits take effect for this pulse. */
    public List<ItemStack> getItems() { return items; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
    @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
    public static @NotNull HandlerList getHandlerList() { return HANDLERS; }

}
