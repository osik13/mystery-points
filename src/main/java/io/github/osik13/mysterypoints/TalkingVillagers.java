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
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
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
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

final class TalkingVillagers {
    private static final String TAG = "mystery_points_narrator";
    private static final String RUDE = "mystery_points_villager_1";
    private static final String KIND = "mystery_points_villager_2";
    private static final String PARTNER = "mystery_points_partner_";
    private static final double RADIUS = 2.0;
    private static final double AUDIENCE_RADIUS = 5.0;
    private static final Gson JSON = new Gson();
    private final Map<UUID, Session> listeners = new HashMap<>();
    private final Map<UUID, Map<Integer, String>> displayed = new HashMap<>();
    private final Map<UUID, MobEntity> dialogueMobs = new HashMap<>();
    private final Voice villagerVoice = Voice.load("villager_voice", 8620);
    private final Voice turtleVoice = Voice.load("turtle_voice", 8960);
    private final Voice greeting = Voice.load("dialogue_1_1", 1520);
    private final List<Line> dialogue = loadDialogue();

    private record Cue(long startMs, long endMs, String text) {}
    private record CueSheet(long durationMs, List<Cue> cues) {}
    private record RawLine(int role, String clip, boolean rude, boolean requiresRude) {}
    private record DialogueSheet(List<RawLine> turns) {}
    private record Line(int role, Voice voice, boolean rude, boolean requiresRude) {}
    private record Step(UUID speaker, Voice voice, boolean rude, boolean requiresRude) {}
    private record Visible(MobEntity speaker, String caption, long started) {}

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
            return new Voice(id, RegistryEntry.of(SoundEvent.of(id)), cues, duration);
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
        final List<Step> script;
        final boolean clicked;
        final long created = System.nanoTime();
        long started;
        int next;
        Step current;
        double radius;
        boolean heardRudeness;
        boolean looked;
        boolean incompletePair;

