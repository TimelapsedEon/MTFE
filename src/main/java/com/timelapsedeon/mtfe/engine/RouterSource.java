package com.timelapsedeon.mtfe.engine;

import com.timelapsedeon.mtfe.MTFE;
import net.minecraft.world.level.levelgen.NoiseRouter;

/** Optional C2ME adapter: use its retained original seeded router, without competing constructor hooks. */
public final class RouterSource {
    private RouterSource() {}
    public static NoiseRouter original(NoiseRouter effective) {
        try {
            var getter = effective.getClass().getMethod("c2me$getOriginalNoiseRouter");
            if (getter.invoke(effective) instanceof NoiseRouter original && original != effective) {
                MTFE.LOGGER.info("MTFE_ENGINE_ROUTER source=c2me_original");
                return original;
            }
        } catch (NoSuchMethodException ignored) {
            // C2ME absent, density compiler disabled, or version has no retained-router accessor.
        } catch (ReflectiveOperationException | RuntimeException e) {
            MTFE.LOGGER.warn("MTFE_ENGINE_ROUTER adapter unavailable", e);
        }
        MTFE.LOGGER.info("MTFE_ENGINE_ROUTER source=effective");
        return effective;
    }
}
