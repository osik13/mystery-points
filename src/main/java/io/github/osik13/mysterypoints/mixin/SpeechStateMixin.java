package io.github.osik13.mysterypoints.mixin;

import io.github.osik13.mysterypoints.SpeechRenderState;
import net.minecraft.client.render.entity.state.LivingEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(LivingEntityRenderState.class)
abstract class SpeechStateMixin implements SpeechRenderState {
    @Unique
    private boolean mysteryPoints$speaking;

    @Override
    public boolean mysteryPoints$isSpeaking() {
        return mysteryPoints$speaking;
    }

    @Override
    public void mysteryPoints$setSpeaking(boolean speaking) {
        mysteryPoints$speaking = speaking;
    }
}
