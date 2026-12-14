package at.haha007.edenpipes.listener;

import at.haha007.edenpipes.config.EdenConfig;
import at.haha007.edenpipes.filter.SignCache;
import at.haha007.edenpipes.index.BlockIndex;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.TubeClassifier;
import at.haha007.edenpipes.transfer.PulseEngine;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.Jukebox;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Redstone trigger (§1.3.1), sign rules (§1.2), and topology invalidation (§3.1). */
public final class PipeListeners implements Listener {

    private final PulseEngine engine;
    private final BlockIndex index;
    private final SignCache signCache;
    private final Supplier<EdenConfig> config;

    private record PowerKey(UUID worldId, long packedPos) {}

    /** Tick of the last pulse per sticky piston: coalesces duplicate notifications. */
    private final Map<PowerKey, Long> lastPulseTick = new HashMap<>();

    /** Block types whose state change notifies neighbours as a redstone update (§1.3.1). */
    private static final java.util.Set<org.bukkit.Material> REDSTONE_SOURCES = redstoneSources();

    private static java.util.Set<org.bukkit.Material> redstoneSources() {
        var out = new java.util.HashSet<org.bukkit.Material>();
        for (String name : new String[]{"REDSTONE_WIRE", "REDSTONE_BLOCK", "REDSTONE_TORCH",
                "REDSTONE_WALL_TORCH", "REPEATER", "COMPARATOR", "LEVER", "OBSERVER",
                "DAYLIGHT_DETECTOR", "TRIPWIRE_HOOK", "SCULK_SENSOR", "CALIBRATED_SCULK_SENSOR"}) {
            org.bukkit.Material m = org.bukkit.Material.matchMaterial(name);
            if (m != null) out.add(m);
        }
        return out;
    }

    private static boolean isRedstoneSource(org.bukkit.Material type) {
        if (REDSTONE_SOURCES.contains(type)) return true;
        String name = type.name();
        return name.endsWith("_BUTTON") || name.endsWith("_PRESSURE_PLATE");
    }

    public PipeListeners(PulseEngine engine, BlockIndex index, SignCache signCache, Supplier<EdenConfig> config) {
        this.engine = engine;
        this.index = index;
        this.signCache = signCache;
        this.config = config;
    }

    public static boolean hasSignPermission(Player player, EdenConfig cfg) {
        if (player.hasPermission("edenpipes.sign")) return true;
        return cfg.craftbookPermissions() && player.hasPermission("craftbook.circuits.pipes");
    }

    /**
     * Trigger (§1.3.1), CraftBook's event set only: BlockRedstoneEvent,
     * BlockPlaceEvent, BlockBreakEvent. Every neighbouring redstone state
     * update pulls, whether or not it powers the piston (observer firing
     * beside it, wire change not directed at it).
     */
    @EventHandler(priority = EventPriority.NORMAL)
    public void onRedstone(BlockRedstoneEvent event) {
        Block block = event.getBlock();
        if (TubeClassifier.kindOf(block.getType()) == TubeClassifier.TubeKind.STICKY_PISTON) {
            pulse(block);
            return;
        }
        // Observer on/off and wire level steps fire this event on the changing
        // component (verified live); pull adjacent sticky pistons.
        if (isRedstoneSource(block.getType())) pulseAdjacentStickies(block);
    }

    /** Pulse every sticky piston directly neighbouring {@code source}. */
    private void pulseAdjacentStickies(Block source) {
        for (org.bukkit.block.BlockFace face : org.bukkit.block.BlockFace.values()) {
            if (face == org.bukkit.block.BlockFace.SELF) continue;
            Block neighbour = source.getRelative(face);
            if (TubeClassifier.kindOf(neighbour.getType()) == TubeClassifier.TubeKind.STICKY_PISTON) {
                pulse(neighbour);
            }
        }
    }

