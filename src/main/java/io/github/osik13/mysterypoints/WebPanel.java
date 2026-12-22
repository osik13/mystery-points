package io.github.osik13.mysterypoints;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

final class WebPanel implements AutoCloseable {
    private static final Gson JSON = new Gson();
    private static final int LABEL_LIMIT = 80;
    private final HttpServer http;
    private final ThreadPoolExecutor workers;
    private final String base;
    private final Executor game;
    private final Supplier<List<OnlinePlayer>> players;
    private final StateReader state;
    private final TargetWriter assign;
    private final LabelWriter label;
    private final PlayerMutation award;
    private final PlayerMutation reset;
    private final Callable<Void> resetAll;
    private final ItemSprites sprites;

    record OnlinePlayer(String id, String name, int points, String label) {}
    record PageState(List<OnlinePlayer> online, List<Directors.ListedPlayer> directors, InventoryView inventory) {}

    @FunctionalInterface
    interface StateReader {
        PageState read(UUID selected);
    }

    @FunctionalInterface
    interface TargetWriter {
        boolean assign(UUID actor, UUID target) throws IOException;
    }

    @FunctionalInterface
    interface LabelWriter {
        boolean save(UUID id, String label) throws IOException;
    }

    @FunctionalInterface
    interface PlayerMutation {
        OnlinePlayer apply(UUID id) throws IOException;
    }

    static WebPanel start(Path directory, Executor game, Supplier<List<OnlinePlayer>> players,
                          StateReader state, TargetWriter assign, LabelWriter label, PlayerMutation award, PlayerMutation reset,
                          Callable<Void> resetAll) throws IOException {
        Files.createDirectories(directory);
        Path path = directory.resolve("mystery-points.properties");
        Properties config = new Properties();
        if (Files.exists(path)) {
            try (var reader = Files.newBufferedReader(path)) {
                config.load(reader);
            }
        } else {
            byte[] random = new byte[24];
            new SecureRandom().nextBytes(random);
            config.setProperty("link-key", Base64.getUrlEncoder().withoutPadding().encodeToString(random));
            config.setProperty("port", "8776");
            try (var writer = Files.newBufferedWriter(path)) {
                config.store(writer, "Mystery Points web settings. Share the complete panel link with your hosts.");
            }
        }

        String key = config.getProperty("link-key", "");
        if (!key.matches("[A-Za-z0-9_-]{32,64}")) {
            throw new IOException("Invalid link-key in " + path);
        }
        int port = Integer.parseInt(config.getProperty("port", "8776"));
        if (port < 1 || port > 65535) {
            throw new IOException("Invalid port in " + path);
        }
        String clientJar = config.getProperty("item-textures-jar", "").strip();
        ItemSprites sprites = null;
        if (!clientJar.isEmpty()) {
            try {
                sprites = new ItemSprites(Path.of(clientJar));
            } catch (IOException | RuntimeException error) {
                MysteryPoints.LOGGER.warn("Could not open Minecraft inventory textures", error);
            }
        }
        WebPanel panel;
        try {
            panel = new WebPanel(port, key, game, players, state, assign, label, award, reset, resetAll, sprites);
        } catch (IOException | RuntimeException error) {
            if (sprites != null) {
                try {
                    sprites.close();
                } catch (IOException closeError) {
                    error.addSuppressed(closeError);
                }
            }
            throw error;
        }
        panel.http.start();
        MysteryPoints.LOGGER.info("Mystery Points web panel listening on 127.0.0.1:{} (link key in {})", port, path);
        return panel;
    }

