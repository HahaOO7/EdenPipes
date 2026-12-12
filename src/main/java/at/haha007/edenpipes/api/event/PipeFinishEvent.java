package at.haha007.edenpipes.api.event;

import org.bukkit.block.Block;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Fired at the end of a pulse that moved items (§1.6). Amounts reflect what was delivered to sinks. */
@SuppressWarnings("unused") // public API getters, consumed by event listeners
public final class PipeFinishEvent extends PipeEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final List<ItemStack> items;
    private final int deliveredAmount;

    public PipeFinishEvent(Block pistonBlock, List<ItemStack> items, int deliveredAmount) {
        super(pistonBlock);
        this.items = items;
        this.deliveredAmount = deliveredAmount;
    }

    public List<ItemStack> getItems() { return items; }
    public int getDeliveredAmount() { return deliveredAmount; }

    @Override public @NotNull HandlerList getHandlers() { return HANDLERS; }
    public static @NotNull HandlerList getHandlerList() { return HANDLERS; }

}
