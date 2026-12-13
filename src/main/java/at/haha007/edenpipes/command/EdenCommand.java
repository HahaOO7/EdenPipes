package at.haha007.edenpipes.command;

import at.haha007.edenpipes.EdenPipesPlugin;
import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.Network;
import at.haha007.edenpipes.transfer.RouteTracer;
import at.haha007.edenpipes.topology.TubeClassifier;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.BlockPositionResolver;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.inventory.ItemStack;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** /edenpipes inspect | stats | explain | render [path] | reload | migrate. */
public final class EdenCommand {

    private final EdenPipesPlugin plugin;

    public EdenCommand(EdenPipesPlugin plugin) {
        this.plugin = plugin;
    }

    /** Brigadier tree for /edenpipes; the ep alias is supplied at registration. */
    public LiteralCommandNode<CommandSourceStack> build() {
        var inspectNode = targeted("inspect", this::inspect);
        var explainNode = targeted("explain", this::explain);
        var renderNode = renderTree();
        var statsNode = Commands.literal("stats")
                .requires(src -> src.getSender().hasPermission("edenpipes.stats"))
                .executes(ctx -> {
                    stats(ctx.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                });
        var reloadNode = Commands.literal("reload")
                .requires(src -> src.getSender().hasPermission("edenpipes.admin"))
                .executes(ctx -> {
                    reload(ctx.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                });
        var migrateNode = Commands.literal("migrate")
                .requires(src -> src.getSender().hasPermission("edenpipes.admin"))
                .executes(ctx -> {
                    migrate(ctx.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                });
        return Commands.literal("edenpipes")
                .requires(src -> {
                    var sender = src.getSender();
                    return sender.hasPermission("edenpipes.inspect")
                            || sender.hasPermission("edenpipes.render")
                            || sender.hasPermission("edenpipes.render.path")
                            || sender.hasPermission("edenpipes.stats")
                            || sender.hasPermission("edenpipes.admin");
                })
                .executes(ctx -> {
                    ctx.getSource().getSender().sendMessage(part("Usage: /edenpipes <inspect|stats|explain|render path|reload|migrate> [item] [x y z]", NamedTextColor.YELLOW));
                    return Command.SINGLE_SUCCESS;
                })
                .then(inspectNode)
                .then(explainNode)
                .then(renderNode)
                .then(statsNode)
                .then(reloadNode)
                .then(migrateNode)
                .build();
    }

    private LiteralArgumentBuilder<CommandSourceStack> targeted(String name, TargetAction action) {
        var builder = Commands.literal(name)
                .requires(src -> src.getSender().hasPermission("edenpipes.inspect"))
                .executes(ctx -> {
                    action.run(ctx.getSource().getSender(), null);
                    return Command.SINGLE_SUCCESS;
                });
        builder.then(Commands.argument("pos", ArgumentTypes.blockPosition())
                .executes(ctx -> {
                    action.run(ctx.getSource().getSender(), blockAt(ctx));
                    return Command.SINGLE_SUCCESS;
                }));
        return builder;
    }

    // BlockPosition (returned by ArgumentTypes.blockPosition()) is @Experimental in Paper.
    @SuppressWarnings("UnstableApiUsage")

    private Block blockAt(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        var pos = ctx.getArgument("pos", BlockPositionResolver.class).resolve(ctx.getSource());
        World world = ctx.getSource().getLocation().getWorld();
        if (world == null) world = Bukkit.getWorlds().getFirst();
        return world.getBlockAt((int) pos.x(), (int) pos.y(), (int) pos.z());
    }

    @FunctionalInterface
    private interface TargetAction {
        void run(CommandSender sender, Block block) throws CommandSyntaxException;
    }

    private Block targetBlock(CommandSender sender, Block explicit) {
        if (explicit != null) return explicit;
        if (sender instanceof Player p) {
            Block targeted = p.getTargetBlockExact(6);
            if (targeted == null) sender.sendMessage(part("Look at a block within 6 blocks, or pass x y z.", NamedTextColor.RED));
            return targeted;
        }
        sender.sendMessage(part("Console must pass a block position (x y z).", NamedTextColor.RED));
        return null;
    }

    private void inspect(CommandSender sender, Block explicit) {
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        sender.sendMessage(msg(part("Block ", NamedTextColor.YELLOW), part(block.getType(), NamedTextColor.WHITE), part(" ", NamedTextColor.WHITE), part("at ", NamedTextColor.YELLOW), part(pos(block), NamedTextColor.YELLOW), part(" kind=", NamedTextColor.YELLOW), part(TubeClassifier.kindOf(block.getType()), NamedTextColor.WHITE)));
        Network network = plugin.engine().explainNetwork(block.getWorld(), PackedPos.pack(block.getX(), block.getY(), block.getZ()));
        if (network == null) {
            sender.sendMessage(part("No network (not a sticky-piston source / build aborted).", NamedTextColor.GRAY));
        } else {
            sender.sendMessage(msg(part("Network: ", NamedTextColor.GRAY), part(network.size(), NamedTextColor.WHITE), part(" nodes", NamedTextColor.WHITE), part(", sinks=", NamedTextColor.GRAY), part(countSinks(network), NamedTextColor.WHITE), part(", gates=", NamedTextColor.GRAY), part(network.hasGates(), NamedTextColor.WHITE), part(", tooLarge=", NamedTextColor.GRAY), part(network.tooLarge(), NamedTextColor.WHITE)));
        }
    }

    private void explain(CommandSender sender, Block explicit) {
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        // Walk back to the source piston when a network member is targeted: explain is per-source.
        if (TubeClassifier.kindOf(block.getType()) != TubeClassifier.TubeKind.STICKY_PISTON) {
            sender.sendMessage(part("Target is not a sticky-piston source; resolving network from it if indexed…", NamedTextColor.GRAY));
        }
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage(msg(part("No resolvable network for ", NamedTextColor.RED), part(pos(block), NamedTextColor.RED), part(" (needs a sticky piston source).", NamedTextColor.RED)));
            return;
        }
        sender.sendMessage(msg(part("Network for ", NamedTextColor.YELLOW), part(pos(block), NamedTextColor.WHITE)));
        sender.sendMessage(msg(part("Nodes: ", NamedTextColor.GRAY), part(network.size(), NamedTextColor.WHITE), part("  sinks: ", NamedTextColor.GRAY), part(countSinks(network), NamedTextColor.WHITE), part("  hasGates: ", NamedTextColor.GRAY), part(network.hasGates(), NamedTextColor.WHITE), part("  tooLarge: ", NamedTextColor.GRAY), part(network.tooLarge(), NamedTextColor.WHITE), part("  chunks: ", NamedTextColor.GRAY), part(network.chunkKeys().length, NamedTextColor.WHITE)));
        for (int i = 0; i < network.size(); i++) {
            if (network.kind(i) == TubeClassifier.TubeKind.OTHER) continue;
            long p = network.position(i);
            String extra = "";
            if (network.isSink(i)) extra += " sink=" + network.sinkKind(i);
            PipeFilter filter = network.filter(i);
            if (filter != null) extra += " signFilter(include=" + filter.includeTypes().cardinality()
                    + ", exclude=" + filter.excludeTypes().cardinality() + ")";
            if (!extra.isEmpty()) {
                sender.sendMessage(msg(part("  ", NamedTextColor.GRAY), part(PackedPos.x(p), NamedTextColor.GRAY), part(",", NamedTextColor.GRAY), part(PackedPos.y(p), NamedTextColor.GRAY), part(",", NamedTextColor.GRAY), part(PackedPos.z(p), NamedTextColor.GRAY), part(" ", NamedTextColor.GRAY), part(network.kind(i), NamedTextColor.GRAY), part(extra, NamedTextColor.GRAY)));
            }
        }
        var outcome = plugin.engine().lastOutcome(block.getWorld().getUID(), packed);
        if (outcome != null) {
            sender.sendMessage(msg(part("Last pulse: ", NamedTextColor.GRAY), part("taken=", NamedTextColor.WHITE), part(outcome.takenStacks(), NamedTextColor.WHITE), part(" delivered=", NamedTextColor.WHITE), part(outcome.deliveredAmount(), NamedTextColor.WHITE), part(" leftover=", NamedTextColor.WHITE), part(outcome.leftoverStacks(), NamedTextColor.WHITE), part(" dropped=", NamedTextColor.WHITE), part(outcome.droppedStacks(), NamedTextColor.WHITE), part(" (", NamedTextColor.GRAY), part(outcome.note(), NamedTextColor.GRAY), part(")", NamedTextColor.GRAY)));
        } else {
            sender.sendMessage(msg(part("Last pulse: ", NamedTextColor.GRAY), part("none recorded", NamedTextColor.WHITE)));
        }
    }

    // render [pos] toggles the full-network outline. render path [item [pos]] and
    // render [pos] path [item] simulate one stack from the source instead; with no
    // item argument the held stack (type, amount and meta) is simulated.
        private LiteralArgumentBuilder<CommandSourceStack> renderTree() {
        var builder = Commands.literal("render")
                .requires(src -> src.getSender().hasPermission("edenpipes.render")
                        || src.getSender().hasPermission("edenpipes.render.path"))
                .executes(ctx -> {
                    render(ctx.getSource().getSender(), null);
                    return Command.SINGLE_SUCCESS;
                });
        var pathAtPos = Commands.argument("pos", ArgumentTypes.blockPosition())
                .executes(ctx -> {
                    renderPath(ctx.getSource().getSender(), blockAt(ctx), itemArg(ctx));
                    return Command.SINGLE_SUCCESS;
                });
        var pathItem = Commands.argument("item", ArgumentTypes.itemStack())
                .executes(ctx -> {
                    renderPath(ctx.getSource().getSender(), null, itemArg(ctx));
                    return Command.SINGLE_SUCCESS;
                })
                .then(pathAtPos);
        builder.then(Commands.literal("path")
                .requires(src -> src.getSender().hasPermission("edenpipes.render.path"))
                .executes(ctx -> {
                    renderPath(ctx.getSource().getSender(), null, null);
                    return Command.SINGLE_SUCCESS;
                })
                .then(pathItem));
        var posNode = Commands.argument("pos", ArgumentTypes.blockPosition())
                .executes(ctx -> {
                    render(ctx.getSource().getSender(), blockAt(ctx));
                    return Command.SINGLE_SUCCESS;
                });
        posNode.then(Commands.literal("path")
                .requires(src -> src.getSender().hasPermission("edenpipes.render.path"))
                .executes(ctx -> {
                    renderPath(ctx.getSource().getSender(), blockAt(ctx), null);
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.argument("item", ArgumentTypes.itemStack())
                        .executes(ctx -> {
                            renderPath(ctx.getSource().getSender(), blockAt(ctx), itemArg(ctx));
                            return Command.SINGLE_SUCCESS;
                        })));
        builder.then(posNode);
        return builder;
    }

    private ItemStack itemArg(CommandContext<CommandSourceStack> ctx) {
        return ctx.getArgument("item", ItemStack.class);
    }

    private void renderPath(CommandSender sender, Block explicit, ItemStack item) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(part("Path simulation is shown to a player; run this in-game.", NamedTextColor.RED));
            return;
        }
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        ItemStack probe;
        if (item != null) {
            probe = item.clone();
        } else {
            ItemStack held = player.getInventory().getItemInMainHand();
            if (held.getType().isAir()) {
                sender.sendMessage(part("Hold an item to simulate, or pass one: /edenpipes render path [item] [x y z]", NamedTextColor.RED)); 
                return;
            }
            probe = held.clone();
        }
        if (probe.getAmount() <= 0) probe.setAmount(1);
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) network = plugin.index().get(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage(msg(part("No resolvable network for ", NamedTextColor.RED), part(pos(block), NamedTextColor.RED), part(" (needs a sticky piston source).", NamedTextColor.RED)));
            return;
        }
        long sourcePacked = TubeClassifier.kindOf(block.getType()) == TubeClassifier.TubeKind.STICKY_PISTON
                ? packed : network.position(0);
        if (network.indexOf(sourcePacked) < 0) sourcePacked = network.position(0);
        var traced = plugin.engine().traceRoute(block.getWorld(), network, sourcePacked, probe);
        if (traced == null) {
            sender.sendMessage(msg(part("Source ", NamedTextColor.RED), part(pos(block), NamedTextColor.RED), part(" is not part of this network.", NamedTextColor.RED)));
            return;
        }
        printTrace(sender, block.getWorld(), network, sourcePacked, probe, traced);
        var destBlocks = new ArrayList<Long>();
        for (long destPacked : traced.destinationBySink().values()) {
            if (!destBlocks.contains(destPacked)) destBlocks.add(destPacked);
        }
        int spawned = plugin.renderer().renderPath(player, block.getWorld(), network,
                traced.result().primaryPath(), traced.result().destinationSinks(),
                destBlocks, new LinkedHashSet<>(traced.result().blockedNodes()));
        sender.sendMessage(msg(part("Path render: ", NamedTextColor.YELLOW), part(spawned, NamedTextColor.WHITE), part(" highlights", NamedTextColor.YELLOW), part(" (run render again to clear)", NamedTextColor.GRAY)));
        if (spawned >= NetworkRenderer.MAX_DISPLAYS) {
            sender.sendMessage(msg(part("Truncated at ", NamedTextColor.RED), part(NetworkRenderer.MAX_DISPLAYS, NamedTextColor.RED), part(" displays.", NamedTextColor.RED)));
        }
    }

