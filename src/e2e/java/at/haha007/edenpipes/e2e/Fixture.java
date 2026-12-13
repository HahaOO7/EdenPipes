package at.haha007.edenpipes.e2e;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A buildable pipe system anchored at a fixed origin in the (void flat) test world.
 * Blocks are placed via the Bukkit API with physics off; pulses are driven by a real
 * lever beside the source piston, i.e. the production BlockRedstoneEvent path.
 */
final class Fixture {

    static final int BASE_OX = 1000, OY = 66, OZ = 1000;
    static final int W = 24, H = 6, D = 16;
    /** Per-scenario origin spacing: direct block sets fire no BlockPlaceEvent, so the
     *  plugin index/sign caches are never invalidated — fresh coordinates = fresh keys. */
    static final int SPACING = 48;

    final World world;
    final int ox;
    final Map<Integer, Runnable> timeline = new LinkedHashMap<>();
    Block trigger;

    Fixture(World world, int scenarioIndex) {
        this.world = world;
        this.ox = BASE_OX + scenarioIndex * SPACING;
    }

    Block at(int dx, int dy, int dz) {
        return world.getBlockAt(ox + dx, OY + dy, OZ + dz);
    }

    /** Clear the fixture volume and lay a stone platform. Chunk kept loaded for the whole run. */
    void reset() {
        world.loadChunk(ox >> 4, OZ >> 4, true);
        for (int x = -2; x < W; x++) {
            for (int y = -1; y < H; y++) {
                for (int z = -2; z < D; z++) {
                    at(x, y, z).setType(y < 0 ? Material.STONE : Material.AIR, false);
                }
            }
        }
        timeline.clear();
        trigger = null;
    }

    Block set(int dx, int dy, int dz, Material type) {
        Block b = at(dx, dy, dz);
        b.setType(type, false);
        return b;
    }

    // dy is always 0 today; kept so fixtures can place raised/lowered pistons later.
    @SuppressWarnings("SameParameterValue")
    Block setFacing(int dx, int dy, int dz, Material type, BlockFace facing) {
        Block b = set(dx, dy, dz, type);
        if (b.getBlockData() instanceof Directional d) {
            d.setFacing(facing);
            b.setBlockData(d, false);
        }
        return b;
    }

    /** Standing [Pipe] sign directly above the piston at the offset (SignCache rule). */
    @SuppressWarnings("SameParameterValue")
    void pipeSign(int pistonDx, int pistonDy, int pistonDz, String include, String exclude) {
        Block signBlock = set(pistonDx, pistonDy + 1, pistonDz, Material.OAK_SIGN);
        if (!(signBlock.getState() instanceof Sign sign)) throw new IllegalStateException("no sign at " + signBlock.getLocation());
        var front = sign.getSide(Side.FRONT);
        front.line(1, Component.text("[Pipe]"));
        front.line(2, Component.text(include == null ? "" : include));
        front.line(3, Component.text(exclude == null ? "" : exclude));
        sign.update(true, false);
    }

    /** Wall [Pipe] sign on the `dir` side of the piston at the offset, facing `dir`
     * (backing block = the piston; SignCache rule). */
    void pipeWallSign(int pistonDx, int pistonDy, int pistonDz, BlockFace dir, String include, String exclude) {
        Block signBlock = setFacing(pistonDx + dir.getModX(), pistonDy + dir.getModY(), pistonDz + dir.getModZ(),
                Material.OAK_WALL_SIGN, dir);
        if (!(signBlock.getState() instanceof Sign sign)) throw new IllegalStateException("no sign at " + signBlock.getLocation());
        var front = sign.getSide(Side.FRONT);
        front.line(1, Component.text("[Pipe]"));
        front.line(2, Component.text(include == null ? "" : include));
        front.line(3, Component.text(exclude == null ? "" : exclude));
        sign.update(true, false);
    }

    /** Wire directly north of the source piston; pulse block slot one further north. */
    void leverBesideSource() {
        set(0, 0, -1, Material.REDSTONE_WIRE);
        trigger = at(0, 0, -2);
    }

