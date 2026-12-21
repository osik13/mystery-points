package io.github.osik13.mysterypoints;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

final class ItemSprites implements AutoCloseable {
    private static final String ASSETS = "assets/minecraft/";
    private final ZipFile client;
    private final Map<String, Optional<byte[]>> cache = new ConcurrentHashMap<>();

    ItemSprites(Path jar) throws IOException {
        client = new ZipFile(jar.toFile());
        if (client.getEntry(ASSETS + "textures/item/apple.png") == null) {
            client.close();
            throw new IOException("The configured JAR does not contain Minecraft item textures");
        }
    }

    byte[] get(String item) {
        if (!item.matches("[a-z0-9_.-]{1,100}") || client.getEntry(ASSETS + "items/" + item + ".json") == null) {
            return null;
        }
        return cache.computeIfAbsent(item, this::read).orElse(null);
    }

    private Optional<byte[]> read(String item) {
        try {
            String texture = "item/" + item;
            if (client.getEntry(ASSETS + "textures/" + texture + ".png") == null) {
                var definition = json("items/" + item);
                texture = modelTexture(modelName(definition), 6);
            }
            if (texture == null) {
                texture = "block/" + item;
            }
            var entry = client.getEntry(ASSETS + "textures/" + texture + ".png");
            if (entry == null) {
                return Optional.empty();
            }
            try (var input = client.getInputStream(entry)) {
                byte[] original = input.readAllBytes();
                if (client.getEntry(entry.getName() + ".mcmeta") == null) {
                    return Optional.of(original);
                }
                BufferedImage strip = ImageIO.read(new java.io.ByteArrayInputStream(original));
                if (strip == null || strip.getHeight() <= strip.getWidth()) {
                    return Optional.of(original);
                }
                var first = new ByteArrayOutputStream();
                ImageIO.write(strip.getSubimage(0, 0, strip.getWidth(), strip.getWidth()), "png", first);
                return Optional.of(first.toByteArray());
            }
        } catch (IOException | RuntimeException error) {
            return Optional.empty();
        }
    }

    private static String modelName(JsonElement node) {
        if (node == null || node.isJsonNull()) {
            return null;
        }
        if (node.isJsonObject()) {
            var object = node.getAsJsonObject();
            var model = string(object, "model");
            if (model != null) {
                return model;
            }
            for (var entry : object.entrySet()) {
                String found = modelName(entry.getValue());
                if (found != null) {
                    return found;
                }
            }
        } else if (node.isJsonArray()) {
            for (var element : node.getAsJsonArray()) {
                String found = modelName(element);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private String modelTexture(String id, int remaining) throws IOException {
        String path = vanillaPath(id);
        if (path == null || remaining == 0) {
            return null;
        }
        var model = json("models/" + path);
        if (model == null) {
            return null;
        }
        var textures = model.get("textures");
        if (textures != null && textures.isJsonObject()) {
            var object = textures.getAsJsonObject();
            for (String key : new String[] {"layer0", "all", "side", "front", "top", "particle"}) {
                String texture = vanillaPath(string(object, key));
                if (texture != null) {
                    return texture;
                }
            }
            for (String key : object.keySet()) {
                String texture = vanillaPath(string(object, key));
                if (texture != null) {
                    return texture;
                }
            }
        }
        return modelTexture(string(model, "parent"), remaining - 1);
    }

    private JsonObject json(String path) throws IOException {
        var entry = client.getEntry(ASSETS + path + ".json");
        if (entry == null) {
            return null;
        }
        try (var reader = new InputStreamReader(client.getInputStream(entry), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static String string(JsonObject object, String key) {
        var value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
            ? value.getAsString() : null;
    }

    private static String vanillaPath(String id) {
        if (id == null) {
            return null;
        }
        String path = id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
        return path.matches("[a-z0-9_/-]+") ? path : null;
    }

    @Override
    public void close() throws IOException {
        client.close();
    }
}
