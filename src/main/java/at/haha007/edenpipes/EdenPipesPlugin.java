package at.haha007.edenpipes;

import at.haha007.edenpipes.command.EdenCommand;
import at.haha007.edenpipes.command.NetworkRenderer;
import at.haha007.edenpipes.compat.CraftBookCompat;
import at.haha007.edenpipes.config.EdenConfig;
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
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * EdenPipes bootstrap (§6, §7): config, ports, listeners, engine. Main thread only,
 * no persistence — index and filter caches are rebuilt lazily after restart.
 */
public final class EdenPipesPlugin extends JavaPlugin {

    private EdenConfig config;
    private Map<String, String> variables;
    private PortRegistry ports;
    private BlockIndex index;
    private SignCache signCache;
    private PulseEngine engine;
    private NetworkRenderer renderer;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        config = EdenConfig.load(getConfig());
        variables = Variables.load(getDataFolder(), getLogger());

        ItemTypeIndex itemTypes = new ItemTypeIndex();
        ports = new PortRegistry();
        index = new BlockIndex();
        signCache = new SignCache(itemTypes, () -> variables, getLogger());
        var builder = new NetworkBuilder(ports, signCache, () -> config);
        engine = new PulseEngine(index, builder, signCache, ports, () -> config);

        getServer().getPluginManager().registerEvents(
                new PipeListeners(engine, index, signCache, () -> config), this);
        renderer = new NetworkRenderer(this);
        getServer().getPluginManager().registerEvents(renderer, this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(new EdenCommand(this).build(),
                        "EdenPipes administration and inspection", List.of("ep")));
        getServer().getScheduler().runTaskTimer(this, engine::tick, 1L, 1L);

        boolean craftbookActive = CraftBookCompat.isPipesActive();
        if (craftbookActive && !config.allowCoexist()) {
            engine.setPassive(true);
            getLogger().severe("[EdenPipes] CraftBook's Pipes mechanic is active. EdenPipes is PASSIVE "
                    + "(handles no pulses) — two pipe engines must never act on the same piston. "
                    + "Disable CraftBook's Pipes mechanic or set compat.allow-coexist: true (unsupported).");
        } else {
            if (craftbookActive) {
                getLogger().warning("[EdenPipes] compat.allow-coexist is true while CraftBook's Pipes mechanic "
                        + "is ACTIVE — both engines may act on the same piston. Unsupported, at your own risk.");
            }
            getLogger().info("[EdenPipes] Enabled (" + itemTypes.size() + " item types indexed).");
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
    @SuppressWarnings("unused") // public plugin API, consumed by external plugins
    public EdenConfig edenConfig() { return config; }

    public void reloadAll() {
        reloadConfig();
        config = EdenConfig.load(getConfig());
        variables = Variables.load(new File(getDataFolder(), "variables.yml").getParentFile(), getLogger());
        signCache.clear();
        index.clear();
        engine.clear();
        boolean craftbookActive = CraftBookCompat.isPipesActive();
        engine.setPassive(craftbookActive && !config.allowCoexist());
    }
}
