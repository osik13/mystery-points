package io.github.osik13.mysterypoints;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class Directors {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;
    private final Map<UUID, Entry> known;

    record Entry(String name, UUID target, String label) {}
    record ListedPlayer(UUID id, String name, UUID target) {}
    private record CachedProfile(UUID uuid, String name) {}
    private record Saved(Map<UUID, Entry> players) {}

    Directors(Path file, Path userCache) throws IOException {
        this.file = file;
        if (Files.exists(file)) {
            Saved saved = JSON.fromJson(Files.readString(file), Saved.class);
            if (saved == null || saved.players() == null) {
                throw new IOException("Invalid Mystery Points player history: " + file);
            }
            known = new HashMap<>(saved.players());
        } else {
            known = new HashMap<>();
        }
        if (Files.isRegularFile(userCache)) {
            try {
                CachedProfile[] cached = JSON.fromJson(Files.readString(userCache), CachedProfile[].class);
                if (cached != null) {
                    for (CachedProfile profile : cached) {
                        if (profile != null && profile.uuid() != null && profile.name() != null) {
                            known.putIfAbsent(profile.uuid(), new Entry(profile.name(), null, null));
                        }
                    }
                }
            } catch (IOException | RuntimeException error) {
                MysteryPoints.LOGGER.warn("Could not import cached player names", error);
            }
        }
        save();
    }

    void remember(UUID id, String name) throws IOException {
        Entry previous = known.get(id);
        if (previous != null && previous.name().equals(name)) {
            return;
        }
        update(id, new Entry(name, previous == null ? null : previous.target(), previous == null ? null : previous.label()));
    }

    boolean assign(UUID actor, UUID target) throws IOException {
        Entry previous = known.get(actor);
        if (previous == null) {
            return false;
        }
        update(actor, new Entry(previous.name(), target, previous.label()));
        return true;
    }

    UUID target(UUID actor) {
        Entry entry = known.get(actor);
        return entry == null ? null : entry.target();
    }

    String label(UUID id) {
        Entry entry = known.get(id);
        return entry == null ? null : entry.label();
    }

    void setLabel(UUID id, String name, String label) throws IOException {
        update(id, new Entry(name, target(id), label.isEmpty() ? null : label));
    }

    List<ListedPlayer> players() {
        return known.entrySet().stream()
            .map(entry -> new ListedPlayer(entry.getKey(), entry.getValue().name(), entry.getValue().target()))
            .sorted(Comparator.comparing(ListedPlayer::name, String.CASE_INSENSITIVE_ORDER).thenComparing(ListedPlayer::id))
            .toList();
    }

    private void update(UUID id, Entry entry) throws IOException {
        Entry previous = known.put(id, entry);
        try {
            save();
        } catch (IOException error) {
            if (previous == null) {
                known.remove(id);
            } else {
                known.put(id, previous);
            }
            throw error;
        }
    }

    private void save() throws IOException {
        Path temporary = Files.createTempFile(file.getParent(), "mystery-directors-", ".tmp");
        try {
            Files.writeString(temporary, JSON.toJson(new Saved(known)));
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
