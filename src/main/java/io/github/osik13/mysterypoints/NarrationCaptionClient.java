package io.github.osik13.mysterypoints;

import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public final class NarrationCaptionClient {
    private static final Map<Integer, Caption> CAPTIONS = new HashMap<>();
    private Look look;

    private static final class Caption {
        final String text;
        Entity entity;
        Text originalName;
        boolean originalVisibility;

        Caption(String text) {
            this.text = text;
        }

        void restore() {
            if (entity != null) {
                entity.setCustomName(originalName);
                entity.setCustomNameVisible(originalVisibility);
                entity = null;
            }
        }
    }

    private record Look(long start, float yaw, float pitch, float yawDelta, float pitchDelta) {}

    public static boolean isSpeaking(Entity entity) {
        Caption caption = CAPTIONS.get(entity.getId());
        return caption != null && caption.entity == entity;
    }

    void register() {
        ClientPlayNetworking.registerGlobalReceiver(NarrationCaption.ID, (caption, context) -> {
            Caption previous = CAPTIONS.remove(caption.entityId());
            if (previous != null) {
                previous.restore();
            }
            if (!caption.text().isEmpty()) {
                CAPTIONS.put(caption.entityId(), new Caption(caption.text()));
            }
            update(context.client());
        });
        ClientPlayNetworking.registerGlobalReceiver(NarrationLook.ID, (packet, context) -> {
            var player = context.client().player;
            if (player == null) {
                return;
            }
            Vec3d delta = Vec3d.ofCenter(packet.target()).subtract(player.getEyePos());
            float yaw = (float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0F;
            float pitch = (float) -Math.toDegrees(Math.atan2(delta.y, delta.horizontalLength()));
            look = new Look(System.nanoTime(), player.getYaw(), player.getPitch(),
                MathHelper.wrapDegrees(yaw - player.getYaw()), pitch - player.getPitch());
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::update);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            CAPTIONS.values().forEach(Caption::restore);
            CAPTIONS.clear();
            look = null;
        }));
    }

    private void update(MinecraftClient client) {
        if (client.world != null) {
            CAPTIONS.forEach((id, caption) -> {
                Entity current = client.world.getEntityById(id);
                if (current != caption.entity) {
                    caption.restore();
                    if (current != null) {
                        caption.entity = current;
                        caption.originalName = current.getCustomName();
                        caption.originalVisibility = current.isCustomNameVisible();
                        current.setCustomName(Text.literal(caption.text));
                        current.setCustomNameVisible(true);
                    }
                }
            });
        }
        if (look != null && client.player != null) {
            float t = MathHelper.clamp((System.nanoTime() - look.start()) / 720_000_000.0F, 0.0F, 1.0F);
            float easing = t * t * (3.0F - 2.0F * t);
            client.player.setYaw(look.yaw() + easing * look.yawDelta());
            client.player.setPitch(look.pitch() + easing * look.pitchDelta());
            if (t >= 1.0F) {
                look = null;
            }
        }
    }
}
