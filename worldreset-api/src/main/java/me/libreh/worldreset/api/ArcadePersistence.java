package me.libreh.worldreset.api;

import net.casual.arcade.dimensions.utils.LevelPersistenceTracker;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;

public final class ArcadePersistence {
    private static final Logger LOGGER = LoggerFactory.getLogger(ArcadePersistence.class);

    private static final Method UNMARK = findUnmark();
    private static boolean warned = false;

    private ArcadePersistence() {}

    private static Method findUnmark() {
        for (Method method : LevelPersistenceTracker.class.getMethods()) {
            if (!method.getName().startsWith("unmarkAsPersistent")) continue;
            if (method.getParameterCount() != 1) continue;
            if (!method.getParameterTypes()[0].isAssignableFrom(ResourceKey.class)) continue;
            return method;
        }
        return null;
    }

    public static void unmarkPersistent(ResourceKey<Level> dimension) {
        if (UNMARK == null) {
            if (!warned) {
                warned = true;
                LOGGER.warn("Could not find LevelPersistenceTracker.unmarkAsPersistent; retired dimension keys will accumulate");
            }
            return;
        }
        try {
            UNMARK.invoke(LevelPersistenceTracker.INSTANCE, dimension);
        } catch (ReflectiveOperationException e) {
            LOGGER.error("Failed to unmark {} as persistent", dimension.identifier(), e);
        }
    }
}
