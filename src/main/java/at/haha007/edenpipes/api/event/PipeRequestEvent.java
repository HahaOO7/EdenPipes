package at.haha007.edenpipes.api.event;

import org.bukkit.block.Block;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Seam for other plugins to inject items into a source piston's pulse (§1.6). Items added here travel (source sign filter still applies); filtered-out injected stacks return to the source inventory or drop at the piston. */
@SuppressWarnings("unused") // public API getters, consumed by event listeners
public final class PipeRequestEvent extends PipeEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final List<ItemStack> items = new ArrayList<>();
    private boolean cancelled;

    public PipeRequestEvent(Block pistonBlock) {
        super(pistonBlock);
    }

    public List<ItemStack> getItems() { return items; }

    @Override public boolean isCancelled() { return cancelled; }
    @Override public void setCancelled(boolean cancel) { this.cancelled = cancel; }
    @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
    public static @NotNull HandlerList getHandlerList() { return HANDLERS; }
}
