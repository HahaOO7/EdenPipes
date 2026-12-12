package at.haha007.edenpipes.api.event;

import org.bukkit.block.Block;
import org.bukkit.event.Event;

/** Base for EdenPipes events (§1.6). Own event classes; CraftBook's are never fired. */
@SuppressWarnings("unused") // public API getters, consumed by event listeners
public abstract class PipeEvent extends Event {


    protected final Block pistonBlock;

    protected PipeEvent(Block pistonBlock) {
        this.pistonBlock = pistonBlock;
    }

    public Block getPistonBlock() {
        return pistonBlock;
    }
}
