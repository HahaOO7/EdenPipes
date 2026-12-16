package at.haha007.edenpipes.e2e;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.JukeboxPlayable;
import io.papermc.paper.datacomponent.item.PotionContents;
import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.keys.JukeboxSongKeys;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Crafter;
import org.bukkit.block.Jukebox;
import org.bukkit.entity.Item;
import org.bukkit.inventory.BrewingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.potion.PotionType;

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
        return straightWith(f, Material.CHEST, Material.CHEST, glass);
    }

    /** Like {@link #straight} but with endpoint container types of the caller's choice. */
    private static Block[] straightWith(Fixture f, Material srcType, Material dstType, Material... glass) {
        Block src = f.set(-1, 0, 0, srcType);
        f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
        int x = 1;
        for (Material g : glass) f.set(x++, 0, 0, g);
        f.setFacing(x, 0, 0, Material.PISTON, BlockFace.EAST);
        Block dst = f.set(x + 1, 0, 0, dstType);
        f.leverBesideSource();
        return new Block[]{src, dst};
    }

    private static void setJukeboxRecord(Block block, Material disc) {
        var j = (Jukebox) block.getState();
        j.setRecord(new ItemStack(disc));
        j.setPlaying(disc);
        j.update(true, false);
    }

    private static Material jukeboxRecordType(Fixture f, int dx) {
        var j = (Jukebox) f.at(dx, 0, 0).getState();
        return j.getRecord().getType(); // AIR when empty
    }

    /** Grants JUKEBOX_PLAYABLE to any stack (vanilla record check is component-based). */
    private static ItemStack withPlayableComponent(ItemStack stack) {
        var song = RegistryAccess.registryAccess()
                .getRegistry(RegistryKey.JUKEBOX_SONG)
                .getOrThrow(JukeboxSongKeys.CAT);
        stack.setData(DataComponentTypes.JUKEBOX_PLAYABLE, JukeboxPlayable.jukeboxPlayable(song).build());
        return stack;
    }

    /** Strips JUKEBOX_PLAYABLE. */
    private static ItemStack withoutPlayableComponent(ItemStack stack) {
        stack.unsetData(DataComponentTypes.JUKEBOX_PLAYABLE);
        return stack;
    }

    /** Grants POTION_CONTENTS to any stack (vanilla bottle-input check is component-based). */
    private static ItemStack withPotionContents(ItemStack stack) {
        stack.setData(DataComponentTypes.POTION_CONTENTS,
                PotionContents.potionContents().potion(PotionType.WATER).build());
        return stack;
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

        // Reported layout: the vertical arm reaches the sink straight through a
        // pane chain; the horizontal arm would have to turn 90° at the crossing
        // pane (drawing col 4, row 4) to reach it — panes run straight only.
        //   ....s..        z: 0..8 top-down (dx = column, dz = row)
        //   ....g..
        //   ....p..
        //   ....p..
        //   sgppppg
        //   ....p..
        //   ....p..
        //   ....g..
        //   ....k..
        out.add(scenario("paneChainNoCornerTurn", f -> {
            Block topSrc = f.set(4, 0, -1, Material.CHEST);
            f.setFacing(4, 0, 0, Material.STICKY_PISTON, BlockFace.NORTH);
            f.set(4, 0, 1, Material.GLASS);
            f.set(4, 0, 2, Material.GLASS_PANE);
            f.set(4, 0, 3, Material.GLASS_PANE);
            Block leftSrc = f.set(-1, 0, 4, Material.CHEST);
            f.setFacing(0, 0, 4, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(1, 0, 4, Material.GLASS);
            f.set(2, 0, 4, Material.GLASS_PANE);
            f.set(3, 0, 4, Material.GLASS_PANE);
            f.set(4, 0, 4, Material.GLASS_PANE);
            f.set(5, 0, 4, Material.GLASS_PANE);
            f.set(6, 0, 4, Material.GLASS);
            f.set(4, 0, 5, Material.GLASS_PANE);
            f.set(4, 0, 6, Material.GLASS_PANE);
            f.set(4, 0, 7, Material.GLASS);
            f.setFacing(4, 0, 8, Material.PISTON, BlockFace.SOUTH);
            f.set(4, 0, 9, Material.CHEST);
            f.pulseWireAt(3, 0, 0, BlockFace.WEST, 2);
            f.pulseWireAt(0, 0, 3, BlockFace.NORTH, 4);
            f.fill(topSrc, 0, Fixture.stack(Material.STONE, 10));
            f.fill(leftSrc, 0, Fixture.stack(Material.DIRT, 20));
        }, (f, c) -> {
            Block dst = f.at(4, 0, 9);
            c.eq(10, f.count(dst, Material.STONE), "dst stone (straight arm) " + f.describe(dst));
            c.eq(0, f.count(dst, Material.DIRT), "dst dirt (corner arm) " + f.describe(dst));
            c.eq(20, f.count(f.at(-1, 0, 4), Material.DIRT), "left src retains dirt");
            c.eq(0, f.count(f.at(4, 0, -1), Material.STONE), "top src drained");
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

        // Reported layout: source -> inline sink piston facing sideways (south) into a
        // chest, filter includes only oak_fence -> unfiltered sink piston beyond it.
        // A stone is filtered out at the first sink: it must be blocked there (returned
        // to source), not travel sideways through that piston to the unfiltered sink.
        out.add(scenario("filteredSinkRejectBlocksSidewaysPass", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.setFacing(1, 0, 0, Material.PISTON, BlockFace.SOUTH);
            f.set(1, 0, 1, Material.CHEST);
            f.setFacing(2, 0, 0, Material.PISTON, BlockFace.SOUTH);
            f.set(2, 0, 1, Material.CHEST);
            f.leverBesideSource();
            f.pipeSign(1, 0, 0, "oak_fence", "");
            f.fill(src, 0, Fixture.stack(Material.STONE, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            c.eq(10, f.count(f.at(-1, 0, 0), Material.STONE), "src stone blocked and returned " + f.describe(f.at(-1, 0, 0)));
            c.eq(0, f.count(f.at(1, 0, 1), Material.STONE), "filtered dst has no stone " + f.describe(f.at(1, 0, 1)));
            c.eq(0, f.count(f.at(2, 0, 1), Material.STONE), "unfiltered dst has no stone " + f.describe(f.at(2, 0, 1)));
        }));

        // Same inline layout, filter includes stone: inserted sideways into the
        // filtered sink's chest, nothing travels on to the unfiltered sink.
        out.add(scenario("filteredSinkPassInsertsSideways", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.setFacing(1, 0, 0, Material.PISTON, BlockFace.SOUTH);
            f.set(1, 0, 1, Material.CHEST);
            f.setFacing(2, 0, 0, Material.PISTON, BlockFace.SOUTH);
            f.set(2, 0, 1, Material.CHEST);
            f.leverBesideSource();
            f.pipeSign(1, 0, 0, "stone", "");
            f.fill(src, 0, Fixture.stack(Material.STONE, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            c.eq(0, f.count(f.at(-1, 0, 0), Material.STONE), "src drained " + f.describe(f.at(-1, 0, 0)));
            c.eq(10, f.count(f.at(1, 0, 1), Material.STONE), "filtered dst stone " + f.describe(f.at(1, 0, 1)));
            c.eq(0, f.count(f.at(2, 0, 1), Material.STONE), "unfiltered dst empty " + f.describe(f.at(2, 0, 1)));
        }));

        // Reported layout: sticky -> glass -> gate piston (filter passes stone,
        // wall [Pipe] sign on its west side) -> glass above that sign -> sink piston.
        // Signs are labels, never transit nodes: with the sign excluded the stone
        // has no valid onward path past the gate piston and returns to the source.
        out.add(scenario("signIsNotPassThrough", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(0, 1, 0, Material.GLASS);
            f.setFacing(0, 2, 0, Material.PISTON, BlockFace.EAST);
            f.pipeWallSign();
            f.set(-1, 3, 0, Material.GLASS);
            f.setFacing(-2, 3, 0, Material.PISTON, BlockFace.WEST);
            f.set(-3, 3, 0, Material.CHEST);
            f.leverBesideSource();
            f.fill(src, 0, Fixture.stack(Material.STONE, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            c.eq(10, f.count(f.at(-1, 0, 0), Material.STONE), "src stone returned " + f.describe(f.at(-1, 0, 0)));
            c.eq(0, f.count(f.at(-3, 3, 0), Material.STONE), "dst beyond sign empty " + f.describe(f.at(-3, 3, 0)));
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

        out.add(scenario("partialFirstSinkPassesRemainderOnward", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(1, 0, 0, Material.GLASS); // branch node; BFS visits east before north
            f.set(1, 0, -1, Material.GLASS);
            f.setFacing(1, 0, -2, Material.PISTON, BlockFace.NORTH);
            f.set(1, 0, -3, Material.CHEST); // second sink: empty
            f.setFacing(2, 0, 0, Material.PISTON, BlockFace.EAST);
            f.set(3, 0, 0, Material.CHEST); // first sink: full, 2 free per slot (54 total)
            f.leverBesideSource();
            Object[] fill = new Object[54];
            for (int i = 0; i < 27; i++) { fill[2 * i] = i; fill[2 * i + 1] = Fixture.stack(Material.STONE, 62); }
            f.fill(f.at(3, 0, 0), fill);
            f.fill(src, 0, Fixture.stack(Material.STONE, 64));
            f.pulseAt(2);
        }, (f, c) -> {
            Block first = f.at(3, 0, 0), second = f.at(1, 0, -3), src = f.at(-1, 0, 0);
            c.eq(1728, f.count(first, Material.STONE), "first sink " + f.describe(first));
            c.eq(10, f.count(second, Material.STONE), "remainder onward " + f.describe(second));
            c.eq(0, f.count(src, Material.STONE), "source drained " + f.describe(src));
        }));

        // ---- Container matrix (§3.3): every port type as source and as sink ----
        // Generic port: all slots both ways. (CHEST covered by straightTube et al.)

        for (Material mat : new Material[]{Material.TRAPPED_CHEST, Material.BARREL, Material.HOPPER,
                Material.SHULKER_BOX, Material.DISPENSER, Material.COPPER_CHEST}) {
            out.add(scenario("genericSource_" + mat.name().toLowerCase(), f -> {
                Block[] p = straightWith(f, mat, Material.CHEST, Material.GLASS);
                f.fill(p[0], 0, Fixture.stack(Material.STONE, 17));
                f.pulseAt(2);
            }, (f, c) -> {
                Block dst = f.at(3, 0, 0);
                c.eq(17, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
            }));

            out.add(scenario("genericSink_" + mat.name().toLowerCase(), f -> {
                Block[] p = straightWith(f, Material.CHEST, mat, Material.GLASS);
                f.fill(p[0], 0, Fixture.stack(Material.STONE, 17));
                f.pulseAt(2);
            }, (f, c) -> {
                Block dst = f.at(3, 0, 0);
                c.eq(17, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
            }));
        }

        // Furnace family: source = result slot (2) only; sink = recipe ingredients
        // to input (0), fuels to fuel (1), result never written, wrong items rejected.
        // (FURNACE as source covered by furnaceResultIsSource above.)

        for (Material mat : new Material[]{Material.BLAST_FURNACE, Material.SMOKER}) {
            out.add(scenario("furnaceSourceResultOnly_" + mat.name().toLowerCase(), f -> {
                Block[] p = straightWith(f, mat, Material.CHEST, Material.GLASS);
                // Slot 1 holds a non-burnable stone marker: real fuel would be consumed
                // by vanilla smelting during the settle ticks, muddying the assertion.
                f.fill(p[0], 0, Fixture.stack(Material.COBBLESTONE, 30),
                        1, Fixture.stack(Material.STONE, 4), 2, Fixture.stack(Material.IRON_INGOT, 5));
                f.pulseAt(2);
            }, (f, c) -> {
                Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
                c.eq(5, f.count(dst, Material.IRON_INGOT), "dst iron " + f.describe(dst));
                c.eq(30, f.slotCount(src, 0, Material.COBBLESTONE), "input untouched " + f.describe(src));
                c.eq(4, f.slotCount(src, 1, Material.STONE), "fuel slot marker untouched " + f.describe(src));
                c.eq(0, f.slotCount(src, 2, Material.IRON_INGOT), "result drained " + f.describe(src));
            }));
        }

        for (Material mat : new Material[]{Material.FURNACE, Material.BLAST_FURNACE, Material.SMOKER}) {
            Material ingredient = mat == Material.BLAST_FURNACE ? Material.RAW_IRON
                    : mat == Material.SMOKER ? Material.BEEF : Material.COBBLESTONE;
            Material wrongCat = mat == Material.BLAST_FURNACE ? Material.BEEF
                    : mat == Material.SMOKER ? Material.RAW_IRON : Material.DIRT;

            out.add(scenario("furnaceSinkInputOnly_" + mat.name().toLowerCase(), f -> {
                Block[] p = straightWith(f, Material.CHEST, mat, Material.GLASS);
                f.fill(p[0], 0, Fixture.stack(ingredient, 10));
                // fuel (1) holds a stone marker (non-burnable, see source scenario);
                // if the sink wrongly merged into slot 1 the marker would grow to 14.
                f.fill(p[1], 1, Fixture.stack(Material.STONE, 4), 2, Fixture.stack(Material.IRON_INGOT, 3));
                f.pulseAt(2);
            }, (f, c) -> {
                Block dst = f.at(3, 0, 0);
                c.eq(10, f.slotCount(dst, 0, ingredient), "input slot " + ingredient + " " + f.describe(dst));
                c.eq(4, f.slotCount(dst, 1, Material.STONE), "fuel slot marker untouched (no merge) " + f.describe(dst));
                c.eq(3, f.slotCount(dst, 2, Material.IRON_INGOT), "result untouched " + f.describe(dst));
                c.eq(0, f.slotCount(dst, 2, ingredient), "no ingredient in result slot " + f.describe(dst));
            }));

            out.add(scenario("furnaceSinkFuelToFuelSlot_" + mat.name().toLowerCase(), f -> {
                Block[] p = straightWith(f, Material.CHEST, mat, Material.GLASS);
                f.fill(p[0], 0, Fixture.stack(Material.COAL, 5));
                f.pulseAt(2);
            }, (f, c) -> {
                Block dst = f.at(3, 0, 0);
                c.eq(5, f.slotCount(dst, 1, Material.COAL), "coal in fuel slot " + f.describe(dst));
                c.eq(0, f.slotCount(dst, 0, Material.COAL), "coal never in input slot " + f.describe(dst));
                c.that(f.isEmpty(f.at(-1, 0, 0)), "src drained " + f.describe(f.at(-1, 0, 0)));
            }));

            out.add(scenario("furnaceSinkRejectsWrongCategory_" + mat.name().toLowerCase(), f -> {
                Block[] p = straightWith(f, Material.CHEST, mat, Material.GLASS);
                f.fill(p[0], 0, Fixture.stack(wrongCat, 5));
                f.pulseAt(2);
            }, (f, c) -> {
                Block dst = f.at(3, 0, 0), src = f.at(-1, 0, 0);
                c.that(f.isEmpty(dst), "dst empty, " + wrongCat + " accepted nowhere " + f.describe(dst));
                c.eq(5, f.count(src, wrongCat), "wrong item returned to src " + f.describe(src));
            }));
        }

        out.add(scenario("furnaceSinkMergeThenLeftoverReturns", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.FURNACE, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 64));
            f.fill(p[1], 0, Fixture.stack(Material.STONE, 60), 1, Fixture.stack(Material.STONE, 4));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(64, f.slotCount(dst, 0, Material.STONE), "input merged to full " + f.describe(dst));
            c.eq(4, f.slotCount(dst, 1, Material.STONE), "fuel slot marker untouched " + f.describe(dst));
            c.eq(60, f.count(src, Material.STONE), "leftover 60 back in src " + f.describe(src));
        }));

        // Crafter: source = any slot; sink = enabled (unlocked) slots only.

        out.add(scenario("crafterSourceAnySlot", f -> {
            Block[] p = straightWith(f, Material.CRAFTER, Material.CHEST, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 5), 4, Fixture.stack(Material.DIRT, 7));
            f.pulseAt(2); // on-edge takes slot 0, off-edge takes slot 4
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(5, f.count(dst, Material.STONE), "dst stone " + f.describe(dst));
            c.eq(7, f.count(dst, Material.DIRT), "dst dirt " + f.describe(dst));
            c.that(f.isEmpty(src), "crafter drained " + f.describe(src));
        }));

        out.add(scenario("crafterSinkRespectsDisabledSlots", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.CRAFTER, Material.GLASS);
            var cs = (Crafter) p[1].getState();
            cs.setSlotDisabled(0, true);
            cs.setSlotDisabled(1, true);
            cs.update(true, false);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 10));
            f.fill(p[1], 8, Fixture.stack(Material.DIRT, 3));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            c.eq(0, f.slotCount(dst, 0, Material.STONE), "disabled slot 0 stays empty " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 1, Material.STONE), "disabled slot 1 stays empty " + f.describe(dst));
            c.eq(10, f.slotCount(dst, 2, Material.STONE), "first enabled slot receives " + f.describe(dst));
            c.eq(3, f.slotCount(dst, 8, Material.DIRT), "slot 8 untouched " + f.describe(dst));
        }));

        // Jukebox: source = playing record only; sink = one record into empty jukebox only.

        out.add(scenario("jukeboxSourcePlayingRecord", f -> {
            Block[] p = straightWith(f, Material.JUKEBOX, Material.CHEST, Material.GLASS);
            setJukeboxRecord(p[0], Material.MUSIC_DISC_CAT);
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            c.eq(1, f.count(dst, Material.MUSIC_DISC_CAT), "dst disc " + f.describe(dst));
            c.that(jukeboxRecordType(f, -1) == Material.AIR,
                    "jukebox ejected its record, still has " + jukeboxRecordType(f, -1));
        }));

        out.add(scenario("jukeboxSinkEmptyAcceptsRecord", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.JUKEBOX, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.MUSIC_DISC_CAT, 1));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0);
            c.that(jukeboxRecordType(f, 3) == Material.MUSIC_DISC_CAT,
                    "jukebox holds disc, has " + jukeboxRecordType(f, 3));
            c.that(f.isEmpty(src), "src drained " + f.describe(src));
        }));

        out.add(scenario("jukeboxSinkOccupiedRejectsRecord", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.JUKEBOX, Material.GLASS);
            setJukeboxRecord(p[1], Material.MUSIC_DISC_13);
            f.fill(p[0], 0, Fixture.stack(Material.MUSIC_DISC_CAT, 1));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0);
            c.that(jukeboxRecordType(f, 3) == Material.MUSIC_DISC_13,
                    "jukebox keeps original disc, has " + jukeboxRecordType(f, 3));
            c.eq(1, f.count(src, Material.MUSIC_DISC_CAT), "rejected disc back in src " + f.describe(src));
        }));

        out.add(scenario("jukeboxSinkNonRecordRejects", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.JUKEBOX, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 5));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0);
            c.that(jukeboxRecordType(f, 3) == Material.AIR,
                    "jukebox stays empty, has " + jukeboxRecordType(f, 3));
            c.eq(5, f.count(src, Material.STONE), "stone returned to src " + f.describe(src));
        }));

        out.add(scenario("jukeboxSinkAcceptsPlayableComponentOnStone", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.JUKEBOX, Material.GLASS);
            f.fill(p[0], 0, withPlayableComponent(Fixture.stack(Material.STONE, 1)));
            f.pulseAt(2);
        }, (f, c) -> {
            c.that(jukeboxRecordType(f, 3) == Material.STONE,
                    "jukebox holds component-stone, has " + jukeboxRecordType(f, 3));
            c.that(f.isEmpty(f.at(-1, 0, 0)), "src drained " + f.describe(f.at(-1, 0, 0)));
        }));

        out.add(scenario("jukeboxSinkRejectsDiscWithoutPlayableComponent", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.JUKEBOX, Material.GLASS);
            f.fill(p[0], 0, withoutPlayableComponent(Fixture.stack(Material.MUSIC_DISC_CAT, 1)));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0);
            c.that(jukeboxRecordType(f, 3) == Material.AIR,
                    "jukebox stays empty, has " + jukeboxRecordType(f, 3));
            c.eq(1, f.count(src, Material.MUSIC_DISC_CAT), "stripped disc back in src " + f.describe(src));
        }));

        // Dropper: never a source; mid-network sink ejects merged stacks as entities (§3.4).

        out.add(scenario("dropperNeverSource", f -> {
            Block[] p = straightWith(f, Material.DROPPER, Material.CHEST, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.STONE, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(10, f.count(src, Material.STONE), "dropper keeps its stone " + f.describe(src));
            c.eq(0, f.count(dst, Material.STONE), "dst empty " + f.describe(dst));
        }));

        out.add(scenario("dropperMidNetworkEjects", f -> {
            Block src = f.set(-1, 0, 0, Material.CHEST);
            f.setFacing(0, 0, 0, Material.STICKY_PISTON, BlockFace.WEST);
            f.set(1, 0, 0, Material.GLASS);
            f.setFacing(2, 0, 0, Material.DROPPER, BlockFace.EAST);
            f.leverBesideSource();
            f.fill(src, 0, Fixture.stack(Material.STONE, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dropper = f.at(2, 0, 0);
            c.that(f.isEmpty(dropper), "dropper inventory ejected empty " + f.describe(dropper));
            c.eq(0, f.count(f.at(-1, 0, 0), Material.STONE), "src drained " + f.describe(f.at(-1, 0, 0)));
            int ejected = 0;
            for (var e : f.world.getNearbyEntities(dropper.getLocation().add(0.5, 0.5, 0.5), 3, 2, 3)) {
                if (e instanceof Item item && item.getItemStack().getType() == Material.STONE) {
                    ejected += item.getItemStack().getAmount();
                }
            }
            c.eq(10, ejected, "stone ejected as item entities near dropper");
        }));

        // ---- Brewing stand (§3.3 slot rules, mirrors vanilla canPlaceItem) ----
        // Slots: bottles 0-2, ingredient 3, fuel 4.

        out.add(scenario("brewingSinkBlazePowderToFuelSlot", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.BREWING_STAND, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.BLAZE_POWDER, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            // Vanilla converts 1 powder into a fuel charge (20 brews) on tick.
            c.eq(9, f.slotCount(dst, 4, Material.BLAZE_POWDER), "fuel slot (10 - 1 charged) " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 0, Material.BLAZE_POWDER), "bottle slot empty " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 3, Material.BLAZE_POWDER), "ingredient slot empty " + f.describe(dst));
            c.that(f.isEmpty(f.at(-1, 0, 0)), "src drained " + f.describe(f.at(-1, 0, 0)));
        }));

        out.add(scenario("brewingSinkBlazePowderOverflowToIngredient", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.BREWING_STAND, Material.GLASS);
            f.fill(p[1], 4, Fixture.stack(Material.BLAZE_POWDER, 60));
            f.fill(p[0], 0, Fixture.stack(Material.BLAZE_POWDER, 10));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            c.eq(64, f.slotCount(dst, 4, Material.BLAZE_POWDER), "fuel topped to full " + f.describe(dst));
            // 70 placed - 1 powder vanilla charged into its fuel pool = 69.
            c.eq(5, f.slotCount(dst, 3, Material.BLAZE_POWDER), "overflow as Strength reagent " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 0, Material.BLAZE_POWDER), "never in bottle slots " + f.describe(dst));
        }));

        out.add(scenario("brewingSinkBottlesMergeInSlot0", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.BREWING_STAND, Material.GLASS);
            f.fill(p[1], 0, Fixture.stack(Material.GLASS_BOTTLE, 2));
            f.fill(p[0], 0, Fixture.stack(Material.GLASS_BOTTLE, 5));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            c.eq(7, f.slotCount(dst, 0, Material.GLASS_BOTTLE), "bottles merged slot0 " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 3, Material.GLASS_BOTTLE), "ingredient slot empty " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 4, Material.GLASS_BOTTLE), "fuel slot empty " + f.describe(dst));
        }));

        out.add(scenario("brewingSinkIngredientToSlot3", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.BREWING_STAND, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.NETHER_WART, 7));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            c.eq(7, f.slotCount(dst, 3, Material.NETHER_WART), "ingredient slot " + f.describe(dst));
            c.eq(7, f.count(dst, Material.NETHER_WART), "wart only in slot3 " + f.describe(dst));
        }));

        out.add(scenario("brewingSinkAcceptsPotionContentsOnStone", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.BREWING_STAND, Material.GLASS);
            f.fill(p[0], 0, withPotionContents(Fixture.stack(Material.STONE, 1)));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0);
            c.eq(1, f.slotCount(dst, 0, Material.STONE), "stone w/ potion contents in bottle slot0 " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 3, Material.STONE), "not in ingredient slot " + f.describe(dst));
        }));

        out.add(scenario("brewingSinkRejectsNonBrewingItem", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.BREWING_STAND, Material.GLASS);
            f.fill(p[0], 0, Fixture.stack(Material.DIRT, 5));
            f.pulseAt(2);
        }, (f, c) -> {
            Block dst = f.at(3, 0, 0), src = f.at(-1, 0, 0);
            c.that(f.isEmpty(dst), "dst empty, dirt accepted nowhere " + f.describe(dst));
            c.eq(5, f.count(src, Material.DIRT), "dirt returned to src " + f.describe(src));
        }));

        out.add(scenario("brewingSinkPicksUpRecipeRegisteredAfterCacheWarm", f -> {
            Block[] p = straightWith(f, Material.CHEST, Material.BREWING_STAND, Material.GLASS);
            Block stand = p[1];
            // Warm the reagent cache with a vanilla ingredient (pulse at tick 2).
            f.fill(p[0], 0, Fixture.stack(Material.NETHER_WART, 3));
            f.pulseAt(2);
            // Mid-run: register a custom mix, then fire the reload event plugins use to
            // re-register recipes - EdenPipes must drop and rebuild its cache.
            f.timeline.put(5, () -> {
                Bukkit.addRecipe(new BrewingRecipe(NamespacedKey.fromString("edenpipes_e2e:dirt_brew"),
                        new ItemStack(Material.POTION),
                        new RecipeChoice.MaterialChoice(Material.POTION),
                        new RecipeChoice.MaterialChoice(Material.DIRT)));
                Bukkit.getPluginManager().callEvent(
                        new ServerResourcesReloadedEvent(ServerResourcesReloadedEvent.Cause.PLUGIN));
                f.fill(stand, 3, null);
                f.fill(p[0], 0, Fixture.stack(Material.DIRT, 5));
            });
            f.pulseAt(7);
        }, (f, c) -> {
            Bukkit.removeRecipe(NamespacedKey.fromString("edenpipes_e2e:dirt_brew"));
            Block dst = f.at(3, 0, 0);
            c.eq(5, f.slotCount(dst, 3, Material.DIRT), "late-registered dirt in ingredient slot " + f.describe(dst));
            c.eq(0, f.slotCount(dst, 3, Material.NETHER_WART), "wart cleared before second pulse " + f.describe(dst));
        }));

        out.add(scenario("brewingSourceTakesBottlesOnly", f -> {
            Block[] p = straightWith(f, Material.BREWING_STAND, Material.CHEST, Material.GLASS);
            // Glass bottles, not potions: POTION max-stacks at 1 and would clamp.
            f.fill(p[0], 0, Fixture.stack(Material.GLASS_BOTTLE, 3),
                    3, Fixture.stack(Material.NETHER_WART, 7), 4, Fixture.stack(Material.BLAZE_POWDER, 4));
            f.pulseAt(2);
        }, (f, c) -> {
            Block src = f.at(-1, 0, 0), dst = f.at(3, 0, 0);
            c.eq(3, f.count(dst, Material.GLASS_BOTTLE), "dst bottles " + f.describe(dst));
            c.eq(0, f.slotCount(src, 0, Material.GLASS_BOTTLE), "bottle slot drained " + f.describe(src));
            c.eq(7, f.slotCount(src, 3, Material.NETHER_WART), "ingredient untouched " + f.describe(src));
            // 4 placed - 1 charged by vanilla into its fuel pool.
            c.eq(3, f.slotCount(src, 4, Material.BLAZE_POWDER), "fuel untouched by pipes " + f.describe(src));
        }));

        return out;
    }
}
