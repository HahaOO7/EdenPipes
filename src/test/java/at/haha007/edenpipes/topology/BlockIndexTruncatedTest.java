package at.haha007.edenpipes.topology;

import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.index.BlockIndex;
import at.haha007.edenpipes.index.LongIntMap;
import at.haha007.edenpipes.index.PackedPos;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Chunk-load eviction of networks truncated at an unloaded chunk (fix for the
 * stale-truncated-cache bug): a build that stopped at chunk (2,1) must not
 * survive that chunk loading, while unrelated loads leave it cached.
 * Lives in the topology package to reach Network's package-private constructor.
 */
class BlockIndexTruncatedTest {

    private static final long POS = PackedPos.pack(16, 64, 16); // chunk (1,1)

    private static World world(UUID id) {
        InvocationHandler handler = (_, method, _) -> {
            if (method.getName().equals("getUID")) return id;
            throw new UnsupportedOperationException(method.getName());
        };
        return (World) Proxy.newProxyInstance(
                BlockIndexTruncatedTest.class.getClassLoader(), new Class[]{World.class}, handler);
    }

    private static Network network(long[] chunkKeys, long[] truncatedChunkKeys) {
        LongIntMap index = new LongIntMap(16);
        index.put(POS, 0);
        return new Network(
                new long[]{POS},
                new TubeClassifier.TubeKind[]{TubeClassifier.TubeKind.STICKY_PISTON},
                new BlockFace[]{BlockFace.NORTH},
                new PipeFilter[]{null},
                new Network.SinkKind[]{Network.SinkKind.NONE},
                new int[][]{new int[0]},
                chunkKeys, truncatedChunkKeys, index, false);
    }

    private static Network truncatedNetwork() {
        return network(new long[]{PackedPos.chunkKey(1, 1)}, new long[]{PackedPos.chunkKey(2, 1)});
    }

    @Test
    void truncatedNetworkEvictedWhenTruncatedChunkLoads() {
        World world = world(UUID.randomUUID());
        BlockIndex index = new BlockIndex();
        index.put(world, truncatedNetwork());
        assertNotNull(index.get(world, POS));
        index.evictTruncatedOnLoad(world, 2, 1);
        assertNull(index.get(world, POS));
        assertEquals(0, index.totalNetworks());
    }

    @Test
    void truncatedNetworkSurvivesUnrelatedChunkLoad() {
        World world = world(UUID.randomUUID());
        BlockIndex index = new BlockIndex();
        index.put(world, truncatedNetwork());
        index.evictTruncatedOnLoad(world, 3, 1);
        assertNotNull(index.get(world, POS));
        assertEquals(1, index.totalNetworks());
    }

    @Test
    void completeNetworkSurvivesUnrelatedChunkLoad() {
        World world = world(UUID.randomUUID());
        BlockIndex index = new BlockIndex();
        index.put(world, network(new long[]{PackedPos.chunkKey(1, 1)}, new long[0]));
        index.evictTruncatedOnLoad(world, 2, 1);
        assertNotNull(index.get(world, POS));
        assertEquals(1, index.totalNetworks());
    }

    @Test
    void loadAfterInvalidationIsNoop() {
        World world = world(UUID.randomUUID());
        BlockIndex index = new BlockIndex();
        index.put(world, truncatedNetwork());
        index.invalidateChunk(world, 1, 1);
        assertEquals(0, index.totalNetworks());
        // Stale truncated registration must not resurrect or throw.
        index.evictTruncatedOnLoad(world, 2, 1);
        assertNull(index.get(world, POS));
        assertEquals(0, index.totalNetworks());
    }
}
