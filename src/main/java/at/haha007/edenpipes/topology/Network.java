package at.haha007.edenpipes.topology;

import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.index.LongIntMap;
import org.bukkit.block.BlockFace;

/** Immutable cached topology for one connected pipe network (§3.1). Built once, evicted on epoch bump. */
public final class Network {

    public enum SinkKind { NONE, PISTON, DROPPER }

    final long[] positions;
    final TubeClassifier.TubeKind[] kinds;
    final BlockFace[] facings;
    final PipeFilter[] pistonFilters; // piston/sticky nodes only, null = no [Pipe] sign
    final SinkKind[] sinks;
    final int[][] adjacency; // directed edges, node indices
    final LongIntMap indexByPos;
    final long[] chunkKeys;
    /** Unloaded chunks (traverseUnloadedChunks off) where this build stopped at the
     *  border or could not classify a facing destination; evicted when such a chunk loads. */
    final long[] truncatedChunkKeys;
    private final boolean hasGates;
    private final boolean tooLarge;

    Network(long[] positions, TubeClassifier.TubeKind[] kinds, BlockFace[] facings,
            PipeFilter[] pistonFilters, SinkKind[] sinks, int[][] adjacency,
            long[] chunkKeys, long[] truncatedChunkKeys, LongIntMap indexByPos, boolean tooLarge) {
        this.positions = positions;
        this.kinds = kinds;
        this.facings = facings;
        this.pistonFilters = pistonFilters;
        this.sinks = sinks;
        this.adjacency = adjacency;
        this.chunkKeys = chunkKeys;
        this.truncatedChunkKeys = truncatedChunkKeys;
        this.tooLarge = tooLarge;
        this.indexByPos = indexByPos;
        boolean gates = false;
        for (int i = 0; i < kinds.length; i++) {
            // Conditional traversal: gate pistons, plus filtered sink pistons — a stack
            // rejected by a sink's filter must not travel beyond that sink node (§1.3.5).
            if (kinds[i] == TubeClassifier.TubeKind.PISTON
                    && (sinks[i] == SinkKind.NONE || pistonFilters[i] != null)) {
                gates = true;
                break;
            }
        }
        this.hasGates = gates;
    }

    public int size() { return positions.length; }
    public boolean hasGates() { return hasGates; }
    public boolean tooLarge() { return tooLarge; }
    public long[] chunkKeys() { return chunkKeys; }
    public long[] truncatedChunkKeys() { return truncatedChunkKeys; }

    public int indexOf(long packedPos) {
        return indexByPos.get(packedPos, -1);
    }

    public long position(int node) { return positions[node]; }
    public TubeClassifier.TubeKind kind(int node) { return kinds[node]; }
    public BlockFace facing(int node) { return facings[node]; }
    public PipeFilter filter(int node) { return pistonFilters[node]; }
    public SinkKind sinkKind(int node) { return sinks[node]; }
    public boolean isSink(int node) { return sinks[node] != SinkKind.NONE; }
    public int[] neighbours(int node) { return adjacency[node]; }
}
