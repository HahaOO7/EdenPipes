package at.haha007.edenpipes.topology;

import at.haha007.edenpipes.config.EdenConfig;
import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.filter.SignCache;
import at.haha007.edenpipes.index.LongIntMap;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.transfer.PortRegistry;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;

import java.util.Arrays;
import java.util.function.Supplier;

/**
 * Flood-fill topology builder (§3.1). Pane steps jump to the block beyond the pane
 * (§1.1); glass/pane colour rules gate every step. Budget-checked every 256 nodes:
 * on overrun it aborts without a partial cache entry (§3.1).
 *
 * <p>Hot-path shape (measured: a rebuild must stay well under CraftBook's per-pulse
 * full walk or post-edit pulses lose): primitive growable arrays (no boxing), each
 * block probed exactly once (material kept for the colour rules), and
 * {@code getBlockData()} only for pistons — facing is only ever read for those.
 * Node discovery order and edge order match the naive builder exactly.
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

    private static boolean isTraversablePipe(Material mat, EdenConfig cfg) {
        TubeClassifier.TubeKind kind = TubeClassifier.kindOf(mat);
        if (kind == TubeClassifier.TubeKind.DROPPER) return cfg.dropperDropsItems();
        return TubeClassifier.isPipeBlock(mat);
    }

    private static boolean isPipeBlockForTopology(Material mat, EdenConfig cfg) {
        TubeClassifier.TubeKind kind = TubeClassifier.kindOf(mat);
        if (kind == TubeClassifier.TubeKind.DROPPER) return cfg.dropperDropsItems();
        return TubeClassifier.isPipeBlock(mat);
    }

    /** Mutable per-build scratch, allocated once per build and trimmed into the Network. */
    private static final class State {
        long[] positions;
        Material[] materials; // probed once at discovery; fromMat for colour rules
        TubeClassifier.TubeKind[] kinds;
        BlockFace[] facings;
        PipeFilter[] filters;
        Network.SinkKind[] sinks;
        long[] chunkKeys; // deduped via chunkSet, insertion order
        final LongIntMap chunkSet = new LongIntMap(64);
        long[] truncatedChunkKeys; // unloaded border chunks, deduped via truncatedChunkSet
        final LongIntMap truncatedChunkSet = new LongIntMap(64);
        int[] edgeStart; // -1 until the node is expanded
        int[] edgeCount;
        int[] edgeEnds;
        int n;
        int chunkN;
        int truncatedN;
        int edgeN;
        final LongIntMap indexByPos;

        State(int capacity) {
            positions = new long[capacity];
            materials = new Material[capacity];
            kinds = new TubeClassifier.TubeKind[capacity];
            facings = new BlockFace[capacity];
            filters = new PipeFilter[capacity];
            sinks = new Network.SinkKind[capacity];
            chunkKeys = new long[Math.min(capacity, 64)];
            truncatedChunkKeys = new long[16];
            edgeStart = new int[capacity];
            edgeCount = new int[capacity];
            Arrays.fill(edgeStart, -1);
            edgeEnds = new int[capacity * 2];
            indexByPos = new LongIntMap(capacity);
        }

        void ensureNodeCapacity() {
            if (n < positions.length) return;
            int newCap = positions.length * 2;
            positions = Arrays.copyOf(positions, newCap);
            materials = Arrays.copyOf(materials, newCap);
            kinds = Arrays.copyOf(kinds, newCap);
            facings = Arrays.copyOf(facings, newCap);
            filters = Arrays.copyOf(filters, newCap);
            sinks = Arrays.copyOf(sinks, newCap);
            // chunkKeys grows independently in addChunkKey; not tied to node capacity
            int oldCap = edgeStart.length;
            edgeStart = Arrays.copyOf(edgeStart, newCap);
            Arrays.fill(edgeStart, oldCap, newCap, -1);
            edgeCount = Arrays.copyOf(edgeCount, newCap);
        }

        void addChunkKey(long key) {
            if (chunkSet.get(key, -1) >= 0) return;
            chunkSet.put(key, 1);
            if (chunkN == chunkKeys.length) chunkKeys = Arrays.copyOf(chunkKeys, chunkKeys.length * 2);
            chunkKeys[chunkN++] = key;
        }

        void addTruncatedChunkKey(long key) {
            if (truncatedChunkSet.get(key, -1) >= 0) return;
            truncatedChunkSet.put(key, 1);
            if (truncatedN == truncatedChunkKeys.length) truncatedChunkKeys = Arrays.copyOf(truncatedChunkKeys, truncatedChunkKeys.length * 2);
            truncatedChunkKeys[truncatedN++] = key;
        }

        void addEdge(int target) {
            if (edgeN == edgeEnds.length) edgeEnds = Arrays.copyOf(edgeEnds, edgeEnds.length * 2);
            edgeEnds[edgeN++] = target;
        }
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
        boolean traverseUnloaded = cfg.traverseUnloadedChunks();

        int sx = PackedPos.x(sourcePacked), sy = PackedPos.y(sourcePacked), sz = PackedPos.z(sourcePacked);
        Block sourceBlock = world.getBlockAt(sx, sy, sz);
        Material sourceMat = sourceBlock.getType();
        if (TubeClassifier.kindOf(sourceMat) != TubeClassifier.TubeKind.STICKY_PISTON) {
            return new Result(null, false, false);
        }

        State s = new State(Math.clamp(max, 16, 1024));
        addNode(s, world, cfg, sourceBlock, sourceMat, sourcePacked);
        if (hitMovingPiston) return new Result(null, false, false);

        int[] queue = new int[Math.clamp(max, 16, 4096)];
        int qHead = 0, qTail = 0;
        queue[qTail++] = 0;
        int expanded = 0;
        boolean capped = false;
        // Single-entry chunk-loaded cache: correct regardless of hit rate, and
        // loaded state cannot change mid-build when traversal does not load chunks.
        // Every unloaded neighbour chunk is recorded as a truncation point: the
        // cached network is missing whatever lies beyond it, so BlockIndex evicts
        // it when that chunk loads (next pulse then rebuilds across it).
        int lastChunkX = Integer.MIN_VALUE, lastChunkZ = Integer.MIN_VALUE;
        boolean lastChunkLoaded = false;

        while (qHead < qTail) {
            int node = queue[qHead++];
            expanded++;
            if (respectBudget && (expanded & 0xFF) == 0 && System.nanoTime() > deadlineNanos) {
                return new Result(null, false, true);
            }
            long nodePos = s.positions[node];
            int x = PackedPos.x(nodePos), y = PackedPos.y(nodePos), z = PackedPos.z(nodePos);
            Material fromMat = s.materials[node];
            s.edgeStart[node] = s.edgeN;
            s.edgeCount[node] = 0;

            for (BlockFace dir : DIRS) {
                int nx = x + dir.getModX(), ny = y + dir.getModY(), nz = z + dir.getModZ();
                if (!traverseUnloaded) {
                    int cx = nx >> 4, cz = nz >> 4;
                    if (cx != lastChunkX || cz != lastChunkZ) {
                        lastChunkX = cx;
                        lastChunkZ = cz;
                        lastChunkLoaded = world.isChunkLoaded(cx, cz);
                    }
                    if (!lastChunkLoaded) {
                        s.addTruncatedChunkKey(PackedPos.chunkKey(cx, cz));
                        continue;
                    }
                }
                Block neighbour = world.getBlockAt(nx, ny, nz);
                Material nMat = neighbour.getType();
                if (nMat == Material.MOVING_PISTON) hitMovingPiston = true;

                long targetPos = 0; // overwritten in both branches below (pane branch only when landed)
                Material targetMat = nMat; // overwritten in both branches below
                Block targetBlock;
                if (TubeClassifier.isPane(nMat)) {
                    // Pane chains are traversed straight only (§1.1): intermediate
                    // panes never become nodes, so a pane position can never turn a
                    // corner into a perpendicular arm. This simulates the old
                    // pane-node steps along `dir` until the first non-pane block:
                    // a step out of a landed pane node is a glass step, a step
                    // into a pane is a pane step (colour rules unchanged).
                    // Invariant: (stepX,stepY,stepZ)/stepMat/stepBlock is the
                    // block one step ahead of the current position along `dir`,
                    // already fetched; curMat is the current position's material.
                    Material curMat = fromMat;
                    int stepX = nx, stepY = ny, stepZ = nz;
                    Material stepMat = nMat;
                    Block stepBlock = neighbour;
                    Block landedBlock = null;
                    while (true) {
                        if (!TubeClassifier.isPane(stepMat)) {
                            // Only reachable stepping out of a landed pane node.
                            if (!isTraversablePipe(stepMat, cfg)
                                    || TubeClassifier.glassStepBlocked(curMat, stepMat)) break;
                            targetMat = stepMat;
                            targetPos = PackedPos.pack(stepX, stepY, stepZ);
                            landedBlock = stepBlock;
                            break;
                        }
                        int bx = stepX + dir.getModX(), by = stepY + dir.getModY(), bz = stepZ + dir.getModZ();
                        if (!traverseUnloaded) {
                            int cx = bx >> 4, cz = bz >> 4;
                            if (cx != lastChunkX || cz != lastChunkZ) {
                                lastChunkX = cx;
                                lastChunkZ = cz;
                                lastChunkLoaded = world.isChunkLoaded(cx, cz);
                            }
                            if (!lastChunkLoaded) {
                                s.addTruncatedChunkKey(PackedPos.chunkKey(cx, cz));
                                break;
                            }
                        }
                        Block beyond = world.getBlockAt(bx, by, bz);
                        Material bMat = beyond.getType();
                        if (bMat == Material.MOVING_PISTON) hitMovingPiston = true;
                        if (!isTraversablePipe(bMat, cfg)
                                || TubeClassifier.paneStepBlocked(curMat, stepMat, bMat)) break;
                        if (!TubeClassifier.isPane(bMat)) {
                            targetMat = bMat;
                            targetPos = PackedPos.pack(bx, by, bz);
                            landedBlock = beyond;
                            break;
                        }
                        // Beyond is another pane: the old model landed on it as a
                        // node. Continue straight only — never expand it sideways.
                        curMat = bMat;
                        stepX = bx + dir.getModX();
                        stepY = by + dir.getModY();
                        stepZ = bz + dir.getModZ();
                        if (!traverseUnloaded) {
                            int cx = stepX >> 4, cz = stepZ >> 4;
                            if (cx != lastChunkX || cz != lastChunkZ) {
                                lastChunkX = cx;
                                lastChunkZ = cz;
                                lastChunkLoaded = world.isChunkLoaded(cx, cz);
                            }
                            if (!lastChunkLoaded) {
                                s.addTruncatedChunkKey(PackedPos.chunkKey(cx, cz));
                                break;
                            }
                        }
                        stepBlock = world.getBlockAt(stepX, stepY, stepZ);
                        stepMat = stepBlock.getType();
                        if (stepMat == Material.MOVING_PISTON) hitMovingPiston = true;
                    }
                    if (landedBlock == null) continue;
                    targetBlock = landedBlock;
                } else {
                    if (!isTraversablePipe(nMat, cfg)) continue;
                    if (TubeClassifier.glassStepBlocked(fromMat, nMat)) continue;
                    targetPos = PackedPos.pack(nx, ny, nz);
                    targetBlock = neighbour;
                }

                int targetIdx = s.indexByPos.get(targetPos, -1);
                if (targetIdx < 0) {
                    if (s.n >= max) { capped = true; break; }
                    targetIdx = s.n;
                    addNode(s, world, cfg, targetBlock, targetMat, targetPos);
                    if (hitMovingPiston) return new Result(null, false, false);
                    if (qTail == queue.length) {
                        int[] grown = new int[queue.length * 2];
                        System.arraycopy(queue, 0, grown, 0, queue.length);
                        queue = grown;
                    }
                    queue[qTail++] = targetIdx;
                }
                // Dedup within this node's just-appended segment (out-degree <= 6).
                boolean dup = false;
                for (int e = s.edgeStart[node]; e < s.edgeN; e++) {
                    if (s.edgeEnds[e] == targetIdx) { dup = true; break; }
                }
                if (!dup) {
                    s.addEdge(targetIdx);
                    s.edgeCount[node]++;
                }
            }
            if (capped) break;
        }

        if (hitMovingPiston) return new Result(null, false, false);

        int n = s.n;
        int[][] adjacency = new int[n][];
        for (int i = 0; i < n; i++) {
            int start = s.edgeStart[i];
            adjacency[i] = start < 0 ? new int[0]
                    : Arrays.copyOfRange(s.edgeEnds, start, start + s.edgeCount[i]);
        }
        long[] chunkKeys = Arrays.copyOf(s.chunkKeys, s.chunkN);
        long[] truncatedChunkKeys = Arrays.copyOf(s.truncatedChunkKeys, s.truncatedN);
        Network network = new Network(
                Arrays.copyOf(s.positions, n),
                Arrays.copyOf(s.kinds, n),
                Arrays.copyOf(s.facings, n),
                Arrays.copyOf(s.filters, n),
                Arrays.copyOf(s.sinks, n),
                adjacency, chunkKeys, truncatedChunkKeys, s.indexByPos, capped && !allowPartial);
        if (capped && !allowPartial) return new Result(network, true, false);
        return new Result(network, capped, false);
    }

    private void addNode(State s, World world, EdenConfig cfg, Block block, Material mat, long packedPos) {
        TubeClassifier.TubeKind kind = TubeClassifier.kindOf(mat);
        BlockFace facing = BlockFace.SELF;
        PipeFilter filter = null;
        Network.SinkKind sink = Network.SinkKind.NONE;
        if (kind == TubeClassifier.TubeKind.PISTON || kind == TubeClassifier.TubeKind.STICKY_PISTON) {
            facing = block.getBlockData() instanceof Directional d ? d.getFacing() : BlockFace.SELF;
            filter = signCache.lookup(block);
        }
        if (kind == TubeClassifier.TubeKind.PISTON) {
            int fx = PackedPos.x(packedPos) + facing.getModX();
            int fy = PackedPos.y(packedPos) + facing.getModY();
            int fz = PackedPos.z(packedPos) + facing.getModZ();
            // The facing block decides sink vs gate, so its chunk must invalidate this
            // network when the destination is placed/broken across a chunk border.
            s.addChunkKey(PackedPos.chunkKeyOf(PackedPos.pack(fx, fy, fz)));
            boolean destLoaded = cfg.traverseUnloadedChunks() || world.isChunkLoaded(fx >> 4, fz >> 4);
            // Facing chunk unloaded: sink-vs-gate below is a guess (gate), so this
            // build is truncated there too and must not outlive that chunk's load.
            if (!destLoaded) s.addTruncatedChunkKey(PackedPos.chunkKey(fx >> 4, fz >> 4));
            if (destLoaded) {
                Block dest = world.getBlockAt(fx, fy, fz);
                Material destMat = dest.getType();
                if (destMat == Material.MOVING_PISTON) hitMovingPiston = true;
                // Sink only when facing an inventory endpoint that is not itself a pipe node (§1.3.5).
                if (!isPipeBlockForTopology(destMat, cfg) && ports.isEndpoint(dest)) {
                    sink = Network.SinkKind.PISTON;
                }
            }
        } else if (kind == TubeClassifier.TubeKind.DROPPER) {
            if (cfg.dropperDropsItems()) sink = Network.SinkKind.DROPPER;
        }
        s.ensureNodeCapacity();
        int idx = s.n++;
        s.indexByPos.put(packedPos, idx);
        s.positions[idx] = packedPos;
        s.materials[idx] = mat;
        s.kinds[idx] = kind;
        s.facings[idx] = facing;
        s.filters[idx] = filter;
        s.sinks[idx] = sink;
        s.addChunkKey(PackedPos.chunkKeyOf(packedPos));
    }
}
