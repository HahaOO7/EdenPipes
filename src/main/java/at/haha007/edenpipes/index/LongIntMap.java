package at.haha007.edenpipes.index;

/** Open-addressing primitive long -> int map. No boxing; -1 is the natural "absent" default here. */
public final class LongIntMap {

    private long[] keys;
    private int[] vals;
    private byte[] occ;
    private int mask;
    private int size;

    public LongIntMap(int expectedEntries) {
        int cap = 16;
        while (cap * 3 < expectedEntries * 4) cap <<= 1; // size for ~75% load
        keys = new long[cap];
        vals = new int[cap];
        occ = new byte[cap];
        mask = cap - 1;
    }

    public int get(long key, int defaultValue) {
        int i = slot(key);
        while (occ[i] != 0) {
            if (keys[i] == key) return vals[i];
            i = (i + 1) & mask;
        }
        return defaultValue;
    }

    public void put(long key, int value) {
        if ((size + 1) * 4 > keys.length * 3) grow();
        int i = slot(key);
        while (occ[i] != 0) {
            if (keys[i] == key) {
                vals[i] = value;
                return;
            }
            i = (i + 1) & mask;
        }
        occ[i] = 1;
        keys[i] = key;
        vals[i] = value;
        size++;
    }

    public int size() { return size; }

    private int slot(long key) {
        long h = key + 0x9E3779B97F4A7C15L;
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        h ^= h >>> 31;
        return (int) h & mask;
    }

    private void grow() {
        long[] oldKeys = keys;
        int[] oldVals = vals;
        byte[] oldOcc = occ;
        int newCap = keys.length * 2;
        keys = new long[newCap];
        vals = new int[newCap];
        occ = new byte[newCap];
        mask = newCap - 1;
        size = 0;
        for (int i = 0; i < oldKeys.length; i++) {
            if (oldOcc[i] != 0) put(oldKeys[i], oldVals[i]);
        }
    }
}
