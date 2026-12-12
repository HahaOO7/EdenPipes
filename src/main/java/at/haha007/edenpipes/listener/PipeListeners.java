package at.haha007.edenpipes.listener;

import at.haha007.edenpipes.config.EdenConfig;
import at.haha007.edenpipes.filter.SignCache;
import at.haha007.edenpipes.index.BlockIndex;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.TubeClassifier;
import at.haha007.edenpipes.transfer.PulseEngine;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.Jukebox;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

import java.util.function.Supplier;

/** Redstone trigger (§1.3.1), sign rules (§1.2), and topology invalidation (§3.1). */
public final class PipeListeners implements Listener {

    private final PulseEngine engine;
    private final BlockIndex index;
    private final SignCache signCache;
    private final Supplier<EdenConfig> config;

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

    @EventHandler(priority = EventPriority.NORMAL)
    public void onRedstone(BlockRedstoneEvent event) {
        Block block = event.getBlock();
        if (TubeClassifier.kindOf(block.getType()) != TubeClassifier.TubeKind.STICKY_PISTON) return;
        // Every on/off transition, both edges; pure level changes (15->13) do not fire (§1.3.1).
        if ((event.getOldCurrent() > 0) == (event.getNewCurrent() > 0)) return;
        engine.onRedstone(block.getWorld(), PackedPos.pack(block.getX(), block.getY(), block.getZ()));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onSignChangeCreate(SignChangeEvent event) {
        String[] lines = plainLines(event);

        if (lines.length >= 2 && "[pipe]".equalsIgnoreCase(lines[1].trim())
                && !hasSignPermission(event.getPlayer(), config.get())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage("§cYou do not have permission to create a [Pipe] sign.");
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
        if (relevant(event.getBlock())) invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (relevant(event.getBlock())) invalidate(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent event) {
        if (relevant(event.getBlock())) invalidate(event.getBlock());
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
    public void onChunkUnload(ChunkUnloadEvent event) {
        index.evictChunk(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ());
        signCache.evictChunk(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
    }
}
