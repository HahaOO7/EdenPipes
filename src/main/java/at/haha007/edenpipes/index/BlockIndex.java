package at.haha007.edenpipes.index;

import at.haha007.edenpipes.topology.Network;
import org.bukkit.World;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Per-world packed-pos -> Network index (§3.1). Invalidation is per-chunk epoch:
 * bumping a chunk epoch eagerly evicts every network touching that chunk.
 * No eager rebuild; networks rebuild lazily on next pulse.
 */
public final class BlockIndex {

    private static final class WorldIndex {
        final Map<Long, Network> byPos = new HashMap<>();
        final Set<Network> networks = new HashSet<>();
        final Map<Long, Set<Network>> byChunk = new HashMap<>();
    }

    private final Map<UUID, WorldIndex> worlds = new HashMap<>();

    private WorldIndex world(World world) {
        return worlds.computeIfAbsent(world.getUID(), _ -> new WorldIndex());
    }

    public Network get(World world, long packedPos) {
        WorldIndex wi = worlds.get(world.getUID());
        return wi == null ? null : wi.byPos.get(packedPos);
    }

    public void put(World world, Network network) {
        WorldIndex wi = world(world);
        wi.networks.add(network);
        // Evict any prior network sharing a position with the new one so
        // wi.networks / byChunk do not retain stale references (review fix #5).
        {
            for (Object o : wi.networks.toArray()) {
                Network oldNet = (Network) o;
                if (oldNet == network) continue;
                for (long p : networkPositions(oldNet)) {
                    if (network.indexOf(p) >= 0) { evict(wi, oldNet); break; }
                }
            }
        }
        for (long pos : networkPositions(network)) {
            wi.byPos.put(pos, network);
        }
        for (long chunkKey : network.chunkKeys()) {
            wi.byChunk.computeIfAbsent(chunkKey, _ -> new HashSet<>()).add(network);
        }
    }

    public void invalidateChunk(World world, int chunkX, int chunkZ) {
        WorldIndex wi = worlds.get(world.getUID());
        if (wi == null) return;
        long key = PackedPos.chunkKey(chunkX, chunkZ);
        Set<Network> touching = wi.byChunk.remove(key);
        if (touching == null) return;
        for (Network network : touching) evict(wi, network);
    }

    public void invalidateAt(World world, int x, int z) {
        invalidateChunk(world, x >> 4, z >> 4);
    }

    public void evictChunk(World world, int chunkX, int chunkZ) {
        invalidateChunk(world, chunkX, chunkZ);
    }

    private void evict(WorldIndex wi, Network network) {
        if (!wi.networks.remove(network)) return;
        for (long pos : networkPositions(network)) {
            if (wi.byPos.get(pos) == network) wi.byPos.remove(pos);
        }
        for (long chunkKey : network.chunkKeys()) {
            Set<Network> set = wi.byChunk.get(chunkKey);
            if (set != null) {
                set.remove(network);
                if (set.isEmpty()) wi.byChunk.remove(chunkKey);
            }
        }
    }

    // Network exposes positions via package-private field access through this helper in same project:
    // positions are read from the immutable array via indexOf-independent accessor below.
    private static long[] networkPositions(Network network) {
        long[] out = new long[network.size()];
        for (int i = 0; i < out.length; i++) out[i] = network.position(i);
        return out;
    }

    public int totalNetworks() {

        int total = 0;
        for (WorldIndex wi : worlds.values()) total += wi.networks.size();
        return total;
    }

    public void clear() {
        worlds.clear();
    }
}
