package at.haha007.edenpipes.config;

import org.bukkit.configuration.file.FileConfiguration;

/** config.yml (§5). Same keys/semantics as CraftBook for stack-per-move / require-sign. */
public record EdenConfig(
        boolean stackPerMove,
        boolean requireSign,
        boolean traverseUnloadedChunks,
        boolean dropperDropsItems,
        int maxPulsesPerTick,
        int maxItemsPerTick,
        double tickBudgetMs,
        int maxNetworkBlocks,
        int maxDisplays,
        boolean craftbookPermissions) {
    public static EdenConfig load(FileConfiguration c) {
        return new EdenConfig(
                c.getBoolean("pipes.stack-per-move", true),
                c.getBoolean("pipes.require-sign", false),
                c.getBoolean("pipes.traverse-unloaded-chunks", false),
                c.getBoolean("pipes.dropper-drops-items", true),
                Math.max(1, c.getInt("limits.max-pulses-per-tick", 64)),
                Math.max(1, c.getInt("limits.max-items-per-tick", 4096)),
                c.getDouble("limits.tick-budget-ms", 5.0),
                Math.max(16, c.getInt("limits.max-network-blocks", 4096)),
                Math.max(1, c.getInt("limits.max-displays", 1024)),
                c.getBoolean("compat.craftbook-permissions", true));
    }
}
