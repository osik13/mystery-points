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
    private static final long AWARD_NOTICE_NS = 2_500_000_000L;
    private int points = -1;
    private ItemStack icon;
    private long awardUntil;

    @Override
    public void onInitializeClient() {
        new NarrationCaptionClient().register();
        ClientPlayNetworking.registerGlobalReceiver(PointsPayload.ID, (payload, context) -> {
            if (points >= 0 && payload.points() > points) {
                awardUntil = System.nanoTime() + AWARD_NOTICE_NS;
                context.client().getSoundManager().play(
                    PositionedSoundInstance.master(SoundEvents.ENTITY_PLAYER_LEVELUP, 1.15F, 1.0F)
                );
            } else if (payload.points() < points) {
                awardUntil = 0;
            }
            points = payload.points();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            points = -1;
            awardUntil = 0;
        }));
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
                if (awardUntil != 0 && System.nanoTime() - awardUntil < 0) {
                    String notice = "Начислен +1 балл";
                    int x = draw.getScaledWindowWidth() / 2;
                    int y = draw.getScaledWindowHeight() / 2;
                    int half = (font.getWidth(notice) + 1) / 2 + 8;
                    draw.fill(x - half, y - 10, x + half, y + 10, 0xDA171B14);
                    draw.drawCenteredTextWithShadow(font, notice, x, y - 4, 0xFFFFDC86);
                }
            });
    }
}
