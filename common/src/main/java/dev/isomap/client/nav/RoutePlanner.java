package dev.isomap.client.nav;

import dev.isomap.IsoMap;
import dev.isomap.client.map.ChunkSnapshot;
import dev.isomap.client.render.MapRuntime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;

/**
 * Builds a route search from the explored map and runs it in the background.
 *
 * <p>The search box's chunks are gathered over a few client ticks while pinned in memory, then the search runs on one
 * daemon thread and its result is picked up by {@link #tick}. Only the newest request's result is kept.
 */
public final class RoutePlanner {
    private static final int MAX_COLLECT_TICKS = 60;
    private static final ExecutorService FINDER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "IsoMap route finder");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final Queue<Result> RESULTS = new ConcurrentLinkedQueue<>();

    private record Result(int id, Route route) {}

    private static int nextId;
    private static int requestCount;
    private static int activeId = -1;
    private static boolean collecting;
    private static boolean searching;
    private static boolean busy;
    private static boolean pinned;
    private static int collectTicks;
    private static int startX;
    private static int startZ;
    private static int targetX;
    private static int targetZ;
    private static Mode mode;
    private static int minCx;
    private static int minCz;
    private static int maxCx;
    private static int maxCz;
    @Nullable
    private static Map<Long, ChunkSnapshot> surface;
    @Nullable
    private static AtomicBoolean cancel;
    @Nullable
    private static Route current;

    private RoutePlanner() {}

    /** Cancels any earlier request and starts gathering the terrain for a new one. */
    public static void request(int fromX, int fromZ, int toX, int toZ, Mode routeMode) {
        cancelActive();
        requestCount++;
        int id = nextId++;
        activeId = id;
        cancel = new AtomicBoolean(false);
        startX = fromX;
        startZ = fromZ;
        targetX = toX;
        targetZ = toZ;
        mode = routeMode;
        int[] box = PathFinder.searchBox(fromX, fromZ, toX, toZ, PathFinder.Limits.DEFAULT);
        minCx = Math.floorDiv(box[0], 16);
        minCz = Math.floorDiv(box[1], 16);
        maxCx = Math.floorDiv(box[2], 16);
        maxCz = Math.floorDiv(box[3], 16);
        surface = new HashMap<>();
        collectTicks = 0;
        collecting = true;
        searching = false;
        busy = true;
        MapRuntime.terrain().pinSurface(minCx, minCz, maxCx, maxCz);
        pinned = true;
    }

    private static void cancelActive() {
        if (cancel != null) {
            cancel.set(true);
            cancel = null;
        }
        if (pinned) {
            MapRuntime.terrain().unpinSurface();
            pinned = false;
        }
        collecting = false;
        searching = false;
        surface = null;
    }

    /** Drives terrain collection and takes a finished route from the finder thread. */
    public static void tick(Minecraft mc) {
        Result result;
        while ((result = RESULTS.poll()) != null) {
            if (result.id == activeId && searching) {
                current = result.route;
                searching = false;
                busy = false;
            }
        }
        if (!collecting) {
            return;
        }
        Map<Long, ChunkSnapshot> collected = surface;
        if (collected == null) {
            collecting = false;
            return;
        }
        int pending = MapRuntime.terrain().collectSurface(minCx, minCz, maxCx, maxCz, collected);
        collectTicks++;
        if (pending == 0 || collectTicks >= MAX_COLLECT_TICKS) {
            MapRuntime.terrain().unpinSurface();
            pinned = false;
            collecting = false;
            searching = true;
            surface = null;
            int id = activeId;
            AtomicBoolean flag = cancel;
            int fromX = startX;
            int fromZ = startZ;
            int toX = targetX;
            int toZ = targetZ;
            Mode routeMode = mode;
            FINDER.execute(() -> {
                Route route;
                try {
                    route = PathFinder.find(new SnapshotSurface(collected), fromX, fromZ, toX, toZ, routeMode,
                            PathFinder.Limits.DEFAULT, flag == null ? () -> false : flag::get);
                } catch (RuntimeException e) {
                    IsoMap.LOGGER.warn("Route search failed", e);
                    route = new Route(Route.Status.NOT_FOUND, List.of(), 0.0, false, 0);
                }
                RESULTS.add(new Result(id, route));
            });
        }
    }

    @Nullable
    public static Route current() {
        return current;
    }

    public static boolean busy() {
        return busy;
    }

    /** Number of requests made since the class loaded; lets tests spot unexpected re-searches. */
    public static int requestCount() {
        return requestCount;
    }

    public static void clear() {
        cancelActive();
        activeId = -1;
        current = null;
        busy = false;
        Result result;
        while ((result = RESULTS.poll()) != null) {
            // Stale results are dropped.
        }
    }
}
