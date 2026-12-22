package at.haha007.edenpipes.transfer;

import at.haha007.edenpipes.filter.PipeFilter;
import io.papermc.paper.datacomponent.DataComponentType;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.keys.DataComponentTypeKeys;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.entity.DropperBlockEntity;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.*;
import org.bukkit.block.data.Directional;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.inventory.BlastingRecipe;
import org.bukkit.inventory.BrewingRecipe;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.SmokingRecipe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/** Built-in ports (§3.3 table). One kind per class; selection order lives in PortRegistry. */
final class PortImpls {

    private PortImpls() {}

    static boolean isAir(ItemStack s) {
        return s == null || s.getType().isAir() || s.getAmount() <= 0;
    }

    // --- Native (NMS) access helpers: avoid Bukkit getState() snapshot copies ---

    private static Level level(Block block) {
        return ((CraftWorld) block.getWorld()).getHandle();
    }

    private static BlockPos pos(Block block) {
        return new BlockPos(block.getX(), block.getY(), block.getZ());
    }

    private static BlockEntity blockEntity(Block block) {
        //noinspection resource
        return level(block).getBlockEntity(pos(block));
    }

    private static Container container(Block block) {
        Level level = level(block);
        BlockPos pos = pos(block);
        net.minecraft.world.level.block.state.BlockState state = level.getBlockState(pos);
        // Double chests (and similar) expose a combined container via the block.
        net.minecraft.world.level.block.Block b = state.getBlock();
        if (b instanceof net.minecraft.world.level.block.ChestBlock chest) {
            Container combined = net.minecraft.world.level.block.ChestBlock.getContainer(
                    chest, state, level, pos, false);
            if (combined != null) return combined;
        }
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof Container c ? c : null;
    }

    private static boolean isNmsAir(net.minecraft.world.item.ItemStack s) {
        return s == null || s.isEmpty();
    }

    private static ItemStack asBukkitCopy(net.minecraft.world.item.ItemStack nms) {
        return CraftItemStack.asBukkitCopy(nms);
    }

    private static net.minecraft.world.item.ItemStack asNmsCopy(ItemStack bukkit) {
        return CraftItemStack.asNMSCopy(bukkit);
    }


    // Fuel-ness by data component, exactly as vanilla checks it
    // (AbstractFurnaceBlockEntity COOKING_FUEL, BrewingStandBlockEntity
    // BREWING_FUEL) - covers datapack/custom items and component overrides
    // that a hardcoded Material list would miss. Types resolved lazily from
    // the data-component registry (not exposed as constants in this API).
    private static DataComponentType cookingFuelType;
    private static DataComponentType brewingFuelType;

    static boolean isCookingFuel(ItemStack stack) {
        if (cookingFuelType == null) cookingFuelType = resolveComponent(DataComponentTypeKeys.COOKING_FUEL);
        return cookingFuelType != null && stack.hasData(cookingFuelType);
    }

    static boolean isBrewingFuel(ItemStack stack) {
        if (brewingFuelType == null) brewingFuelType = resolveComponent(DataComponentTypeKeys.BREWING_FUEL);
        return brewingFuelType != null && stack.hasData(brewingFuelType);
    }

    private static DataComponentType resolveComponent(TypedKey<DataComponentType> key) {
        return RegistryAccess.registryAccess()
                .getRegistry(RegistryKey.DATA_COMPONENT_TYPE).get(key);
    }

    /** Take whole matching slot stacks (live objects moved, not cloned), decrementing/clearing slots. */
    static List<ItemStack> takeSlots(Container inv, int[] slots, PipeFilter filter, boolean oneStack) {
        List<ItemStack> taken = new ArrayList<>();
        for (int slot : slots) {
            if (slot < 0 || slot >= inv.getContainerSize()) continue;
            net.minecraft.world.item.ItemStack cur = inv.getItem(slot);
            if (isNmsAir(cur)) continue;
            ItemStack bukkit = asBukkitCopy(cur);
            if (filter != null && !filter.passesStack(bukkit)) continue;
            inv.setItem(slot, net.minecraft.world.item.ItemStack.EMPTY);
            taken.add(bukkit);
            if (oneStack) break;
        }
        if (!taken.isEmpty()) inv.setChanged();
        return taken;
    }

