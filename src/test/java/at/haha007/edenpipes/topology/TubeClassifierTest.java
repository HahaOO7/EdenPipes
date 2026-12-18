package at.haha007.edenpipes.topology;

import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TubeClassifierTest {

    @Test
    void kindsAndColours() {
        assertEquals(TubeClassifier.TubeKind.GLASS, TubeClassifier.kindOf(Material.GLASS));
        assertEquals(TubeClassifier.TubeKind.STAINED_GLASS, TubeClassifier.kindOf(Material.RED_STAINED_GLASS));
        assertEquals(DyeColor.RED, TubeClassifier.colorOf(Material.RED_STAINED_GLASS));
        assertEquals(DyeColor.WHITE, TubeClassifier.colorOf(Material.GLASS), "plain defaults to WHITE");
        assertEquals(TubeClassifier.TubeKind.STAINED_PANE, TubeClassifier.kindOf(Material.BLUE_STAINED_GLASS_PANE));
        assertEquals(TubeClassifier.TubeKind.PISTON, TubeClassifier.kindOf(Material.PISTON));
        assertEquals(TubeClassifier.TubeKind.STICKY_PISTON, TubeClassifier.kindOf(Material.STICKY_PISTON));
        assertEquals(TubeClassifier.TubeKind.DROPPER, TubeClassifier.kindOf(Material.DROPPER));
    }

    @Test
    void signsAreNotPipeBlocks() {
        assertEquals(TubeClassifier.TubeKind.SIGN, TubeClassifier.kindOf(Material.OAK_WALL_SIGN));
        assertFalse(TubeClassifier.isPipeBlock(Material.OAK_SIGN));
        assertFalse(TubeClassifier.isPipeBlock(Material.OAK_WALL_SIGN));
        assertFalse(TubeClassifier.isPipeBlock(Material.OAK_HANGING_SIGN));
        assertFalse(TubeClassifier.isPipeBlock(Material.OAK_WALL_HANGING_SIGN));
        assertTrue(TubeClassifier.isInvalidationRelevant(Material.OAK_WALL_SIGN),
                "sign changes must still invalidate piston filters");
        assertTrue(TubeClassifier.isPipeBlock(Material.GLASS));
    }

    @Test
    void stickyPistonsAreSourcesOnlyNotTransit() {
        assertFalse(TubeClassifier.isPipeBlock(Material.STICKY_PISTON),
                "sticky pistons are sources only and must not act as network transit nodes");
        assertTrue(TubeClassifier.isInvalidationRelevant(Material.STICKY_PISTON));
    }

    @Test
    void glassStepRule() {
        assertTrue(TubeClassifier.glassStepBlocked(Material.RED_STAINED_GLASS, Material.BLUE_STAINED_GLASS));
        assertFalse(TubeClassifier.glassStepBlocked(Material.RED_STAINED_GLASS, Material.RED_STAINED_GLASS));
        assertFalse(TubeClassifier.glassStepBlocked(Material.GLASS, Material.BLUE_STAINED_GLASS));
        assertFalse(TubeClassifier.glassStepBlocked(Material.RED_STAINED_GLASS, Material.GLASS));
    }

    @Test
    void paneStepWhiteQuirk() {
        // From stained current into plain beyond, stained pane must be white.
        assertFalse(TubeClassifier.paneStepBlocked(Material.RED_STAINED_GLASS, Material.WHITE_STAINED_GLASS_PANE, Material.GLASS));
        assertTrue(TubeClassifier.paneStepBlocked(Material.RED_STAINED_GLASS, Material.RED_STAINED_GLASS_PANE, Material.GLASS));
        // Plain -> stained pane -> plain always passes.
        assertFalse(TubeClassifier.paneStepBlocked(Material.GLASS, Material.RED_STAINED_GLASS_PANE, Material.GLASS));
        // Into stained beyond, pane must match beyond's colour.
        assertFalse(TubeClassifier.paneStepBlocked(Material.GLASS, Material.BLUE_STAINED_GLASS_PANE, Material.BLUE_STAINED_GLASS));
        assertTrue(TubeClassifier.paneStepBlocked(Material.GLASS, Material.RED_STAINED_GLASS_PANE, Material.BLUE_STAINED_GLASS));
        // Plain pane: no colour check.
        assertFalse(TubeClassifier.paneStepBlocked(Material.RED_STAINED_GLASS, Material.GLASS_PANE, Material.BLUE_STAINED_GLASS));
    }
}
