package at.haha007.edenpipes.transfer;

import at.haha007.edenpipes.api.event.PipeFilterEvent;
import at.haha007.edenpipes.api.event.PipeFinishEvent;
import at.haha007.edenpipes.api.event.PipePutEvent;
import at.haha007.edenpipes.api.event.PipeRequestEvent;
import at.haha007.edenpipes.api.event.PipeSuckEvent;
import at.haha007.edenpipes.config.EdenConfig;
import at.haha007.edenpipes.config.Messages;
import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.filter.SignCache;
import at.haha007.edenpipes.index.BlockIndex;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.Network;
import at.haha007.edenpipes.topology.NetworkBuilder;
import at.haha007.edenpipes.topology.TubeClassifier;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Budgeted pulse engine (§3.2). Inline while budget remains; overflow coalesces
 * per source into the queue and runs on later ticks, reading inventories at
 * execution time. Network resolution happens before any inventory is touched,
 * so a budget-aborted build simply re-queues an untouched pulse.
 */
public final class PulseEngine {

    public record SourceRef(UUID worldId, long packedPos) {}

    public record Outcome(int takenStacks, int deliveredAmount, int leftoverStacks,
                          int droppedStacks, String note) {}

    private final BlockIndex index;
    private final NetworkBuilder builder;
    private final SignCache signCache;
    private final PortRegistry ports;
    private final RouteTracer tracer;
    private final Supplier<EdenConfig> config;
    private final Messages messages;

    private final LinkedHashSet<SourceRef> queue = new LinkedHashSet<>();
    private final Map<SourceRef, Integer> buildAborts = new HashMap<>();
    private final Map<SourceRef, Outcome> lastOutcomes = new LinkedHashMap<>() {
        @Override protected boolean removeEldestEntry(Map.Entry<SourceRef, Outcome> eldest) {
            return size() > 512;
        }
    };

    private boolean passive;
    private int pulsesThisTick;
    private int itemsThisTick;
    private long tickDeadlineNanos;
    private long budgetTick = -1;

    // counters (stats / explain)
    private long pulsesExecuted;
    private long pulsesQueued;
    private long itemsMoved;
    private long networksBuilt;
    private long buildsAborted;
    private long fallbackPulses;

    // Set by offerToSink when the sink's filter (or its PipeFilterEvent) rejects the
    // tracked stack; read immediately by graphDeliverOne to prune travel beyond that
    // sink. Main-thread only, reset at the start of every offerToSink call.
    private boolean sinkFilterRejected;

    // reusable BFS scratch: visit stamps avoid per-pulse clearing/allocation
    private int[] visitStamps = new int[64];
    private int visitGeneration;
    private int[] bfsQueue = new int[64];

    public PulseEngine(BlockIndex index, NetworkBuilder builder, SignCache signCache,
                       PortRegistry ports, Supplier<EdenConfig> config, Messages messages) {
        this.index = index;
        this.builder = builder;
        this.signCache = signCache;
        this.ports = ports;
        this.config = config;
        this.messages = messages;
        this.tracer = new RouteTracer(ports);
    }

    public void setPassive(boolean passive) {
        this.passive = passive;
        if (passive) queue.clear();
    }

    public boolean isPassive() { return passive; }
    public int queuedPulses() { return queue.size(); }
    public Outcome lastOutcome(UUID worldId, long packedPos) {
        return lastOutcomes.get(new SourceRef(worldId, packedPos));
    }
    public long pulsesExecuted() { return pulsesExecuted; }
    public long pulsesQueued() { return pulsesQueued; }
    public long itemsMoved() { return itemsMoved; }
    public long networksBuilt() { return networksBuilt; }
    public long buildsAborted() { return buildsAborted; }
    public long fallbackPulses() { return fallbackPulses; }

    private void resetBudgetIfNewTick() {
        long ct = org.bukkit.Bukkit.getCurrentTick();
        if (ct != budgetTick) {
            budgetTick = ct;
            pulsesThisTick = 0;
            itemsThisTick = 0;
            tickDeadlineNanos = System.nanoTime() + (long) (config.get().tickBudgetMs() * 1_000_000L);
        }
    }

    /** Called once per tick by the scheduler task: reset budgets, drain the queue. */
    public void tick() {
        resetBudgetIfNewTick();
        if (passive) { queue.clear(); return; }
        while (!queue.isEmpty()) {
            if (!budgetRemains()) break;
            Iterator<SourceRef> it = queue.iterator();
            SourceRef ref = it.next();
            it.remove();
            execute(ref);
        }
    }