    /**
     * Manual merge loop (§3.3): merge into similar stacks below max size, then empty slots.
     * Re-reads each slot immediately before mutating. The caller's stack is the travelling
     * item: it is mutated in place and returned as the same object when only part of it
     * fits. PulseEngine tracks remainders by identity, so cloning here loses them.
     */
    static List<ItemStack> mergeInto(Container inv, List<ItemStack> stacks, IntPredicate slotAllowed) {
        List<ItemStack> leftovers = new ArrayList<>();
        int size = inv.getContainerSize();
        boolean changed = false;
        for (ItemStack stack : stacks) {
            if (isAir(stack)) continue;
            net.minecraft.world.item.ItemStack moving = asNmsCopy(stack);
            // merge pass
            for (int slot = 0; slot < size && !moving.isEmpty(); slot++) {
                if (!slotAllowed.test(slot)) continue;
                net.minecraft.world.item.ItemStack cur = inv.getItem(slot);
                if (isNmsAir(cur)) continue;
                if (!net.minecraft.world.item.ItemStack.isSameItemSameComponents(cur, moving)) continue;
                int room = cur.getMaxStackSize() - cur.getCount();
                if (room <= 0) continue;
                int move = Math.min(room, moving.getCount());
                cur.grow(move);
                moving.shrink(move);
                inv.setItem(slot, cur);
                changed = true;
            }
            // empty-slot pass: one slot, whole remainder (as before the NMS rewrite).
            if (!moving.isEmpty()) {
                for (int slot = 0; slot < size; slot++) {
                    if (!slotAllowed.test(slot)) continue;
                    if (!isNmsAir(inv.getItem(slot))) continue;
                    inv.setItem(slot, moving.copy());
                    moving.setCount(0);
                    changed = true;
                    break;
                }
            }
            // Preserve the SPI contract: same object, reduced amount.
            stack.setAmount(moving.getCount());
            if (!moving.isEmpty()) leftovers.add(stack);
        }
        if (changed) inv.setChanged();
        return leftovers;
    }

    static int[] allSlots(Container inv) {
        int[] slots = new int[inv.getContainerSize()];
        for (int i = 0; i < slots.length; i++) slots[i] = i;
        return slots;
    }

    /** Materials a RecipeChoice can match; predicate/item-type choices probed once at recipe load. */
    static void addChoiceMaterials(Set<Material> out, RecipeChoice choice) {
        if (choice instanceof RecipeChoice.MaterialChoice mc) {
            out.addAll(mc.getChoices());
        } else if (choice instanceof RecipeChoice.ExactChoice ec) {
            for (ItemStack s : ec.getChoices()) out.add(s.getType());
        } else {
            // ItemTypeChoice/PredicateChoice: probe once at recipe load.
            for (Material m : Material.values()) {
                if (m.isAir() || m.isLegacy()) continue;
                if (choice.test(new ItemStack(m))) out.add(m);
            }
        }
    }

    /** Drops recipe-derived ingredient caches; rebuilt lazily on next put. */
    static void invalidateRecipeCaches() {
        FurnacePort.furnaceInputs = null;
        FurnacePort.blastInputs = null;
        FurnacePort.smokerInputs = null;
        BrewingStandPort.reagents = null;
    }

    static class Generic implements InventoryPort {
        @Override public boolean matches(Block block) {
            BlockEntity be = blockEntity(block);
            return be instanceof Container
                    && !(be instanceof AbstractFurnaceBlockEntity)
                    && !(be instanceof CrafterBlockEntity)
                    && !(be instanceof DropperBlockEntity)
                    && !(be instanceof BrewingStandBlockEntity);
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            Container c = container(facing);
            if (c == null) return List.of();
            return takeSlots(c, allSlots(c), filter, oneStack);
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            Container c = container(facing);
            if (c == null) return new ArrayList<>(stacks);
            return mergeInto(c, stacks, _ -> true);
        }
    }

    static class FurnacePort implements InventoryPort {
        // Recipe-derived ingredient sets per subtype, built lazily on the main
        // thread and dropped on resource reload (see PortRegistry).
        // Fuel-ness is component-based (see isCookingFuel).
        private static Set<Material> furnaceInputs;
        private static Set<Material> blastInputs;
        private static Set<Material> smokerInputs;

