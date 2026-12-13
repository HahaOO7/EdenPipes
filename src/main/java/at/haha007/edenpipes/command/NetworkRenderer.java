package at.haha007.edenpipes.command;

import at.haha007.edenpipes.index.PackedPos;
import at.haha007.edenpipes.topology.Network;
import at.haha007.edenpipes.topology.TubeClassifier;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;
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
import java.util.HashSet;
import java.util.Set;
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
    private final Map<UUID, BukkitTask> animations = new HashMap<>();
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
            BlockDisplay display = spawnDisplay(world, x, y, z, glass, glow, SCALE);
            viewer.showEntity(plugin, display);
            displays.add(display);
        }
        active.put(viewer.getUniqueId(), displays);
        return displays.size();
    }

    /** Removes the player's displays; returns how many were removed. */
    public int clear(UUID playerId) {
        var animation = animations.remove(playerId);
        if (animation != null) animation.cancel();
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

    private BlockDisplay spawnDisplay(World world, int x, int y, int z, BlockData block,
                                      Color glow, float scale) {
        float outset = (scale - 1f) / 2f;
        return world.spawn(new Location(world, x, y, z), BlockDisplay.class, e -> {
            e.setBlock(block);
            // Centre the oversized cube on the block cell (display origin is a corner).
            e.setTransformation(new Transformation(
                    new Vector3f(-outset, -outset, -outset), new Quaternionf(),
                    new Vector3f(scale, scale, scale), new Quaternionf()));
            e.setGlowing(true);
            e.setGlowColorOverride(glow);
            e.setPersistent(false);
            e.setVisibleByDefault(false);
        });
    }

    /** Path highlight colour: magenta destination, red blocked, yellow route. */
    static Color pathColor(boolean destination, boolean blocked) {
        if (destination) return Color.fromRGB(0xFF00FF);
        if (blocked) return Color.fromRGB(0xFF2222);
        return Color.fromRGB(0xFFFF00);
    }

    /**
     * Animated route outline for render path: route nodes reveal one by one
     * (3 ticks apart); blocked nodes and destination blocks appear at the end.
     * Returns the number of displays spawned.
     */
    public int renderPath(Player viewer, World world, Network network, List<Integer> path,
                          Set<Integer> destinationSinks, List<Long> destinationBlocks,
                          Set<Integer> blockedNodes) {
        clear(viewer.getUniqueId());
        BlockData glass = Material.GLASS.createBlockData();
        List<BlockDisplay> displays = new ArrayList<>();
        active.put(viewer.getUniqueId(), displays);
        List<BlockDisplay> steps = new ArrayList<>();
        List<BlockDisplay> extras = new ArrayList<>();
        Set<Long> shownPositions = new HashSet<>();
        Set<Integer> pathNodes = new HashSet<>(path);
        for (int node : path) {
            if (displays.size() >= MAX_DISPLAYS) break;
            long packed = network.position(node);
            shownPositions.add(packed);
            boolean destination = destinationSinks.contains(node);
            BlockDisplay display = spawnDisplay(world, PackedPos.x(packed), PackedPos.y(packed), PackedPos.z(packed),
                    glass, pathColor(destination, false), destination ? 1.15f : 1.08f);
            displays.add(display);
            steps.add(display);
        }
        for (int node : blockedNodes) {
            if (displays.size() >= MAX_DISPLAYS) break;
            if (pathNodes.contains(node)) continue;
            long packed = network.position(node);
            if (!shownPositions.add(packed)) continue;
            BlockDisplay display = spawnDisplay(world, PackedPos.x(packed), PackedPos.y(packed), PackedPos.z(packed),
                    glass, pathColor(false, true), 1.08f);
            displays.add(display);
            extras.add(display);
        }
        for (long packed : destinationBlocks) {
            if (displays.size() >= MAX_DISPLAYS) break;
            if (!shownPositions.add(packed)) continue;
            BlockDisplay display = spawnDisplay(world, PackedPos.x(packed), PackedPos.y(packed), PackedPos.z(packed),
                    glass, pathColor(true, false), 1.3f);
            displays.add(display);
            extras.add(display);
        }
        UUID viewerId = viewer.getUniqueId();
        BukkitTask[] taskRef = new BukkitTask[1];
        int[] step = {0};
        taskRef[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (step[0] < steps.size()) {
                viewer.showEntity(plugin, steps.get(step[0]++));
            } else {
                for (BlockDisplay extra : extras) viewer.showEntity(plugin, extra);
                if (taskRef[0] != null) taskRef[0].cancel();
                animations.remove(viewerId);
            }
        }, 1L, 3L);
        animations.put(viewerId, taskRef[0]);
        return displays.size();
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
