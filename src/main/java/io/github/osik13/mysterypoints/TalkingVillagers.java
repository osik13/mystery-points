package io.github.osik13.mysterypoints;

import com.google.gson.Gson;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.ai.brain.MemoryModuleType;
import net.minecraft.entity.ai.brain.WalkTarget;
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
import net.minecraft.util.math.Vec3d;

final class TalkingVillagers {
    private static final String TAG = "mystery_points_narrator";
    private static final String RUDE = "mystery_points_villager_1";
    private static final String KIND = "mystery_points_villager_2";
    private static final String PARTNER = "mystery_points_partner_";
    private static final String LAST_INSULT = "mystery_points_last_insult_";
    private static final String LAST_GREETING = "mystery_points_last_greeting_";
    private static final String LAST_COMFORT = "mystery_points_last_comfort_";
    private static final String WALKABLE = "mystery_points_walkable";
    private static final double TALK_RADIUS = 4;
    private static final double VOICE_RADIUS = 20;
    private static final double CAPTION_RADIUS = 24;
    private static final double APPROACH_RADIUS = 7;
    private static final int INSULTS_PER_TURN = 3;
    private static final long INSULT_GAP_NS = 350_000_000L;
    private static final long COMFORT_GAP_NS = 750_000_000L;
    private static final long COMFORT_APPROACH_LIMIT_NS = 4_000_000_000L;
    private static final long MANUAL_DIALOGUE_COOLDOWN_NS = 750_000_000L;
    private static final long LOGS_CUE_MS = 5_910L;
    private static final long DESTINATION_CUE_MS = 6_430L;
    private static final Gson JSON = new Gson();

    private final Map<UUID, Session> listeners = new HashMap<>();
    private final Map<UUID, Map<Integer, String>> displayed = new HashMap<>();
    private final Map<UUID, MobEntity> dialogueMobs = new HashMap<>();
    private final Map<UUID, MobEntity> stationaryMobs = new HashMap<>();
    private final Map<UUID, List<Integer>> shownPrompts = new HashMap<>();
    private final Map<UUID, Long> readyAt = new HashMap<>();
    private final Map<UUID, Long> clickedAt = new HashMap<>();
    private final Map<UUID, UUID> walkTargets = new HashMap<>();
    private final Voice villagerVoice = Voice.load("villager_voice", 8620);
    private final Voice turtleVoice = Voice.load("turtle_voice", 8960);
    private final List<Voice> greetings = List.of(
        Voice.load("dialogue_1_1", 1520),
        Voice.load("dialogue_1_3", 1820),
        Voice.load("dialogue_1_4", 1660),
        Voice.load("dialogue_1_7", 1460),
        Voice.load("dialogue_1_10", 1400)
    );
    private final List<Voice> insults = loadInsults();
    private final List<Voice> comforts = List.of(
        Voice.load("dialogue_1_2", 2600),
        Voice.load("dialogue_1_8", 1500),
        Voice.load("dialogue_1_9", 2100)
    );

    private record Cue(long startMs, long endMs, String text) {}
    private record CueSheet(long durationMs, List<Cue> cues) {}
    private record RawLine(String clip, boolean rude) {}
    private record DialogueSheet(List<RawLine> turns) {}
    private record Visible(MobEntity speaker, String caption, long started) {}

    private enum Phase { FIRST, BETWEEN_INSULTS, WAITING_FOR_COMFORT, COMFORT, DONE }

