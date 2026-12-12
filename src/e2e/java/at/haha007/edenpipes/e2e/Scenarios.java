package at.haha007.edenpipes.e2e;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import java.util.ArrayList;
import java.util.List;

/** Assertion collector: every failed check is recorded with fixture state, none throws. */
final class Check {
    final List<String> failures = new ArrayList<>();

    void that(boolean cond, String what) {
        if (!cond) failures.add(what);
    }

    void eq(int expected, int actual, String what) {
        if (expected != actual) failures.add(what + ": expected " + expected + " but was " + actual);
    }
}

/**
 * Golden fixtures (ARCHITECTURE §9 subset, live-server edition).
 * Layout shorthand along +X (y=0 row): source chest - sticky piston (faces chest)
 * - glass... - sink piston (faces chest) - dest chest. Lever on the north side of
 * the sticky piston pulses it. Both endpoint chests are immovable, so neither
 * piston can extend; the gate piston in gateFilter faces glass but is never powered.
 */
final class Scenarios {

    interface Scenario {
        String name();
        void build(Fixture f);
        /** Ticks after build when verify runs; pulses must be scheduled before this. */
        default int verifyTick() { return 12; }
        void verify(Fixture f, Check c);
    }

    private static Scenario scenario(String name, java.util.function.Consumer<Fixture> build,
                                     java.util.function.BiConsumer<Fixture, Check> verify) {
        return new Scenario() {
            @Override public String name() { return name; }
            @Override public void build(Fixture f) { build.accept(f); }
            @Override public void verify(Fixture f, Check c) { verify.accept(f, c); }
        };
    }

    /** src chest, source piston, `glass` tube blocks, sink piston, dst chest. Returns {src, dst}. */
    private static Block[] straight(Fixture f, Material... glass) {
        Block src = f.set(-1, 0, 0, Material.CHEST);
        f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
        int x = 1;
        for (Material g : glass) f.set(x++, 0, 0, g);
        f.setFacing(x, 0, 0, Material.PISTON, BlockFace.EAST);
        Block dst = f.set(x + 1, 0, 0, Material.CHEST);
        f.leverBesideSource();
        return new Block[]{src, dst};
    }

    static List<Scenario> all() {
        List<Scenario> out = new ArrayList<>();

        out.add(scenario("straightTube", f -> {
            Block[] p = straight(f, Material.GLASS, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 64));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(4, 0, 0);
            c.eq(64, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
            c.that(f.isEmpty(src), "src empty " + f.describe(src));
        }));

        out.add(scenario("includeFilterSkipsDirt", f -> {
            Block[] p = straight(f, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.DIRT, 10), 1, Fixture.stack(Material.STONE, 32));
            f.pipeSign(0, 0, 0, "stone", "");
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(32, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
            c.eq(10, f.count(src, Material.DIRT), "src dirt stays " + f.describe(src));
            c.eq(0, f.count(src, Material.STONE), "src stone gone " + f.describe(src));
        }));

        out.add(scenario("excludeFilter", f -> {
            Block[] p = straight(f, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 16), 1, Fixture.stack(Material.DIRT, 7));
            f.pipeSign(0, 0, 0, "", "stone");
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(7, f.count(dst, Material.DIRT), "dst dirt " + f.describe(dst));
            c.eq(16, f.count(src, Material.STONE), "src stone stays " + f.describe(src));
        }));

