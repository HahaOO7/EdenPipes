package at.haha007.edenpipes;

import at.haha007.edenpipes.command.EdenCommand;
import at.haha007.edenpipes.command.NetworkRenderer;
import at.haha007.edenpipes.compat.CraftBookCompat;
import at.haha007.edenpipes.config.EdenConfig;
import at.haha007.edenpipes.config.Messages;
import at.haha007.edenpipes.config.Variables;
import at.haha007.edenpipes.filter.ItemTypeIndex;
import at.haha007.edenpipes.filter.SignCache;
import at.haha007.edenpipes.index.BlockIndex;
import at.haha007.edenpipes.listener.PipeListeners;
import at.haha007.edenpipes.topology.NetworkBuilder;
import at.haha007.edenpipes.transfer.InventoryPort;
import at.haha007.edenpipes.transfer.PortRegistry;
import at.haha007.edenpipes.transfer.PulseEngine;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * EdenPipes bootstrap (§6, §7): config, ports, listeners, engine. Main thread only,
 * no persistence — index and filter caches are rebuilt lazily after restart.
 */
public final class EdenPipesPlugin extends JavaPlugin {

    private EdenConfig config;
    private Map<String, String> variables;
    private Messages messages;
    private PortRegistry ports;
    private BlockIndex index;
    private SignCache signCache;
    private PulseEngine engine;
    private NetworkRenderer renderer;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        mergeConfigDefaults();
        messages = new Messages(this);
        config = EdenConfig.load(getConfig());
        variables = Variables.load(getDataFolder(), getLogger());

        ItemTypeIndex itemTypes = new ItemTypeIndex();
        ports = new PortRegistry(() -> config);
        index = new BlockIndex();
        signCache = new SignCache(itemTypes, () -> variables, getLogger(), messages);
        var builder = new NetworkBuilder(ports, signCache, () -> config);
        engine = new PulseEngine(index, builder, signCache, ports, () -> config, messages);

        getServer().getPluginManager().registerEvents(
                new PipeListeners(engine, index, signCache, messages, () -> config), this);
        getServer().getPluginManager().registerEvents(ports, this);
        renderer = new NetworkRenderer(this, () -> config);
        getServer().getPluginManager().registerEvents(renderer, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(new EdenCommand(this).build(),
                        "EdenPipes administration and inspection", List.of("ep")));
        getServer().getScheduler().runTaskTimer(this, engine::tick, 1L, 1L);

        boolean craftbookActive = CraftBookCompat.isPipesActive();
        if (craftbookActive) {
            engine.setPassive(true);
            getLogger().severe("[EdenPipes] " + messages.raw("log.craftbook-active"));
        } else {
            getLogger().info("[EdenPipes] " + net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(messages.format("log.enabled")));
        }

    }

    @Override
    public void onDisable() {
        if (renderer != null) renderer.clearAll();
        if (engine != null) engine.clear();
        if (index != null) index.clear();
        if (signCache != null) signCache.clear();
        getServer().getScheduler().cancelTasks(this);
    }

    /** External plugins register an InventoryPort for their blocks (§1.6, §3.3). */
    @SuppressWarnings("unused") // public plugin API, consumed by external plugins
    public void registerPort(InventoryPort port) {
        ports.register(port);
    }

    @SuppressWarnings("unused") // public plugin API, consumed by external plugins
    public PortRegistry ports() { return ports; }
    public PulseEngine engine() { return engine; }
    public NetworkRenderer renderer() { return renderer; }
    public BlockIndex index() { return index; }
    public Messages messages() { return messages; }
    @SuppressWarnings("unused") // public plugin API, consumed by external plugins
    public EdenConfig edenConfig() { return config; }

    public void reloadAll() {
        reloadConfig();
        mergeConfigDefaults();
        if (messages != null) messages.reload();
        config = EdenConfig.load(getConfig());
        variables = Variables.load(new File(getDataFolder(), "variables.yml").getParentFile(), getLogger());
        signCache.clear();
        index.clear();
        engine.clear();
        boolean craftbookActive = CraftBookCompat.isPipesActive();
        engine.setPassive(craftbookActive);
    }

    /**
     * Adds any config keys missing from config.yml (e.g. after upgrading) using the
     * bundled defaults, without overwriting values the user has set. Saves only when
     * new keys were added.
     */
    private void mergeConfigDefaults() {
        InputStream defStream = getResource("config.yml");
        if (defStream == null) return;
        YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
                new InputStreamReader(defStream, StandardCharsets.UTF_8));
        boolean changed = false;
        for (String key : defaults.getKeys(true)) {
            if (defaults.isConfigurationSection(key)) continue;
            if (!getConfig().contains(key, true)) {
                getConfig().set(key, defaults.get(key));
                changed = true;
            }
        }
        if (changed) {
            saveConfig();
            getLogger().info("[EdenPipes] Added missing config option(s) to config.yml (existing values kept).");
        }
    }
}