    private record Voice(Identifier id, RegistryEntry<SoundEvent> sound, List<Cue> cues, long durationMs) {
        private static Voice load(String name, long duration) {
            Identifier id = Identifier.of("mystery_points", name);
            List<Cue> cues = List.of();
            CueSheet sheet = read(name, CueSheet.class);
            if (sheet != null && sheet.cues() != null) {
                cues = List.copyOf(sheet.cues());
                if (sheet.durationMs() > 0) {
                    duration = sheet.durationMs();
                }
            }
            return new Voice(id, RegistryEntry.of(SoundEvent.of(id, (float) VOICE_RADIUS)), cues, duration);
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
        final UUID anchor;
        final boolean rude;
        final boolean manual;
        final Set<UUID> hearing = new HashSet<>();
        final Set<Voice> spokenInsults = new HashSet<>();
        Phase phase = Phase.FIRST;
        UUID speaker;
        Voice voice;
        long started;
        long respondAt;
        long nextWalk;
        double radius;
        boolean lookedAtLogs;
        boolean lookedAtDestination;

        Session(MobEntity narrator, double radius, boolean manual) {
            anchor = narrator.getUuid();
            rude = narrator.getCommandTags().contains(RUDE);
            this.manual = manual;
            this.radius = radius;
        }

        long elapsedMs() {
            return (System.nanoTime() - started) / 1_000_000;
        }
    }

    private static <T> T read(String name, Class<T> type) {
        try (var file = TalkingVillagers.class.getResourceAsStream("/narration/" + name + ".json")) {
            return file == null ? null : JSON.fromJson(new InputStreamReader(file, StandardCharsets.UTF_8), type);
        } catch (Exception error) {
            MysteryPoints.LOGGER.warn("Could not load narration {}", name, error);
            return null;
        }
    }

    private static List<Voice> loadInsults() {
        DialogueSheet sheet = read("dialogue", DialogueSheet.class);
        return sheet == null || sheet.turns() == null ? List.of() : sheet.turns().stream()
            .filter(RawLine::rude).map(turn -> Voice.load(turn.clip(), 1500)).toList();
    }

