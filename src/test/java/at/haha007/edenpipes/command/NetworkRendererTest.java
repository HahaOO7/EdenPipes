package at.haha007.edenpipes.command;

import at.haha007.edenpipes.topology.Network;
import at.haha007.edenpipes.topology.TubeClassifier;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NetworkRendererTest {

    private static int rgb(TubeClassifier.TubeKind kind, Network.SinkKind sink,
                           boolean source, boolean filtered) {
        return NetworkRenderer.colorFor(kind, sink, source, filtered, DyeColor.RED).asRGB();
    }

    @Test
    void rolePrecedence() {
        // Source wins over sink and filter; sink wins over filter.
        assertEquals(Color.fromRGB(0x55FF55).asRGB(),
                rgb(TubeClassifier.TubeKind.STICKY_PISTON, Network.SinkKind.PISTON, true, true));
        assertEquals(Color.fromRGB(0x5555FF).asRGB(),
                rgb(TubeClassifier.TubeKind.PISTON, Network.SinkKind.PISTON, false, true));
        assertEquals(Color.fromRGB(0x00E5FF).asRGB(),
                rgb(TubeClassifier.TubeKind.DROPPER, Network.SinkKind.DROPPER, false, false));
        // Filtered non-sink piston is red; plain gate is orange.
        assertEquals(Color.fromRGB(0xFF5555).asRGB(),
                rgb(TubeClassifier.TubeKind.PISTON, Network.SinkKind.NONE, false, true));
        assertEquals(Color.fromRGB(0xFF9500).asRGB(),
                rgb(TubeClassifier.TubeKind.PISTON, Network.SinkKind.NONE, false, false));
    }

    @Test
    void kindColours() {
        assertEquals(Color.fromRGB(0xC060FF).asRGB(),
                rgb(TubeClassifier.TubeKind.STICKY_PISTON, Network.SinkKind.NONE, false, false));
        assertEquals(Color.fromRGB(0xFFFFFF).asRGB(),
                rgb(TubeClassifier.TubeKind.GLASS, Network.SinkKind.NONE, false, false));
        // Stained kinds take the dye colour passed in.
        assertEquals(DyeColor.RED.getColor().asRGB(),
                rgb(TubeClassifier.TubeKind.STAINED_GLASS, Network.SinkKind.NONE, false, false));
        assertEquals(DyeColor.RED.getColor().asRGB(),
                rgb(TubeClassifier.TubeKind.STAINED_PANE, Network.SinkKind.NONE, false, false));
        assertEquals(Color.fromRGB(0x808080).asRGB(),
                rgb(TubeClassifier.TubeKind.OTHER, Network.SinkKind.NONE, false, false));
    }

    @Test
    void pathColours() {
        // Destination wins over blocked; blocked wins over plain route.
        assertEquals(Color.fromRGB(0xFF00FF).asRGB(), NetworkRenderer.pathColor(true, true).asRGB());
        assertEquals(Color.fromRGB(0xFF00FF).asRGB(), NetworkRenderer.pathColor(true, false).asRGB());
        assertEquals(Color.fromRGB(0xFF2222).asRGB(), NetworkRenderer.pathColor(false, true).asRGB());
        assertEquals(Color.fromRGB(0xFFFF00).asRGB(), NetworkRenderer.pathColor(false, false).asRGB());
    }
}
