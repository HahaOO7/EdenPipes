package at.haha007.edenpipes.transfer;

import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BrewingStand;
import org.bukkit.block.Container;
import org.bukkit.block.Crafter;
import org.bukkit.block.Dropper;
import org.bukkit.block.Furnace;
import org.bukkit.block.Jukebox;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Port selection (§3.3): externally registered ports first, then vanilla specifics, then Generic. */
public final class PortRegistry implements Listener {

    /** Resource reload may have (re)registered recipes (plugins re-register theirs
     * in earlier-priority handlers on this event): drop recipe-derived caches at
     * MONITOR so the next put rebuilds them from the current recipe set. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        PortImpls.invalidateRecipeCaches();
    }

    private final List<InventoryPort> custom = new ArrayList<>();
    private final InventoryPort furnace = new PortImpls.FurnacePort();
    private final InventoryPort crafter = new PortImpls.CrafterPort();
    private final InventoryPort jukebox = new PortImpls.JukeboxPort();
    private final InventoryPort dropper = new PortImpls.DropperPort();
    private final InventoryPort brewingStand = new PortImpls.BrewingStandPort();
    private final InventoryPort generic = new PortImpls.Generic();

    // Vanilla Generic containers, by Material. Dispatching on Material avoids
    // Block.getState() entirely: on this API getState() snapshots the block
    // entity (codec-copies its NBT, e.g. a shulker box's contents), which made
    // select() the pulse hot path when every port's matches() re-snapshotted.
    // Anything not listed here falls through to the shared-snapshot path below,
    // so an unlisted container type stays correct, just slower.
    private static final Set<Material> GENERIC_CONTAINERS = genericContainers();

    private static Set<Material> genericContainers() {
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (String name : new String[]{"CHEST", "TRAPPED_CHEST", "BARREL", "HOPPER", "DISPENSER",
                "COPPER_CHEST", "EXPOSED_COPPER_CHEST", "WEATHERED_COPPER_CHEST", "OXIDIZED_COPPER_CHEST",
                "WAXED_COPPER_CHEST", "WAXED_EXPOSED_COPPER_CHEST", "WAXED_WEATHERED_COPPER_CHEST", "WAXED_OXIDIZED_COPPER_CHEST"}) {
            Material m = Material.matchMaterial(name);
            if (m != null) out.add(m);
        }
        for (Material m : Material.values()) {
            // Not "_SHULKER_BOX": plain SHULKER_BOX itself would miss that suffix.
            if (m.name().endsWith("SHULKER_BOX")) out.add(m);
        }
        return out;
    }

    /** External plugins register a port for their blocks (§1.6). */
    public void register(InventoryPort port) {
        custom.addFirst(port);
    }

    public InventoryPort select(Block block) {
        if (block == null) return null;
        for (InventoryPort port : custom) {
            try { if (port.matches(block)) return port; } catch (RuntimeException ignored) { /* fall through */ }
        }
        // Vanilla builtin types are 1:1 Material -> BlockState class: no snapshot needed.
        Material type = block.getType();
        InventoryPort byMaterial = switch (type) {
            case FURNACE, BLAST_FURNACE, SMOKER -> furnace;
            case CRAFTER -> crafter;
            case JUKEBOX -> jukebox;
            case DROPPER -> dropper;
            case BREWING_STAND -> brewingStand;
            default -> GENERIC_CONTAINERS.contains(type) ? generic : null;
        };
        if (byMaterial != null) return byMaterial;
        // Known non-container the fallback would only snapshot to reject.
        if (type == Material.MOVING_PISTON) return null;
        // Fallback for container types not enumerated above: one shared snapshot
        // instead of one per port (previously ~10 getState() calls per select).
        var state = block.getState();
        return switch (state) {
            case Furnace ignored -> furnace;
            case Crafter ignored -> crafter;
            case Jukebox ignored -> jukebox;
            case Dropper ignored -> dropper;
            case BrewingStand ignored -> brewingStand;
            case Container ignored -> generic;
            default -> null;
        };
    }

    public boolean isEndpoint(Block block) {
        return select(block) != null;
    }
}
