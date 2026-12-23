package at.haha007.edenpipes.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** Centralized, configurable messages for EdenPipes using MiniMessage formatting.
 * Messages are loaded from {@code dataFolder/messages.yml}.  If the file does not exist
 * it is copied from the class‑path resource {@code messages.yml} (behaviour analogous to
 * {@code saveDefaultConfig}).
 * Each message key maps to a MiniMessage template string.  Placeholders use the form
 * {@code {name}} and are replaced by {@link #format(String, Map)} before deserialisation.
 * Example:
 * {@code Component msg = Messages.format(plugin, "command.usage");}
 * {@code Component msg = Messages.format(plugin, "command.network-summary", Map.of("size", 42, "sinks", 3, "gates", 1, "tooLarge", false));}
 */
public final class Messages {

    private static final MiniMessage miniMessage = MiniMessage.miniMessage();
    private static final Map<String, String> defaults = new HashMap<>();

    static {
        // Seed the defaults map from the resource bundled with the plugin.
        // These will be overridden by the on-disk messages.yml if present.
        defaults.put("command.usage", "<yellow>/edenpipes <inspect|stats|explain|render path|reload|migrate> [item] [x y z]</yellow>");
        defaults.put("command.look-at-block", "<red>Look at a block within 6 blocks, or pass x y z.</red>");
        defaults.put("command.console-position", "<red>Console must pass a block position (x y z).</red>");
        defaults.put("command.block-at", "<yellow>Block {block} at {pos} kind={kind}</yellow>");
        defaults.put("command.no-network", "<gray>No network (not a sticky-piston source / build aborted).</gray>");
        defaults.put("command.network-summary", "<gray>Network: {size} nodes</gray>, <gray>sinks={sinks}</gray>, <gray>gates={gates}</gray>, <gold>tooLarge={tooLarge}</gold>");
        defaults.put("command.not-sticky-piston", "<gray>Target is not a sticky-piston source; resolving network from it if indexed…</gray>");
        defaults.put("command.no-resolvable-network", "<red>No resolvable network for {pos} (needs a sticky piston source).</red>");
        defaults.put("command.network-for", "<yellow>Network for {pos}</yellow>");
        defaults.put("command.nodes-stats", "<gray>Nodes: {size}</gray> <gray>sinks: {sinks}</gray> <gray>hasGates: {hasGates}</gray> <gray>tooLarge: {tooLarge}</gray> <gray>chunks: {chunks}</gray> <gray>truncatedChunks: {truncatedChunks}</gray>");
        defaults.put("command.node-line", "<gray>  {x},{y},{z} {kind}{extra}</gray>");
        defaults.put("command.last-pulse-taken", "<gray>Last pulse: </gray><white>taken={taken}</white>, <white>delivered={delivered}</white>, <white>leftover={leftover}</white>, <white>dropped={dropped}</white> <gray>({note})</gray>");
        defaults.put("command.last-pulse-none", "<gray>Last pulse: <white>none recorded</white></gray>");
        defaults.put("command.path-player-only", "<red>Path simulation is shown to a player; run this in-game.</red>");
        defaults.put("command.hold-item", "<red>Hold an item to simulate, or pass one: /edenpipes render path [item] [x y z]</red>");
        defaults.put("command.source-not-in-network", "<red>Source {pos} is not part of this network.</red>");
        defaults.put("command.no-render-permission", "<red>You do not have permission to render network outlines (edenpipes.render).</red>");
        defaults.put("command.render-player-only", "<red>Render outlines are shown to a player; run this in-game.</red>");
        defaults.put("command.render-cleared", "<gray>Render cleared ({cleared} outlines removed).</gray>");
        defaults.put("command.render-count", "<yellow>Render: </yellow><white>{spawned}</white> <yellow>outlines for network of </yellow><white>{networkSize}</white><yellow> nodes</yellow> <gray>(run render again to clear)</gray>");
        defaults.put("command.truncated-displays", "<red>Truncated at {maxDisplays} displays.</red>");
        defaults.put("command.render-legend", "<green>■ source</green>  <blue>■ sink piston</blue>  <aqua>■ sink dropper</aqua>  <gold>■ gate piston</gold>  <red>■ sign-filtered</red>  <light_purple>■ sticky piston</light_purple>  <white>■ glass</white>  <gray>■ stained glass = its dye colour</gray>");
        defaults.put("command.stats-title", "<yellow>EdenPipes stats</yellow>");
        defaults.put("command.stats-pulses", "<gray>Pulses executed: {pulsesExecuted}</gray>  <gray>queued (coalesced arrivals): {pulsesQueued}</gray>  <gray>items moved: {itemsMoved}</gray>");
        defaults.put("command.stats-networks", "<gray>Networks built: {networksBuilt}</gray>  <gray>build aborts: {buildAborts}</gray>  <gray>fallback pulses: {fallbackPulses}</gray>  <gray>indexed networks: {indexedNetworks}</gray>  <gray>queue depth: {queueDepth}</gray>  <gray>passive: {passive}</gray>");
        defaults.put("command.reload-success", "<green>EdenPipes config + variables reloaded; sign/network caches cleared.</green>");
        defaults.put("command.migration-no-craftbook-config", "<red>CraftBook config.yml/variables.yml not found; nothing to migrate.</red>");
        defaults.put("command.migration-applied", "<green>Migration applied; config + variables reloaded.</green>");
        defaults.put("sign.no-permission", "<red>You do not have permission to create a [Pipe] sign.</red>");
        defaults.put("log.craftbook-active", "CraftBook's Pipes mechanic is active. EdenPipes is PASSIVE (handles no pulses) — two pipe engines must never act on the same piston. CraftBook coexistence with EdenPipes is prohibited.");
        defaults.put("log.enabled", "Enabled ({count} item types indexed).");
        defaults.put("log.variables-create-failed", "Could not create variables.yml: {error}");
        defaults.put("log.sign-warning", "Sign at {x},{y},{z} ({world}): {warning}");
        defaults.put("filter.variable-expansion-too-deep", "variable expansion too deep at '%{name}%'");
        defaults.put("filter.variable-cycle", "variable cycle at '%{name}%'");
        defaults.put("filter.unknown-variable", "unknown variable '%{name}%'");
        defaults.put("filter.invalid-filter-entry", "invalid filter entry '{token}'");
        defaults.put("filter.unresolved-filter-entry", "unresolved filter entry '{token}'");
        defaults.put("outcome.require-sign", "require-sign: no [Pipe] sign");
        defaults.put("outcome.budget-aborted", "build aborted (budget), re-queued");
        defaults.put("outcome.moved-piston", "moving piston in path, skipped");
        defaults.put("outcome.fallback", "fallback walk");
        defaults.put("outcome.indexed", "indexed");
    }

    private final JavaPlugin plugin;
    private final File messagesFile;
    private YamlConfiguration config;
    private final Map<String, String> cache = new HashMap<>();

    /**
     * Load messages for the given plugin.
     *
     * @param plugin the EdenPipes plugin instance (needed for dataFolder and class‑path resource)
     */
    public Messages(JavaPlugin plugin) {
        this.plugin = plugin;
        File dataFolder = plugin.getDataFolder();
        this.messagesFile = new File(dataFolder, "messages.yml");
        loadFromDisk();
    }

    private void loadFromDisk() {
        cache.clear();
        if (messagesFile == null) {
            this.config = null;
            return;
        }
        if (!messagesFile.exists()) {
            // Copy from resources if it doesn't exist yet — mirroring saveDefaultConfig behaviour.
            try {
                plugin.saveResource("messages.yml", false);
            } catch (IllegalStateException e) {
                // Resource not found in JAR; keep file missing so raw() returns defaults.
            }
        }
        if (messagesFile.exists()) {
            this.config = YamlConfiguration.loadConfiguration(messagesFile);
            // Apply defaults for any keys the user hasn't overridden.
            boolean changed = false;
            for (Map.Entry<String, String> e : defaults.entrySet()) {
                if (!this.config.contains(e.getKey())) {
                    this.config.set(e.getKey(), e.getValue());
                    changed = true;
                }
            }
            if (changed) {
                try {
                    this.config.save(messagesFile);
                } catch (Exception ignored) {
                    // Best‑effort save; continue with in‑memory config.
                }
            }
        } else {
            this.config = null;
        }
    }

    /** Return the raw template string for a key, substituting defaults when missing. */
    public String raw(String key) {
        if (cache.containsKey(key)) return cache.get(key);
        String value;
        if (config != null && config.contains(key)) {
            value = config.getString(key);
        } else {
            value = defaults.get(key);
        }
        if (value == null) value = "";
        cache.put(key, value);
        return value;
    }

    /**
     * Return a deserialised {@link Component} for the given message key,
     * substituting placeholders from the supplied map.
     *
     * @param key    the message key (see {@code messages.yml})
     * @param args   placeholder name → replacement value (String, number, etc.)
     * @return a {@link Component} ready for {@linkplain org.bukkit.Bukkit#broadcast(Component)} etc.
     */
    public Component format(String key, Map<String, ?> args) {
        String template = raw(key);
        if (args != null) {
            for (Map.Entry<String, ?> e : args.entrySet()) {
                template = template.replace("{" + e.getKey() + "}", String.valueOf(e.getValue()));
            }
        }
        return miniMessage.deserialize(template);
    }

    /** Overload that accepts varargs pairs: key, value, key, value … */
    public Component format(String key, Object... pairs) {
        Map<String, Object> map = new HashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return format(key, map);
    }

    /** Convenience: format with no placeholders. */
    public Component format(String key) {
        return format(key, Map.of());
    }

    /** Reload the messages file while the server is running. */
    public void reload() {
        loadFromDisk();
    }

    /** Return the {@link JavaPlugin} this instance is bound to. */
    public JavaPlugin plugin() {
        return plugin;
    }
}
