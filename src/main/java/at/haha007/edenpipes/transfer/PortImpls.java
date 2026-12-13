package at.haha007.edenpipes.transfer;

import at.haha007.edenpipes.filter.PipeFilter;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.BrewingStand;
import org.bukkit.block.Container;
import org.bukkit.block.Crafter;
import org.bukkit.block.Dropper;
import org.bukkit.block.Furnace;
import org.bukkit.block.Jukebox;
import org.bukkit.block.data.Directional;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;

/** Built-in ports (§3.3 table). One kind per class; selection order lives in PortRegistry. */
final class PortImpls {

    private PortImpls() {}

    static boolean isAir(ItemStack s) {
        return s == null || s.getType().isAir() || s.getAmount() <= 0;
    }

    /** Take whole matching slot stacks (live objects moved, not cloned), decrementing/clearing slots. */
    static List<ItemStack> takeSlots(Inventory inv, int[] slots, PipeFilter filter, boolean oneStack) {
        List<ItemStack> taken = new ArrayList<>();
        for (int slot : slots) {
            ItemStack cur = inv.getItem(slot);
            if (isAir(cur)) continue;
            if (filter != null && !filter.passesStack(cur)) continue;
            inv.setItem(slot, null);
            taken.add(cur);
            if (oneStack) break;
        }
        return taken;
    }

    /**
     * Manual merge loop (§3.3): merge into similar stacks below max size, then empty slots.
     * Re-reads each slot immediately before mutating. Returns leftovers (same objects).
     */
    static List<ItemStack> mergeInto(Inventory inv, List<ItemStack> stacks, IntPredicate slotAllowed) {
        List<ItemStack> leftovers = new ArrayList<>();
        int size = inv.getSize();
        for (ItemStack stack : stacks) {
            if (isAir(stack)) continue;
            for (int slot = 0; slot < size && !isAir(stack); slot++) {
                if (!slotAllowed.test(slot)) continue;
                ItemStack cur = inv.getItem(slot);
                if (isAir(cur) || !cur.isSimilar(stack)) continue;
                int room = cur.getMaxStackSize() - cur.getAmount();
                if (room <= 0) continue;
                int move = Math.min(room, stack.getAmount());
                cur.setAmount(cur.getAmount() + move);
                inv.setItem(slot, cur);
                stack.setAmount(stack.getAmount() - move);
            }
            if (!isAir(stack)) {
                boolean placed = false;
                for (int slot = 0; slot < size; slot++) {
                    if (!slotAllowed.test(slot)) continue;
                    if (isAir(inv.getItem(slot))) {
                        inv.setItem(slot, stack);
                        placed = true;
                        break;
                    }
                }
                if (!placed) leftovers.add(stack);
            }
        }
        return leftovers;
    }

    static int[] allSlots(Inventory inv) {
        int[] slots = new int[inv.getSize()];
        for (int i = 0; i < slots.length; i++) slots[i] = i;
        return slots;
    }

    static class Generic implements InventoryPort {
        @Override public boolean matches(Block block) {
            return block.getState() instanceof Container
                    && !(block.getState() instanceof Furnace)
                    && !(block.getState() instanceof Crafter)
                    && !(block.getState() instanceof Dropper)
                    && !(block.getState() instanceof BrewingStand);
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            if (!(facing.getState() instanceof Container c)) return List.of();
            return takeSlots(c.getInventory(), allSlots(c.getInventory()), filter, oneStack);
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            if (!(facing.getState() instanceof Container c)) return new ArrayList<>(stacks);
            return mergeInto(c.getInventory(), stacks, _ -> true);
        }
    }

    static class FurnacePort implements InventoryPort {
        @Override public boolean matches(Block block) {
            return block.getState() instanceof Furnace;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            if (!(facing.getState() instanceof Furnace f)) return List.of();
            // Result slot only (§1.3.4); index 2.
            return takeSlots(f.getInventory(), new int[]{2}, filter, oneStack);
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            if (!(facing.getState() instanceof Furnace f)) return new ArrayList<>(stacks);
            // Input slot only; fuel and result untouched.
            return mergeInto(f.getInventory(), stacks, slot -> slot == 0);
        }
    }

