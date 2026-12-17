package at.haha007.edenpipes.command;

import at.haha007.edenpipes.EdenPipesPlugin;
import at.haha007.edenpipes.filter.PipeFilter;
import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.Network;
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
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.*;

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
                ctx.getSource().getSender().sendMessage(plugin.messages().format("command.usage"));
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
            if (targeted == null) sender.sendMessage(plugin.messages().format("command.look-at-block"));
            return targeted;
        }
        sender.sendMessage(plugin.messages().format("command.console-position"));
        return null;
    }

    private void inspect(CommandSender sender, Block explicit) {
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        sender.sendMessage(plugin.messages().format("command.block-at", Map.of("block", block.getType(), "pos", pos(block), "kind", TubeClassifier.kindOf(block.getType()))));
        Network network = plugin.engine().explainNetwork(block.getWorld(), PackedPos.pack(block.getX(), block.getY(), block.getZ()));
        if (network == null) {
            sender.sendMessage(plugin.messages().format("command.no-network"));
        } else {
            sender.sendMessage(plugin.messages().format("command.network-summary", Map.of("size", network.size(), "sinks", countSinks(network), "gates", network.hasGates(), "tooLarge", network.tooLarge())));
        }
    }

    private void explain(CommandSender sender, Block explicit) {
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        // Walk back to the source piston when a network member is targeted: explain is per-source.
        if (TubeClassifier.kindOf(block.getType()) != TubeClassifier.TubeKind.STICKY_PISTON) {
            sender.sendMessage(plugin.messages().format("command.not-sticky-piston"));
        }
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage(plugin.messages().format("command.no-resolvable-network", Map.of("pos", pos(block))));
            return;
        }
        sender.sendMessage(plugin.messages().format("command.network-for", Map.of("pos", pos(block))));
        sender.sendMessage(plugin.messages().format("command.nodes-stats", Map.of("size", network.size(), "sinks", countSinks(network), "hasGates", network.hasGates(), "tooLarge", network.tooLarge(), "chunks", network.chunkKeys().length, "truncatedChunks", network.truncatedChunkKeys().length)));
        for (int i = 0; i < network.size(); i++) {
            if (network.kind(i) == TubeClassifier.TubeKind.OTHER) continue;
            long p = network.position(i);
            String extra = "";
            if (network.isSink(i)) extra += " sink=" + network.sinkKind(i);
            PipeFilter filter = network.filter(i);
            if (filter != null) extra += " signFilter(include=" + filter.includeTypes().cardinality()
                    + ", exclude=" + filter.excludeTypes().cardinality() + ")";
            if (!extra.isEmpty()) {
                sender.sendMessage(plugin.messages().format("command.node-line", Map.of("x", PackedPos.x(p), "y", PackedPos.y(p), "z", PackedPos.z(p), "kind", network.kind(i), "extra", extra)));
            }
        }
        var outcome = plugin.engine().lastOutcome(block.getWorld().getUID(), packed);
        if (outcome != null) {
            sender.sendMessage(plugin.messages().format("command.last-pulse-taken", Map.of("taken", outcome.takenStacks(), "delivered", outcome.deliveredAmount(), "leftover", outcome.leftoverStacks(), "dropped", outcome.droppedStacks(), "note", outcome.note())));
        } else {
            sender.sendMessage(plugin.messages().format("command.last-pulse-none"));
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
            sender.sendMessage(plugin.messages().format("command.path-player-only"));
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
                sender.sendMessage(plugin.messages().format("command.hold-item")); 
                return;
            }
            probe = held.clone();
        }
        if (probe.getAmount() <= 0) probe.setAmount(1);
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) network = plugin.index().get(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage(plugin.messages().format("command.no-resolvable-network", Map.of("pos", pos(block))));
            return;
        }
        long sourcePacked = TubeClassifier.kindOf(block.getType()) == TubeClassifier.TubeKind.STICKY_PISTON
                ? packed : network.position(0);
        if (network.indexOf(sourcePacked) < 0) sourcePacked = network.position(0);
        var traced = plugin.engine().traceRoute(block.getWorld(), network, sourcePacked, probe);
        if (traced == null) {
            sender.sendMessage(plugin.messages().format("command.source-not-in-network", Map.of("pos", pos(block))));
            return;
        }
        var destBlocks = new ArrayList<Long>();
        for (long destPacked : traced.destinationBySink().values()) {
            if (!destBlocks.contains(destPacked)) destBlocks.add(destPacked);
        }
        plugin.renderer().renderPath(player, block.getWorld(), network,
                traced.result().primaryPath(), traced.result().destinationSinks(),
                destBlocks, new LinkedHashSet<>(traced.result().blockedNodes()));
    }

    private void render(CommandSender sender, Block explicit) {
        if (!sender.hasPermission("edenpipes.render")) {
            sender.sendMessage(plugin.messages().format("command.no-render-permission"));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().format("command.render-player-only"));
            return;
        }
        var renderer = plugin.renderer();
        if (renderer.isActive(player.getUniqueId())) {
            int cleared = renderer.clear(player.getUniqueId());
            sender.sendMessage(plugin.messages().format("command.render-cleared", Map.of("cleared", cleared)));
            return;
        }
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage(plugin.messages().format("command.no-resolvable-network", Map.of("pos", pos(block))));
            return;
        }
        int spawned = renderer.render(player, block.getWorld(), network);
        sender.sendMessage(plugin.messages().format("command.render-count", Map.of("spawned", spawned, "networkSize", network.size())));
        if (spawned < network.size()) {
            sender.sendMessage(plugin.messages().format("command.truncated-displays", Map.of("maxDisplays", plugin.edenConfig().maxDisplays())));
        }
        sender.sendMessage(plugin.messages().format("command.render-legend"));
    }

    private long countSinks(Network network) {
        long count = 0;
        for (int i = 0; i < network.size(); i++) if (network.isSink(i)) count++;
        return count;
    }

    private void stats(CommandSender sender) {
        var engine = plugin.engine();
        sender.sendMessage(plugin.messages().format("command.stats-title"));
        sender.sendMessage(plugin.messages().format("command.stats-pulses", Map.of("pulsesExecuted", engine.pulsesExecuted(), "pulsesQueued", engine.pulsesQueued(), "itemsMoved", engine.itemsMoved())));
        sender.sendMessage(plugin.messages().format("command.stats-networks", Map.of("networksBuilt", engine.networksBuilt(), "buildAborts", engine.buildsAborted(), "fallbackPulses", engine.fallbackPulses(), "indexedNetworks", plugin.index().totalNetworks(), "queueDepth", engine.queuedPulses(), "passive", engine.isPassive())));
    }

    private void reload(CommandSender sender) {
        plugin.reloadAll();
        sender.sendMessage(plugin.messages().format("command.reload-success"));
    }

    private void migrate(CommandSender sender) {
        File craftbookConfig = at.haha007.edenpipes.compat.CraftBookCompat.craftBookConfigFile();
        File craftbookVariables = at.haha007.edenpipes.compat.CraftBookCompat.craftBookVariablesFile();
        if (craftbookConfig == null && craftbookVariables == null) {
            sender.sendMessage(plugin.messages().format("command.migration-no-craftbook-config"));
            return;
        }
        YamlConfiguration cb = craftbookConfig == null ? null : YamlConfiguration.loadConfiguration(craftbookConfig);
        ConfigurationSection pipes = cb == null ? null : cb.getConfigurationSection("mechanics.Pipes");
        if (pipes == null && cb != null) pipes = cb.getConfigurationSection("Pipes");
        List<String> report = new ArrayList<>();
        if (pipes == null) {
            report.add(plugin.messages().raw("migration.no-pipes-section"));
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
        sender.sendMessage(plugin.messages().format("command.migration-applied"));
    }


    private static Component part(Object value, TextColor color) {
        return Component.text(String.valueOf(value), color);
    }

    private static String pos(Block b) {
        return b.getX() + "," + b.getY() + "," + b.getZ() + " (" + b.getWorld().getName() + ")";
    }
}