        Session(MobEntity narrator, List<Step> script, double radius, boolean clicked) {
            this.anchor = narrator.getUuid();
            this.script = script;
            this.radius = radius;
            this.clicked = clicked;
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

    private static List<Line> loadDialogue() {
        DialogueSheet sheet = read("dialogue", DialogueSheet.class);
        return sheet == null || sheet.turns() == null ? List.of() : sheet.turns().stream()
            .map(turn -> new Line(turn.role(), Voice.load(turn.clip(), 1500), turn.rude(), turn.requiresRude()))
            .toList();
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
                Session previous = listeners.get(listener.getUuid());
                boolean waitingForAnswer = narrator.getCommandTags().contains(KIND) && previous != null &&
                    previous.current != null && previous.current.rude() && narrator.getUuid().equals(partnerId(
                        dialogueMobs.get(previous.current.speaker())));
                if (!waitingForAnswer && (previous == null || !previous.clicked ||
                    !previous.anchor.equals(narrator.getUuid()) || System.nanoTime() - previous.created >= 125_000_000)) {
                    stop(listener);
                    start(listener, narrator, Math.max(RADIUS, Math.sqrt(listener.squaredDistanceTo(narrator)) + 0.1), true);
                }
            }
            return ActionResult.SUCCESS;
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, world) -> {
            if (entity instanceof MobEntity mob && isDialogueMob(mob)) {
                dialogueMobs.put(mob.getUuid(), mob);
            }
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> dialogueMobs.remove(entity.getUuid()));
        ServerTickEvents.END_SERVER_TICK.register(this::update);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            listeners.clear();
            displayed.clear();
            dialogueMobs.clear();
        });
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
            narrator.setAiDisabled(true);
            narrator.setSilent(true);
            narrator.setInvulnerable(true);
        } else {
            narrator.addCommandTag(role);
        }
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
        if (server.getTicks() % 10 == 0) {
            followPartners();
        }
        var online = new HashSet<UUID>();
        var visible = new HashMap<Integer, Visible>();
        var players = server.getPlayerManager().getPlayerList();
        for (ServerPlayerEntity player : players) {
            online.add(player.getUuid());
            updateListener(player);
            collectVisible(player, visible);
        }
        for (ServerPlayerEntity player : players) {
            updateAudience(player, visible);
        }
        listeners.keySet().retainAll(online);
        displayed.keySet().retainAll(online);
    }

    private void updateListener(ServerPlayerEntity player) {
        Session session = listeners.get(player.getUuid());
        var world = player.getEntityWorld();
        if (session != null) {
            var anchor = world.getEntity(session.anchor);
            var speaker = session.current == null ? null : world.getEntity(session.current.speaker());
            if (inRange(player, anchor, session.radius) || inRange(player, speaker, session.radius)) {
                if (inRange(player, anchor, RADIUS) || inRange(player, speaker, RADIUS)) {
                    session.radius = RADIUS;
                }
                progress(player, session);
                return;
            }
            stop(player);
        }
        if (!player.isAlive() || player.isSpectator()) {
            return;
        }
        world.getEntitiesByClass(MobEntity.class, player.getBoundingBox().expand(RADIUS),
                narrator -> inRange(player, narrator, RADIUS))
            .stream().min(Comparator.comparingDouble(player::squaredDistanceTo))
            .ifPresent(narrator -> start(player, narrator, RADIUS, false));
    }

    private void start(ServerPlayerEntity player, MobEntity narrator, double radius, boolean clicked) {
        List<Step> script = new ArrayList<>();
        boolean incompletePair = false;
        if (narrator.getCommandTags().contains(KIND)) {
            script.add(new Step(narrator.getUuid(), greeting, false, false));
        } else if (narrator.getCommandTags().contains(RUDE)) {
            MobEntity partner = partner(narrator);
            incompletePair = partner == null;
            appendDialogue(script, narrator, partner, 0);
        } else {
            Voice voice = narrator.getType() == EntityType.TURTLE ? turtleVoice : villagerVoice;
            script.add(new Step(narrator.getUuid(), voice, false, false));
        }
        Session session = new Session(narrator, script, radius, clicked);
        session.incompletePair = incompletePair;
        listeners.put(player.getUuid(), session);
        advance(player, session);
    }

    private void progress(ServerPlayerEntity player, Session session) {
        if (session.current == null) {
            return;
        }
        long elapsed = session.elapsedMs();
        if (session.current.voice() == turtleVoice && elapsed >= 5140 && elapsed <= 7550 && !session.looked &&
            ServerPlayNetworking.canSend(player, NarrationLook.ID)) {
            BlockPos log = CarriedLogs.nearestPlaced(player, 5.0);
            if (log != null) {
                session.looked = true;
                ServerPlayNetworking.send(player, new NarrationLook(log));
            }
        }
        if (elapsed >= session.current.voice().durationMs() + 380) {
            if (session.current.rude()) {
                session.heardRudeness = true;
            }
            if (session.incompletePair) {
                MobEntity rude = dialogueMobs.get(session.anchor);
                MobEntity kind = rude == null ? null : partner(rude);
                if (kind != null) {
                    appendDialogue(session.script, rude, kind, 1);
                    session.incompletePair = false;
                }
            }
            advance(player, session);
        }
    }

    private void appendDialogue(List<Step> script, MobEntity rude, MobEntity kind, int from) {
        int end = kind == null ? Math.min(1, dialogue.size()) : dialogue.size();
        for (int i = from; i < end; i++) {
            Line line = dialogue.get(i);
            MobEntity speaker = line.role() == 1 ? rude : kind;
            if (speaker != null) {
                script.add(new Step(speaker.getUuid(), line.voice(), line.rude(), line.requiresRude()));
            }
        }
    }

    private static void advance(ServerPlayerEntity player, Session session) {
        session.current = null;
        var world = player.getEntityWorld();
        while (session.next < session.script.size()) {
            Step step = session.script.get(session.next++);
            if (step.requiresRude() && !session.heardRudeness) {
                continue;
            }
            if (!(world.getEntity(step.speaker()) instanceof MobEntity speaker) || !isNarrator(speaker)) {
                continue;
            }
            if (step.requiresRude()) {
                session.heardRudeness = false;
            }
            session.current = step;
            session.started = System.nanoTime();
            player.networkHandler.sendPacket(new PlaySoundS2CPacket(step.voice().sound(), SoundCategory.VOICE,
                speaker.getX(), speaker.getEyeY(), speaker.getZ(), 1.0F, 1.0F, world.getRandom().nextLong()));
            return;
        }
    }

    private void stop(ServerPlayerEntity player) {
        Session previous = listeners.remove(player.getUuid());
        if (previous != null && previous.current != null) {
            player.networkHandler.sendPacket(new StopSoundS2CPacket(previous.current.voice().id(), SoundCategory.VOICE));
        }
    }

    private void collectVisible(ServerPlayerEntity player, Map<Integer, Visible> visible) {
        Session session = listeners.get(player.getUuid());
        if (session == null || session.current == null) {
            return;
        }
        var entity = player.getEntityWorld().getEntity(session.current.speaker());
        String caption = session.current.voice().caption(session.elapsedMs());
        if (entity instanceof MobEntity speaker && !caption.isEmpty()) {
            Visible previous = visible.get(speaker.getId());
            if (previous == null || session.started > previous.started()) {
                visible.put(speaker.getId(), new Visible(speaker, caption, session.started));
            }
        }
    }

    private void updateAudience(ServerPlayerEntity player, Map<Integer, Visible> visible) {
        if (!ServerPlayNetworking.canSend(player, NarrationCaption.ID)) {
            return;
        }
        var next = new HashMap<Integer, String>();
        for (var entry : visible.entrySet()) {
            MobEntity speaker = entry.getValue().speaker();
            if (player.getEntityWorld() == speaker.getEntityWorld() &&
                player.squaredDistanceTo(speaker) <= AUDIENCE_RADIUS * AUDIENCE_RADIUS) {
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

    private void followPartners() {
        for (MobEntity leader : dialogueMobs.values()) {
            if (!leader.isAlive() || !leader.getCommandTags().contains(RUDE)) {
                continue;
            }
            MobEntity follower = partner(leader);
            if (follower == null && partnerId(leader) == null) {
                follower = dialogueMobs.values().stream()
                    .filter(candidate -> candidate.isAlive() && candidate.getEntityWorld() == leader.getEntityWorld() &&
                        candidate.getCommandTags().contains(KIND) && partnerId(candidate) == null &&
                        candidate.squaredDistanceTo(leader) <= 25 * 25)
                    .min(Comparator.comparingDouble(leader::squaredDistanceTo)).orElse(null);
                if (follower != null) {
                    leader.addCommandTag(PARTNER + follower.getUuid());
                    follower.addCommandTag(PARTNER + leader.getUuid());
                }
            }
            if (follower != null && follower.squaredDistanceTo(leader) > 5 * 5) {
                if (follower.squaredDistanceTo(leader) > 23 * 23 && bringTogether(leader, follower)) {
                    continue;
                }
                follower.getNavigation().startMovingTo(leader, 0.65);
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

    private static boolean bringTogether(MobEntity leader, MobEntity follower) {
        var world = leader.getEntityWorld();
        for (BlockPos pos : BlockPos.iterateOutwards(leader.getBlockPos(), 3, 1, 3)) {
            if (pos.getManhattanDistance(leader.getBlockPos()) < 2 ||
                !world.getBlockState(pos.down()).isSolidBlock(world, pos.down()) ||
                !world.getFluidState(pos).isEmpty()) {
                continue;
            }
            Vec3d landing = Vec3d.ofBottomCenter(pos);
            if (world.isSpaceEmpty(follower, follower.getBoundingBox().offset(landing.subtract(follower.getEntityPos())))) {
                follower.getNavigation().stop();
                follower.requestTeleport(landing.x, landing.y, landing.z);
                return true;
            }
        }
        return false;
    }

    private static boolean isDialogueMob(MobEntity mob) {
        return mob.getCommandTags().contains(RUDE) || mob.getCommandTags().contains(KIND);
    }

    private static boolean isNarrator(MobEntity narrator) {
        return narrator.isAlive() && narrator.getCommandTags().contains(TAG) &&
            (narrator.getType() == EntityType.VILLAGER || narrator.getType() == EntityType.TURTLE);
    }

    private static boolean inRange(ServerPlayerEntity player, net.minecraft.entity.Entity entity, double radius) {
        return entity instanceof MobEntity narrator && player.isAlive() && !player.isSpectator() &&
            isNarrator(narrator) && player.squaredDistanceTo(narrator) <= radius * radius;
    }
}
