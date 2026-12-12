package at.haha007.edenpipes.api.event;

import org.bukkit.block.Block;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

/** Fired when a signed piston's filter decides whether a stack may suck/pass/deliver (§1.6). Default allowed reflects the sign filter. */
@SuppressWarnings("unused") // public API getters, consumed by event listeners
public final class PipeFilterEvent extends PipeEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final ItemStack stack;
    private boolean allowed;
    private boolean cancelled;

    public PipeFilterEvent(Block pistonBlock, ItemStack stack, boolean allowed) {
        super(pistonBlock);
        this.stack = stack;
        this.allowed = allowed;
    }

    public ItemStack getStack() { return stack; }
    public boolean isAllowed() { return allowed; }
    public void setAllowed(boolean allowed) { this.allowed = allowed; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
    @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
    public static @NotNull HandlerList getHandlerList() { return HANDLERS; }

}
