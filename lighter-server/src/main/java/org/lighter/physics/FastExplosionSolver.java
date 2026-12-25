package org.lighter.physics;

import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.lighter.LighterConfig;

/**
 * Ray-deduplicated explosion solver with reusable thread-local blast resistance caching.
 *
 * <p>Avoids redundant block-state and blast-resistance lookups across the 1,352 vanilla
 * sample vectors in {@code ServerExplosion#explode}.</p>
 */
public final class FastExplosionSolver {

    private static final ThreadLocal<Long2FloatOpenHashMap> RESISTANCE_CACHE = ThreadLocal.withInitial(() -> {
        Long2FloatOpenHashMap map = new Long2FloatOpenHashMap(512);
        map.defaultReturnValue(-1.0F);
        return map;
    });

    private static final ThreadLocal<LongOpenHashSet> VISITED_POS =
        ThreadLocal.withInitial(() -> new LongOpenHashSet(512));

    private FastExplosionSolver() {}

    public static void beginExplosion() {
        if (LighterConfig.rayDeduplicatedExplosions) {
            RESISTANCE_CACHE.get().clear();
            VISITED_POS.get().clear();
        }
    }

    public static void endExplosion() {
        if (LighterConfig.rayDeduplicatedExplosions) {
            RESISTANCE_CACHE.get().clear();
            VISITED_POS.get().clear();
        }
    }

    public static float getCachedResistance(
        Level level,
        Explosion explosion,
        BlockPos pos,
        BlockState state,
        net.minecraft.world.level.ExplosionDamageCalculator calculator
    ) {
        if (!LighterConfig.rayDeduplicatedExplosions) {
            return calculator.getBlockExplosionResistance(explosion, level, pos, state, level.getFluidState(pos)).orElse(0.0F);
        }
        Long2FloatOpenHashMap cache = RESISTANCE_CACHE.get();
        long key = pos.asLong();
        float cached = cache.get(key);
        if (cached >= 0.0F) {
            return cached;
        }
        float computed = calculator.getBlockExplosionResistance(explosion, level, pos, state, level.getFluidState(pos)).orElse(0.0F);
        cache.put(key, computed);
        return computed;
    }

    public static boolean markDestroyedIfNew(BlockPos pos) {
        if (!LighterConfig.rayDeduplicatedExplosions) {
            return true;
        }
        return VISITED_POS.get().add(pos.asLong());
    }
}
