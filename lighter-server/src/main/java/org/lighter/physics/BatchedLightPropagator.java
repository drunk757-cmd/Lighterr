package org.lighter.physics;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.lighter.LighterConfig;

/**
 * Batched Starlight-style light queue that coalesces dirty block/sky light positions
 * per {@link SectionPos#asLong()} per tick before propagating into {@code OffHeapDataLayer}.
 */
public final class BatchedLightPropagator {

    private final Long2ObjectOpenHashMap<LongOpenHashSet> dirtySections = new Long2ObjectOpenHashMap<>(256);
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private boolean flushing = false;

    public boolean enqueueCheckBlock(BlockPos pos) {
        if (this.flushing || !LighterConfig.batchedLightEngine) {
            return false;
        }
        long sectionKey = SectionPos.asLong(pos);
        LongOpenHashSet set = this.dirtySections.get(sectionKey);
        if (set == null) {
            set = new LongOpenHashSet(16);
            this.dirtySections.put(sectionKey, set);
        }
        set.add(pos.asLong());
        return true;
    }

    /**
     * Flushes all coalesced light positions in batched section passes.
     */
    public void flushBatch(LevelLightEngine engine) {
        if (this.dirtySections.isEmpty()) {
            return;
        }
        this.flushing = true;
        try {
            var sectionIt = this.dirtySections.long2ObjectEntrySet().fastIterator();
            while (sectionIt.hasNext()) {
                var entry = sectionIt.next();
                LongOpenHashSet positions = entry.getValue();
                var posIt = positions.iterator();
                while (posIt.hasNext()) {
                    this.cursor.set(posIt.nextLong());
                    engine.checkBlock(this.cursor);
                }
                positions.clear();
            }
            this.dirtySections.clear();
        } finally {
            this.flushing = false;
        }
    }
}