    /** Redstone entry point: execute inline while budget remains, else coalesce into the queue. */
    public void onRedstone(World world, long packedPos) {
        if (passive) return;
        SourceRef ref = new SourceRef(world.getUID(), packedPos);
        resetBudgetIfNewTick();
        if (budgetRemains()) {
            execute(ref);
        } else {
            if (queue.add(ref)) pulsesQueued++;
        }
    }

    private boolean budgetRemains() {
        EdenConfig cfg = config.get();
        if (pulsesThisTick >= cfg.maxPulsesPerTick()) return false;
        if (itemsThisTick >= cfg.maxItemsPerTick()) return false;
        return tickDeadlineNanos == 0 || System.nanoTime() < tickDeadlineNanos;
    }

    private void execute(SourceRef ref) {
        pulsesThisTick++;
        pulsesExecuted++;
        World world = Bukkit.getWorld(ref.worldId());
        if (world == null) return;
        long packed = ref.packedPos();
        int x = PackedPos.x(packed), y = PackedPos.y(packed), z = PackedPos.z(packed);
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return;
        Block piston = world.getBlockAt(x, y, z);
        if (TubeClassifier.kindOf(piston.getType()) != TubeClassifier.TubeKind.STICKY_PISTON) return;
        BlockFace facing = piston.getBlockData() instanceof Directional d ? d.getFacing() : null;
        if (facing == null) return;

        EdenConfig cfg = config.get();
        PipeFilter sourceFilter = signCache.lookup(piston);
        if (cfg.requireSign() && sourceFilter == null) {
            lastOutcomes.put(ref, new Outcome(0, 0, 0, 0, messages.raw("outcome.require-sign")));
            return;
        }
        PipeFilter effective = sourceFilter != null ? sourceFilter : PipeFilter.PASS_ALL;

        // --- resolve network BEFORE touching inventories (§3.2) ---
        Network network = index.get(world, packed);
        boolean fallback = network != null && network.tooLarge();
        boolean fallbackBuilt = false;
        if (network == null) {
            var result = builder.build(world, packed, tickDeadlineNanos, true, false);
            if (result.aborted()) {
                buildsAborted++;
                int aborts = buildAborts.merge(ref, 1, Integer::sum);
            if (aborts >= 2) {
                fallback = true;
                // Single fallback build; use it for delivery, cache only if not too large.
                Network fallbackNetwork = builder.build(world, packed, 0L, false, true).network();
                if (fallbackNetwork != null) {
                    network = fallbackNetwork;
                    if (!fallbackNetwork.tooLarge()) index.put(world, network);
                    fallbackPulses++;
                    fallbackBuilt = true;
                }
            } else {
                    queue.add(ref);
                    lastOutcomes.put(ref, new Outcome(0, 0, 0, 0, messages.raw("outcome.budget-aborted")));
                    return;
                }
            } else if (result.network() == null) {
                // Block in transit (MOVING_PISTON) in the path: skip this pulse;
                // the block settles silently, so the next pulse must rebuild.
                lastOutcomes.put(ref, new Outcome(0, 0, 0, 0, messages.raw("outcome.moved-piston")));
                return;
            } else {
                network = result.network();
                networksBuilt++;
                buildAborts.remove(ref);
                index.put(world, network);
                if (result.tooLarge()) fallback = true;
            }
        }
        if (fallback && !fallbackBuilt && (network == null || network.tooLarge())) {
            Network fallbackNetwork = builder.build(world, packed, 0L, false, true).network();
            if (fallbackNetwork != null) {
                network = fallbackNetwork;
                if (!fallbackNetwork.tooLarge()) index.put(world, network);
                fallbackPulses++;
            }
        }

        // --- request injection seam ---
        List<ItemStack> travelling = new ArrayList<>();
        List<ItemStack> returnFirst = new ArrayList<>();
        var request = new PipeRequestEvent(piston);
        Bukkit.getPluginManager().callEvent(request);
        if (!request.isCancelled()) {
            for (ItemStack stack : request.getItems()) {
                if (PortImpls.isAir(stack)) continue;
                if (effective.passesStack(stack)) travelling.add(stack);
                else returnFirst.add(stack);
            }
        }

        // --- take from facing source port ---
        Block facingBlock = piston.getRelative(facing);
        InventoryPort sourcePort = ports.select(facingBlock);
        List<ItemStack> taken = sourcePort != null
                ? new ArrayList<>(sourcePort.take(facingBlock, effective, cfg.stackPerMove()))
                : new ArrayList<>();
        int takenCount = taken.size();
        if (!taken.isEmpty()) {
            var suck = new PipeSuckEvent(piston, facingBlock, taken);
            Bukkit.getPluginManager().callEvent(suck);
            if (suck.isCancelled()) {
                returnFirst.addAll(taken);
            } else {
                for (ItemStack stack : new ArrayList<>(taken)) {
                    if (!containsIdentity(suck.getItems(), stack)) returnFirst.add(stack);
                }
                taken = suck.getItems();
                Iterator<ItemStack> it = taken.iterator();
                while (it.hasNext()) {
                    ItemStack stack = it.next();
                    if (PortImpls.isAir(stack)) { it.remove(); continue; }
                    var filterEvent = new PipeFilterEvent(piston, stack, true);
                    Bukkit.getPluginManager().callEvent(filterEvent);
                    if (filterEvent.isCancelled() || !filterEvent.isAllowed()) {
                        it.remove();
                        returnFirst.add(stack);
                    }
                }
                travelling.addAll(taken);
            }
        }

        int initialAmount = 0;
        for (ItemStack s : travelling) initialAmount += Math.max(0, s.getAmount());
        itemsThisTick += initialAmount;

        // --- deliver over cached graph / fallback graph ---
        List<ItemStack> leftovers = deliver(world, network, packed, travelling);
        List<ItemStack> returnAll = new ArrayList<>(returnFirst);
        returnAll.addAll(leftovers);

        int delivered = initialAmount;
        for (ItemStack s : leftovers) delivered -= Math.max(0, s.getAmount());
        delivered = Math.max(0, delivered);
        itemsMoved += delivered;

        // --- leftovers -> source -> drop at piston (§1.3.6, §3.4) ---
        int dropped = 0;
        if (!returnAll.isEmpty()) {
            Block facingNow = world.getBlockAt(
                    x + facing.getModX(), y + facing.getModY(), z + facing.getModZ());
            InventoryPort portNow = ports.select(facingNow);
            List<ItemStack> remaining = portNow != null ? portNow.put(facingNow, returnAll) : returnAll;
            for (ItemStack s : remaining) {
                if (PortImpls.isAir(s)) continue;
                world.dropItemNaturally(piston.getLocation().add(0.5, 0.5, 0.5), s);
                dropped++;
            }
        }

        if (takenCount == 0 && initialAmount == 0) pulsesThisTick--;
        lastOutcomes.put(ref, new Outcome(takenCount, delivered, returnAll.size() - dropped, dropped,
                fallback ? messages.raw("outcome.fallback") : messages.raw("outcome.indexed")));
        if (initialAmount > 0) {
            Bukkit.getPluginManager().callEvent(new PipeFinishEvent(piston, travelling, delivered));
        }
    }

