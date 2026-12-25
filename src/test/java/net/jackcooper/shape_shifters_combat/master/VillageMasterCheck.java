package net.jackcooper.shape_shifters_combat.master;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.ChunkPos;

public final class VillageMasterCheck {
    private VillageMasterCheck() {}

    public static void run() {
        VillageMasters state = new VillageMasters();
        ChunkPos village = new ChunkPos(0, 1);
        ChunkPos other = new ChunkPos(-9, 1);
        if (!state.eligible(6968L, village) || state.eligible(6968L, other))
            throw new AssertionError("Unexpected village decisions for the integration world");

        NbtCompound saved = new NbtCompound();
        saved.putLongArray("Spawned", new long[] {village.toLong()});
        VillageMasters loaded = VillageMasters.read(VillageMasters.read(saved).writeNbt(new NbtCompound()));
        if (loaded.eligible(6968L, village) || loaded.eligible(6968L, other))
            throw new AssertionError("A saved village rerolled or respawned its master");

        int hits = 0;
        for (int x = -100; x < 100; x++) {
            for (int z = -100; z < 100; z++) {
                ChunkPos origin = new ChunkPos(x, z);
                boolean selected = state.eligible(6968L, origin);
                if (selected != state.eligible(6968L, new ChunkPos(x, z)))
                    throw new AssertionError("Unstable village decision");
                if (selected) hits++;
            }
        }
        if (hits < 7600 || hits > 8400) throw new AssertionError("Village rate: " + hits + "/40000");
        System.out.println("Village master selection: " + hits + "/40000. Saved village checks passed.");
    }
}
