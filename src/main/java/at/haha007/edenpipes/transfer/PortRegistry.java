package at.haha007.edenpipes.transfer;

import org.bukkit.block.Block;

import java.util.ArrayList;
import java.util.List;

/** Port selection (§3.3): externally registered ports first, then vanilla specifics, then Generic. */
public final class PortRegistry {

    private final List<InventoryPort> custom = new ArrayList<>();
    private final List<InventoryPort> builtin = List.of(
            new PortImpls.FurnacePort(),
            new PortImpls.CrafterPort(),
            new PortImpls.JukeboxPort(),
            new PortImpls.DropperPort(),
            new PortImpls.BrewingStandPort(),
            new PortImpls.Generic());

    /** External plugins register a port for their blocks (§1.6). */
    public void register(InventoryPort port) {
        custom.addFirst(port);
    }


    public InventoryPort select(Block block) {
        if (block == null) return null;
        for (InventoryPort port : custom) {
            try { if (port.matches(block)) return port; } catch (RuntimeException ignored) { /* fall through */ }
        }
        for (InventoryPort port : builtin) {
            if (port.matches(block)) return port;
        }
        return null;
    }

    public boolean isEndpoint(Block block) {
        return select(block) != null;
    }
}