    private void pulse(Block piston) {
        var key = new PowerKey(piston.getWorld().getUID(),
                PackedPos.pack(piston.getX(), piston.getY(), piston.getZ()));
        long tick = org.bukkit.Bukkit.getCurrentTick();
        if (lastPulseTick.getOrDefault(key, -1L) == tick) return;
        lastPulseTick.put(key, tick);
        engine.onRedstone(piston.getWorld(), key.packedPos());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onSignChangeCreate(SignChangeEvent event) {
        String[] lines = plainLines(event);

        if (lines.length >= 2 && "[pipe]".equalsIgnoreCase(lines[1].trim())
                && !hasSignPermission(event.getPlayer(), config.get())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("You do not have permission to create a [Pipe] sign.", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        Block block = event.getBlock();
        signCache.invalidateAround(block);
        index.invalidateAt(block.getWorld(), block.getX(), block.getZ());
        engine.onInvalidateChunk(block.getWorld().getUID(), block.getX() >> 4, block.getZ() >> 4);
    }

    private static String[] plainLines(SignChangeEvent event) {
        var plain = PlainTextComponentSerializer.plainText();
        String[] lines = new String[4];
        for (int i = 0; i < 4; i++) {
            var c = event.line(i);
            lines[i] = c == null ? "" : plain.serialize(c);
        }
        return lines;
    }

    private boolean relevant(Block block) {
        if (TubeClassifier.isInvalidationRelevant(block.getType())) return true;
        var state = block.getState();
        return state instanceof Container || state instanceof Jukebox;
    }

    private void invalidate(Block block) {
        index.invalidateAt(block.getWorld(), block.getX(), block.getZ());
        signCache.invalidateAround(block);
        engine.onInvalidateChunk(block.getWorld().getUID(), block.getX() >> 4, block.getZ() >> 4);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlock();
        // The live block may not reflect the placement yet at handler time and
        // the API exposes no placed-state snapshot; the item in hand is the
        // timing-independent placed-type signal, so consult both.
        var placedType = block.getType();
        var itemType = event.getItemInHand().getType();
        if (relevant(block) || TubeClassifier.isInvalidationRelevant(itemType)) invalidate(block);
        // A redstone component appearing beside a sticky piston is a redstone
        // update (covers constant sources like redstone blocks, which never
        // fire BlockRedstoneEvent); a sticky piston placed already-powered
        // pulls immediately.
        if (isRedstoneSource(placedType) || isRedstoneSource(itemType)) {
            pulseAdjacentStickies(block);
        } else if ((TubeClassifier.kindOf(placedType) == TubeClassifier.TubeKind.STICKY_PISTON
                || TubeClassifier.kindOf(itemType) == TubeClassifier.TubeKind.STICKY_PISTON)
                && block.getBlockPower() > 0) {
            pulse(block);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (TubeClassifier.kindOf(block.getType()) == TubeClassifier.TubeKind.STICKY_PISTON) {
            lastPulseTick.remove(new PowerKey(block.getWorld().getUID(),
                    PackedPos.pack(block.getX(), block.getY(), block.getZ())));
        }
        // A redstone component disappearing beside a sticky piston is a redstone
        // update (constant sources fire no BlockRedstoneEvent on removal either).
        if (isRedstoneSource(block.getType())) pulseAdjacentStickies(block);
        if (relevant(block)) invalidate(block);
        // Breaking a sign's support pops the sign with no further event we
        // listen to; evict so no stale cached filter/network survives it.
        else if (block.getRelative(org.bukkit.block.BlockFace.UP).getType().name().endsWith("SIGN")) {
            invalidate(block);
        }
    }

    // A dispenser placing a block (e.g. a shulker box in a loader) fires no
    // BlockPlaceEvent, so without this the network cached while the spot was
    // empty stays a gate forever. Invalidate dispenser + facing block coords
    // (position-based, so handler timing vs. the actual placement is fine).
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (!TubeClassifier.isInvalidationRelevant(event.getItem().getType())) return;
        Block dispenser = event.getBlock();
        invalidate(dispenser);
        if (dispenser.getBlockData() instanceof org.bukkit.block.data.Directional d) {
            invalidate(dispenser.getRelative(d.getFacing()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFromTo(BlockFromToEvent event) {
        if (relevant(event.getToBlock())) invalidate(event.getToBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        invalidate(event.getBlock());
        for (Block moved : event.getBlocks()) invalidate(moved);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        invalidate(event.getBlock());
        for (Block moved : event.getBlocks()) invalidate(moved);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        for (Block block : event.blockList()) if (relevant(block)) invalidate(block);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        for (Block block : event.blockList()) if (relevant(block)) invalidate(block);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        // Networks built while this chunk was unloaded stopped at its border
        // (or guessed a piston facing into it); evict so the next pulse rebuilds
        // across it. No scan/rebuild on load — load stays cheap (§3.1).
        index.evictTruncatedOnLoad(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        index.evictChunk(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ());
        signCache.evictChunk(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
        java.util.function.Predicate<PowerKey> inChunk = k -> k.worldId().equals(event.getWorld().getUID())
                && (PackedPos.x(k.packedPos()) >> 4) == event.getChunk().getX()
                && (PackedPos.z(k.packedPos()) >> 4) == event.getChunk().getZ();
        lastPulseTick.keySet().removeIf(inChunk);
    }
}
