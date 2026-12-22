package io.github.osik13.mysterypoints;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MysteryPoints implements ModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("mystery_points");
    private PointLedger scores;
    private Directors directors;
    private WebPanel panel;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(PointsPayload.ID, PointsPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(NarrationCaption.ID, NarrationCaption.CODEC);
        PayloadTypeRegistry.playS2C().register(NarrationLook.ID, NarrationLook.CODEC);
        PayloadTypeRegistry.playS2C().register(NarrationPrompts.ID, NarrationPrompts.CODEC);
        PointsRod.register(this::useRod);
        new CarriedLogs().register();
        TurtleDestination.register();
        new TalkingVillagers().register();
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (panel != null) {
                panel.close();
                panel = null;
            }
            scores = null;
            directors = null;
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (scores != null) {
                var player = handler.getPlayer();
                if (directors != null) {
                    try {
                        directors.remember(player.getUuid(), player.getName().getString());
                    } catch (IOException error) {
                        LOGGER.error("Could not save player in Mystery Points history", error);
                    }
                    restoreLabel(player);
                }
                sync(player, scores.get(player.getUuid()));
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> restoreLabel(player));
    }

    private void start(MinecraftServer server) {
        Path file = server.getSavePath(WorldSavePath.ROOT).resolve("mystery-points.json");
        try {
            scores = new PointLedger(file);
            directors = new Directors(file.resolveSibling("mystery-points-players.json"), Path.of("usercache.json"));
            if (server.isDedicated()) {
                panel = WebPanel.start(
                    FabricLoader.getInstance().getConfigDir(),
                    server,
                    () -> onlinePlayers(server),
                    selected -> {
                        var player = selected == null ? null : server.getPlayerManager().getPlayer(selected);
                        return new WebPanel.PageState(onlinePlayers(server), directors.players(),
                            player == null ? null : InventoryView.from(player));
                    },
                    (actor, target) -> {
                        var player = server.getPlayerManager().getPlayer(target);
                        return player != null && directors.assign(actor, target);
                    },
                    (id, label) -> {
                        var player = server.getPlayerManager().getPlayer(id);
                        if (player == null) {
                            return false;
                        }
                        directors.setLabel(id, player.getName().getString(), label);
                        player.setCustomName(label.isEmpty() ? null : Text.literal(label));
                        return true;
                    },
                    id -> changeScore(server, id, true),
                    id -> changeScore(server, id, false),
                    () -> {
                        var cleared = directors.resetLabels(null, scores::resetAll);
                        for (var player : server.getPlayerManager().getPlayerList()) {
                            if (cleared.contains(player.getUuid())) {
                                player.setCustomName(null);
                            }
                            sync(player, 0);
                        }
                        return null;
                    }
                );
            }
        } catch (IOException | RuntimeException error) {
            LOGGER.error("Could not start Mystery Points", error);
        }
    }

    private List<WebPanel.OnlinePlayer> onlinePlayers(MinecraftServer server) {
        return server.getPlayerManager().getPlayerList().stream()
            .map(player -> online(player, scores.get(player.getUuid())))
            .sorted(Comparator.comparing(WebPanel.OnlinePlayer::name, String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    private void useRod(ServerPlayerEntity actor) {
        UUID target = directors == null ? null : directors.target(actor.getUuid());
        if (target == null) {
            actor.sendMessage(Text.literal("Выбери свой ник и получателя на сайте."), true);
            return;
        }
        try {
            WebPanel.OnlinePlayer updated = changeScore(actor.getEntityWorld().getServer(), target, true);
            String message = updated == null ? "Выбранный игрок вышел с сервера."
                : updated.name() + " получает +1. Всего " + updated.points() + ".";
            actor.sendMessage(Text.literal(message), true);
        } catch (IOException error) {
            LOGGER.error("Could not award points from the Mystery Points rod", error);
            actor.sendMessage(Text.literal("Баллы не сохранены. Попробуй снова."), true);
        }
    }

    private WebPanel.OnlinePlayer changeScore(MinecraftServer server, UUID id, boolean award) throws IOException {
        ServerPlayerEntity player = server.getPlayerManager().getPlayer(id);
        if (player == null) {
            return null;
        }

        int points = 0;
        if (award) {
            points = scores.award(id);
        } else {
            if (directors.resetLabels(id, () -> scores.reset(id)).contains(id)) {
                player.setCustomName(null);
            }
        }
        sync(player, points);
        return online(player, points);
    }

    private WebPanel.OnlinePlayer online(ServerPlayerEntity player, int points) {
        String label = directors == null ? null : directors.storedLabel(player.getUuid());
        return new WebPanel.OnlinePlayer(player.getUuid().toString(), player.getName().getString(), points,
            label == null || label.isEmpty() ? null : label);
    }

    private void restoreLabel(ServerPlayerEntity player) {
        String label = directors == null ? null : directors.storedLabel(player.getUuid());
        if (label != null) {
            player.setCustomName(label.isEmpty() ? null : Text.literal(label));
        }
    }

    private static void sync(ServerPlayerEntity player, int points) {
        if (ServerPlayNetworking.canSend(player, PointsPayload.ID)) {
            ServerPlayNetworking.send(player, new PointsPayload(points));
        }
    }
}
