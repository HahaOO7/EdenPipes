package at.haha007.edenpipes.command;

import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.Network;
import at.haha007.edenpipes.topology.TubeClassifier;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Debug network outlines (§1.5): one non-persistent, glowing BlockDisplay per
 * network node, visible only to the invoking player. The glow outline renders
 * through blocks; the slightly oversized glass cube keeps the display itself
 * visible as well. Colour = node role/kind (see {@link #colorFor}).
 */
public final class NetworkRenderer implements Listener {

    /** Hard cap so a huge network cannot flood the server with entities. */
    static final int MAX_DISPLAYS = 1024;

    private static final float SCALE = 1.02f;

    private final Plugin plugin;
    private final Map<UUID, List<BlockDisplay>> active = new HashMap<>();

    public NetworkRenderer(Plugin plugin) {
        this.plugin = plugin;
    }

    public boolean isActive(UUID playerId) {
        return active.containsKey(playerId);
    }

    /** Spawns displays for every node (up to the cap); returns how many were spawned. */
    public int render(Player viewer, World world, Network network) {
        clear(viewer.getUniqueId());
        BlockData glass = Material.GLASS.createBlockData();
        int count = Math.min(network.size(), MAX_DISPLAYS);
        List<BlockDisplay> displays = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long packed = network.position(i);
            int x = PackedPos.x(packed), y = PackedPos.y(packed), z = PackedPos.z(packed);
            Color glow = colorFor(network.kind(i), network.sinkKind(i), i == 0,
                    network.filter(i) != null,
                    TubeClassifier.colorOf(world.getBlockAt(x, y, z).getType()));
            BlockDisplay display = world.spawn(new Location(world, x, y, z), BlockDisplay.class, e -> {
                e.setBlock(glass);
                // Centre the oversized cube on the block cell (display origin is a corner).
                float outset = (SCALE - 1f) / 2f;
                e.setTransformation(new Transformation(
                        new Vector3f(-outset, -outset, -outset), new Quaternionf(),
                        new Vector3f(SCALE, SCALE, SCALE), new Quaternionf()));
                e.setGlowing(true);
                e.setGlowColorOverride(glow);
                e.setPersistent(false);
                e.setVisibleByDefault(false);
            });
            viewer.showEntity(plugin, display);
            displays.add(display);
        }
        active.put(viewer.getUniqueId(), displays);
        return displays.size();
    }

    /** Removes the player's displays; returns how many were removed. */
    public int clear(UUID playerId) {
        List<BlockDisplay> displays = active.remove(playerId);
        if (displays == null) return 0;
        for (BlockDisplay display : displays) display.remove();
        return displays.size();
    }

    public void clearAll() {
        for (UUID playerId : List.copyOf(active.keySet())) clear(playerId);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clear(event.getPlayer().getUniqueId());
    }

    /**
     * Glow colour by role, highest precedence first: source sticky (node 0),
     * sink, sign-filtered piston, then plain kind. Stained glass/pane use the
     * block's actual dye colour.
     */
    static Color colorFor(TubeClassifier.TubeKind kind, Network.SinkKind sink,
                          boolean isSource, boolean filtered, DyeColor dye) {
        if (isSource) return Color.fromRGB(0x55FF55);
        if (sink == Network.SinkKind.PISTON) return Color.fromRGB(0x5555FF);
        if (sink == Network.SinkKind.DROPPER) return Color.fromRGB(0x00E5FF);
        if (filtered) return Color.fromRGB(0xFF5555);
        return switch (kind) {
            case PISTON -> Color.fromRGB(0xFF9500);
            case STICKY_PISTON -> Color.fromRGB(0xC060FF);
            case DROPPER -> Color.fromRGB(0x00E5FF);
            case STAINED_GLASS, STAINED_PANE -> dye.getColor();
            case GLASS, PANE -> Color.fromRGB(0xFFFFFF);
            case SIGN -> Color.fromRGB(0xFF69B4);
            case OTHER -> Color.fromRGB(0x808080);
        };
    }
}