    private void printTrace(CommandSender sender, World world, Network network, long sourcePacked,
                            ItemStack probe, RouteTracer.TracedRoute traced) {
        var result = traced.result();
        sender.sendMessage(msg(part("Simulated ", NamedTextColor.YELLOW), part(probe.getType(), NamedTextColor.WHITE), part(" x", NamedTextColor.WHITE), part(probe.getAmount(), NamedTextColor.WHITE), part(" ", NamedTextColor.WHITE), part("from source ", NamedTextColor.YELLOW), part(packedPos(sourcePacked, world), NamedTextColor.WHITE)));
        if (traced.requireSignBlocked()) {
            sender.sendMessage(part("Source has no [Pipe] sign and require-sign is on — a real pulse would not fire.", NamedTextColor.RED));
        }
        for (var delivery : result.deliveries()) {
            Block sinkBlock = blockAt(world, network.position(delivery.sinkNode()));
            long destPacked = traced.destinationBySink()
                    .getOrDefault(delivery.sinkNode(), network.position(delivery.sinkNode()));
            Block destBlock = blockAt(world, destPacked);
            Component into = network.sinkKind(delivery.sinkNode()) == Network.SinkKind.DROPPER
                    ? part("ejects from dropper", NamedTextColor.GREEN)
                    : msg(part("into ", NamedTextColor.GREEN), part(destBlock.getType(), NamedTextColor.WHITE));
            sender.sendMessage(msg(part("→ ", NamedTextColor.GREEN), part(sinkBlock.getType(), NamedTextColor.WHITE), part(" ", NamedTextColor.WHITE), part("@", NamedTextColor.GREEN), part(packedPos(network.position(delivery.sinkNode()), world), NamedTextColor.GREEN), part(" ", NamedTextColor.GREEN), into, part(" ", NamedTextColor.GREEN), part("@", NamedTextColor.GREEN), part(packedPos(destPacked, world), NamedTextColor.GREEN), part(" +", NamedTextColor.GREEN), part(delivery.accepted(), NamedTextColor.WHITE), part(" ", NamedTextColor.WHITE), part("(remaining ", NamedTextColor.GRAY), part(delivery.remainingAfter(), NamedTextColor.GRAY), part(", path ", NamedTextColor.GRAY), part(delivery.path().size(), NamedTextColor.GRAY), part(" hops)", NamedTextColor.GRAY)));
        }
        for (var rejection : result.rejections()) {
            String at = packedPos(network.position(rejection.node()), world);
            switch (rejection.reason()) {
                case SOURCE_FILTER -> {
                    if (!traced.requireSignBlocked()) {
                        sender.sendMessage(part("Rejected by the source sign filter — it would never leave the source.", NamedTextColor.RED));
                    }
                }
                case GATE_FILTER -> sender.sendMessage(msg(part("✗ gate piston @", NamedTextColor.RED), part(at, NamedTextColor.RED), part(" ", NamedTextColor.RED), part("would block this item (sign filter)", NamedTextColor.RED)));
                case SINK_FILTER -> sender.sendMessage(msg(part("✗ sink piston @", NamedTextColor.RED), part(at, NamedTextColor.RED), part(" ", NamedTextColor.RED), part("sign filter rejects this item", NamedTextColor.RED)));
                case SINK_FULL -> sender.sendMessage(msg(part("○ sink @", NamedTextColor.GRAY), part(at, NamedTextColor.GRAY), part(" ", NamedTextColor.GRAY), part("is full (0 accepted)", NamedTextColor.GRAY)));
                case SINK_UNAVAILABLE -> sender.sendMessage(msg(part("✗ sink @", NamedTextColor.RED), part(at, NamedTextColor.RED), part(" ", NamedTextColor.RED), part("no longer a valid destination", NamedTextColor.RED)));
            }
        }
        if (result.delivered() == 0) {
            sender.sendMessage(msg(part("No delivery: all ", NamedTextColor.RED), part(result.remainder(), NamedTextColor.WHITE), part(" would return to the source inventory.", NamedTextColor.RED)));
        } else if (result.remainder() > 0) {
            sender.sendMessage(msg(part("Split delivery: ", NamedTextColor.YELLOW), part(result.delivered(), NamedTextColor.WHITE), part(" delivered, ", NamedTextColor.YELLOW), part(result.remainder(), NamedTextColor.WHITE), part(" returns to the source.", NamedTextColor.YELLOW)));
        } else {
            sender.sendMessage(msg(part("Fully delivered: ", NamedTextColor.GREEN), part(result.delivered(), NamedTextColor.WHITE), part(" to destination.", NamedTextColor.GREEN)));
        }
        if (result.truncated()) {
            sender.sendMessage(part("Network exceeds the size cap — simulation covers the partial graph only.", NamedTextColor.GOLD));
        }
        for (long assumedDest : traced.assumedDestinations()) {
            sender.sendMessage(msg(part("Custom inventory port at ", NamedTextColor.GOLD), part("@", NamedTextColor.WHITE), part(packedPos(assumedDest, world), NamedTextColor.WHITE), part(" — capacity unknown, assumed to accept.", NamedTextColor.GOLD)));
        }
        sender.sendMessage(msg(part("Snapshot simulation from current inventories; API event handlers are not fired. ", NamedTextColor.GRAY), part("■ ", NamedTextColor.WHITE), part("yellow = route, ", NamedTextColor.YELLOW), part("■ ", NamedTextColor.LIGHT_PURPLE), part("magenta = destination, ", NamedTextColor.YELLOW), part("■ ", NamedTextColor.RED), part("red = blocked", NamedTextColor.YELLOW)));
    }

