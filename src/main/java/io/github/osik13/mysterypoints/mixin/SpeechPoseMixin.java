package io.github.osik13.mysterypoints.mixin;

import io.github.osik13.mysterypoints.NarrationCaptionClient;
import io.github.osik13.mysterypoints.SpeechRenderState;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import net.minecraft.client.render.state.CameraRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
abstract class SpeechPoseMixin {
    @Inject(method = "updateRenderState(Lnet/minecraft/entity/LivingEntity;Lnet/minecraft/client/render/entity/state/LivingEntityRenderState;F)V",
        at = @At("TAIL"))
    private void captureSpeech(LivingEntity entity, LivingEntityRenderState state, float tickProgress, CallbackInfo callback) {
        ((SpeechRenderState) state).mysteryPoints$setSpeaking(NarrationCaptionClient.isSpeaking(entity));
    }

    @Inject(method = "render(Lnet/minecraft/client/render/entity/state/LivingEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/command/OrderedRenderCommandQueue;Lnet/minecraft/client/render/state/CameraRenderState;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/render/entity/LivingEntityRenderer;scale(Lnet/minecraft/client/render/entity/state/LivingEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;)V", shift = At.Shift.AFTER))
    private void animateSpeech(LivingEntityRenderState state, MatrixStack matrices, OrderedRenderCommandQueue queue,
                               CameraRenderState camera, CallbackInfo callback) {
        if (((SpeechRenderState) state).mysteryPoints$isSpeaking()) {
            float pulse = 0.5F + 0.5F * MathHelper.sin(state.age * 0.85F);
            float width = 1.0F + pulse * 0.024F;
            matrices.scale(width, 1.0F - pulse * 0.045F, width);
        }
    }
}