    void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
            dispatcher.register(CommandManager.literal("mysterypoints")
                .requires(source -> source.hasPermissionLevel(2))
                .then(CommandManager.literal("villager")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow(), EntityType.VILLAGER, null)))
                .then(CommandManager.literal("turtle")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow(), EntityType.TURTLE, null)))
                .then(CommandManager.literal("villager1")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow(), EntityType.VILLAGER, RUDE)))
                .then(CommandManager.literal("villager2")
                    .executes(context -> spawn(context.getSource().getPlayerOrThrow(), EntityType.VILLAGER, KIND)))));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (player.isSpectator() || !(entity instanceof MobEntity narrator) || !isNarrator(narrator)) {
                return ActionResult.PASS;
            }
            if (player instanceof ServerPlayerEntity listener) {
                if (canClick(listener, narrator)) {
                    start(listener, narrator, true);
                }
            }
            return ActionResult.SUCCESS;
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof MobEntity mob && isNarrator(mob)) {
                configureMovement(mob);
                if (isDialogueMob(mob)) {
                    dialogueMobs.put(mob.getUuid(), mob);
                } else {
                    stationaryMobs.put(mob.getUuid(), mob);
                }
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> {
            dialogueMobs.remove(entity.getUuid());
            stationaryMobs.remove(entity.getUuid());
            clickedAt.remove(entity.getUuid());
            walkTargets.remove(entity.getUuid());
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            listeners.clear();
            displayed.clear();
            dialogueMobs.clear();
            stationaryMobs.clear();
            shownPrompts.clear();
            readyAt.clear();
            clickedAt.clear();
            walkTargets.clear();
            NpcSpeechMovement.update(Set.of());
        });
        ServerTickEvents.END_SERVER_TICK.register(this::update);
    }

    private static int spawn(ServerPlayerEntity player, EntityType<? extends MobEntity> type, String role) {
        var world = player.getEntityWorld();
        MobEntity narrator = type.create(world, SpawnReason.COMMAND);
        if (narrator == null) {
            return 0;
        }
        float yaw = player.getYaw();
        narrator.refreshPositionAndAngles(player.getX(), player.getY(), player.getZ(), yaw, 0.0F);
        narrator.setHeadYaw(yaw);
        narrator.setBodyYaw(yaw);
        if (role == null) {
            narrator.setSilent(true);
            narrator.setInvulnerable(true);
        } else {
            narrator.addCommandTag(role);
        }
        narrator.setPersistent();
        narrator.addCommandTag(TAG);
        configureMovement(narrator);
        if (!world.spawnEntity(narrator)) {
            player.sendMessage(Text.literal("Не удалось поставить говорящего персонажа."), false);
            return 0;
        }
        player.sendMessage(Text.literal(role == null ? "Персонаж поставлен. Нажми по нему ПКМ."
            : "Персонаж поставлен. Подойди ближе или нажми по нему ПКМ."), false);
        return 1;
    }

    private void update(MinecraftServer server) {
        var players = server.getPlayerManager().getPlayerList();
        var online = new HashSet<UUID>();
        var frozen = new HashSet<UUID>();
        var visible = new HashMap<Integer, Visible>();
        if (server.getTicks() % 30 == 0) {
            guideWalkers(players);
        }
        for (ServerPlayerEntity player : players) {
            online.add(player.getUuid());
            updateListener(player);
            collectVisible(player, visible, frozen);
        }
        NpcSpeechMovement.update(frozen);
        for (ServerPlayerEntity player : players) {
            updateAudience(player, visible);
            updatePrompts(player);
        }
        var entries = listeners.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (!online.contains(entry.getKey())) {
                Session session = entry.getValue();
                if (session.phase != Phase.DONE) {
                    stopVoice(server, session);
                    stopApproach(session);
                }
                entries.remove();
            }
        }
        displayed.keySet().retainAll(online);
        shownPrompts.keySet().retainAll(online);
    }

    private void updateListener(ServerPlayerEntity player) {
        var world = player.getEntityWorld();
        Session session = listeners.get(player.getUuid());
        if (session != null && session.phase == Phase.DONE) {
            listeners.remove(player.getUuid());
            session = null;
        }
        if (session != null) {
            Entity anchor = world.getEntity(session.anchor);
            Entity speaker = session.speaker == null ? null : world.getEntity(session.speaker);
            if (inRange(player, anchor, session.radius) || inRange(player, speaker, session.radius)) {
                if (inRange(player, anchor, TALK_RADIUS) || inRange(player, speaker, TALK_RADIUS)) {
                    session.radius = TALK_RADIUS;
                }
                progress(player, session);
                return;
            }
            stop(player);
        }
        if (!player.isAlive() || player.isSpectator()) {
            return;
        }
        startNearby(player);
    }

    private void startNearby(ServerPlayerEntity player) {
        player.getEntityWorld().getEntitiesByClass(MobEntity.class, player.getBoundingBox().expand(TALK_RADIUS),
                narrator -> isDialogueMob(narrator) &&
                    inRange(player, narrator, TALK_RADIUS) && canStart(narrator))
            .stream().min(Comparator.comparingDouble(player::squaredDistanceTo))
            .ifPresent(narrator -> start(player, narrator, false));
    }

    private boolean occupied(UUID id) {
        return occupiedByAnother(id, null);
    }

    private boolean occupiedByAnother(UUID id, Session except) {
        for (Session session : listeners.values()) {
            if (session != except && session.phase != Phase.DONE &&
                (id.equals(session.anchor) || id.equals(session.speaker) ||
                    session.rude && !session.manual && id.equals(partnerId(dialogueMobs.get(session.anchor))))) {
                return true;
            }
        }
        return false;
    }

    private boolean canStart(MobEntity narrator) {
        Long available = readyAt.get(narrator.getUuid());
        return !occupied(narrator.getUuid()) && (available == null || System.nanoTime() - available >= 0);
    }

    private boolean canClick(ServerPlayerEntity player, MobEntity narrator) {
        Session previous = listeners.get(player.getUuid());
        Long available = clickedAt.get(narrator.getUuid());
        return player.isAlive() && !player.isSpectator() && !occupied(narrator.getUuid()) &&
            (previous == null || previous.phase == Phase.DONE) && (available == null || System.nanoTime() - available >= 0);
    }

    private void start(ServerPlayerEntity player, MobEntity narrator, boolean manual) {
        Session session = new Session(narrator,
            Math.max(TALK_RADIUS, Math.sqrt(player.squaredDistanceTo(narrator)) + 0.1), manual);
        Voice voice;
        if (session.rude) {
            if (insults.isEmpty()) {
                return;
            }
            voice = nextInsult(narrator, session);
        } else if (narrator.getCommandTags().contains(KIND)) {
            voice = chooseLine(narrator, greetings, LAST_GREETING);
        } else {
            voice = narrator.getType() == EntityType.TURTLE ? turtleVoice : villagerVoice;
        }
        listeners.put(player.getUuid(), session);
        speak(player, session, narrator, voice);
    }

    private static Voice chooseLine(MobEntity narrator, List<Voice> lines, String tagPrefix) {
        return chooseLine(narrator, lines, tagPrefix, Set.of());
    }

    private Voice nextInsult(MobEntity narrator, Session session) {
        Voice voice = chooseLine(narrator, insults, LAST_INSULT, session.spokenInsults);
        session.spokenInsults.add(voice);
        return voice;
    }

    private static Voice chooseLine(MobEntity narrator, List<Voice> lines, String tagPrefix, Set<Voice> excluded) {
        String oldTag = narrator.getCommandTags().stream().filter(tag -> tag.startsWith(tagPrefix))
            .findFirst().orElse(null);
        int previous = -1;
        if (oldTag != null) {
            try {
                previous = Integer.parseInt(oldTag.substring(tagPrefix.length()));
            } catch (NumberFormatException ignored) {
                // Older or manually edited entity data can be replaced by a valid index.
            }
            narrator.removeCommandTag(oldTag);
        }
        var choices = new ArrayList<Integer>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            if (i != previous && !excluded.contains(lines.get(i))) {
                choices.add(i);
            }
        }
        int index = choices.isEmpty() ? previous : choices.get(narrator.getRandom().nextInt(choices.size()));
        narrator.addCommandTag(tagPrefix + index);
        return lines.get(index);
    }

    private void speak(ServerPlayerEntity owner, Session session, MobEntity speaker, Voice voice) {
        session.voice = voice;
        session.speaker = speaker.getUuid();
        session.started = System.nanoTime();
        stopWalking(speaker);
        var world = owner.getEntityWorld();
        for (ServerPlayerEntity audience : world.getServer().getPlayerManager().getPlayerList()) {
            if (near(audience, speaker, VOICE_RADIUS)) {
                audience.networkHandler.sendPacket(new PlaySoundS2CPacket(voice.sound(), SoundCategory.VOICE,
                    speaker.getX(), speaker.getEyeY(), speaker.getZ(), 1.0F, 1.0F, world.getRandom().nextLong()));
                session.hearing.add(audience.getUuid());
            }
        }
    }

    private void progress(ServerPlayerEntity owner, Session session) {
        if (session.phase == Phase.DONE) {
            return;
        }
        var world = owner.getEntityWorld();
        var server = world.getServer();
        var entity = world.getEntity(session.speaker);
        if (session.voice != null) {
            if (!(entity instanceof MobEntity current) || !isNarrator(current)) {
                finish(owner, session);
                return;
            }
            var audience = session.hearing.iterator();
            while (audience.hasNext()) {
                var recipient = server.getPlayerManager().getPlayer(audience.next());
                if (recipient == null || !near(recipient, current, VOICE_RADIUS)) {
                    if (recipient != null) {
                        stopSound(recipient, session.voice);
                    }
                    audience.remove();
                }
            }

            long elapsed = session.elapsedMs();
            if (session.voice == turtleVoice) {
                updateTurtleLook(owner, session, elapsed);
            }
            if (elapsed < session.voice.durationMs()) {
                return;
            }
            session.hearing.clear();
            session.voice = null;
            if (session.phase == Phase.FIRST && session.rude && !session.manual) {
                boolean more = session.spokenInsults.size() < Math.min(INSULTS_PER_TURN, insults.size());
                session.phase = more ? Phase.BETWEEN_INSULTS : Phase.WAITING_FOR_COMFORT;
                session.respondAt = System.nanoTime() + (more ? INSULT_GAP_NS : COMFORT_GAP_NS);
            } else {
                finish(owner, session);
                return;
            }
        }

        if (session.phase == Phase.BETWEEN_INSULTS && System.nanoTime() >= session.respondAt) {
            if (entity instanceof MobEntity rude && isNarrator(rude)) {
                session.phase = Phase.FIRST;
                speak(owner, session, rude, nextInsult(rude, session));
            } else {
                finish(owner, session);
            }
        } else if (session.phase == Phase.WAITING_FOR_COMFORT) {
            MobEntity rude = dialogueMobs.get(session.anchor);
            MobEntity kind = rude == null ? null : partner(rude);
            long now = System.nanoTime();
            if (kind == null || now >= session.respondAt + COMFORT_APPROACH_LIMIT_NS) {
                finish(owner, session);
            } else if (occupiedByAnother(kind.getUuid(), session)) {
                return;
            } else if (near(owner, kind, TALK_RADIUS)) {
                if (now >= session.respondAt) {
                    session.phase = Phase.COMFORT;
                    speak(owner, session, kind, chooseLine(kind, comforts, LAST_COMFORT));
                }
            } else if (now >= session.nextWalk) {
                walkToward(kind, owner, 0.52F);
                session.nextWalk = now + 800_000_000L;
            }
        }
    }

    private void finish(ServerPlayerEntity owner, Session session) {
        if (session.phase == Phase.DONE) {
            return;
        }
        stopVoice(owner.getEntityWorld().getServer(), session);
        stopApproach(session);
        session.phase = Phase.DONE;
    }

    private void stop(ServerPlayerEntity owner) {
        Session previous = listeners.remove(owner.getUuid());
        if (previous != null) {
            finish(owner, previous);
        }
    }

    private void stopApproach(Session session) {
        MobEntity anchor = dialogueMobs.get(session.anchor);
        if (anchor == null) {
            return;
        }
        if (session.manual) {
            long next = System.nanoTime() + MANUAL_DIALOGUE_COOLDOWN_NS;
            clickedAt.put(anchor.getUuid(), next);
            readyAt.merge(anchor.getUuid(), next, Math::max);
            return;
        }
        boolean rude = session.rude;
        long next = System.nanoTime() + (rude ? 2_000L + anchor.getRandom().nextInt(1_501)
            : 9_000L + anchor.getRandom().nextInt(4_001)) * 1_000_000L;
        readyAt.put(anchor.getUuid(), next);
        MobEntity partner = partner(anchor);
        if (partner != null) {
            readyAt.put(partner.getUuid(), rude ? next + 1_000_000_000L : next);
            if (session.phase == Phase.WAITING_FOR_COMFORT) {
                stopWalking(partner);
            }
        }
    }

    private static void look(ServerPlayerEntity player, Vec3d target) {
        if (target != null && ServerPlayNetworking.canSend(player, NarrationLook.ID)) {
            ServerPlayNetworking.send(player, new NarrationLook(target));
        }
    }

    private static void updateTurtleLook(ServerPlayerEntity player, Session session, long elapsed) {
        if (!session.lookedAtLogs && elapsed >= LOGS_CUE_MS) {
            session.lookedAtLogs = true;
            if (elapsed < DESTINATION_CUE_MS) {
                look(player, CarriedLogs.nearestCluster(player, 16));
            }
        }
        if (!session.lookedAtDestination && elapsed >= DESTINATION_CUE_MS) {
            session.lookedAtDestination = true;
            look(player, TurtleDestination.nearest(player));
        }
    }

    private static void stopVoice(MinecraftServer server, Session session) {
        if (session.voice != null) {
            for (UUID id : session.hearing) {
                ServerPlayerEntity recipient = server.getPlayerManager().getPlayer(id);
                if (recipient != null) {
                    stopSound(recipient, session.voice);
                }
            }
            session.hearing.clear();
            session.voice = null;
        }
    }

    private static void stopSound(ServerPlayerEntity player, Voice voice) {
        player.networkHandler.sendPacket(new StopSoundS2CPacket(voice.id(), SoundCategory.VOICE));
    }

    private void collectVisible(ServerPlayerEntity player, Map<Integer, Visible> visible, Set<UUID> frozen) {
        Session session = listeners.get(player.getUuid());
        if (session == null || session.phase == Phase.DONE) {
            return;
        }
        if (session.phase == Phase.BETWEEN_INSULTS || session.phase == Phase.WAITING_FOR_COMFORT) {
            frozen.add(session.anchor);
        }
        if (session.voice == null) {
            return;
        }
        var entity = player.getEntityWorld().getEntity(session.speaker);
        if (entity instanceof MobEntity speaker) {
            frozen.add(speaker.getUuid());
            String caption = session.voice.caption(session.elapsedMs());
            if (!caption.isEmpty()) {
                Visible previous = visible.get(speaker.getId());
                if (previous == null || session.started > previous.started()) {
                    visible.put(speaker.getId(), new Visible(speaker, caption, session.started));
                }
            }
        }
    }

    private void updateAudience(ServerPlayerEntity player, Map<Integer, Visible> visible) {
        if (!ServerPlayNetworking.canSend(player, NarrationCaption.ID)) {
            return;
        }
        var next = new HashMap<Integer, String>();
        for (var entry : visible.entrySet()) {
            if (near(player, entry.getValue().speaker(), CAPTION_RADIUS)) {
                next.put(entry.getKey(), entry.getValue().caption());
            }
        }
        var previous = displayed.getOrDefault(player.getUuid(), Map.of());
        for (int id : previous.keySet()) {
            if (!next.containsKey(id)) {
                ServerPlayNetworking.send(player, new NarrationCaption(id, ""));
            }
        }
        next.forEach((id, text) -> {
            if (!text.equals(previous.get(id))) {
                ServerPlayNetworking.send(player, new NarrationCaption(id, text));
            }
        });
        if (next.isEmpty()) {
            displayed.remove(player.getUuid());
        } else {
            displayed.put(player.getUuid(), next);
        }
    }

    private void updatePrompts(ServerPlayerEntity player) {
        if (!ServerPlayNetworking.canSend(player, NarrationPrompts.ID)) {
            return;
        }
        List<Integer> next = stationaryMobs.values().stream()
            .filter(mob -> inRange(player, mob, TALK_RADIUS) && canClick(player, mob))
            .sorted(Comparator.comparingDouble(player::squaredDistanceTo)).limit(NarrationPrompts.LIMIT)
            .map(MobEntity::getId).sorted().toList();
        if (!next.equals(shownPrompts.getOrDefault(player.getUuid(), List.of()))) {
            ServerPlayNetworking.send(player, new NarrationPrompts(next));
            if (next.isEmpty()) {
                shownPrompts.remove(player.getUuid());
            } else {
                shownPrompts.put(player.getUuid(), next);
            }
        }
    }

    private void guideWalkers(List<ServerPlayerEntity> players) {
        linkPairs();
        for (MobEntity mob : dialogueMobs.values()) {
            if (!mob.isAlive() || occupied(mob.getUuid())) {
                walkTargets.remove(mob.getUuid());
                continue;
            }
            MobEntity partner = partner(mob);
            ServerPlayerEntity candidate = null;
            if (canStart(mob)) {
                candidate = players.stream().filter(player -> player.isAlive() && !player.isSpectator() &&
                        near(player, mob, APPROACH_RADIUS) && !listeners.containsKey(player.getUuid()) &&
                        (partner == null || near(player, partner, 20)))
                    .min(Comparator.comparingDouble(mob::squaredDistanceTo)).orElse(null);
            }
            if (candidate != null && !near(candidate, mob, TALK_RADIUS)) {
                walkToward(mob, candidate, mob.getCommandTags().contains(RUDE) ? 0.53F : 0.45F);
                walkTargets.put(mob.getUuid(), candidate.getUuid());
            } else if (walkTargets.remove(mob.getUuid()) != null) {
                stopWalking(mob);
            } else if (candidate == null && partner != null && mob.getCommandTags().contains(KIND) &&
                !occupied(partner.getUuid()) && mob.squaredDistanceTo(partner) > 14 * 14) {
                walkToward(mob, partner, 0.47F);
            }
        }
    }

    private static void walkToward(MobEntity mob, Entity target, float speed) {
        mob.getBrain().remember(MemoryModuleType.WALK_TARGET, new WalkTarget(target, speed, 2), 50);
        mob.getNavigation().startMovingTo(target, speed);
    }

    private static void stopWalking(MobEntity mob) {
        mob.getBrain().forget(MemoryModuleType.WALK_TARGET);
        mob.getNavigation().stop();
    }

    private void linkPairs() {
        for (MobEntity rude : dialogueMobs.values()) {
            if (!rude.isAlive() || !rude.getCommandTags().contains(RUDE) || partnerId(rude) != null) {
                continue;
            }
            MobEntity kind = dialogueMobs.values().stream()
                .filter(candidate -> candidate.isAlive() && candidate.getEntityWorld() == rude.getEntityWorld() &&
                    candidate.getCommandTags().contains(KIND) && partnerId(candidate) == null &&
                    candidate.squaredDistanceTo(rude) <= 25 * 25)
                .min(Comparator.comparingDouble(rude::squaredDistanceTo)).orElse(null);
            if (kind != null) {
                rude.addCommandTag(PARTNER + kind.getUuid());
                kind.addCommandTag(PARTNER + rude.getUuid());
            }
        }
    }

    private MobEntity partner(MobEntity mob) {
        MobEntity result = dialogueMobs.get(partnerId(mob));
        return result != null && result.isAlive() && result.getEntityWorld() == mob.getEntityWorld() ? result : null;
    }

    private static UUID partnerId(MobEntity mob) {
        if (mob != null) {
            for (String tag : mob.getCommandTags()) {
                if (tag.startsWith(PARTNER)) {
                    try {
                        return UUID.fromString(tag.substring(PARTNER.length()));
                    } catch (IllegalArgumentException ignored) {
                        return null;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isDialogueMob(MobEntity mob) {
        return mob.getCommandTags().contains(RUDE) || mob.getCommandTags().contains(KIND);
    }

    private static boolean isNarrator(MobEntity narrator) {
        return narrator.isAlive() && narrator.getCommandTags().contains(TAG) &&
            (narrator.getType() == EntityType.VILLAGER || narrator.getType() == EntityType.TURTLE);
    }

    static boolean isStationaryNarrator(Entity entity) {
        return entity instanceof MobEntity narrator && isNarrator(narrator) && !isDialogueMob(narrator);
    }

    private static void configureMovement(MobEntity narrator) {
        if (isStationaryNarrator(narrator)) {
            narrator.setAiDisabled(true);
            narrator.setNoGravity(true);
            narrator.setVelocity(Vec3d.ZERO);
        } else if (narrator.addCommandTag(WALKABLE)) {
            narrator.setAiDisabled(false);
        }
    }

    private static boolean near(ServerPlayerEntity player, MobEntity speaker, double radius) {
        return player.getEntityWorld() == speaker.getEntityWorld() &&
            player.squaredDistanceTo(speaker) <= radius * radius;
    }

    private static boolean inRange(ServerPlayerEntity player, Entity entity, double radius) {
        return entity instanceof MobEntity narrator && player.isAlive() && !player.isSpectator() &&
            isNarrator(narrator) && near(player, narrator, radius);
    }
}
