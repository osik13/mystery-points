package io.github.osik13.mysterypoints.mixin;

import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderer.class)
abstract class PlayerLabelMixin {
    @Inject(method = "getDisplayName", at = @At("HEAD"), cancellable = true)
    private void mysteryPoints$playerLabel(Entity entity, CallbackInfoReturnable<Text> result) {
        if (entity instanceof PlayerEntity) {
            Text label = entity.getCustomName();
            if (label != null) {
                result.setReturnValue(label);
            }
        }
    }
}
