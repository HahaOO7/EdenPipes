package at.haha007.edenpipes.api.event;

import org.bukkit.block.Block;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Fired before a stack is offered to a sink destination (§1.6). Cancelling keeps the stack travelling. */
@SuppressWarnings("unused") // public API getters, consumed by event listeners
public final class PipePutEvent extends PipeEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Block destinationBlock;
    private final List<ItemStack> items;
    private boolean cancelled;

    public PipePutEvent(Block pistonBlock, Block destinationBlock, List<ItemStack> items) {
        super(pistonBlock);
        this.destinationBlock = destinationBlock;
        this.items = items;
    }

    public Block getDestinationBlock() { return destinationBlock; }
    public List<ItemStack> getItems() { return items; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
    @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
    public static @NotNull HandlerList getHandlerList() { return HANDLERS; }

}