    private static boolean containsIdentity(List<ItemStack> list, ItemStack target) {
        for (ItemStack s : list) if (s == target) return true;
        return false;
    }

    /** Deliver each travelling stack. Returns leftover stacks (amount > 0). */
    private List<ItemStack> deliver(World world, Network network,
                                    long sourcePacked, List<ItemStack> travelling) {
        List<ItemStack> allLeftovers = new ArrayList<>();
        if (network == null || network.size() == 0) return new ArrayList<>(travelling);
        int sourceIdx = network.indexOf(sourcePacked);
        if (sourceIdx < 0) return new ArrayList<>(travelling);

        if (travelling.isEmpty()) return allLeftovers;
        if (!network.hasGates()) {
            List<Integer> sinkOrder = bfsSinkOrder(network, sourceIdx);
            for (ItemStack stack : travelling) {
                ItemStack current = stack;
                for (int sinkIdx : sinkOrder) {
                    if (PortImpls.isAir(current)) break;
                    List<ItemStack> rem = offerToSink(world, network, sinkIdx, current, allLeftovers);
                    current = rem.isEmpty() ? null : rem.getFirst();
                    if (rem.size() > 1) allLeftovers.addAll(rem.subList(1, rem.size()));
                }
                if (current != null && !PortImpls.isAir(current)) allLeftovers.add(current);
            }
        } else {
            for (ItemStack stack : travelling) {
                ItemStack remainder = graphDeliverOne(world, network, sourceIdx, stack, allLeftovers);
                if (remainder != null && !PortImpls.isAir(remainder)) allLeftovers.add(remainder);
            }
        }
        allLeftovers.removeIf(PortImpls::isAir);
        return allLeftovers;
    }