    /**
     * Real vanilla pulse (verified live): a redstone block appearing behind the wire
     * flips the wire's power property, firing BlockRedstoneEvent on the wire; the
     * listener pulses the adjacent sticky piston. Removing it flips back — the two
     * edges §1.3.1 pulses on. (BlockData power toggles and block-beside-piston both
     * fire no event; piston power is computed, not a state property.)
     */
    void setLever(boolean powered) {
        if (trigger == null) throw new IllegalStateException("leverBesideSource() not called");
        trigger.setType(powered ? Material.REDSTONE_BLOCK : Material.AIR, true);
        Block wire = at(0, 0, -1);
        var data = (AnaloguePowerable) wire.getBlockData();
        log("pulse powered=" + powered + " trigger=" + trigger.getType()
                + " wirePower=" + data.getPower() + " pistonPower=" + at(0, 0, 0).getBlockPower());
    }

    /** Schedule one on/off wire-level cycle starting at the given tick offset from build time. */
    void pulseAt(int tickOffset) {
        timeline.computeIfAbsent(tickOffset, _ -> () -> setLever(true));
        timeline.computeIfAbsent(tickOffset + 1, _ -> () -> setLever(false));
    }

    /**
     * Pulse a sticky piston adjacent to a wire at (dx,dy,dz): places the wire and a
     * trigger slot one step further along {@code away}, for layouts whose source
     * piston is not at the fixture origin ({@link #leverBesideSource()}).
     */
    @SuppressWarnings("SameParameterValue") // dy kept for symmetry with at/set
    void pulseWireAt(int dx, int dy, int dz, BlockFace away, int tickOffset) {
        set(dx, dy, dz, Material.REDSTONE_WIRE);
        Block trig = at(dx + away.getModX(), dy + away.getModY(), dz + away.getModZ());
        timeline.computeIfAbsent(tickOffset, _ -> () -> trig.setType(Material.REDSTONE_BLOCK, true));
        timeline.computeIfAbsent(tickOffset + 1, _ -> () -> trig.setType(Material.AIR, true));
    }

    Inventory inventoryOf(Block block) {
        BlockState state = block.getState();
        if (state instanceof Container c) return c.getInventory();
        throw new IllegalStateException(block.getType() + " at " + block.getLocation() + " has no inventory");
    }

    /** Fill a container/furnace inventory and persist it. Slots are (index, stack) pairs. */
    void fill(Block block, Object... slotStacks) {
        Inventory inv = inventoryOf(block);
        for (int i = 0; i < slotStacks.length; i += 2) {
            inv.setItem((Integer) slotStacks[i], (ItemStack) slotStacks[i + 1]);
        }
        block.getState().update(true, false);
    }

    static ItemStack stack(Material type, int amount) {
        return new ItemStack(type, amount);
    }

    // ---- inventory assertions (read fresh state every call) ----

    int count(Block block, Material type) {
        int total = 0;
        for (ItemStack s : inventoryOf(block).getContents()) {
            if (s != null && s.getType() == type) total += s.getAmount();
        }
        return total;
    }

    /** Amount of `type` in one specific slot (furnace fuel/result, crafter locks, ...). */
    int slotCount(Block block, int slot, Material type) {
        ItemStack s = inventoryOf(block).getItem(slot);
        return s != null && s.getType() == type ? s.getAmount() : 0;
    }

    int total(Block block) {
        int total = 0;
        for (ItemStack s : inventoryOf(block).getContents()) {
            if (s != null && !s.getType().isAir()) total += s.getAmount();
        }
        return total;
    }

    boolean isEmpty(Block block) {
        return total(block) == 0;
    }

    String describe(Block block) {
        StringBuilder sb = new StringBuilder(block.getType().name()).append('@')
                .append(block.getX()).append(',').append(block.getY()).append(',').append(block.getZ()).append(' ');
        List<String> parts = new ArrayList<>();
        Inventory inv = inventoryOf(block);
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s != null && !s.getType().isAir()) parts.add(i + ":" + s.getType().name() + "x" + s.getAmount());
        }
        return sb.append(parts.isEmpty() ? "(empty)" : String.join(" ", parts)).toString();
    }

    static void log(String msg) {
        var plugin = Bukkit.getPluginManager().getPlugin("EdenPipesE2E");
        if (plugin != null) plugin.getLogger().info("[E2E] " + msg);
        else System.err.println("[E2E] " + msg);
    }
}
