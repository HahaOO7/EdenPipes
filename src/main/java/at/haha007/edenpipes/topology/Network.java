package at.haha007.edenpipes.topology;

import at.haha007.edenpipes.filter.PipeFilter;
import org.bukkit.block.BlockFace;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Immutable cached topology for one connected pipe network (§3.1). Built once, evicted on epoch bump. */
public final class Network {

    public enum SinkKind { NONE, PISTON, DROPPER }

    final long[] positions;
    final TubeClassifier.TubeKind[] kinds;
    final BlockFace[] facings;
    final PipeFilter[] pistonFilters; // piston/sticky nodes only, null = no [Pipe] sign
    final SinkKind[] sinks;
    final int[][] adjacency; // directed edges, node indices
    final Map<Long, Integer> indexByPos = new HashMap<>();
    final Set<Long> chunkKeys;
    private final boolean hasGates;
    private final boolean tooLarge;

    Network(long[] positions, TubeClassifier.TubeKind[] kinds, BlockFace[] facings,
            PipeFilter[] pistonFilters, SinkKind[] sinks, int[][] adjacency,
            Set<Long> chunkKeys, boolean tooLarge) {
        this.positions = positions;
        this.kinds = kinds;
        this.facings = facings;
        this.pistonFilters = pistonFilters;
        this.sinks = sinks;
        this.adjacency = adjacency;
        this.chunkKeys = chunkKeys;
        this.tooLarge = tooLarge;
        boolean gates = false;
        for (int i = 0; i < kinds.length; i++) {
            indexByPos.put(positions[i], i);
            if (kinds[i] == TubeClassifier.TubeKind.PISTON && sinks[i] == SinkKind.NONE) gates = true;
        }
        this.hasGates = gates;
    }

    public int size() { return positions.length; }
    public boolean hasGates() { return hasGates; }
    public boolean tooLarge() { return tooLarge; }
    public Set<Long> chunkKeys() { return chunkKeys; }

    public int indexOf(long packedPos) {
        Integer i = indexByPos.get(packedPos);
        return i == null ? -1 : i;
    }

    public long position(int node) { return positions[node]; }
    public TubeClassifier.TubeKind kind(int node) { return kinds[node]; }
    public BlockFace facing(int node) { return facings[node]; }
    public PipeFilter filter(int node) { return pistonFilters[node]; }
    public SinkKind sinkKind(int node) { return sinks[node]; }
    public boolean isSink(int node) { return sinks[node] != SinkKind.NONE; }
    public int[] neighbours(int node) { return adjacency[node]; }
}