    static class CrafterPort implements InventoryPort {
        @Override public boolean matches(Block block) {
            return block.getState() instanceof Crafter;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            if (!(facing.getState() instanceof Crafter c)) return List.of();
            return takeSlots(c.getInventory(), allSlots(c.getInventory()), filter, oneStack);
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            if (!(facing.getState() instanceof Crafter c)) return new ArrayList<>(stacks);
            return mergeInto(c.getInventory(), stacks, slot -> !c.isSlotDisabled(slot));
        }
    }

    static class BrewingStandPort implements InventoryPort {
        // Slot indices (NMS/Bukkit): bottles 0-2, ingredient 3, fuel 4.
        // Sink mirrors vanilla BrewingStandBlockEntity.canPlaceItem; source drains
        // bottle slots only (the furnace result-slot analog - ingredient/fuel are
        // inputs and are never drained mid-brew).
        private static final Set<Material> BOTTLES = Set.of(
                Material.GLASS_BOTTLE, Material.POTION, Material.SPLASH_POTION,
                Material.LINGERING_POTION, Material.OMINOUS_BOTTLE);
        // Vanilla BREWING_REAGENTS property set, at Material granularity.
        private static final Set<Material> REAGENTS = Set.of(
                Material.NETHER_WART, Material.SUGAR, Material.SPIDER_EYE,
                Material.FERMENTED_SPIDER_EYE, Material.REDSTONE, Material.GLOWSTONE_DUST,
                Material.GUNPOWDER, Material.GHAST_TEAR, Material.MAGMA_CREAM,
                Material.RABBIT_FOOT, Material.GLISTERING_MELON_SLICE, Material.GOLDEN_CARROT,
                Material.PUFFERFISH, Material.PHANTOM_MEMBRANE, Material.TURTLE_SCUTE,
                Material.DRAGON_BREATH);

        @Override public boolean matches(Block block) {
            return block.getState() instanceof BrewingStand;
        }

        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            if (!(facing.getState() instanceof BrewingStand b)) return List.of();
            return takeSlots(b.getInventory(), new int[]{0, 1, 2}, filter, oneStack);
        }

        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            if (!(facing.getState() instanceof BrewingStand b)) return new ArrayList<>(stacks);
            var inv = b.getInventory();
            List<ItemStack> leftovers = new ArrayList<>();
            for (ItemStack stack : stacks) {
                List<ItemStack> rest;
                Material type = stack.getType();
                if (type == Material.BLAZE_POWDER) {
                    // Fuel first; overflow may serve as the Strength reagent (slot 3).
                    rest = mergeInto(inv, List.of(stack), slot -> slot == 4);
                    if (!rest.isEmpty()) rest = mergeInto(inv, rest, slot -> slot == 3);
                } else if (BOTTLES.contains(type)) {
                    rest = mergeInto(inv, List.of(stack), slot -> slot <= 2);
                } else if (REAGENTS.contains(type)) {
                    rest = mergeInto(inv, List.of(stack), slot -> slot == 3);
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
            return block.getState() instanceof Jukebox;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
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
                // One record, only into an empty jukebox (§3.3).
                if (!placed && !j.hasRecord() && stack.getType().isRecord()) {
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
        @Override public boolean matches(Block block) {
            return block.getState() instanceof Dropper;
        }
        @Override public List<ItemStack> take(Block facing, PipeFilter filter, boolean oneStack) {
            return List.of(); // never a source (§3.3)
        }
        @Override public List<ItemStack> put(Block facing, List<ItemStack> stacks) {
            if (!(facing.getState() instanceof Dropper d)) return new ArrayList<>(stacks);
            Inventory inv = d.getInventory();
            List<ItemStack> leftovers = mergeInto(inv, stacks, _ -> true);

            // Eject merged stacks: one item entity per stack (§1.7.1, §3.4).
            var facingDir = facing.getBlockData() instanceof Directional dir ? dir.getFacing() : org.bukkit.block.BlockFace.NORTH;
            Location dropAt = facing.getLocation().add(0.5, 0.5, 0.5)
                    .add(facingDir.getModX() * 0.6, facingDir.getModY() * 0.6, facingDir.getModZ() * 0.6);
            for (int slot = 0; slot < inv.getSize(); slot++) {
                ItemStack cur = inv.getItem(slot);
                if (isAir(cur)) continue;
                inv.setItem(slot, null);
                facing.getWorld().dropItemNaturally(dropAt, cur);
            }
            BlockState state = facing.getState();
            if (state instanceof Container c) c.update(true);
            return leftovers;
        }
    }
}
