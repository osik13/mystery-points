package io.github.osik13.mysterypoints;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class MysteryPoints implements ModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("mystery_points");
    private PointLedger scores;
    private WebPanel panel;

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(PointsPayload.ID, PointsPayload.CODEC);
        ServerLifecycleEvents.SERVER_STARTED.register(this::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (panel != null) {
                panel.close();
                panel = null;
            }
            scores = null;
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (scores != null) {
                var player = handler.getPlayer();
                sync(player, scores.get(player.getUuid()));
            }
        });
    }

    private void start(MinecraftServer server) {
        Path file = server.getSavePath(WorldSavePath.ROOT).resolve("mystery-points.json");
        try {
            scores = new PointLedger(file);
            if (server.isDedicated()) {
                panel = WebPanel.start(
                    FabricLoader.getInstance().getConfigDir(),
                    server,
                    () -> server.getPlayerManager().getPlayerList().stream()
                        .map(player -> online(player, scores.get(player.getUuid())))
                        .sorted(Comparator.comparing(WebPanel.OnlinePlayer::name, String.CASE_INSENSITIVE_ORDER))
                        .toList(),
                    id -> changeScore(server, id, true),
                    id -> changeScore(server, id, false),
                    () -> {
                        scores.resetAll();
                        server.getPlayerManager().getPlayerList().forEach(player -> sync(player, 0));
                        return null;
                    }
                );
            }
        } catch (IOException | RuntimeException error) {
            LOGGER.error("Could not start Mystery Points", error);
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
            scores.reset(id);
        }
        sync(player, points);
        return online(player, points);
    }

    private static WebPanel.OnlinePlayer online(ServerPlayerEntity player, int points) {
        return new WebPanel.OnlinePlayer(player.getUuid().toString(), player.getName().getString(), points);
    }

    private static void sync(ServerPlayerEntity player, int points) {
        if (ServerPlayNetworking.canSend(player, PointsPayload.ID)) {
            ServerPlayNetworking.send(player, new PointsPayload(points));
        }
    }
}