    private List<Integer> bfsSinkOrder(Network network, int sourceIdx) {
        List<Integer> order = new ArrayList<>();
        ensureScratch(network.size());
        visitGeneration++;
        int qHead = 0, qTail = 0;
        bfsQueue[qTail++] = sourceIdx;
        visitStamps[sourceIdx] = visitGeneration;
        while (qHead < qTail) {
            int node = bfsQueue[qHead++];
            if (node != sourceIdx && network.isSink(node)) order.add(node);
            for (int nb : network.neighbours(node)) {
                if (visitStamps[nb] == visitGeneration) continue;
                visitStamps[nb] = visitGeneration;
                if (qTail == bfsQueue.length) growQueue();
                bfsQueue[qTail++] = nb;
            }
        }
        return order;
    }

    /** Per-stack valid-path BFS (§1.3.5): gate entry only on filter pass; sinks offered in BFS order. */
    private ItemStack graphDeliverOne(World world, Network network,
                                      int sourceIdx, ItemStack stack, List<ItemStack> extraLeftovers) {
        ensureScratch(network.size());
        visitGeneration++;
        int qHead = 0, qTail = 0;
        bfsQueue[qTail++] = sourceIdx;
        visitStamps[sourceIdx] = visitGeneration;
        ItemStack current = stack;
        while (qHead < qTail) {
            int node = bfsQueue[qHead++];
            if (node != sourceIdx && network.isSink(node) && !PortImpls.isAir(current)) {
                List<ItemStack> rem = offerToSink(world, network, node, current, extraLeftovers);
                if (rem.size() > 1) extraLeftovers.addAll(rem.subList(1, rem.size()));
                current = rem.isEmpty() ? null : rem.getFirst();
                if (PortImpls.isAir(current)) return null;
                // Filter-rejected at a sink: do not travel beyond that sink node
                // (sideways/onward); other queued branches keep their valid paths.
                // Capacity remainders (filter passed) still expand onwards below.
                if (sinkFilterRejected) continue;
            }
            for (int nb : network.neighbours(node)) {
                if (visitStamps[nb] == visitGeneration) continue;
                visitStamps[nb] = visitGeneration; // mark even when pruned: same verdict via any path
                if (isGate(network, nb) && !gatePasses(world, network, nb, current)) continue;
                if (qTail == bfsQueue.length) growQueue();
                bfsQueue[qTail++] = nb;
            }
        }
        return current;
    }

    private boolean isGate(Network network, int node) {
        return network.kind(node) == TubeClassifier.TubeKind.PISTON && network.sinkKind(node) == Network.SinkKind.NONE;
    }

    private boolean gatePasses(World world, Network network, int node, ItemStack stack) {
        if (PortImpls.isAir(stack)) return true;
        PipeFilter filter = network.filter(node);
        if (filter == null) return true;
        Block pistonBlock = blockAt(world, network.position(node));
        var event = new PipeFilterEvent(pistonBlock, stack, filter.passesStack(stack));
        Bukkit.getPluginManager().callEvent(event);
        return !event.isCancelled() && event.isAllowed();
    }

