package io.github.osik13.mysterypoints;

import java.util.Set;
import java.util.UUID;
import net.minecraft.entity.Entity;
import net.minecraft.server.world.ServerWorld;

public final class NpcSpeechMovement {
    private static Set<UUID> frozen = Set.of();

    private NpcSpeechMovement() {}

    static void update(Set<UUID> entities) {
        frozen = Set.copyOf(entities);
    }

    public static boolean blocksHorizontalMovement(Entity entity) {
        return entity.getEntityWorld() instanceof ServerWorld && frozen.contains(entity.getUuid());
    }
}
