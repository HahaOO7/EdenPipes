package at.haha007.edenpipes.compat;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;

/**
 * Coexistence check (§1.6): CraftBook's Pipes mechanic must be inactive, or EdenPipes
 * stays passive. Detection uses CraftBook's loaded config / config.yml surface.
 */
public final class CraftBookCompat {

    private CraftBookCompat() {}

    public static File craftBookDataFolder() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("CraftBook");
        if (plugin != null) return plugin.getDataFolder();
        File plugins = new File("plugins");
        File candidate = new File(plugins, "CraftBook");
        return candidate.exists() ? candidate : null;
    }

    public static File craftBookConfigFile() {
        File folder = craftBookDataFolder();
        if (folder == null) return null;
        File file = new File(folder, "config.yml");
        return file.exists() ? file : null;
    }

    /** CraftBook stores its Variables mechanic data in a dedicated file, not config.yml. */
    public static File craftBookVariablesFile() {
        File folder = craftBookDataFolder();
        if (folder == null) return null;
        File file = new File(folder, "variables.yml");
        return file.exists() ? file : null;
    }

    /** @return true when CraftBook is present and its Pipes mechanic appears enabled. */
    public static boolean isPipesActive() {
        Plugin plugin = Bukkit.getPluginManager().getPlugin("CraftBook");
        if (plugin == null || !plugin.isEnabled()) return false;
        try {
            var cfg = plugin.getConfig();
            if (pipesEnabled(cfg)) return true;

        } catch (RuntimeException ignored) {
            // fall through to file check
        }
        File file = new File(plugin.getDataFolder(), "config.yml");
        if (file.exists()) {
            return pipesEnabled(YamlConfiguration.loadConfiguration(file));
        }
        return false;
    }

    private static boolean pipesEnabled(org.bukkit.configuration.ConfigurationSection cfg) {
        return cfg.getBoolean("mechanics.Pipes.enabled", false)
                || cfg.getBoolean("mechanics.pipes.enabled", false)
                || cfg.getBoolean("Pipes.enabled", false);
    }
}
