package at.haha007.edenpipes.topology;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntPredicate;

/**
 * Dry-run routing over a cached Network (render path simulation): replicates
 * the pulse engine delivery order exactly. Gate-free networks offer the stack
 * to sinks in BFS order; gated networks run the per-stack valid-path BFS with
 * gate pruning. Never touches the world; filter verdicts and sink capacities
 * come from the caller, keeping this the pure, unit-testable core.
 */
public final class PathFinder {

    private PathFinder() {
    }

    public enum RejectReason {
        SOURCE_FILTER, GATE_FILTER, SINK_FILTER, SINK_FULL, SINK_UNAVAILABLE
    }

    public record Rejection(int node, RejectReason reason) {
    }

    public record Offer(int accepted, RejectReason rejectedAs) {
        public static Offer accepted(int amount) {
            return new Offer(amount, null);
        }

        public static Offer rejected(RejectReason reason) {
            return new Offer(0, Objects.requireNonNull(reason));
        }
    }

    @FunctionalInterface
    public interface SinkOffer {
        Offer offer(int node, int remaining);
    }

    /** One sink that took part of the stack; path is node indices, source first. */
    public record Delivery(int sinkNode, int accepted, int remainingAfter, List<Integer> path) {
    }

    /**
     * primaryPath: path of the largest delivery (earliest on ties); when nothing
     * is delivered, the path to the first blocked gate, else just the source.
     */
    public record Result(int requested, int delivered, int remainder,
                         List<Delivery> deliveries, List<Rejection> rejections,
                         List<Integer> primaryPath, Set<Integer> destinationSinks,
                         List<Integer> blockedNodes, boolean truncated) {
    }

    public static Result trace(Network network, int sourceIdx, int amount, boolean truncated,
                               boolean sourcePasses, IntPredicate gatePasses, SinkOffer sinkOffer) {
        List<Delivery> deliveries = new ArrayList<>();
        List<Rejection> rejections = new ArrayList<>();
        if (amount <= 0) {
            return result(0, deliveries, rejections, List.of(sourceIdx), new LinkedHashSet<>(), List.of(), truncated);
        }
        if (!sourcePasses) {
            rejections.add(new Rejection(sourceIdx, RejectReason.SOURCE_FILTER));
            return result(amount, deliveries, rejections, List.of(sourceIdx),
                    new LinkedHashSet<>(), List.of(sourceIdx), truncated);
        }
        return network.hasGates()
                ? traceGated(network, sourceIdx, amount, truncated, gatePasses, sinkOffer)
                : traceFlat(network, sourceIdx, amount, truncated, sinkOffer);
    }

    private static Result traceFlat(Network network, int sourceIdx, int amount,
                                    boolean truncated, SinkOffer sinkOffer) {
        int n = network.size();
        int[] parent = new int[n];
        List<Integer> sinkOrder = new ArrayList<>();
        bfsParents(network, sourceIdx, parent, sinkOrder);
        List<Delivery> deliveries = new ArrayList<>();
        List<Rejection> rejections = new ArrayList<>();
        int remaining = amount;
        for (int sink : sinkOrder) {
            if (remaining <= 0) break;
            Offer offer = sinkOffer.offer(sink, remaining);
            int accepted = acceptedOf(offer, sink, rejections);
            if (accepted > 0) {
                remaining -= accepted;
                deliveries.add(new Delivery(sink, accepted, remaining, chain(parent, sink)));
            }
        }
        return finish(amount, remaining, deliveries, rejections, sourceIdx, null, truncated);
    }