        out.add(scenario("fullDestinationReturnsToSource", f -> {
            Block[] p = straight(f, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 64));
            Object[] fill = new Object[54];
            for (int i = 0; i < 27; i++) { fill[2 * i] = i; fill[2 * i + 1] = Fixture.stack(Material.DIRT, 64); }
            f.fill(p[1], fill);
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(64, f.count(src, Material.STONE), "src stone returned " + f.describe(src));
            c.eq(0, f.count(dst, Material.STONE), "dst has no stone " + f.describe(dst));
        }));

        out.add(scenario("twoPulsesMoveTwoStacks", f -> {
            Block[] p = straight(f, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 64), 1, Fixture.stack(Material.DIRT, 64));
            f.pulseAt(2);
            f.pulseAt(5); // stack-per-move: one stack per edge cycle (on+off coalesce per tick, off is next tick)
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            c.eq(64, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
            c.eq(64, f.count(dst, Material.DIRT), "dst dirt " + f.describe(dst));
        }));

        out.add(scenario("mismatchedStainedGlassBlocks", f -> {
            Block[] p = straight(f, Material.RED_STAINED_GLASS, Material.BLUE_STAINED_GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(4, 0, 0);
            c.eq(0, f.count(dst, Material.STONE), "dst empty " + f.describe(dst));
            c.eq(10, f.count(src, Material.STONE), "src retains " + f.describe(src));
        }));

        out.add(scenario("paneIntersectionPasses", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(1, 0, 0, Material.GLASS);
            f.set(2, 0, 0, Material.GLASS_PANE);
            f.set(3, 0, 0, Material.GLASS);
            f.setFacing(4, 0, 0, Material.PISTON, BlockFace.EAST);
            f.set(5, 0, 0, Material.CHEST);
            f.leverBesideSource();
            f.fill(src, 0, Fixture.stack(Material.STONE, 20));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(5, 0, 0);
            c.eq(20, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
        }));

        out.add(scenario("gatePistonFilter", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(1, 0, 0, Material.GLASS);
            // Gate: plain piston facing glass (pass-through node), sign includes stone only.
            f.setFacing(2, 0, 0, Material.PISTON, BlockFace.EAST);
            f.set(3, 0, 0, Material.GLASS);
            f.setFacing(4, 0, 0, Material.PISTON, BlockFace.EAST);
            f.set(5, 0, 0, Material.CHEST);
            f.leverBesideSource();
            f.pipeSign(2, 0, 0, "stone", "");
            // One on/off cycle = two pulses: on-edge takes stone (slot 0) -> passes gate,
            // off-edge takes dirt -> gate rejects -> returns to source.
            f.fill(src, 0, Fixture.stack(Material.STONE, 11), 1, Fixture.stack(Material.DIRT, 9));
            f.pulseAt(2);
        }, (f, c) -> {
            Block srcB = f.at(-1, 0, 0), dst = f.at(5, 0, 0);
            c.eq(11, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
            c.eq(0, f.count(dst, Material.DIRT), "dst no dirt " + f.describe(dst));
            c.eq(9, f.count(srcB, Material.DIRT), "src dirt returned " + f.describe(srcB));
        }));

        out.add(scenario("furnaceResultIsSource", f -> {
            Block furnace = f.setFacing(-1, 0, 0, Material.FURNACE, BlockFace.EAST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(1, 0, 0, Material.GLASS);
            f.setFacing(2, 0, 0, Material.PISTON, BlockFace.EAST);
            f.set(3, 0, 0, Material.CHEST);
            f.leverBesideSource();
            // slot 0=input, 1=fuel, 2=result: only the result may be taken.
            f.fill(furnace, 0, Fixture.stack(Material.COBBLESTONE, 30),
                    1, Fixture.stack(Material.COAL, 4), 2, Fixture.stack(Material.IRON_INGOT, 5));
            f.pulseAt(2);
        }, (f, c) -> {
            Block furnace = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(5, f.count(dst, Material.IRON_INGOT), "dst iron " + f.describe(dst));
            c.eq(30, f.count(furnace, Material.COBBLESTONE), "furnace input untouched " + f.describe(furnace));
            c.eq(0, f.count(furnace, Material.IRON_INGOT), "furnace result drained " + f.describe(furnace));
        }));

        out.add(scenario("branchSecondSinkWhenFirstFull", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(1, 0, 0, Material.GLASS);          // branch node
            f.set(2, 0, 0, Material.GLASS);          // -> east sink (full)
            f.setFacing(3, 0, 0, Material.PISTON, BlockFace.EAST);
            Block dstFull = f.set(4, 0, 0, Material.CHEST);
            f.set(1, 0, -1, Material.GLASS);         // -> north sink (empty)
            f.setFacing(1, 0, -2, Material.PISTON, BlockFace.NORTH);
            f.set(1, 0, -3, Material.CHEST);
            f.leverBesideSource();
            Object[] fill = new Object[54];
            for (int i = 0; i < 27; i++) { fill[2 * i] = i; fill[2 * i + 1] = Fixture.stack(Material.DIRT, 64); }
            f.fill(dstFull, fill);
            f.fill(src, 0, Fixture.stack(Material.STONE, 64));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dstFull = f.at(4, 0, 0), dstEmpty = f.at(1, 0, -3);
            c.eq(64, f.count(dstEmpty, Material.STONE), "north dst stone " + f.describe(dstEmpty));
            c.eq(0, f.count(dstFull, Material.STONE), "east dst no stone " + f.describe(dstFull));
        }));

        return out;
    }
}
