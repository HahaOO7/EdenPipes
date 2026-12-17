package at.haha007.edenpipes.filter;

import at.haha007.edenpipes.config.Messages;
import at.haha007.edenpipes.index.PackedPos;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.block.sign.Side;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * [Pipe] sign lookup + parsed-filter cache (§4.2). Runs only at network build / sign
 * change, never per pulse. A null value (key present) means: no [Pipe] sign attached.
 */
public final class SignCache {

    private static final BlockFace[] SIDES = {
            BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN};

    private final ItemTypeIndex items;
    private final Supplier<Map<String, String>> variables;
    private final Logger log;
    private final Messages messages;
    private final Map<UUID, Map<Long, PipeFilter>> byWorld = new HashMap<>();
    private final Set<String> warned = new HashSet<>();

    public SignCache(ItemTypeIndex items, Supplier<Map<String, String>> variables, Logger log, Messages messages) {
        this.items = items;
        this.variables = variables;
        this.log = log;
        this.messages = messages;
    }

    /** @return parsed filter, or null when no [Pipe] sign is attached to this piston. */
    public PipeFilter lookup(Block piston) {
        UUID worldId = piston.getWorld().getUID();
        long pos = PackedPos.pack(piston.getX(), piston.getY(), piston.getZ());
        Map<Long, PipeFilter> worldCache = byWorld.computeIfAbsent(worldId, _ -> new HashMap<>());
        if (worldCache.containsKey(pos)) return worldCache.get(pos);
        PipeFilter parsed = findAndParse(piston, pos);
        worldCache.put(pos, parsed);
        return parsed;
    }

    private PipeFilter findAndParse(Block piston, long pistonPos) {
        Sign sign = findSign(piston);
        if (sign == null) return null;
        String[] lines = plainLines(sign);
        if (lines.length < 2 || !"[pipe]".equalsIgnoreCase(lines[1].trim())) return null;
        String include = lines.length > 2 ? lines[2] : "";
        String exclude = lines.length > 3 ? lines[3] : "";
        var result = new FilterParser(items, variables.get()).parse(include, exclude);
        for (String warning : result.warnings()) {
            String key = piston.getWorld().getUID() + ":" + pistonPos + ":" + warning;
            if (warned.add(key)) {
                if (warned.size() > 512) pruneWarned();
                log.warning(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(messages.format("sign.sign-warning", Map.of("x", piston.getX(), "y", piston.getY(), "z", piston.getZ(), "world", piston.getWorld().getName(), "warning", warning))));
            }
        }
        return new PipeFilter(result.include(), result.exclude(), items::indexOfStack);
    }

    public static String[] plainLines(Sign sign) {
        var side = sign.getSide(Side.FRONT);
        var plain = PlainTextComponentSerializer.plainText();

        String[] lines = new String[4];
        for (int i = 0; i < 4; i++) {
            lines[i] = plain.serialize(side.line(i));
        }
        return lines;
    }

    private Sign findSign(Block piston) {
        BlockFace pistonFacing = piston.getBlockData() instanceof Directional d ? d.getFacing() : BlockFace.NORTH;
        // Standing sign directly above / below (§1.2).
        for (BlockFace dir : new BlockFace[]{BlockFace.UP, BlockFace.DOWN}) {
            Block candidate = piston.getRelative(dir);
            if (candidate.getBlockData() instanceof org.bukkit.block.data.type.Sign
                    && candidate.getState() instanceof Sign sign) return sign;
        }
        // Wall sign on any side except the piston's facing side, backing block = piston.
        for (BlockFace dir : SIDES) {
            if (dir == pistonFacing) continue;
            Block candidate = piston.getRelative(dir);
            BlockData data = candidate.getBlockData();
            if (data instanceof WallSign wall && wall.getFacing() == dir
                    && candidate.getState() instanceof Sign sign) return sign;
        }
        return null;
    }

    /** Drop the entry for pos and its 6 neighbours (the piston a sign/piston change can affect). */
    public void invalidateAround(Block block) {
        Map<Long, PipeFilter> worldCache = byWorld.get(block.getWorld().getUID());
        if (worldCache == null) return;
        worldCache.remove(PackedPos.pack(block.getX(), block.getY(), block.getZ()));
        for (BlockFace dir : SIDES) {
            Block n = block.getRelative(dir);
            worldCache.remove(PackedPos.pack(n.getX(), n.getY(), n.getZ()));
        }
    }

    public void evictChunk(UUID worldId, int chunkX, int chunkZ) {
        Map<Long, PipeFilter> worldCache = byWorld.get(worldId);
        if (worldCache != null) {
            worldCache.keySet().removeIf(p -> (PackedPos.x(p) >> 4) == chunkX && (PackedPos.z(p) >> 4) == chunkZ);
        }
    }

    private void pruneWarned() {
        var it = warned.iterator();
        int remove = warned.size() / 2;
        while (remove-- > 0 && it.hasNext()) { it.next(); it.remove(); }
    }

    public void clear() {
        byWorld.clear();
        warned.clear();
    }
}
