package dev.isomap.client.nav;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import dev.isomap.IsoMap;
import dev.isomap.client.waypoint.Dimensions;
import dev.isomap.platform.Platform;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/**
 * The active route target, kept per dimension and saved with the world. Only the target is stored; the route itself is
 * rebuilt by {@link RoutePlanner} when it is needed.
 */
public final class RouteManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int RESUME_DELAY_TICKS = 40;
    private static final long NOT_FOUND_RETRY_MS = 20000L;

    public record Target(int x, int z, Mode mode, @Nullable String name) {}

    private static final Map<String, Target> targets = new LinkedHashMap<>();
    @Nullable
    private static Path file;
    @Nullable
    private static Route lastGood;
    @Nullable
    private static String lastGoodDimension;
    @Nullable
    private static String activeRequestDimension;
    @Nullable
    private static String lastDimension;
    private static String lastAction = "none";
    private static int joinTicks;
    private static boolean resumed;
    private static int dimensionResumeTicks;
    private static boolean pendingResult;
    private static boolean activeQuiet;
    private static boolean loudNotFound;
    private static long lastRequestMs;

    private RouteManager() {}

    public static void open(String worldKey) {
        close();
        file = Platform.get().gameDir().resolve("isomap").resolve("routes").resolve(worldKey + ".json");
        load(file);
    }

    public static void close() {
        RoutePlanner.clear();
        targets.clear();
        file = null;
        lastGood = null;
        lastGoodDimension = null;
        activeRequestDimension = null;
        lastDimension = null;
        lastAction = "none";
        joinTicks = 0;
        resumed = false;
        dimensionResumeTicks = 0;
        pendingResult = false;
        activeQuiet = false;
        loudNotFound = false;
        lastRequestMs = 0L;
    }

    public static void start(int x, int z, Mode mode, @Nullable String name) {
        Minecraft mc = Minecraft.getInstance();
        targets.put(Dimensions.current(mc), new Target(x, z, mode, name));
        save();
        lastGood = null;
        lastGoodDimension = null;
        loudNotFound = false;
        dimensionResumeTicks = 0;
        resumed = true;
        lastAction = "start";
        if (mc.player != null) {
            BlockPos pos = mc.player.blockPosition();
            request(mc, pos.getX(), pos.getZ(), x, z, mode, false);
            show(mc, Component.translatable("isomap.route.searching"));
        }
    }

    public static void clear() {
        Minecraft mc = Minecraft.getInstance();
        if (!targets.containsKey(Dimensions.current(mc))) {
            return;
        }
        targets.remove(Dimensions.current(mc));
        resetRoute();
        save();
        lastAction = "clear";
        show(mc, Component.translatable("isomap.route.cleared"));
    }

    @Nullable
    public static Target target() {
        return targets.get(Dimensions.current(Minecraft.getInstance()));
    }

    @Nullable
    public static Route route() {
        Minecraft mc = Minecraft.getInstance();
        String dimension = Dimensions.current(mc);
        if (!targets.containsKey(dimension)) {
            return null;
        }
        Route current = RoutePlanner.current();
        if (current != null && isGood(current) && dimension.equals(activeRequestDimension)) {
            return current;
        }
        if (lastGood != null && dimension.equals(lastGoodDimension)) {
            return lastGood;
        }
        if (current != null && dimension.equals(activeRequestDimension)) {
            return current;
        }
        return null;
    }

    /** Reports finished searches, follows the route and resumes a saved target shortly after joining or changing dimension. */
    public static void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null) {
            return;
        }
        long now = System.currentTimeMillis();
        String dimension = Dimensions.current(mc);
        if (lastDimension == null) {
            lastDimension = dimension;
        } else if (!lastDimension.equals(dimension)) {
            lastDimension = dimension;
            resetRoute();
            lastAction = "dimension";
            if (target() != null) {
                dimensionResumeTicks = RESUME_DELAY_TICKS;
            }
        }
        if (!resumed) {
            if (++joinTicks >= RESUME_DELAY_TICKS) {
                resumed = true;
                resumeRequest(mc, false);
                lastAction = "resume";
            }
        }
        if (dimensionResumeTicks > 0 && --dimensionResumeTicks == 0) {
            resumeRequest(mc, true);
            lastAction = "resume";
        }
        Target target = target();
        if (pendingResult && !RoutePlanner.busy()) {
            pendingResult = false;
            Route result = RoutePlanner.current();
            if (result != null && target != null) {
                if (isGood(result)) {
                    lastGood = result;
                    lastGoodDimension = activeRequestDimension;
                    loudNotFound = false;
                    if (!activeQuiet) {
                        showResult(mc, target, result);
                    }
                } else if (result.status() == Route.Status.NOT_FOUND || result.status() == Route.Status.TIMEOUT) {
                    if (!activeQuiet) {
                        lastGood = null;
                        lastGoodDimension = null;
                        loudNotFound = true;
                        showResult(mc, target, result);
                    }
                    // A quiet failure keeps the previous route on screen and shows nothing.
                }
            }
        }
        if (target == null) {
            return;
        }
        if (loudNotFound && !pendingResult && !RoutePlanner.busy() && now - lastRequestMs >= NOT_FOUND_RETRY_MS) {
            resumeRequest(mc, true);
            lastAction = "retry";
        }
        RouteFollower.Action action = RouteFollower.decide(route(), target.x(), target.z(), mc.player.getX(),
                mc.player.getZ(), now, lastRequestMs);
        switch (action) {
            case REROUTE, NEXT_PIECE, REFRESH -> {
                if (!pendingResult && !RoutePlanner.busy()) {
                    BlockPos pos = mc.player.blockPosition();
                    request(mc, pos.getX(), pos.getZ(), target.x(), target.z(), target.mode(), true);
                    lastAction = action.name().toLowerCase(Locale.ROOT);
                }
            }
            case ARRIVED -> {
                targets.remove(dimension);
                String name = target.name();
                if (name != null && !name.isEmpty()) {
                    show(mc, Component.translatable("isomap.route.arrived_named", name));
                } else {
                    show(mc, Component.translatable("isomap.route.arrived"));
                }
                resetRoute();
                save();
                lastAction = "arrived";
            }
            case NONE -> {
                // Nothing to do.
            }
        }
    }

    /** Short state line for smoke test logs. */
    public static String debugState() {
        Target target = target();
        Route route = route();
        String status = route == null ? "none" : route.status().name() + "/" + route.points().size();
        return "target=" + (target == null ? "none" : target.x() + "," + target.z() + " " + target.mode())
                + " status=" + status + " requests=" + RoutePlanner.requestCount() + " last=" + lastAction;
    }

    private static void resetRoute() {
        RoutePlanner.clear();
        lastGood = null;
        lastGoodDimension = null;
        activeRequestDimension = null;
        pendingResult = false;
        activeQuiet = false;
        loudNotFound = false;
        dimensionResumeTicks = 0;
    }

    private static void request(Minecraft mc, int fromX, int fromZ, int toX, int toZ, Mode mode, boolean quiet) {
        RoutePlanner.request(fromX, fromZ, toX, toZ, mode);
        lastRequestMs = System.currentTimeMillis();
        activeQuiet = quiet;
        activeRequestDimension = Dimensions.current(mc);
        pendingResult = true;
    }

    private static void resumeRequest(Minecraft mc, boolean quiet) {
        Target target = target();
        if (target == null || mc.player == null) {
            return;
        }
        BlockPos pos = mc.player.blockPosition();
        request(mc, pos.getX(), pos.getZ(), target.x(), target.z(), target.mode(), quiet);
    }

    private static boolean isGood(Route route) {
        return route.status() == Route.Status.FOUND || route.status() == Route.Status.PARTIAL;
    }

    private static void showResult(Minecraft mc, Target target, Route route) {
        switch (route.status()) {
            case FOUND -> {
                long blocks = Math.round(route.length());
                if (target.mode() == Mode.BOAT && route.points().stream().noneMatch(p -> p.leg() == Leg.BOAT)) {
                    show(mc, Component.translatable("isomap.route.no_water", blocks));
                } else {
                    show(mc, Component.translatable("isomap.route.found", modeName(target.mode()), blocks));
                }
            }
            case PARTIAL -> show(mc, Component.translatable("isomap.route.partial", modeName(target.mode()), Math.round(route.length())));
            case NOT_FOUND, TIMEOUT -> show(mc, Component.translatable("isomap.route.not_found"));
            case CANCELLED -> {
                // A cancelled search has nothing to report.
            }
        }
    }

    private static Component modeName(Mode mode) {
        return Component.translatable(mode == Mode.BOAT ? "isomap.route.mode.boat" : "isomap.route.mode.horse");
    }

    private static void show(Minecraft mc, Component message) {
        if (mc.player != null) {
            mc.player.displayClientMessage(message, true);
        }
    }

    private static void load(Path path) {
        Path backup = sibling(path, ".bak");
        if (Files.exists(path)) {
            if (read(path)) {
                return;
            }
            quarantine(path);
        }
        if (Files.exists(backup) && read(backup)) {
            IsoMap.LOGGER.warn("Restored route from backup {}", backup);
        }
    }

    private static boolean read(Path path) {
        try {
            JsonObject root = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), JsonObject.class);
            if (root == null) {
                return false;
            }
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                if (!entry.getValue().isJsonObject()) {
                    continue;
                }
                JsonObject object = entry.getValue().getAsJsonObject();
                if (!object.has("x") || !object.has("z") || !object.has("mode")) {
                    continue;
                }
                try {
                    int x = object.get("x").getAsInt();
                    int z = object.get("z").getAsInt();
                    Mode mode = Mode.valueOf(object.get("mode").getAsString());
                    String name = object.has("name") && !object.get("name").isJsonNull() ? object.get("name").getAsString() : null;
                    targets.put(entry.getKey(), new Target(x, z, mode, name));
                } catch (IllegalArgumentException | UnsupportedOperationException e) {
                    // Skip a malformed entry and keep the other dimensions.
                }
            }
            return true;
        } catch (IOException | JsonParseException e) {
            IsoMap.LOGGER.error("Could not read route from {}", path, e);
            return false;
        }
    }

    private static void quarantine(Path path) {
        try {
            Files.move(path, sibling(path, ".corrupt-" + System.currentTimeMillis()));
        } catch (IOException e) {
            IsoMap.LOGGER.error("Could not set aside unreadable route file {}", path, e);
        }
    }

    private static void save() {
        if (file == null) {
            return;
        }
        JsonObject root = new JsonObject();
        for (Map.Entry<String, Target> entry : targets.entrySet()) {
            Target target = entry.getValue();
            JsonObject object = new JsonObject();
            object.addProperty("x", target.x());
            object.addProperty("z", target.z());
            object.addProperty("mode", target.mode().name());
            if (target.name() != null) {
                object.addProperty("name", target.name());
            }
            root.add(entry.getKey(), object);
        }
        try {
            Files.createDirectories(file.getParent());
            Path temp = sibling(file, ".tmp");
            Files.writeString(temp, GSON.toJson(root), StandardCharsets.UTF_8);
            if (Files.exists(file)) {
                Files.copy(file, sibling(file, ".bak"), StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            IsoMap.LOGGER.error("Could not save route to {}", file, e);
        }
    }

    private static Path sibling(Path path, String suffix) {
        return path.resolveSibling(path.getFileName() + suffix);
    }
}
