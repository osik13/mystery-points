package io.github.osik13.mysterypoints;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;

final class NarrationCaptionClient {
    private int entityId = -1;
    private Entity entity;
    private Text originalName;
    private boolean originalVisibility;
    private String line = "";

    void register() {
        ClientPlayNetworking.registerGlobalReceiver(NarrationCaption.ID, (caption, context) -> {
            if (caption.entityId() != entityId || caption.text().isEmpty()) {
                restore();
            }
            entityId = caption.text().isEmpty() ? -1 : caption.entityId();
            line = caption.text();
            update(context.client());
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::update);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            restore();
            entityId = -1;
            line = "";
        }));
    }

    private void update(MinecraftClient client) {
        if (entityId < 0 || client.world == null) {
            return;
        }
        Entity current = client.world.getEntityById(entityId);
        if (current != entity) {
            restore();
            if (current != null) {
                entity = current;
                originalName = current.getCustomName();
                originalVisibility = current.isCustomNameVisible();
            }
        }
        if (entity != null) {
            if (entity.getCustomName() == null || !entity.getCustomName().getString().equals(line)) {
                entity.setCustomName(Text.literal(line));
            }
            if (!entity.isCustomNameVisible()) {
                entity.setCustomNameVisible(true);
            }
        }
    }

    private void restore() {
        if (entity != null) {
            entity.setCustomName(originalName);
            entity.setCustomNameVisible(originalVisibility);
            entity = null;
        }
    }
}
