package at.haha007.edenpipes.transfer;

import at.haha007.edenpipes.config.EdenConfig;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.entity.DropperBlockEntity;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/** Port selection (§3.3): externally registered ports first, then vanilla specifics, then Generic. */
public final class PortRegistry implements Listener {

    /** Resource reload may have (re)registered recipes (plugins re-register theirs
     * in earlier-priority handlers on this event): drop recipe-derived caches at
     * MONITOR so the next put rebuilds them from the current recipe set. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        PortImpls.invalidateRecipeCaches();
    }

    private final Supplier<EdenConfig> config;
    private final List<InventoryPort> custom = new ArrayList<>();
    private final InventoryPort furnace = new PortImpls.FurnacePort();
    private final InventoryPort crafter = new PortImpls.CrafterPort();
    private final InventoryPort jukebox = new PortImpls.JukeboxPort();
    private final InventoryPort dropper;
    private final InventoryPort brewingStand = new PortImpls.BrewingStandPort();
    private final InventoryPort generic = new PortImpls.Generic();

    public PortRegistry(Supplier<EdenConfig> config) {
        this.config = config;
        this.dropper = new PortImpls.DropperPort(config);
    }

    public boolean dropperDropsItems() {
        return config.get().dropperDropsItems();
    }

    public void invalidateRecipeCaches() {
        PortImpls.invalidateRecipeCaches();
    }

    // Vanilla Generic containers, by Material. Dispatching on Material avoids
    // block-entity snapshotting entirely. Anything not listed here falls through
    // to a native block-entity type check below.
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
        // Vanilla builtin types are 1:1 Material -> port: no snapshot/block-entity lookup needed.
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
        // Known non-container the fallback would only reject.
        if (type == Material.MOVING_PISTON) return null;
        // Fallback for container types not enumerated above: native block-entity type check
        // (no Bukkit state snapshot / NBT copy).
        BlockEntity be = ((CraftWorld) block.getWorld()).getHandle()
                .getBlockEntity(new net.minecraft.core.BlockPos(block.getX(), block.getY(), block.getZ()));
        if (be == null) return null;
        return switch (be) {
            case AbstractFurnaceBlockEntity ignored -> furnace;
            case CrafterBlockEntity ignored -> crafter;
            case JukeboxBlockEntity ignored -> jukebox;
            case DropperBlockEntity ignored -> dropper;
            case BrewingStandBlockEntity ignored -> brewingStand;
            case net.minecraft.world.Container ignored -> generic;
            default -> null;
        };
    }

    public boolean isEndpoint(Block block) {
        return select(block) != null;
    }
}
