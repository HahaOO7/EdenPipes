package at.haha007.edenpipes.topology;

import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.index.LongIntMap;
import at.haha007.edenpipes.index.PackedPos;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathFinderTest {

    private static final TubeClassifier.TubeKind SRC = TubeClassifier.TubeKind.STICKY_PISTON;
    private static final TubeClassifier.TubeKind GLASS = TubeClassifier.TubeKind.GLASS;
    private static final TubeClassifier.TubeKind PISTON = TubeClassifier.TubeKind.PISTON;
    private static final Network.SinkKind NONE = Network.SinkKind.NONE;
    private static final Network.SinkKind SINK = Network.SinkKind.PISTON;

    private static Network network(TubeClassifier.TubeKind[] kinds, Network.SinkKind[] sinks, int[][] adjacency) {
        return network(kinds, sinks, adjacency, new PipeFilter[kinds.length]);
    }

    private static Network network(TubeClassifier.TubeKind[] kinds, Network.SinkKind[] sinks, int[][] adjacency, PipeFilter[] filters) {
        int n = kinds.length;
        long[] positions = new long[n];
        LongIntMap index = new LongIntMap(n);
        for (int i = 0; i < n; i++) {
            positions[i] = PackedPos.pack(i, 64, 0);
            index.put(positions[i], i);
        }
        BlockFace[] facings = new BlockFace[n];
        Arrays.fill(facings, BlockFace.EAST);
        long[] chunks = {PackedPos.chunkKey(0, 0)};
        return new Network(positions, kinds, facings, filters, sinks, adjacency, chunks, new long[0], index, false);
    }

    private static Network straight() {
        return network(
                new TubeClassifier.TubeKind[]{SRC, GLASS, PISTON},
                new Network.SinkKind[]{NONE, NONE, SINK},
                new int[][]{{1}, {2}, {}});
    }

    @Test
    void straightDelivery() {
        PathFinder.Result result = PathFinder.trace(straight(), 0, 64, false, true,
                _ -> true, (_, remaining) -> PathFinder.Offer.accepted(remaining));
        assertEquals(64, result.delivered());
        assertEquals(0, result.remainder());
        assertEquals(List.of(0, 1, 2), result.primaryPath());
        assertEquals(Set.of(2), result.destinationSinks());
        assertTrue(result.rejections().isEmpty());
    }

    @Test
    void gatePrunedAlternatePath() {
        Network network = network(
                new TubeClassifier.TubeKind[]{SRC, PISTON, GLASS, PISTON},
                new Network.SinkKind[]{NONE, NONE, NONE, SINK},
                new int[][]{{1, 2}, {3}, {3}, {}});
        PathFinder.Result result = PathFinder.trace(network, 0, 64, false, true,
                node -> node != 1, (_, remaining) -> PathFinder.Offer.accepted(remaining));
        assertEquals(64, result.delivered());
        assertEquals(List.of(0, 2, 3), result.primaryPath());
        assertEquals(1, result.rejections().size());
        assertEquals(1, result.rejections().getFirst().node());
        assertEquals(PathFinder.RejectReason.GATE_FILTER, result.rejections().getFirst().reason());
        assertEquals(List.of(1), result.blockedNodes());
    }

    @Test
    void gatePassesThrough() {
        Network network = network(
                new TubeClassifier.TubeKind[]{SRC, PISTON, PISTON},
                new Network.SinkKind[]{NONE, NONE, SINK},
                new int[][]{{1}, {2}, {}});
        PathFinder.Result result = PathFinder.trace(network, 0, 32, false, true,
                _ -> true, (_, remaining) -> PathFinder.Offer.accepted(remaining));
        assertEquals(32, result.delivered());
        assertEquals(List.of(0, 1, 2), result.primaryPath());
        assertTrue(result.rejections().isEmpty());
    }

    @Test
    void splitDeliveryRemainderChains() {
        Network network = network(
                new TubeClassifier.TubeKind[]{SRC, PISTON, PISTON},
                new Network.SinkKind[]{NONE, SINK, SINK},
                new int[][]{{1, 2}, {}, {}});
        PathFinder.Result result = PathFinder.trace(network, 0, 64, false, true,
                _ -> true,
                (node, remaining) -> PathFinder.Offer.accepted(node == 1 ? 10 : remaining));
        assertEquals(64, result.delivered());
        assertEquals(0, result.remainder());
        assertEquals(2, result.deliveries().size());
        assertEquals(10, result.deliveries().get(0).accepted());
        assertEquals(54, result.deliveries().get(0).remainingAfter());
        assertEquals(54, result.deliveries().get(1).accepted());
        // Primary path is the largest delivery segment.
        assertEquals(List.of(0, 2), result.primaryPath());
        assertEquals(Set.of(1, 2), result.destinationSinks());
    }

    @Test
    void fullSinkReturnsEverything() {
        PathFinder.Result result = PathFinder.trace(straight(), 0, 64, false, true,
                _ -> true, (_, _) -> PathFinder.Offer.accepted(0));
        assertEquals(0, result.delivered());
        assertEquals(64, result.remainder());
        assertEquals(PathFinder.RejectReason.SINK_FULL, result.rejections().getFirst().reason());
        assertEquals(List.of(0), result.primaryPath());
    }

    @Test
    void sourceFilterRejects() {
        PathFinder.Result result = PathFinder.trace(straight(), 0, 64, false, false,
                _ -> true, (_, remaining) -> PathFinder.Offer.accepted(remaining));
        assertEquals(0, result.delivered());
        assertEquals(64, result.remainder());
        assertEquals(PathFinder.RejectReason.SOURCE_FILTER, result.rejections().getFirst().reason());
        assertEquals(List.of(0), result.primaryPath());
    }

    @Test
    void filteredSinkRejectPrunesSidewaysPath() {
        // Inline filtered sink (node 1) with an unfiltered sink beyond it (node 2):
        // a filter-rejected stack must not travel through node 1 to node 2.
        Network network = network(
                new TubeClassifier.TubeKind[]{SRC, PISTON, PISTON},
                new Network.SinkKind[]{NONE, SINK, SINK},
                new int[][]{{1}, {2}, {}},
                new PipeFilter[]{null, PipeFilter.PASS_ALL, null});
        PathFinder.Result result = PathFinder.trace(network, 0, 64, false, true,
                _ -> true,
                (node, remaining) -> node == 1
                        ? PathFinder.Offer.rejected(PathFinder.RejectReason.SINK_FILTER)
                        : PathFinder.Offer.accepted(remaining));
        assertEquals(0, result.delivered());
        assertEquals(64, result.remainder());
        assertTrue(result.deliveries().isEmpty());
        assertTrue(result.destinationSinks().isEmpty());
        assertEquals(1, result.rejections().size());
        assertEquals(1, result.rejections().getFirst().node());
        assertEquals(PathFinder.RejectReason.SINK_FILTER, result.rejections().getFirst().reason());
    }

    @Test
    void filteredSinkRejectKeepsAlternatePath() {
        // Same filtered sink pruning, but an unfiltered branch reaches the last sink.
        Network network = network(
                new TubeClassifier.TubeKind[]{SRC, PISTON, GLASS, PISTON},
                new Network.SinkKind[]{NONE, SINK, NONE, SINK},
                new int[][]{{1, 2}, {3}, {3}, {}},
                new PipeFilter[]{null, PipeFilter.PASS_ALL, null, null});
        PathFinder.Result result = PathFinder.trace(network, 0, 64, false, true,
                _ -> true,
                (node, remaining) -> node == 1
                        ? PathFinder.Offer.rejected(PathFinder.RejectReason.SINK_FILTER)
                        : PathFinder.Offer.accepted(remaining));
        assertEquals(64, result.delivered());
        assertEquals(List.of(0, 2, 3), result.primaryPath());
        assertEquals(Set.of(3), result.destinationSinks());
    }

    @Test
    void fullFilteredSinkStillChainsOnwards() {
        // Filter passes but the sink takes nothing (full): remainder keeps travelling.
        Network network = network(
                new TubeClassifier.TubeKind[]{SRC, PISTON, PISTON},
                new Network.SinkKind[]{NONE, SINK, SINK},
                new int[][]{{1}, {2}, {}},
                new PipeFilter[]{null, PipeFilter.PASS_ALL, null});
        PathFinder.Result result = PathFinder.trace(network, 0, 32, false, true,
                _ -> true,
                (node, remaining) -> PathFinder.Offer.accepted(node == 1 ? 0 : remaining));
        assertEquals(32, result.delivered());
        assertEquals(Set.of(2), result.destinationSinks());
        assertEquals(List.of(0, 1, 2), result.primaryPath());
    }
}
