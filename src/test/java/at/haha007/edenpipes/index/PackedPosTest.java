package at.haha007.edenpipes.index;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PackedPosTest {

    @Test
    void roundTripsNegativeAndExtreme() {
        int[][] cases = {{0, 0, 0}, {-1, -64, 1}, {30000000, 319, -30000000}, {-30000000, -64, 30000000}, {123, 2047, -456}};
        for (int[] c : cases) {
            long packed = PackedPos.pack(c[0], c[1], c[2]);
            assertEquals(c[0], PackedPos.x(packed), "x of " + packed);
            assertEquals(c[1], PackedPos.y(packed), "y of " + packed);
            assertEquals(c[2], PackedPos.z(packed), "z of " + packed);
        }
    }
}
