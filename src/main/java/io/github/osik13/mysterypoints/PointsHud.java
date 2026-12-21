package io.github.osik13.mysterypoints;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;

public final class PointsHud implements ClientModInitializer {
    private int points = -1;
    private ItemStack icon;

    @Override
    public void onInitializeClient() {
        new NarrationCaptionClient().register();
        ClientPlayNetworking.registerGlobalReceiver(PointsPayload.ID, (payload, context) -> {
            if (points >= 0 && payload.points() > points) {
                context.client().getSoundManager().play(
                    PositionedSoundInstance.master(SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.15F)
                );
            }
            points = payload.points();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> points = -1));
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT,
            Identifier.of("mystery_points", "score"), (draw, tick) -> {
                if (points < 0) {
                    return;
                }
                if (icon == null) {
                    icon = new ItemStack(Items.EMERALD);
                }
                var font = MinecraftClient.getInstance().textRenderer;
                String label = "Баллы  " + points;
                int right = draw.getScaledWindowWidth() - 8;
                int left = right - 30 - font.getWidth(label);
                draw.fill(left + 1, 10, right + 1, 36, 0xAC0A0B08);
                draw.fill(left, 8, right, 34, 0xFF171B14);
                draw.fill(left + 1, 9, right - 1, 33, 0xFF726043);
                draw.fill(left + 2, 10, right - 2, 32, 0xEE29271D);
                draw.drawItem(icon, left + 4, 13);
                draw.drawTextWithShadow(font, label, left + 23, 17, 0xFFFFDC86);
            });
    }
}
