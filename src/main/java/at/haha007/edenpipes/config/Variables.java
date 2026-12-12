package at.haha007.edenpipes.config;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** variables.yml (§1.4.1): flat name -> comma-separated item ids, expanded at sign-parse time. */
public final class Variables {

    private Variables() {}

    public static Map<String, String> load(File dataFolder, Logger log) {
        File file = new File(dataFolder, "variables.yml");
        if (!file.exists()) {
            try {
                YamlConfiguration yaml = new YamlConfiguration();
                yaml.set("s", "stone");
                yaml.set("stonefamily", "stone_bricks,stone_brick_stairs,stone_brick_slab");
                yaml.save(file);
            } catch (IOException e) {
                log.warning("[EdenPipes] Could not create variables.yml: " + e.getMessage());
            }
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        Map<String, String> out = new LinkedHashMap<>();
        for (String key : yaml.getKeys(false)) {
            Object value = yaml.get(key);
            if (value != null) out.put(key.toLowerCase(Locale.ROOT), value.toString());
        }
        return out;
    }
}