    private static Result traceGated(Network network, int sourceIdx, int amount, boolean truncated,
                                     IntPredicate gatePasses, SinkOffer sinkOffer) {
        int n = network.size();
        int[] parent = new int[n];
        boolean[] visited = new boolean[n];
        int[] queue = new int[n];
        int qHead = 0, qTail = 0, remaining = amount;
        List<Delivery> deliveries = new ArrayList<>();
        List<Rejection> rejections = new ArrayList<>();
        List<Integer> firstBlockedPath = null;
        visited[sourceIdx] = true;
        parent[sourceIdx] = -1;
        queue[qTail++] = sourceIdx;
        while (qHead < qTail && remaining > 0) {
            int node = queue[qHead++];
            if (node != sourceIdx && network.isSink(node)) {
                Offer offer = sinkOffer.offer(node, remaining);
                int accepted = acceptedOf(offer, node, rejections);
                if (accepted > 0) {
                    remaining -= accepted;
                    deliveries.add(new Delivery(node, accepted, remaining, chain(parent, node)));
                    if (remaining == 0) break;
                }
                // Filter-rejected at a sink: do not travel beyond that sink node;
                // other queued branches may still reach a sink via a valid path.
                if (offer.rejectedAs() == RejectReason.SINK_FILTER) continue;
            }
            for (int nb : network.neighbours(node)) {
                if (visited[nb]) continue;
                visited[nb] = true; // marked even when pruned, matching the engine
                parent[nb] = node;
                if (isGate(network, nb) && !gatePasses.test(nb)) {
                    rejections.add(new Rejection(nb, RejectReason.GATE_FILTER));
                    if (firstBlockedPath == null) firstBlockedPath = chain(parent, nb);
                    continue;
                }
                queue[qTail++] = nb;
            }
        }
        return finish(amount, remaining, deliveries, rejections, sourceIdx, firstBlockedPath, truncated);
    }

    /** BFS recording parents; sink nodes collected in dequeue order (engine fast path). */
    private static void bfsParents(Network network, int sourceIdx, int[] parent, List<Integer> sinkOrder) {
        int n = network.size();
        boolean[] visited = new boolean[n];
        int[] queue = new int[n];
        int qHead = 0, qTail = 0;
        visited[sourceIdx] = true;
        parent[sourceIdx] = -1;
        queue[qTail++] = sourceIdx;
        while (qHead < qTail) {
            int node = queue[qHead++];
            if (node != sourceIdx && network.isSink(node)) sinkOrder.add(node);
            for (int nb : network.neighbours(node)) {
                if (visited[nb]) continue;
                visited[nb] = true;
                parent[nb] = node;
                queue[qTail++] = nb;
            }
        }
    }

    private static int acceptedOf(Offer offer, int node, List<Rejection> rejections) {
        if (offer.rejectedAs() != null) {
            rejections.add(new Rejection(node, offer.rejectedAs()));
            return 0;
        }
        if (offer.accepted() <= 0) {
            rejections.add(new Rejection(node, RejectReason.SINK_FULL));
            return 0;
        }
        return offer.accepted();
    }

    private static Result finish(int amount, int remaining, List<Delivery> deliveries,
                                 List<Rejection> rejections, int sourceIdx,
                                 List<Integer> firstBlockedPath, boolean truncated) {
        Set<Integer> destinations = new LinkedHashSet<>();
        List<Integer> primary = firstBlockedPath;
        int best = -1;
        for (Delivery d : deliveries) {
            destinations.add(d.sinkNode());
            if (d.accepted() > best) {
                best = d.accepted();
                primary = d.path();
            }
        }
        if (primary == null) primary = List.of(sourceIdx);
        List<Integer> blocked = new ArrayList<>();
        for (Rejection r : rejections) {
            if (!blocked.contains(r.node())) blocked.add(r.node());
        }
        return new Result(amount, amount - remaining, remaining,
                List.copyOf(deliveries), List.copyOf(rejections), List.copyOf(primary),
                Collections.unmodifiableSet(destinations), List.copyOf(blocked), truncated);
    }

    private static Result result(int requested, List<Delivery> deliveries,
                                 List<Rejection> rejections, List<Integer> primary,
                                 Set<Integer> destinations, List<Integer> blocked, boolean truncated) {
        return new Result(requested, 0, requested, List.copyOf(deliveries),
                List.copyOf(rejections), List.copyOf(primary),
                Collections.unmodifiableSet(destinations), List.copyOf(blocked), truncated);
    }

    private static boolean isGate(Network network, int node) {
        return network.kind(node) == TubeClassifier.TubeKind.PISTON
                && network.sinkKind(node) == Network.SinkKind.NONE;
    }

    private static List<Integer> chain(int[] parent, int node) {
        List<Integer> path = new ArrayList<>();
        for (int cur = node; cur >= 0; cur = parent[cur]) path.add(cur);
        Collections.reverse(path);
        return List.copyOf(path);
    }
}
