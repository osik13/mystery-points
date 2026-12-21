package io.github.osik13.mysterypoints;

import com.google.gson.Gson;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.network.packet.s2c.play.PlaySoundS2CPacket;
import net.minecraft.network.packet.s2c.play.StopSoundS2CPacket;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;

final class TalkingVillagers {
    private static final String TAG = "mystery_points_narrator";
    private static final double RADIUS = 2.0;
    private final Map<UUID, Session> listeners = new HashMap<>();
    private final Voice villagerVoice = Voice.load("villager_voice");
    private final Voice turtleVoice = Voice.load("turtle_voice");

    private record Cue(long startMs, long endMs, String text) {}
    private record CueSheet(List<Cue> cues) {}

    private record Voice(Identifier id, RegistryEntry<SoundEvent> sound, List<Cue> cues) {
        private static Voice load(String name) {
            Identifier id = Identifier.of("mystery_points", name);
            List<Cue> cues = List.of();
            try (var file = TalkingVillagers.class.getResourceAsStream("/narration/" + name + ".json")) {
                if (file != null) {
                    var sheet = new Gson().fromJson(new InputStreamReader(file, StandardCharsets.UTF_8), CueSheet.class);
                    cues = List.copyOf(sheet.cues());
                }
            } catch (Exception error) {
                MysteryPoints.LOGGER.warn("Could not load captions for {}", name, error);
            }
            return new Voice(id, RegistryEntry.of(SoundEvent.of(id)), cues);
        }

        private String caption(long elapsedMs) {
            for (Cue cue : cues) {
                if (elapsedMs >= cue.startMs() && elapsedMs < cue.endMs()) {
                    return cue.text();
                }
            }
            return "";
        }
    }

    private static final class Session {
        final UUID id;
        final int entityId;
        final Voice voice;
        final boolean clicked;
        final long started = System.nanoTime();
        double radius;
        String caption = "";

        Session(MobEntity narrator, Voice voice, double radius, boolean clicked) {
            this.id = narrator.getUuid();
            this.entityId = narrator.getId();
            this.voice = voice;
            this.radius = radius;
            this.clicked = clicked;
        }
    }

    void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
            dispatcher.register(CommandManager.literal("mysterypoints")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("villager")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow(), EntityType.VILLAGER)))
                .then(CommandManager.literal("turtle")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow(), EntityType.TURTLE)))));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (player.isSpectator() || !(entity instanceof MobEntity narrator) || !isNarrator(narrator)) {
                return ActionResult.PASS;
            }
            if (player instanceof ServerPlayerEntity listener) {
                Session previous = listeners.get(listener.getUuid());
                if (previous == null || !previous.clicked || !previous.id.equals(narrator.getUuid()) ||
                    System.nanoTime() - previous.started >= 125_000_000) {
                    stop(listener);
                    start(listener, narrator, Math.max(RADIUS, Math.sqrt(listener.squaredDistanceTo(narrator)) + 0.1), true);
                }
            }
            return ActionResult.SUCCESS;
        });
        ServerTickEvents.END_SERVER_TICK.register(this::update);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> listeners.clear());
    }

    private static int spawn(ServerPlayerEntity player, EntityType<? extends MobEntity> type) {
        var world = player.getEntityWorld();
        MobEntity narrator = type.create(world, SpawnReason.COMMAND);
        if (narrator == null) {
            return 0;
        }
        float yaw = player.getYaw();
        narrator.refreshPositionAndAngles(player.getX(), player.getY(), player.getZ(), yaw, 0.0F);
        narrator.setHeadYaw(yaw);
        narrator.setBodyYaw(yaw);
        narrator.setAiDisabled(true);
        narrator.setSilent(true);
        narrator.setInvulnerable(true);
        narrator.setPersistent();
        narrator.addCommandTag(TAG);
        if (!world.spawnEntity(narrator)) {
            player.sendMessage(Text.literal("Не удалось поставить говорящего персонажа."), false);
            return 0;
        }
        player.sendMessage(Text.literal("Персонаж поставлен. Подойди на два блока или нажми по нему ПКМ."), false);
        return 1;
    }

    private void update(MinecraftServer server) {
        var online = new HashSet<UUID>();
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            UUID listener = player.getUuid();
            online.add(listener);
            Session session = listeners.get(listener);
            var world = player.getEntityWorld();
            var current = session == null ? null : world.getEntity(session.id);
            if (current instanceof MobEntity narrator && inRange(player, narrator, session.radius)) {
                if (player.squaredDistanceTo(narrator) <= RADIUS * RADIUS) {
                    session.radius = RADIUS;
                }
                updateCaption(player, session);
                continue;
            }
            stop(player);
            if (!player.isAlive() || player.isSpectator()) {
                continue;
            }
            world.getEntitiesByClass(MobEntity.class, player.getBoundingBox().expand(RADIUS),
                    narrator -> inRange(player, narrator, RADIUS))
                .stream().min(Comparator.comparingDouble(player::squaredDistanceTo))
                .ifPresent(narrator -> start(player, narrator, RADIUS, false));
        }
        listeners.keySet().retainAll(online);
    }

    private void start(ServerPlayerEntity player, MobEntity narrator, double radius, boolean clicked) {
        Voice voice = narrator.getType() == EntityType.TURTLE ? turtleVoice : villagerVoice;
        Session session = new Session(narrator, voice, radius, clicked);
        listeners.put(player.getUuid(), session);
        player.networkHandler.sendPacket(new PlaySoundS2CPacket(voice.sound(), SoundCategory.VOICE,
            narrator.getX(), narrator.getEyeY(), narrator.getZ(), 1.0F, 1.0F,
            player.getEntityWorld().getRandom().nextLong()));
        updateCaption(player, session);
    }

    private void stop(ServerPlayerEntity player) {
        Session previous = listeners.remove(player.getUuid());
        if (previous != null) {
            player.networkHandler.sendPacket(new StopSoundS2CPacket(previous.voice.id(), SoundCategory.VOICE));
            if (!previous.caption.isEmpty()) {
                sendCaption(player, previous.entityId, "");
            }
        }
    }

    private static void updateCaption(ServerPlayerEntity player, Session session) {
        String caption = session.voice.caption((System.nanoTime() - session.started) / 1_000_000);
        if (!caption.equals(session.caption)) {
            session.caption = caption;
            sendCaption(player, session.entityId, caption);
        }
    }

    private static void sendCaption(ServerPlayerEntity player, int entityId, String text) {
        if (ServerPlayNetworking.canSend(player, NarrationCaption.ID)) {
            ServerPlayNetworking.send(player, new NarrationCaption(entityId, text));
        }
    }

    private static boolean isNarrator(MobEntity narrator) {
        return narrator.isAlive() && narrator.getCommandTags().contains(TAG) &&
            (narrator.getType() == EntityType.VILLAGER || narrator.getType() == EntityType.TURTLE);
    }

    private static boolean inRange(ServerPlayerEntity player, MobEntity narrator, double radius) {
        return player.isAlive() && !player.isSpectator() && isNarrator(narrator) &&
            player.squaredDistanceTo(narrator) <= radius * radius;
    }
}