    private static String packedPos(long packed, World world) {
        return PackedPos.x(packed) + "," + PackedPos.y(packed) + "," + PackedPos.z(packed)
                + " (" + world.getName() + ")";
    }

    private static Block blockAt(World world, long packed) {
        return world.getBlockAt(PackedPos.x(packed), PackedPos.y(packed), PackedPos.z(packed));
    }

    private void render(CommandSender sender, Block explicit) {
        if (!sender.hasPermission("edenpipes.render")) {
            sender.sendMessage(part("You do not have permission to render network outlines (edenpipes.render).", NamedTextColor.RED));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(part("Render outlines are shown to a player; run this in-game.", NamedTextColor.RED));
            return;
        }
        var renderer = plugin.renderer();
        if (renderer.isActive(player.getUniqueId())) {
            int cleared = renderer.clear(player.getUniqueId());
            sender.sendMessage(msg(part("Render cleared (", NamedTextColor.GRAY), part(cleared, NamedTextColor.GRAY), part(" outlines removed).", NamedTextColor.GRAY)));
            return;
        }
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage(msg(part("No resolvable network for ", NamedTextColor.RED), part(pos(block), NamedTextColor.RED), part(" (needs a sticky piston source).", NamedTextColor.RED)));
            return;
        }
        int spawned = renderer.render(player, block.getWorld(), network);
        sender.sendMessage(msg(part("Render: ", NamedTextColor.YELLOW), part(spawned, NamedTextColor.WHITE), part(" outlines for network of ", NamedTextColor.YELLOW), part(network.size(), NamedTextColor.WHITE), part(" nodes", NamedTextColor.YELLOW), part(" (run render again to clear)", NamedTextColor.GRAY)));
        if (spawned < network.size()) {
            sender.sendMessage(msg(part("Truncated at ", NamedTextColor.RED), part(NetworkRenderer.MAX_DISPLAYS, NamedTextColor.RED), part(" displays.", NamedTextColor.RED)));
        }
        sender.sendMessage(msg(part("■ source  ", NamedTextColor.GREEN), part("■ sink piston  ", NamedTextColor.BLUE), part("■ sink dropper  ", NamedTextColor.AQUA), part("■ gate piston  ", NamedTextColor.GOLD), part("■ sign-filtered  ", NamedTextColor.RED), part("■ sticky piston  ", NamedTextColor.LIGHT_PURPLE), part("■ glass  ", NamedTextColor.WHITE), part("■ stained glass = its dye colour", NamedTextColor.GRAY)));
    }

    private long countSinks(Network network) {
        long count = 0;
        for (int i = 0; i < network.size(); i++) if (network.isSink(i)) count++;
        return count;
    }

    private void stats(CommandSender sender) {
        var engine = plugin.engine();
        sender.sendMessage(part("EdenPipes stats", NamedTextColor.YELLOW));
        sender.sendMessage(msg(part("Pulses executed: ", NamedTextColor.GRAY), part(engine.pulsesExecuted(), NamedTextColor.WHITE), part("  queued (coalesced arrivals): ", NamedTextColor.GRAY), part(engine.pulsesQueued(), NamedTextColor.WHITE), part("  items moved: ", NamedTextColor.GRAY), part(engine.itemsMoved(), NamedTextColor.WHITE)));
        sender.sendMessage(msg(part("Networks built: ", NamedTextColor.GRAY), part(engine.networksBuilt(), NamedTextColor.WHITE), part("  build aborts: ", NamedTextColor.GRAY), part(engine.buildsAborted(), NamedTextColor.WHITE), part("  fallback pulses: ", NamedTextColor.GRAY), part(engine.fallbackPulses(), NamedTextColor.WHITE), part("  indexed networks: ", NamedTextColor.GRAY), part(plugin.index().totalNetworks(), NamedTextColor.WHITE), part("  queue depth: ", NamedTextColor.GRAY), part(engine.queuedPulses(), NamedTextColor.WHITE), part("  passive: ", NamedTextColor.GRAY), part(engine.isPassive(), NamedTextColor.WHITE)));
    }

    private void reload(CommandSender sender) {
        plugin.reloadAll();
        sender.sendMessage(part("EdenPipes config + variables reloaded; sign/network caches cleared.", NamedTextColor.GREEN));
    }

    private void migrate(CommandSender sender) {
        File craftbookConfig = at.haha007.edenpipes.compat.CraftBookCompat.craftBookConfigFile();
        File craftbookVariables = at.haha007.edenpipes.compat.CraftBookCompat.craftBookVariablesFile();
        if (craftbookConfig == null && craftbookVariables == null) {
            sender.sendMessage(part("CraftBook config.yml/variables.yml not found; nothing to migrate.", NamedTextColor.RED));
            return;
        }
        YamlConfiguration cb = craftbookConfig == null ? null : YamlConfiguration.loadConfiguration(craftbookConfig);
        ConfigurationSection pipes = cb == null ? null : cb.getConfigurationSection("mechanics.Pipes");
        if (pipes == null && cb != null) pipes = cb.getConfigurationSection("Pipes");
        List<String> report = new ArrayList<>();
        if (pipes == null) {
            report.add("No mechanics.Pipes section found in CraftBook config.");
        } else {
            var cfg = plugin.getConfig();
            if (pipes.contains("stack-per-move")) {
                cfg.set("pipes.stack-per-move", pipes.getBoolean("stack-per-move"));
                report.add("stack-per-move -> pipes.stack-per-move = " + pipes.getBoolean("stack-per-move"));
            }
            if (pipes.contains("require-sign")) {
                cfg.set("pipes.require-sign", pipes.getBoolean("require-sign"));
                report.add("require-sign -> pipes.require-sign = " + pipes.getBoolean("require-sign"));
            }
            for (String key : pipes.getKeys(false)) {
                String lower = key.toLowerCase();
                if (lower.contains("diagonal") || lower.contains("insulator")) {
                    report.add("Unsupported (dropped): " + key);
                }
            }
            try {
                plugin.saveConfig();
            } catch (RuntimeException e) {
                report.add("Could not save config.yml: " + e.getMessage());
            }
        }
        // CraftBook's Variables mechanic lives in its own variables.yml, keyed
        // "scope|name" under a top-level "variables:" section; only global
        // variables have an EdenPipes equivalent (flat name -> value).
        ConfigurationSection vars = null;
        String varsSource = null;
        if (craftbookVariables != null) {
            var vb = YamlConfiguration.loadConfiguration(craftbookVariables);
            vars = vb.getConfigurationSection("variables");
            if (vars == null && !vb.getKeys(false).isEmpty()) vars = vb;
            if (vars != null) varsSource = "variables.yml";
        }
        if (vars == null && cb != null) {
            vars = cb.getConfigurationSection("variables");
            if (vars != null) varsSource = "config.yml";
        }
        if (vars != null) {
            var seen = new LinkedHashSet<String>();
            YamlConfiguration out = new YamlConfiguration();
            int droppedScoped = 0;
            int droppedInvalid = 0;
            for (String key : vars.getKeys(false)) {
                String name = key;
                int sep = key.indexOf('|');
                if (sep >= 0) {
                    if (!key.substring(0, sep).equalsIgnoreCase("global")) {
                        droppedScoped++;
                        continue;
                    }
                    name = key.substring(sep + 1);
                }
                name = name.trim().toLowerCase(Locale.ROOT);
                Object value = vars.get(key);
                if (name.isEmpty() || value == null || value instanceof Map) {
                    droppedInvalid++;
                    continue;
                }
                String text;
                if (value instanceof List<?> list) {
                    StringBuilder joined = new StringBuilder();
                    for (Object item : list) {
                        if (!joined.isEmpty()) joined.append(',');
                        joined.append(item);
                    }
                    text = joined.toString();
                } else {
                    text = value.toString();
                }
                if (!seen.add(name)) {
                    droppedInvalid++;
                } else {
                    out.set(name, text);
                }
            }
            if (!seen.isEmpty()) {
                try {
                    out.save(new File(plugin.getDataFolder(), "variables.yml"));
                    report.add("Converted CraftBook variables (" + varsSource + ") -> variables.yml (" + seen.size() + " entries).");
                } catch (IOException e) {
                    report.add("Could not write variables.yml: " + e.getMessage());
                }
            } else {
                report.add("No global CraftBook variables to convert in " + varsSource + ".");
            }
            if (droppedScoped > 0) report.add("Dropped " + droppedScoped + " non-global (scoped) CraftBook variables.");
            if (droppedInvalid > 0) report.add("Dropped " + droppedInvalid + " invalid/duplicate CraftBook variables.");
        } else {
            report.add("No CraftBook variables found in variables.yml/config.yml to convert.");
        }
        boolean active = at.haha007.edenpipes.compat.CraftBookCompat.isPipesActive();
        report.add(active
                ? "WARNING: CraftBook's Pipes mechanic is STILL ACTIVE. Disable it in CraftBook (EdenPipes cannot toggle another plugin's config); EdenPipes stays passive until then."
                : "CraftBook Pipes mechanic is not active.");
        plugin.reloadAll();
        for (String line : report) sender.sendMessage(part(line, NamedTextColor.GRAY));
        sender.sendMessage(part("Migration applied; config + variables reloaded.", NamedTextColor.GREEN));
    }


    private static Component part(Object value, TextColor color) {
        return Component.text(String.valueOf(value), color);
    }

    private static Component msg(Component... parts) {
        Component result = Component.empty();
        for (Component part : parts) {
            result = result.append(part);
        }
        return result;
    }

    private static String pos(Block b) {
        return b.getX() + "," + b.getY() + "," + b.getZ() + " (" + b.getWorld().getName() + ")";
    }
}
