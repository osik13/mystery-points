package io.github.osik13.mysterypoints.mixin;

import io.github.osik13.mysterypoints.NpcSpeechMovement;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Entity.class)
abstract class SpeechMovementMixin {
    @ModifyVariable(method = "move", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Vec3d holdSpeakingNpc(Vec3d movement) {
        return NpcSpeechMovement.blocksHorizontalMovement((Entity) (Object) this)
            ? new Vec3d(0, movement.y, 0) : movement;
    }
}