    /**
     * Offer one stack to one sink node. Returns remainders (usually 0 or 1, same object
     * reduced). Leftovers from plugin-added put-event stacks go to {@code extraLeftovers}.
     */
    private List<ItemStack> offerToSink(World world, Network network,
                                        int node, ItemStack stack, List<ItemStack> extraLeftovers) {
        sinkFilterRejected = false;
        if (PortImpls.isAir(stack)) return List.of();
        Block nodeBlock = blockAt(world, network.position(node));
        if (network.sinkKind(node) == Network.SinkKind.DROPPER) {
            if (TubeClassifier.kindOf(nodeBlock.getType()) != TubeClassifier.TubeKind.DROPPER) return List.of(stack);
            var put = new PipePutEvent(nodeBlock, nodeBlock, new ArrayList<>(List.of(stack)));
            Bukkit.getPluginManager().callEvent(put);
            if (put.isCancelled()) return List.of(stack);
            InventoryPort port = ports.select(nodeBlock);
            if (port == null) return List.of(stack);
            List<ItemStack> rem = port.put(nodeBlock, put.getItems());
            // Plugin-added stacks that came back are terminal leftovers; the tracked stack keeps travelling.
            for (ItemStack s : rem) if (s != stack && !PortImpls.isAir(s)) extraLeftovers.add(s);
            return rem.stream().filter(s -> s == stack).toList();
        }
        // Sink piston.
        if (TubeClassifier.kindOf(nodeBlock.getType()) != TubeClassifier.TubeKind.PISTON) return List.of(stack);
        PipeFilter filter = network.filter(node);
        if (filter != null) {
            boolean allowed = filter.passesStack(stack);
            var event = new PipeFilterEvent(nodeBlock, stack, allowed);
            Bukkit.getPluginManager().callEvent(event);
            if (event.isCancelled() || !event.isAllowed()) {
                sinkFilterRejected = true;
                return List.of(stack);
            }
        }
        BlockFace facing = network.facing(node);
        Block dest = nodeBlock.getRelative(facing);
        InventoryPort port = ports.select(dest);
        if (port == null) return List.of(stack);
        var put = new PipePutEvent(nodeBlock, dest, new ArrayList<>(List.of(stack)));
        Bukkit.getPluginManager().callEvent(put);
        if (put.isCancelled()) return List.of(stack);
        List<ItemStack> rem = port.put(dest, put.getItems());
        for (ItemStack s : rem) if (s != stack && !PortImpls.isAir(s)) extraLeftovers.add(s);
        List<ItemStack> tracked = rem.stream().filter(s -> s == stack).toList();
        if (tracked.isEmpty()) {
            // Stack was placed (amount 0 or consumed by port) — unless a plugin removed it; then it is
            // still travelling unchanged because put() never saw it. Detect removal: not in event list.
            if (!containsIdentity(put.getItems(), stack)) return List.of(stack);
            return List.of();
        }
        return tracked;
    }

    private Block blockAt(World world, long packedPos) {
        return world.getBlockAt(PackedPos.x(packedPos), PackedPos.y(packedPos), PackedPos.z(packedPos));
    }

    public Network explainNetwork(World world, long packedPos) {
        Network cached = index.get(world, packedPos);
        if (cached != null) return cached;
        long deadline = System.nanoTime() + 100_000_000L;
        var result = builder.build(world, packedPos, deadline, true, true);
        if (result.network() != null && !result.tooLarge()) index.put(world, result.network());
        return result.network();
    }

    /** Dry-run one hypothetical stack from a source for /edenpipes render path; never mutates inventories. */
    public RouteTracer.TracedRoute traceRoute(World world, Network network, long sourcePacked, ItemStack probe) {
        int idx = network.indexOf(sourcePacked);
        if (idx < 0) return null;
        boolean requireSignBlocked = config.get().requireSign() && network.filter(idx) == null;
        return tracer.trace(world, network, idx, probe, requireSignBlocked);
    }

    public void onInvalidateChunk(UUID worldId, int chunkX, int chunkZ) {
        buildAborts.keySet().removeIf(ref -> ref.worldId().equals(worldId)
                && (PackedPos.x(ref.packedPos()) >> 4) == chunkX
                && (PackedPos.z(ref.packedPos()) >> 4) == chunkZ);
    }

    public void clear() {
        queue.clear();
        buildAborts.clear();
        lastOutcomes.clear();
    }

    private void ensureScratch(int size) {
        if (visitStamps.length < size) {
            int[] stamps = new int[Math.max(size, visitStamps.length * 2)];
            System.arraycopy(visitStamps, 0, stamps, 0, visitStamps.length);
            visitStamps = stamps;
        }
        if (bfsQueue.length < size) {
            bfsQueue = new int[Math.max(size, bfsQueue.length * 2)];
        }
        if (visitGeneration == Integer.MAX_VALUE) {
            java.util.Arrays.fill(visitStamps, 0);
            visitGeneration = 0;
        }
    }

    private void growQueue() {
        int[] grown = new int[bfsQueue.length * 2];
        System.arraycopy(bfsQueue, 0, grown, 0, bfsQueue.length);
        bfsQueue = grown;
    }
}
