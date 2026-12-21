package io.github.osik13.mysterypoints.mixin;

import io.github.osik13.mysterypoints.CarriedLogs;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.command.OrderedRenderCommandQueue;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Arm;
import net.minecraft.util.Hand;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HeldItemRenderer.class)
abstract class FirstPersonCarryMixin {
    @Shadow
    private void renderArm(MatrixStack matrices, OrderedRenderCommandQueue queue, int light, Arm arm) {}

    @Shadow
    public abstract void renderItem(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                    MatrixStack matrices, OrderedRenderCommandQueue queue, int light);

    @Inject(method = "renderFirstPersonItem", at = @At("HEAD"), cancellable = true)
    private void renderCarriedLog(AbstractClientPlayerEntity player, float tickProgress, float pitch,
                                  Hand hand, float swingProgress, ItemStack stack, float equipProgress,
                                  MatrixStack matrices, OrderedRenderCommandQueue queue, int light,
                                  CallbackInfo callback) {
        boolean logInMainHand = CarriedLogs.isLog(player.getMainHandStack());
        boolean logInOffHand = CarriedLogs.isLog(player.getOffHandStack());
        if (logInMainHand && hand == Hand.OFF_HAND || logInOffHand && hand == Hand.MAIN_HAND && !logInMainHand) {
            callback.cancel();
            return;
        }
        if (!CarriedLogs.isLog(stack)) {
            return;
        }
        matrices.push();
        try {
            float sway = MathHelper.sin(swingProgress * MathHelper.PI);
            float stride = (float) Math.min(1.0, player.getVelocity().horizontalLength() * 9.0);
            float phase = (player.age + tickProgress) * 0.65F;
            matrices.translate(MathHelper.cos(phase) * stride * 0.018F,
                -0.24F - equipProgress * 0.65F + sway * 0.025F - MathHelper.sin(phase * 2.0F) * stride * 0.027F,
                -0.75F);
            if (!player.isInvisible()) {
                matrices.push();
                matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(90.0F));
                renderArm(matrices, queue, light, Arm.RIGHT);
                renderArm(matrices, queue, light, Arm.LEFT);
                matrices.pop();
            }
            matrices.translate(0.0F, -0.06F, -0.03F);
            matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(90.0F));
            matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(18.0F));
            matrices.scale(1.05F, 1.05F, 1.05F);
            renderItem(player, stack, ItemDisplayContext.FIXED, matrices, queue, light);
        } finally {
            matrices.pop();
        }
        callback.cancel();
    }
}
