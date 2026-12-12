package at.haha007.edenpipes.index;

/** Packed block position: x 26 bits | y 12 bits <<26 | z 26 bits <<38, sign-extended on decode. */
public final class PackedPos {
    private PackedPos() {}

    public static long pack(int x, int y, int z) {
        return (x & 0x3FFFFFFL) | ((y & 0xFFFL) << 26) | ((z & 0x3FFFFFFL) << 38);
    }

    public static int x(long p) {
        int v = (int) (p & 0x3FFFFFFL);
        return v >= 0x2000000 ? v - 0x4000000 : v;
    }

    public static int y(long p) {
        int v = (int) ((p >>> 26) & 0xFFFL);
        return v >= 0x800 ? v - 0x1000 : v;
    }

    public static int z(long p) {
        int v = (int) ((p >>> 38) & 0x3FFFFFFL);
        return v >= 0x2000000 ? v - 0x4000000 : v;
    }

    public static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public static long chunkKeyOfBlock(int x, int z) {
        return chunkKey(x >> 4, z >> 4);
    }

    public static long chunkKeyOf(long packedPos) {
        return chunkKeyOfBlock(x(packedPos), z(packedPos));
    }
}
