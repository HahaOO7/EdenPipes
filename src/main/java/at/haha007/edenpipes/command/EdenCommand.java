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
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** /edenpipes inspect | stats | explain | render | reload | migrate (§1.5, §6). */
public final class EdenCommand {

    private final EdenPipesPlugin plugin;

    public EdenCommand(EdenPipesPlugin plugin) {
        this.plugin = plugin;
    }

    /** Brigadier tree for /edenpipes; the ep alias is supplied at registration. */
    public LiteralCommandNode<CommandSourceStack> build() {
        var inspectNode = targeted("inspect", this::inspect);
        var explainNode = targeted("explain", this::explain);
        var renderNode = targeted("render", this::render);
        var statsNode = Commands.literal("stats")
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
                .executes(ctx -> {
                    ctx.getSource().getSender().sendMessage("§eUsage: /edenpipes <inspect|stats|explain|render|reload|migrate> [x y z]");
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
            if (targeted == null) sender.sendMessage("§cLook at a block within 6 blocks, or pass x y z.");
            return targeted;
        }
        sender.sendMessage("§cConsole must pass a block position (x y z).");
        return null;
    }

    private void inspect(CommandSender sender, Block explicit) {
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        sender.sendMessage("§eBlock §f" + block.getType() + " §eat " + pos(block)
                + " kind=§f" + TubeClassifier.kindOf(block.getType()));
        Network network = plugin.engine().explainNetwork(block.getWorld(), PackedPos.pack(block.getX(), block.getY(), block.getZ()));
        if (network == null) {
            sender.sendMessage("§7No network (not a sticky-piston source / build aborted).");
        } else {
            sender.sendMessage("§7Network: §f" + network.size() + " nodes§7, sinks=§f" + countSinks(network)
                    + "§7, gates=§f" + network.hasGates() + "§7, tooLarge=§f" + network.tooLarge());
        }
    }

    private void explain(CommandSender sender, Block explicit) {
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        // Walk back to the source piston when a network member is targeted: explain is per-source.
        if (TubeClassifier.kindOf(block.getType()) != TubeClassifier.TubeKind.STICKY_PISTON) {
            sender.sendMessage("§7Target is not a sticky-piston source; resolving network from it if indexed…");
        }
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage("§cNo resolvable network for " + pos(block) + " (needs a sticky piston source).");
            return;
        }
        sender.sendMessage("§eNetwork for §f" + pos(block));
        sender.sendMessage("§7Nodes: §f" + network.size() + "§7  sinks: §f" + countSinks(network)
                + "§7  hasGates: §f" + network.hasGates() + "§7  tooLarge: §f" + network.tooLarge()
                + "§7  chunks: §f" + network.chunkKeys().length);
        for (int i = 0; i < network.size(); i++) {
            if (network.kind(i) == TubeClassifier.TubeKind.OTHER) continue;
            long p = network.position(i);
            String extra = "";
            if (network.isSink(i)) extra += " sink=" + network.sinkKind(i);
            PipeFilter filter = network.filter(i);
            if (filter != null) extra += " signFilter(include=" + filter.includeTypes().cardinality()
                    + ", exclude=" + filter.excludeTypes().cardinality() + ")";
            if (!extra.isEmpty()) {
                sender.sendMessage("§7  " + PackedPos.x(p) + "," + PackedPos.y(p) + "," + PackedPos.z(p)
                        + " " + network.kind(i) + extra);
            }
        }
        var outcome = plugin.engine().lastOutcome(block.getWorld().getUID(), packed);
        if (outcome != null) {
            sender.sendMessage("§7Last pulse: §ftaken=" + outcome.takenStacks() + " delivered=" + outcome.deliveredAmount()
                    + " leftover=" + outcome.leftoverStacks() + " dropped=" + outcome.droppedStacks()
                    + "§7 (" + outcome.note() + ")");
        } else {
            sender.sendMessage("§7Last pulse: §fnone recorded");
        }
    }

    private void render(CommandSender sender, Block explicit) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("§cRender outlines are shown to a player; run this in-game.");
            return;
        }
        var renderer = plugin.renderer();
        if (renderer.isActive(player.getUniqueId())) {
            int cleared = renderer.clear(player.getUniqueId());
            sender.sendMessage("§7Render cleared (" + cleared + " outlines removed).");
            return;
        }
        Block block = targetBlock(sender, explicit);
        if (block == null) return;
        long packed = PackedPos.pack(block.getX(), block.getY(), block.getZ());
        Network network = plugin.engine().explainNetwork(block.getWorld(), packed);
        if (network == null) {
            sender.sendMessage("§cNo resolvable network for " + pos(block) + " (needs a sticky piston source).");
            return;
        }
        int spawned = renderer.render(player, block.getWorld(), network);
        sender.sendMessage("§eRender: §f" + spawned + "§e outlines for network of §f" + network.size() + "§e nodes§7 (run render again to clear)");
        if (spawned < network.size()) {
            sender.sendMessage("§cTruncated at " + NetworkRenderer.MAX_DISPLAYS + " displays.");
        }
        sender.sendMessage("§a■ source  §9■ sink piston  §b■ sink dropper  §6■ gate piston  §c■ sign-filtered  §d■ sticky piston  §f■ glass  §7■ stained glass = its dye colour");
    }

    private long countSinks(Network network) {
        long count = 0;
        for (int i = 0; i < network.size(); i++) if (network.isSink(i)) count++;
        return count;
    }

    private void stats(CommandSender sender) {
        var engine = plugin.engine();
        sender.sendMessage("§eEdenPipes stats");
        sender.sendMessage("§7Pulses executed: §f" + engine.pulsesExecuted()
                + "§7  queued (coalesced arrivals): §f" + engine.pulsesQueued()
                + "§7  items moved: §f" + engine.itemsMoved());
        sender.sendMessage("§7Networks built: §f" + engine.networksBuilt()
                + "§7  build aborts: §f" + engine.buildsAborted()
                + "§7  fallback pulses: §f" + engine.fallbackPulses()
                + "§7  indexed networks: §f" + plugin.index().totalNetworks()
                + "§7  queue depth: §f" + engine.queuedPulses()
                + "§7  passive: §f" + engine.isPassive());
    }

    private void reload(CommandSender sender) {
        plugin.reloadAll();
        sender.sendMessage("§aEdenPipes config + variables reloaded; sign/network caches cleared.");
    }

    private void migrate(CommandSender sender) {
        File craftbookConfig = at.haha007.edenpipes.compat.CraftBookCompat.craftBookConfigFile();
        File craftbookVariables = at.haha007.edenpipes.compat.CraftBookCompat.craftBookVariablesFile();
        if (craftbookConfig == null && craftbookVariables == null) {
            sender.sendMessage("§cCraftBook config.yml/variables.yml not found; nothing to migrate.");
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
        for (String line : report) sender.sendMessage("§7" + line);
        sender.sendMessage("§aMigration applied; config + variables reloaded.");
    }


    private static String pos(Block b) {
        return b.getX() + "," + b.getY() + "," + b.getZ() + " (" + b.getWorld().getName() + ")";
    }
}