    private WebPanel(int port, String key, Executor game, Supplier<List<OnlinePlayer>> players,
                     StateReader state, TargetWriter assign, LabelWriter label, PlayerMutation award, PlayerMutation reset,
                     Callable<Void> resetAll, ItemSprites sprites) throws IOException {
        this.base = "/" + key;
        this.game = game;
        this.players = players;
        this.state = state;
        this.assign = assign;
        this.label = label;
        this.award = award;
        this.reset = reset;
        this.resetAll = resetAll;
        this.sprites = sprites;
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
        workers = new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(32),
            Thread.ofVirtual().name("mystery-points-http-", 0).factory());
        http.setExecutor(workers);
        http.createContext("/", this::handle);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var headers = exchange.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("Referrer-Policy", "no-referrer");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Content-Security-Policy",
                "default-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'");
            String path = exchange.getRequestURI().getRawPath();
            if (path.equals(base) && exchange.getRequestMethod().equals("GET")) {
                headers.set("Location", base + "/");
                exchange.sendResponseHeaders(308, -1);
                return;
            }
            if (!path.startsWith(base + "/")) {
                error(exchange, 404, "Страница не найдена.");
                return;
            }

            try {
                String route = path.substring(base.length());
                if (route.startsWith("/items/")) {
                    sprite(exchange, route.substring("/items/".length()));
                    return;
                }
                switch (route) {
                    case "/" -> asset(exchange, "index.html", "text/html");
                    case "/style.css" -> asset(exchange, "style.css", "text/css");
                    case "/panel.js" -> asset(exchange, "panel.js", "text/javascript");
                    case "/api/players" -> {
                        if (method(exchange, "GET")) {
                            json(exchange, 200, Map.of("players", onGameThread(players::get)));
                        }
                    }
                    case "/api/award" -> changePlayer(exchange, award);
                    case "/api/reset" -> changePlayer(exchange, reset);
                    case "/api/state" -> state(exchange);
                    case "/api/target" -> assign(exchange);
                    case "/api/label" -> saveLabel(exchange);
                    case "/api/reset-all" -> {
                        if (allowUpdate(exchange)) {
                            onGameThread(resetAll);
                            json(exchange, 200, Map.of("reset", true));
                        }
                    }
                    default -> error(exchange, 404, "Страница не найдена.");
                }
            } catch (TimeoutException e) {
                error(exchange, 503, "Сервер отвечает слишком долго. Обнови список игроков.");
            } catch (ExecutionException e) {
                MysteryPoints.LOGGER.error("Mystery Points panel operation failed", e.getCause());
                error(exchange, 500, "Ошибка при обращении к серверу Minecraft.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void state(HttpExchange exchange) throws IOException, TimeoutException, InterruptedException,
                                                             ExecutionException {
        if (!method(exchange, "GET")) {
            return;
        }
        UUID selected = null;
        String query = exchange.getRequestURI().getRawQuery();
        if (query != null) {
            try {
                if (!query.startsWith("view=")) {
                    throw new IllegalArgumentException();
                }
                selected = UUID.fromString(query.substring(5));
            } catch (IllegalArgumentException error) {
                error(exchange, 400, "Выбери игрока.");
                return;
            }
        }
        UUID view = selected;
        json(exchange, 200, onGameThread(() -> state.read(view)));
    }

    private void assign(HttpExchange exchange) throws IOException, TimeoutException, InterruptedException,
                                                              ExecutionException {
        if (!allowUpdate(exchange)) {
            return;
        }
        byte[] body = exchange.getRequestBody().readNBytes(74);
        String pair = new String(body, StandardCharsets.US_ASCII);
        UUID actor;
        UUID target;
        try {
            if (body.length != 73 || pair.charAt(36) != ':') {
                throw new IllegalArgumentException();
            }
            actor = UUID.fromString(pair.substring(0, 36));
            target = UUID.fromString(pair.substring(37));
        } catch (IllegalArgumentException error) {
            error(exchange, 400, "Выбери аккаунт и получателя.");
            return;
        }
        if (!onGameThread(() -> assign.assign(actor, target))) {
            error(exchange, 409, "Аккаунт неизвестен или получатель вышел с сервера.");
            return;
        }
        json(exchange, 200, Map.of("target", target));
    }

    private void sprite(HttpExchange exchange, String item) throws IOException {
        if (!method(exchange, "GET")) {
            return;
        }
        byte[] png = sprites == null ? null : sprites.get(item);
        if (png == null) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "image/png");
        exchange.getResponseHeaders().set("Cache-Control", "private, max-age=86400");
        exchange.sendResponseHeaders(200, png.length);
        exchange.getResponseBody().write(png);
    }

    private void saveLabel(HttpExchange exchange) throws IOException, TimeoutException, InterruptedException,
        ExecutionException {
        if (!allowUpdate(exchange)) {
            return;
        }
        int bodyLimit = 37 + LABEL_LIMIT * 4;
        byte[] body = exchange.getRequestBody().readNBytes(bodyLimit + 1);
        String data = new String(body, StandardCharsets.UTF_8);
        UUID id;
        if (data.length() < 37 || body.length > bodyLimit || data.charAt(36) != ':') {
            error(exchange, 400, "Выбери игрока и введи текст до " + LABEL_LIMIT + " символов.");
            return;
        }
        try {
            id = UUID.fromString(data.substring(0, 36));
        } catch (IllegalArgumentException exception) {
            error(exchange, 400, "Выбери игрока.");
            return;
        }
        String text = data.substring(37).strip();
        if (text.length() > LABEL_LIMIT || text.codePoints().anyMatch(c -> Character.isISOControl(c) || c == '§')) {
            error(exchange, 400, "Введи до " + LABEL_LIMIT + " символов обычного текста в одну строку.");
            return;
        }
        if (!onGameThread(() -> label.save(id, text))) {
            error(exchange, 409, "Игрок вышел с сервера. Обнови список.");
            return;
        }
        json(exchange, 200, Map.of("label", text));
    }

    private void changePlayer(HttpExchange exchange, PlayerMutation operation)
        throws IOException, TimeoutException, InterruptedException, ExecutionException {
        if (!allowUpdate(exchange)) {
            return;
        }
        byte[] body = exchange.getRequestBody().readNBytes(37);
        if (body.length != 36) {
            error(exchange, 400, "Выбери игрока.");
            return;
        }

        UUID id;
        try {
            id = UUID.fromString(new String(body, StandardCharsets.US_ASCII));
        } catch (IllegalArgumentException e) {
            error(exchange, 400, "Выбери игрока.");
            return;
        }

        OnlinePlayer updated = onGameThread(() -> operation.apply(id));
        if (updated == null) {
            error(exchange, 409, "Игрок вышел с сервера. Обнови список.");
            return;
        }
        json(exchange, 200, updated);
    }

    private static boolean allowUpdate(HttpExchange exchange) throws IOException {
        if (!method(exchange, "POST")) {
            return false;
        }
        if (!"update".equals(exchange.getRequestHeaders().getFirst("X-Mystery-Points"))) {
            error(exchange, 403, "Обнови страницу и попробуй снова.");
            return false;
        }
        return true;
    }

    private <T> T onGameThread(Callable<T> work) throws InterruptedException, ExecutionException, TimeoutException {
        FutureTask<T> task = new FutureTask<>(work);
        game.execute(task);
        try {
            return task.get(5, TimeUnit.SECONDS);
        } catch (InterruptedException | TimeoutException e) {
            task.cancel(false);
            throw e;
        }
    }

    private static boolean method(HttpExchange exchange, String method) throws IOException {
        if (exchange.getRequestMethod().equals(method)) {
            return true;
        }
        exchange.getResponseHeaders().set("Allow", method);
        error(exchange, 405, "Метод не поддерживается.");
        return false;
    }

    private static void asset(HttpExchange exchange, String name, String contentType) throws IOException {
        if (method(exchange, "GET")) {
            try (var asset = WebPanel.class.getResourceAsStream("/web/" + name)) {
                if (asset == null) {
                    error(exchange, 404, "Страница не найдена.");
                    return;
                }
                respond(exchange, 200, contentType, asset.readAllBytes());
            }
        }
    }

    private static void error(HttpExchange exchange, int code, String message) throws IOException {
        json(exchange, code, Map.of("error", message));
    }

    private static void json(HttpExchange exchange, int code, Object data) throws IOException {
        respond(exchange, code, "application/json", JSON.toJson(data).getBytes(StandardCharsets.UTF_8));
    }

    private static void respond(HttpExchange exchange, int code, String type, byte[] body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        exchange.sendResponseHeaders(code, body.length);
        exchange.getResponseBody().write(body);
    }

    @Override
    public void close() {
        http.stop(0);
        workers.shutdownNow();
        if (sprites != null) {
            try {
                sprites.close();
            } catch (IOException error) {
                MysteryPoints.LOGGER.warn("Could not close inventory textures", error);
            }
        }
    }
}