        private static Set<Material> inputsFor(AbstractFurnaceBlockEntity f) {
            // Class names are stable across mappings: BlastFurnaceBlockEntity / SmokerBlockEntity / FurnaceBlockEntity
            String name = f.getClass().getSimpleName();
            if (name.contains("BlastFurnace")) {
                if (blastInputs == null) blastInputs = collectInputs(BlastingRecipe.class);
                return blastInputs;
            }
            if (name.contains("Smoker")) {
                if (smokerInputs == null) smokerInputs = collectInputs(SmokingRecipe.class);
                return smokerInputs;
            }
            if (furnaceInputs == null) furnaceInputs = collectInputs(FurnaceRecipe.class);
            return furnaceInputs;
        }

        private static Set<Material> collectInputs(Class<? extends CookingRecipe<?>> recipeClass) {
            Set<Material> out = EnumSet.noneOf(Material.class);
            Iterator<Recipe> it = Bukkit.recipeIterator();
            while (it.hasNext()) {
                Recipe recipe = it.next();
                if (!recipeClass.isInstance(recipe)) continue;
                addChoiceMaterials(out, ((CookingRecipe<?>) recipe).getInputChoice());
            }
            return out;
        }

        @Override public boolean matches(Block block) {
            return blockEntity(block) instanceof AbstractFurnaceBlockEntity;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof AbstractFurnaceBlockEntity f)) return List.of();
            // Result slot only (§1.3.4); index 2.
            return takeSlots(f, new int[]{2}, filter, oneStack);
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof AbstractFurnaceBlockEntity f)) return new ArrayList<>(stacks);
            // Correct items only, in their own slots: recipe ingredients to input
            // (0), fuels to fuel (1); result (2) is never written. Ingredient
            // wins over fuel for dual-use items (logs -> charcoal recipe).
            var inputs = FurnacePort.inputsFor(f);
            List<ItemStack> leftovers = new ArrayList<>();
            for (ItemStack stack : stacks) {
                Material type = stack.getType();
                if (inputs.contains(type)) {
                    leftovers.addAll(mergeInto(f, List.of(stack), slot -> slot == 0));
                } else if (isCookingFuel(stack)) {
                    leftovers.addAll(mergeInto(f, List.of(stack), slot -> slot == 1));
                } else {
                    leftovers.add(stack);
                }
            }
            return leftovers;
        }
    }

    static class CrafterPort implements InventoryPort {
        @Override public boolean matches(Block block) {
            return blockEntity(block) instanceof CrafterBlockEntity;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof CrafterBlockEntity c)) return List.of();
            return takeSlots(c, allSlots(c), filter, oneStack);
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof CrafterBlockEntity c)) return new ArrayList<>(stacks);
            return mergeInto(c, stacks, slot -> !c.isSlotDisabled(slot));
        }
    }

    static class BrewingStandPort implements InventoryPort {
        // Slot indices (NMS/Bukkit): bottles 0-2, ingredient 3, fuel 4.
        // Sink mirrors vanilla BrewingStandBlockEntity.canPlaceItem; source drains
        // bottle slots only (the furnace result-slot analog - ingredient/fuel are
        // inputs and are never drained mid-brew).
        // Bottle-slot inputs per vanilla PotionIngredient.isPotionInput:
        // potion-contents component, or a plain glass bottle.
        private static boolean isBottleInput(ItemStack stack) {
            return stack.getType() == Material.GLASS_BOTTLE
                    || stack.hasData(DataComponentTypes.POTION_CONTENTS);
        }
        // Ingredient materials of registered brewing recipes, at Material
        // granularity (mirrors vanilla BREWING_REAGENTS, incl. BLAZE_POWDER as
        // the Strength ingredient). Built lazily on the main thread and
        // dropped on resource reload (see PortRegistry).
        private static Set<Material> reagents;

        private static Set<Material> reagents() {
            if (reagents == null) {
                Set<Material> out = EnumSet.noneOf(Material.class);
                Iterator<Recipe> it = Bukkit.recipeIterator();
                while (it.hasNext()) {
                    if (it.next() instanceof BrewingRecipe br) {
                        addChoiceMaterials(out, br.getIngredient());
                    }
                }
                reagents = out;
            }
            return reagents;
        }

        @Override public boolean matches(Block block) {
            return blockEntity(block) instanceof BrewingStandBlockEntity;
        }

        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof BrewingStandBlockEntity b)) return List.of();
            return takeSlots(b, new int[]{0, 1, 2}, filter, oneStack);
        }

        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof BrewingStandBlockEntity b)) return new ArrayList<>(stacks);
            var reagentSet = reagents();
            List<ItemStack> leftovers = new ArrayList<>();
            for (ItemStack stack : stacks) {
                List<ItemStack> rest;
                Material type = stack.getType();
                if (isBrewingFuel(stack)) {
                    // Fuel first; overflow may serve as a reagent (slot 3).
                    rest = mergeInto(b, List.of(stack), slot -> slot == 4);
                    if (!rest.isEmpty() && reagentSet.contains(type)) {
                        rest = mergeInto(b, rest, slot -> slot == 3);
                    }
                } else if (isBottleInput(stack)) {
                    rest = mergeInto(b, List.of(stack), slot -> slot <= 2);
                } else if (reagentSet.contains(type)) {
                    rest = mergeInto(b, List.of(stack), slot -> slot == 3);
                } else {
                    rest = List.of(stack);
                }
                leftovers.addAll(rest);
            }
            return leftovers;
        }
    }

    static class JukeboxPort implements InventoryPort {
        @Override public boolean matches(Block block) {
            return blockEntity(block) instanceof net.minecraft.world.level.block.entity.JukeboxBlockEntity;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof net.minecraft.world.level.block.entity.JukeboxBlockEntity)) return List.of();
            // Use Bukkit state for record/playback semantics (jukebox is rare, not a hot path).
            if (!(facing.getState() instanceof Jukebox j)) return List.of();
            if (!j.isPlaying()) return List.of();
            ItemStack record = j.getRecord();
            if (isAir(record)) return List.of();
            if (filter != null && !filter.passesStack(record)) return List.of();
            // State-level setters: the inventory view is a snapshot whose writes never reach the tile.
            j.setRecord(null);
            j.stopPlaying();
            j.update(true);
            return List.of(record);
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            List<ItemStack> leftovers = new ArrayList<>();
            if (!(facing.getState() instanceof Jukebox j)) return new ArrayList<>(stacks);
            boolean placed = false;
            for (ItemStack stack : stacks) {
                if (isAir(stack)) continue;
                // One record, only into an empty jukebox (§3.3). Playable-ness is
                // the JUKEBOX_PLAYABLE component, as in vanilla canPlaceItem.
                if (!placed && !j.hasRecord() && stack.hasData(DataComponentTypes.JUKEBOX_PLAYABLE)) {
                    j.setRecord(stack);
                    j.update(true);
                    placed = true;
                } else {
                    leftovers.add(stack);
                }
            }
            return leftovers;
        }
    }

    static class DropperPort implements InventoryPort {
        private final java.util.function.Supplier<at.haha007.edenpipes.config.EdenConfig> config;

        DropperPort(java.util.function.Supplier<at.haha007.edenpipes.config.EdenConfig> config) {
            this.config = config;
        }

        @Override public boolean matches(Block block) {
            return blockEntity(block) instanceof DropperBlockEntity;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            return List.of(); // never a source (§3.3)
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            BlockEntity be = blockEntity(facing);
            if (!(be instanceof DropperBlockEntity d)) return new ArrayList<>(stacks);
            List<ItemStack> leftovers = mergeInto(d, stacks, _ -> true);

            if (!config.get().dropperDropsItems()) {
                return leftovers;
            }

            // Eject merged stacks: one item entity per stack (§1.7.1, §3.4).
            var facingDir = facing.getBlockData() instanceof Directional dir ? dir.getFacing() : BlockFace.NORTH;
            Location dropAt = facing.getLocation().add(0.5, 0.5, 0.5)
                    .add(facingDir.getModX() * 0.6, facingDir.getModY() * 0.6, facingDir.getModZ() * 0.6);
            for (int slot = 0; slot < d.getContainerSize(); slot++) {
                net.minecraft.world.item.ItemStack cur = d.getItem(slot);
                if (isNmsAir(cur)) continue;
                ItemStack bukkit = asBukkitCopy(cur);
                d.setItem(slot, net.minecraft.world.item.ItemStack.EMPTY);
                facing.getWorld().dropItemNaturally(dropAt, bukkit);
            }
            d.setChanged();
            return leftovers;
        }
    }

    // --- Dry-run capacity (render path simulation; never mutates live inventories) ---

    /** Virtual inventory snapshot: cloned slot contents used to predict put() acceptance. */
    static final class VirtualInventory {
        final List<ItemStack> slots = new ArrayList<>();
        boolean jukeboxOccupied;
    }

    static VirtualInventory snapshotVirtual(Block dest) {
        BlockEntity be = blockEntity(dest);
        VirtualInventory vinv = new VirtualInventory();
        if (be instanceof net.minecraft.world.level.block.entity.JukeboxBlockEntity) {
            // rare path; Bukkit state is simplest for record occupancy
            var state = dest.getState();
            vinv.jukeboxOccupied = state instanceof Jukebox j && j.hasRecord();
            return vinv;
        }
        if (!(be instanceof Container c)) return null;
        for (int i = 0; i < c.getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack cur = c.getItem(i);
            vinv.slots.add(isNmsAir(cur) ? null : asBukkitCopy(cur));
        }
        return vinv;
    }

    /** Virtual mergeInto: mutates only the snapshot; returns the accepted amount of probe. */
    static int mergeVirtual(VirtualInventory vinv, ItemStack probe, IntPredicate slotAllowed) {
        int remaining = probe.getAmount();
        int size = vinv.slots.size();
        for (int slot = 0; slot < size && remaining > 0; slot++) {
            if (!slotAllowed.test(slot)) continue;
            var cur = vinv.slots.get(slot);
            if (cur == null || !cur.isSimilar(probe)) continue;
            int room = cur.getMaxStackSize() - cur.getAmount();
            if (room <= 0) continue;
            int move = Math.min(room, remaining);
            cur.setAmount(cur.getAmount() + move);
            remaining -= move;
        }
        if (remaining > 0) {
            for (int slot = 0; slot < size; slot++) {
                if (!slotAllowed.test(slot)) continue;
                if (vinv.slots.get(slot) == null) {
                    ItemStack placed = probe.clone();
                    placed.setAmount(remaining);
                    vinv.slots.set(slot, placed);
                    remaining = 0;
                    break;
                }
            }
        }
        return probe.getAmount() - remaining;
    }

    /**
     * Predicted acceptance of probe (its amount is the wanted amount) by port at
     * dest, applying the prediction to the virtual snapshot so sequential offers
     * to the same destination accumulate.
     *
     * @return accepted amount, or -1 when port is not a built-in (capacity unknown)
     */
    static int dryAccept(InventoryPort port, Block dest, ItemStack probe, VirtualInventory vinv, boolean dropperDropsItems) {
        if (vinv == null) return -1;
        if (port instanceof JukeboxPort) {
            if (vinv.jukeboxOccupied || !probe.hasData(DataComponentTypes.JUKEBOX_PLAYABLE)) return 0;
            vinv.jukeboxOccupied = true;
            return probe.getAmount();
        }
        if (port instanceof FurnacePort) {
            BlockEntity be = blockEntity(dest);
            if (!(be instanceof AbstractFurnaceBlockEntity f)) return 0;
            if (FurnacePort.inputsFor(f).contains(probe.getType())) return mergeVirtual(vinv, probe, slot -> slot == 0);
            if (isCookingFuel(probe)) return mergeVirtual(vinv, probe, slot -> slot == 1);
            return 0;
        }
        if (port instanceof CrafterPort) {
            BlockEntity be = blockEntity(dest);
            if (!(be instanceof CrafterBlockEntity c)) return 0;
            return mergeVirtual(vinv, probe, slot -> !c.isSlotDisabled(slot));
        }
        if (port instanceof BrewingStandPort) {
            int accepted = 0, remaining = probe.getAmount();
            if (isBrewingFuel(probe)) {
                int a = mergeVirtual(vinv, withAmount(probe, remaining), slot -> slot == 4);
                accepted += a;
                remaining -= a;
                if (remaining > 0 && BrewingStandPort.reagents().contains(probe.getType())) {
                    accepted += mergeVirtual(vinv, withAmount(probe, remaining), slot -> slot == 3);
                }
            } else if (BrewingStandPort.isBottleInput(probe)) {
                accepted = mergeVirtual(vinv, probe, slot -> slot <= 2);
            } else if (BrewingStandPort.reagents().contains(probe.getType())) {
                accepted = mergeVirtual(vinv, probe, slot -> slot == 3);
            }
            return accepted;
        }
        if (port instanceof DropperPort) {
            int accepted = mergeVirtual(vinv, probe, _ -> true);
            if (dropperDropsItems) Collections.fill(vinv.slots, null); // contents would eject
            return accepted;
        }
        if (port instanceof Generic) {
            return mergeVirtual(vinv, probe, _ -> true);
        }
        return -1;
    }

    private static ItemStack withAmount(ItemStack probe, int amount) {
        if (probe.getAmount() == amount) return probe;
        ItemStack copy = probe.clone();
        copy.setAmount(amount);
        return copy;
    }
}
