package at.haha007.edenpipes.topology;

import at.haha007.edenpipes.config.EdenConfig;
import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.filter.SignCache;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.transfer.PortRegistry;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Flood-fill topology builder (§3.1). Pane steps jump to the block beyond the pane
 * (§1.1); glass/pane colour rules gate every step. Budget-checked every 256 nodes:
 * on overrun it aborts without a partial cache entry (§3.1).
 */
public final class NetworkBuilder {

    public record Result(Network network, boolean tooLarge, boolean aborted) {}

    private static final BlockFace[] DIRS = {
            BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN};

    private final PortRegistry ports;
    private final SignCache signCache;
    private final Supplier<EdenConfig> config;
    // Set when a probe touches a MOVING_PISTON: that block settles silently a
    // tick later (no event), so a network built around it must never be cached.
    // Main-thread only, reset at the start of every build.
    private boolean hitMovingPiston;

    public NetworkBuilder(PortRegistry ports, SignCache signCache, Supplier<EdenConfig> config) {
        this.ports = ports;
        this.signCache = signCache;
        this.config = config;
    }

    /**
     * @param deadlineNanos budget deadline; ignored when {@code respectBudget} is false (fallback walk)
     * @param allowPartial  when true (fallback §3.5), hitting the block cap returns the partial graph
     */
    public Result build(World world, long sourcePacked, long deadlineNanos,
                        boolean respectBudget, boolean allowPartial) {
        hitMovingPiston = false;
        EdenConfig cfg = config.get();
        int max = cfg.maxNetworkBlocks();

        List<Long> positions = new ArrayList<>();
        List<TubeClassifier.TubeKind> kinds = new ArrayList<>();
        List<BlockFace> facings = new ArrayList<>();
        List<PipeFilter> filters = new ArrayList<>();
        List<Network.SinkKind> sinks = new ArrayList<>();
        List<List<Integer>> edges = new ArrayList<>();
        Map<Long, Integer> indexByPos = new HashMap<>();
        Set<Long> chunkKeys = new HashSet<>();

        int sx = PackedPos.x(sourcePacked), sy = PackedPos.y(sourcePacked), sz = PackedPos.z(sourcePacked);
        Block sourceBlock = world.getBlockAt(sx, sy, sz);
        if (TubeClassifier.kindOf(sourceBlock.getType()) != TubeClassifier.TubeKind.STICKY_PISTON) {
            return new Result(null, false, false);
        }
        addNode(world, sourceBlock, sourcePacked, positions, kinds, facings, filters, sinks, edges, indexByPos, chunkKeys);
        if (hitMovingPiston) return new Result(null, false, false);

        int[] queue = new int[Math.clamp(max, 16, 4096)];
        int qHead = 0, qTail = 0;
        queue[qTail++] = 0;
        int expanded = 0;
        boolean capped = false;

        while (qHead < qTail) {
            int node = queue[qHead++];
            expanded++;
            if (respectBudget && (expanded & 0xFF) == 0 && System.nanoTime() > deadlineNanos) {
                return new Result(null, false, true);
            }
            long nodePos = positions.get(node);
            int x = PackedPos.x(nodePos), y = PackedPos.y(nodePos), z = PackedPos.z(nodePos);
            org.bukkit.Material fromMat = world.getBlockAt(x, y, z).getType();

            for (BlockFace dir : DIRS) {
                int nx = x + dir.getModX(), ny = y + dir.getModY(), nz = z + dir.getModZ();
                if (!cfg.traverseUnloadedChunks() && !world.isChunkLoaded(nx >> 4, nz >> 4)) continue;
                Block neighbour = world.getBlockAt(nx, ny, nz);
                org.bukkit.Material nMat = neighbour.getType();
                if (nMat == Material.MOVING_PISTON) hitMovingPiston = true;

                long targetPos;
                org.bukkit.Material targetMat;
                if (TubeClassifier.isPane(nMat)) {
                    int bx = nx + dir.getModX(), by = ny + dir.getModY(), bz = nz + dir.getModZ();
                    if (!cfg.traverseUnloadedChunks() && !world.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                    Block beyond = world.getBlockAt(bx, by, bz);
                    targetMat = beyond.getType();
                    if (targetMat == Material.MOVING_PISTON) hitMovingPiston = true;
                    if (!TubeClassifier.isPipeBlock(targetMat)) continue;
                    if (TubeClassifier.paneStepBlocked(fromMat, nMat, targetMat)) continue;
                    targetPos = PackedPos.pack(bx, by, bz);
                } else {
                    if (!TubeClassifier.isPipeBlock(nMat)) continue;
                    if (TubeClassifier.glassStepBlocked(fromMat, nMat)) continue;
                    targetPos = PackedPos.pack(nx, ny, nz);
                }

                Integer existing = indexByPos.get(targetPos);
                int targetIdx;
                if (existing == null) {
                    if (positions.size() >= max) { capped = true; break; }
                    targetIdx = positions.size();
                    Block targetBlock = world.getBlockAt(PackedPos.x(targetPos), PackedPos.y(targetPos), PackedPos.z(targetPos));
                    addNode(world, targetBlock, targetPos, positions, kinds, facings, filters, sinks, edges, indexByPos, chunkKeys);
                    if (hitMovingPiston) return new Result(null, false, false);
                    if (qTail == queue.length) {
                        int[] grown = new int[queue.length * 2];
                        System.arraycopy(queue, 0, grown, 0, queue.length);
                        queue = grown;
                    }
                    queue[qTail++] = targetIdx;
                } else {
                    targetIdx = existing;
                }
                List<Integer> out = edges.get(node);
                if (!out.contains(targetIdx)) out.add(targetIdx);
            }
            if (capped) break;
        }

        if (hitMovingPiston) return new Result(null, false, false);

        int n = positions.size();
        int[][] adjacency = new int[n][];
        for (int i = 0; i < n; i++) {
            List<Integer> e = edges.get(i);
            adjacency[i] = new int[e.size()];
            for (int j = 0; j < e.size(); j++) adjacency[i][j] = e.get(j);
        }
        Network network = new Network(
                positions.stream().mapToLong(Long::longValue).toArray(),

                kinds.toArray(new TubeClassifier.TubeKind[0]),
                facings.toArray(new BlockFace[0]),
                filters.toArray(new PipeFilter[0]),
                sinks.toArray(new Network.SinkKind[0]),
                adjacency, chunkKeys, capped && !allowPartial);
        if (capped && !allowPartial) return new Result(network, true, false);
        return new Result(network, capped, false);
    }

    private void addNode(World world, Block block, long packedPos,
                         List<Long> positions, List<TubeClassifier.TubeKind> kinds, List<BlockFace> facings,
                         List<PipeFilter> filters, List<Network.SinkKind> sinks, List<List<Integer>> edges,
                         Map<Long, Integer> indexByPos, Set<Long> chunkKeys) {
        org.bukkit.Material mat = block.getType();
        TubeClassifier.TubeKind kind = TubeClassifier.kindOf(mat);
        BlockFace facing = block.getBlockData() instanceof Directional d ? d.getFacing() : BlockFace.SELF;
        PipeFilter filter = null;
        Network.SinkKind sink = Network.SinkKind.NONE;
        if (kind == TubeClassifier.TubeKind.PISTON || kind == TubeClassifier.TubeKind.STICKY_PISTON) {
            filter = signCache.lookup(block);
        }
        if (kind == TubeClassifier.TubeKind.PISTON) {
            int fx = PackedPos.x(packedPos) + facing.getModX();
            int fy = PackedPos.y(packedPos) + facing.getModY();
            int fz = PackedPos.z(packedPos) + facing.getModZ();
            // The facing block decides sink vs gate, so its chunk must invalidate this
            // network when the destination is placed/broken across a chunk border.
            chunkKeys.add(PackedPos.chunkKeyOf(PackedPos.pack(fx, fy, fz)));
            EdenConfig cfg = config.get();
            if (cfg.traverseUnloadedChunks() || world.isChunkLoaded(fx >> 4, fz >> 4)) {
                Block dest = world.getBlockAt(fx, fy, fz);
                if (dest.getType() == Material.MOVING_PISTON) hitMovingPiston = true;
                // Sink only when facing an inventory endpoint that is not itself a pipe node (§1.3.5).
                if (!TubeClassifier.isPipeBlock(dest.getType()) && ports.isEndpoint(dest)) {
                    sink = Network.SinkKind.PISTON;
                }
            }
        } else if (kind == TubeClassifier.TubeKind.DROPPER) {
            sink = Network.SinkKind.DROPPER;
        }
        indexByPos.put(packedPos, positions.size());
        positions.add(packedPos);
        kinds.add(kind);
        facings.add(facing);
        filters.add(filter);
        sinks.add(sink);
        edges.add(new ArrayList<>());
        chunkKeys.add(PackedPos.chunkKeyOf(packedPos));
    }
}
