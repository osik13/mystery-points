package io.github.osik13.mysterypoints;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Identifier;

public final class PointsHud implements ClientModInitializer {
    private int points = -1;
    private ItemStack icon;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(PointsPayload.ID, (payload, context) -> points = payload.points());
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
                int right = 38 + font.getWidth(label);
                draw.fill(9, 10, right + 1, 36, 0xAC0A0B08);
                draw.fill(8, 8, right, 34, 0xFF171B14);
                draw.fill(9, 9, right - 1, 33, 0xFF726043);
                draw.fill(10, 10, right - 2, 32, 0xEE29271D);
                draw.drawItem(icon, 12, 13);
                draw.drawTextWithShadow(font, label, 31, 17, 0xFFFFDC86);
            });
    }
}
