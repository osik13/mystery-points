package io.github.osik13.mysterypoints;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class PointLedger {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private Map<UUID, Integer> scores = new HashMap<>();

    PointLedger(Path file) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                Map<UUID, Integer> saved = JSON.fromJson(reader, new TypeToken<Map<UUID, Integer>>() {});
                if (saved == null || saved.values().stream().anyMatch(score -> score == null || score < 0)) {
                    throw new IOException("Invalid points file: " + file);
                }
                scores = saved;
            }
        }
    }

    int get(UUID player) {
        return scores.getOrDefault(player, 0);
    }

    int award(UUID player) throws IOException {
        int points = Math.incrementExact(get(player));
        Map<UUID, Integer> updated = new HashMap<>(scores);
        updated.put(player, points);
        save(updated);
        return points;
    }

    void reset(UUID player) throws IOException {
        if (scores.containsKey(player)) {
            Map<UUID, Integer> updated = new HashMap<>(scores);
            updated.remove(player);
            save(updated);
        }
    }

    void resetAll() throws IOException {
        if (!scores.isEmpty()) {
            save(new HashMap<>());
        }
    }

    private void save(Map<UUID, Integer> updated) throws IOException {
        Path temporary = Files.createTempFile(file.getParent(), "mystery-points-", ".tmp");
        try {
            Files.writeString(temporary, JSON.toJson(updated));
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
        scores = updated;
    }
}
