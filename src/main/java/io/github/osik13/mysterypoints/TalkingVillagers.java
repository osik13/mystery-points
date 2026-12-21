package io.github.osik13.mysterypoints;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.network.packet.s2c.play.StopSoundS2CPacket;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

final class TalkingVillagers {
    private static final String TAG = "mystery_points_narrator";
    private static final double RADIUS = 2.0;
    private static final Identifier VOICE_ID = Identifier.of("mystery_points", "villager_voice");
    private static final RegistryEntry<SoundEvent> VOICE = RegistryEntry.of(SoundEvent.of(VOICE_ID));
    private final Map<UUID, UUID> listeners = new HashMap<>();

    void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
            dispatcher.register(CommandManager.literal("mysterypoints")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("villager")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow())))));
        ServerTickEvents.END_SERVER_TICK.register(this::update);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> listeners.clear());
    }

    private static int spawn(ServerPlayerEntity player) {
        var world = player.getEntityWorld();
        VillagerEntity villager = EntityType.VILLAGER.create(world, SpawnReason.COMMAND);
        if (villager == null) {
            return 0;
        }
        float yaw = player.getYaw();
        villager.refreshPositionAndAngles(player.getX(), player.getY(), player.getZ(), yaw, 0.0F);
        villager.setHeadYaw(yaw);
        villager.setBodyYaw(yaw);
        villager.setAiDisabled(true);
        villager.setSilent(true);
        villager.setInvulnerable(true);
        villager.setPersistent();
        villager.addCommandTag(TAG);
        if (!world.spawnEntity(villager)) {
            player.sendMessage(Text.literal("Не удалось поставить говорящего жителя."), false);
            return 0;
        }
        player.sendMessage(Text.literal("Говорящий житель поставлен. Отойди и подойди на два блока."), false);
        return 1;
    }

    private void update(MinecraftServer server) {
        var online = new HashSet<UUID>();
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            UUID listener = player.getUuid();
            online.add(listener);
            UUID previous = listeners.get(listener);
            var world = player.getEntityWorld();
            var current = previous == null ? null : world.getEntity(previous);
            if (current instanceof VillagerEntity villager && inRange(player, villager)) {
                continue;
            }
            if (previous != null) {
                listeners.remove(listener);
                player.networkHandler.sendPacket(new StopSoundS2CPacket(VOICE_ID, SoundCategory.VOICE));
            }
            if (!player.isAlive() || player.isSpectator()) {
                continue;
            }
            world.getEntitiesByClass(VillagerEntity.class, player.getBoundingBox().expand(RADIUS),
                    villager -> inRange(player, villager))
                .stream().min(Comparator.comparingDouble(player::squaredDistanceTo))
                .ifPresent(villager -> {
                    listeners.put(listener, villager.getUuid());
                    player.networkHandler.sendPacket(new PlaySoundS2CPacket(VOICE, SoundCategory.VOICE,
                        villager.getX(), villager.getEyeY(), villager.getZ(), 1.0F, 1.0F,
                        world.getRandom().nextLong()));
                });
        }
        listeners.keySet().retainAll(online);
    }

    private static boolean inRange(ServerPlayerEntity player, VillagerEntity villager) {
        return player.isAlive() && !player.isSpectator() && villager.isAlive() &&
            villager.getCommandTags().contains(TAG) && player.squaredDistanceTo(villager) <= RADIUS * RADIUS;
    }
}
