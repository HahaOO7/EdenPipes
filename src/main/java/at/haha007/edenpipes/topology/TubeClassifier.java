package at.haha007.edenpipes.topology;

import org.bukkit.DyeColor;
import org.bukkit.Material;

import java.util.Set;

/** Ordinal tables Material -> TubeKind / colour (§4.1). Colour rule §1.1.1, CraftBook quirks included. */
public final class TubeClassifier {

    public enum TubeKind {
        GLASS, STAINED_GLASS, PANE, STAINED_PANE, PISTON, STICKY_PISTON, DROPPER, SIGN, OTHER
    }

    private static final TubeKind[] KINDS = new TubeKind[Material.values().length];
    private static final DyeColor[] COLORS = new DyeColor[Material.values().length];
    private static final boolean[] RELEVANT = new boolean[Material.values().length];

    private static final Set<String> INVENTORY_MATERIALS = Set.of(
            "CHEST", "TRAPPED_CHEST", "BARREL", "HOPPER", "DISPENSER", "DROPPER", "FURNACE",
            "BLAST_FURNACE", "SMOKER", "CRAFTER", "JUKEBOX", "SHULKER_BOX", "BREWING_STAND");

    static {
        for (Material m : Material.values()) {
            String n = m.name();
            TubeKind kind;
            DyeColor color = DyeColor.WHITE;
            if (n.equals("GLASS")) kind = TubeKind.GLASS;
            else if (n.endsWith("_STAINED_GLASS")) { kind = TubeKind.STAINED_GLASS; color = dyeOf(n); }
            else if (n.equals("GLASS_PANE")) kind = TubeKind.PANE;
            else if (n.endsWith("_STAINED_GLASS_PANE")) { kind = TubeKind.STAINED_PANE; color = dyeOf(n); }
            else if (n.equals("PISTON")) kind = TubeKind.PISTON;
            else if (n.equals("STICKY_PISTON")) kind = TubeKind.STICKY_PISTON;
            else if (n.equals("DROPPER")) kind = TubeKind.DROPPER;
            else if (n.endsWith("_SIGN") || n.endsWith("_WALL_SIGN")
                    || n.endsWith("_HANGING_SIGN") || n.endsWith("_WALL_HANGING_SIGN")) kind = TubeKind.SIGN;
            else kind = TubeKind.OTHER;
            KINDS[m.ordinal()] = kind;
            COLORS[m.ordinal()] = color;
            RELEVANT[m.ordinal()] = kind != TubeKind.OTHER
                    || INVENTORY_MATERIALS.contains(n)
                    || n.endsWith("_SHULKER_BOX")
                    || n.equals("COPPER_CHEST") || n.endsWith("_COPPER_CHEST");
        }
    }

    private TubeClassifier() {}

    private static DyeColor dyeOf(String materialName) {
        String prefix = materialName.substring(0, materialName.indexOf("_STAINED_"));
        try {
            return DyeColor.valueOf(prefix);
        } catch (IllegalArgumentException e) {
            return DyeColor.WHITE;
        }
    }

    public static TubeKind kindOf(Material m) {
        return KINDS[m.ordinal()];
    }

    /** CraftBook getStainedColor default: WHITE for anything not stained glass/pane. */
    public static DyeColor colorOf(Material m) {
        return COLORS[m.ordinal()];
    }

    /** Signs are labels (piston filters, §1.2), never transit nodes: the kind
     * stays SIGN for invalidation relevance, but no item path may step onto a
     * sign — otherwise a piston's own filter sign becomes a pipe bend around it.
     * Sticky pistons are sources only (§1.1) and must not act as transit nodes. */
    public static boolean isPipeBlock(Material m) {
        TubeKind kind = kindOf(m);
        return kind != TubeKind.OTHER && kind != TubeKind.SIGN && kind != TubeKind.STICKY_PISTON;
    }

    /** Any block whose place/break/physics can change topology or a piston's role (§3.1). */
    public static boolean isInvalidationRelevant(Material m) {
        return RELEVANT[m.ordinal()];
    }

    public static boolean isStainedGlass(Material m) {
        return kindOf(m) == TubeKind.STAINED_GLASS;
    }

    public static boolean isStainedGlassOrPane(Material m) {
        TubeKind k = kindOf(m);
        return k == TubeKind.STAINED_GLASS || k == TubeKind.STAINED_PANE;
    }

    public static boolean isPane(Material m) {
        TubeKind k = kindOf(m);
        return k == TubeKind.PANE || k == TubeKind.STAINED_PANE;
    }

    /** Glass step: blocked iff both stained glass and materials differ. */
    public static boolean glassStepBlocked(Material from, Material to) {
        return isStainedGlass(from) && isStainedGlass(to) && from != to;
    }

    /** Pane step (§1.1.1): plain pane has no colour check; stained pane rules. */
    public static boolean paneStepBlocked(Material from, Material pane, Material beyond) {
        if (kindOf(pane) != TubeKind.STAINED_PANE) return false;
        DyeColor p = colorOf(pane);
        return (isStainedGlassOrPane(from) && p != colorOf(beyond))
                || (isStainedGlassOrPane(beyond) && p != colorOf(beyond));
    }
}
