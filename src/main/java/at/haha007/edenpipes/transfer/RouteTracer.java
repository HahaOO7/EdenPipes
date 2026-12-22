package at.haha007.edenpipes.transfer;

import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.Network;
import at.haha007.edenpipes.topology.PathFinder;
import at.haha007.edenpipes.topology.TubeClassifier;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * World-bound adapter for render-path simulation: resolves destination blocks
 * and predicts acceptance amounts from current inventory snapshots without
 * mutating anything. Built-in ports are predicted exactly (see
 * PortImpls.dryAccept); custom ports are assumed to accept and reported via
 * assumedDestinations. API events are not fired.
 */
public final class RouteTracer {

    private final PortRegistry ports;

    public RouteTracer(PortRegistry ports) {
        this.ports = ports;
    }

    /** destinationBySink maps accepting sink nodes to their destination block packed position. */
    public record TracedRoute(PathFinder.Result result, Map<Integer, Long> destinationBySink,
                              List<Long> assumedDestinations, boolean requireSignBlocked) {
    }

    public TracedRoute trace(World world, Network network, int sourceIdx, ItemStack probe, boolean requireSignBlocked) {
        Map<Long, PortImpls.VirtualInventory> virtual = new HashMap<>();
        Map<Integer, Long> destBySink = new HashMap<>();
        List<Long> assumed = new ArrayList<>();
        PipeFilter sourceFilter = network.filter(sourceIdx);
        boolean sourcePasses = !requireSignBlocked && (sourceFilter == null || sourceFilter.passesStack(probe));
        IntPredicate gatePasses = node -> {
            PipeFilter f = network.filter(node);
            return f == null || f.passesStack(probe);
        };
        PathFinder.SinkOffer offer = (node, remaining) ->
                offerSink(world, network, node, probe, remaining, virtual, destBySink, assumed);
        PathFinder.Result result = PathFinder.trace(network, sourceIdx, probe.getAmount(),
                network.tooLarge(), sourcePasses, gatePasses, offer);
        return new TracedRoute(result, Map.copyOf(destBySink), List.copyOf(assumed), requireSignBlocked);
    }

    private PathFinder.Offer offerSink(World world, Network network, int node, ItemStack probe, int remaining,
                                       Map<Long, PortImpls.VirtualInventory> virtual,
                                       Map<Integer, Long> destBySink, List<Long> assumed) {
        Block nodeBlock = blockAt(world, network.position(node));
        boolean dropper = network.sinkKind(node) == Network.SinkKind.DROPPER;
        Block dest;
        long destPacked;
        if (dropper) {
            if (TubeClassifier.kindOf(nodeBlock.getType()) != TubeClassifier.TubeKind.DROPPER) {
                return PathFinder.Offer.rejected(PathFinder.RejectReason.SINK_UNAVAILABLE);
            }
            dest = nodeBlock;
            destPacked = network.position(node);
        } else {
            if (TubeClassifier.kindOf(nodeBlock.getType()) != TubeClassifier.TubeKind.PISTON) {
                return PathFinder.Offer.rejected(PathFinder.RejectReason.SINK_UNAVAILABLE);
            }
            PipeFilter filter = network.filter(node);
            if (filter != null && !filter.passesStack(probe)) {
                return PathFinder.Offer.rejected(PathFinder.RejectReason.SINK_FILTER);
            }
            dest = nodeBlock.getRelative(network.facing(node));
            destPacked = PackedPos.pack(dest.getX(), dest.getY(), dest.getZ());
        }
        InventoryPort port = ports.select(dest);
        if (port == null) {
            return PathFinder.Offer.rejected(PathFinder.RejectReason.SINK_UNAVAILABLE);
        }
        var vinv = virtual.computeIfAbsent(destPacked, _ -> PortImpls.snapshotVirtual(dest));
        ItemStack wanted = probe.clone();
        wanted.setAmount(remaining);
        int accepted = PortImpls.dryAccept(port, dest, wanted, vinv, ports.dropperDropsItems());
        if (accepted == -1) { // custom port: capacity unknown, assume full accept
            destBySink.put(node, destPacked);
            if (!assumed.contains(destPacked)) assumed.add(destPacked);
            return PathFinder.Offer.accepted(remaining);
        }
        if (accepted <= 0) {
            return PathFinder.Offer.rejected(PathFinder.RejectReason.SINK_FULL);
        }
        destBySink.put(node, destPacked);
        return PathFinder.Offer.accepted(Math.min(accepted, remaining));
    }

    private static Block blockAt(World world, long packedPos) {
        return world.getBlockAt(PackedPos.x(packedPos), PackedPos.y(packedPos), PackedPos.z(packedPos));
    }
}
