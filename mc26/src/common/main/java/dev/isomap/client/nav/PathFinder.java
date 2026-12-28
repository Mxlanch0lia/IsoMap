package dev.isomap.client.nav;

import dev.isomap.client.map.Surface;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Route search over map columns. Pure Java: no game classes besides the packed {@link Surface} format.
 */
public final class PathFinder {
    public record Limits(int pieceRadius, int margin, int maxExpanded, long maxNanos) {
        public static final Limits DEFAULT = new Limits(2000, 128, 3_000_000, 1_500_000_000L);
    }

    private static final double DIAGONAL_D = Math.sqrt(2.0);
    private static final float DIAGONAL = (float) DIAGONAL_D;
    private static final float HEURISTIC_SCALE = 1.0f;
    private static final int MAX_SNAP = 8;
    private static final int CANCEL_CHECK_MASK = 4095;
    private static final int TIME_CHECK_MASK = 1023;

    // Transition bits produced by transitions(...).
    private static final int T_FOOT = 1 << 0;
    private static final int T_BOARD = 1 << 1;
    private static final int T_BOAT = 1 << 2;
    private static final int T_LEAVE = 1 << 3;
    private static final int T_RIDE = 1 << 4;
    private static final int T_UNKNOWN = 1 << 5;
    /** A horse route that starts in the water swims to the shore first; it never goes back into deep water. */
    private static final int T_SWIM = 1 << 6;
    private static final float BOARD_PENALTY = 3.0f;

    private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DZ = {0, 0, 1, -1, 1, -1, 1, -1};

    private PathFinder() {}

    /**
     * Rectangle of columns the search may visit: the bounding rectangle of start and target grown by the margin,
     * intersected with the square of half-size {@code pieceRadius + margin} around the start.
     *
     * @return {@code {minX, minZ, maxX, maxZ}}
     */
    public static int[] searchBox(int startX, int startZ, int targetX, int targetZ, Limits limits) {
        int margin = limits.margin();
        int half = limits.pieceRadius() + margin;
        int minX = Math.max(Math.min(startX, targetX) - margin, startX - half);
        int maxX = Math.min(Math.max(startX, targetX) + margin, startX + half);
        int minZ = Math.max(Math.min(startZ, targetZ) - margin, startZ - half);
        int maxZ = Math.min(Math.max(startZ, targetZ) + margin, startZ + half);
        return new int[] {minX, minZ, maxX, maxZ};
    }

    public static Route find(SurfaceSource src, int startX, int startZ, int targetX, int targetZ, Mode mode, Limits limits,
            BooleanSupplier cancelled) {
        return search(src, startX, startZ, targetX, targetZ, mode, limits, cancelled, true);
    }

    /** Same search without route simplification; lets the self check inspect every grid cell of the path. */
    static Route findRaw(SurfaceSource src, int startX, int startZ, int targetX, int targetZ, Mode mode, Limits limits,
            BooleanSupplier cancelled) {
        return search(src, startX, startZ, targetX, targetZ, mode, limits, cancelled, false);
    }

    private static Route search(SurfaceSource src, int startX, int startZ, int targetX, int targetZ, Mode mode, Limits limits,
            BooleanSupplier cancelled, boolean simplify) {
        int[] snappedStart = snap(src, startX, startZ, mode, true);
        if (snappedStart == null) {
            return empty(Route.Status.NOT_FOUND, 0);
        }
        int[] snappedTarget = snap(src, targetX, targetZ, mode, false);
        if (snappedTarget == null) {
            return empty(Route.Status.NOT_FOUND, 0);
        }
        int sx = snappedStart[0];
        int sz = snappedStart[1];
        int tx = snappedTarget[0];
        int tz = snappedTarget[1];

        if (cancelled != null && cancelled.getAsBoolean()) {
            return empty(Route.Status.CANCELLED, 0);
        }

        double targetDx = tx - sx;
        double targetDz = tz - sz;
        double distance = Math.sqrt(targetDx * targetDx + targetDz * targetDz);
        boolean pieceMode = distance > limits.pieceRadius();
        double pieceRadius = limits.pieceRadius();
        double pieceRadiusSq = pieceRadius * pieceRadius;
        double pieceFinish = pieceRadius - 50.0;

        int[] box = searchBox(sx, sz, tx, tz, limits);
        int minX = box[0];
        int minZ = box[1];
        int maxX = box[2];
        int maxZ = box[3];
        int boxW = maxX - minX + 1;
        int startLx = sx - minX;
        int startLz = sz - minZ;

        FloatHashMap gMap = new FloatHashMap(1024);
        IntIntMap parentMap = new IntIntMap(1024);
        IntSet closed = new IntSet(1024);
        Heap heap = new Heap(1024);

        float startF = heuristic(sx, sz, tx, tz) * heuristicWeight(mode);
        int startKey = ((startLz * boxW) + startLx) * 2;
        gMap.put(startKey, 0.0f);
        parentMap.put(startKey, -1);
        heap.push(startF, 0.0f, startKey);
        if ((mode == Mode.BOAT && isBoatKnown(src.surface(sx, sz))) || (mode == Mode.HORSE && Surface.kind(src.surface(sx, sz)) == Surface.WATER)) {
            int boatStartKey = startKey + 1;
            gMap.put(boatStartKey, 0.0f);
            parentMap.put(boatStartKey, -1);
            heap.push(startF, 0.0f, boatStartKey);
        }

        Cell[] cells = new Cell[9];
        for (int i = 0; i < 9; i++) {
            cells[i] = new Cell();
        }

        long startNanos = System.nanoTime();
        long maxNanos = limits.maxNanos();
        int maxExpanded = limits.maxExpanded();
        int expanded = 0;
        int endKey = -1;
        Route.Status endStatus = null;

        while (!heap.isEmpty()) {
            heap.pop();
            int key = heap.poppedKey;
            float poppedG = heap.poppedG;
            if (closed.contains(key)) {
                continue;
            }
            float knownG = gMap.get(key, Float.POSITIVE_INFINITY);
            if (knownG != poppedG) {
                continue;
            }
            closed.add(key);
            expanded++;

            if (expanded > maxExpanded) {
                return empty(Route.Status.TIMEOUT, expanded);
            }
            if ((expanded & CANCEL_CHECK_MASK) == 0 && cancelled != null && cancelled.getAsBoolean()) {
                return empty(Route.Status.CANCELLED, expanded);
            }
            if (expanded == 1 || (expanded & TIME_CHECK_MASK) == 0) {
                if (System.nanoTime() - startNanos > maxNanos) {
                    return empty(Route.Status.TIMEOUT, expanded);
                }
            }

            int state = key % 2;
            int cellIndex = key / 2;
            int lz = cellIndex / boxW;
            int lx = cellIndex - lz * boxW;
            int x = minX + lx;
            int z = minZ + lz;

            if (x == tx && z == tz) {
                endKey = key;
                endStatus = Route.Status.FOUND;
                break;
            }
            if (pieceMode) {
                double dxs = x - sx;
                double dzs = z - sz;
                if (Math.sqrt(dxs * dxs + dzs * dzs) >= pieceFinish) {
                    endKey = key;
                    endStatus = Route.Status.PARTIAL;
                    break;
                }
            }

            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int idx = (dz + 1) * 3 + (dx + 1);
                    Cell cell = cells[idx];
                    int nx = x + dx;
                    int nz = z + dz;
                    if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) {
                        cell.valid = false;
                    } else {
                        cell.load(src, nx, nz);
                        cell.valid = true;
                    }
                }
            }
            Cell from = cells[4];

            for (int dir = 0; dir < 8; dir++) {
                int dx = DX[dir];
                int dz = DZ[dir];
                int idx = (dz + 1) * 3 + (dx + 1);
                Cell to = cells[idx];
                if (!to.valid) {
                    continue;
                }
                int nx = x + dx;
                int nz = z + dz;
                if (pieceMode) {
                    double dxs = nx - sx;
                    double dzs = nz - sz;
                    if (dxs * dxs + dzs * dzs > pieceRadiusSq) {
                        continue;
                    }
                }
                int mask = transitions(from, state, to, mode);
                if (mask == 0) {
                    continue;
                }
                boolean diagonal = dx != 0 && dz != 0;
                int ortho1 = 0;
                int ortho2 = 0;
                if (diagonal) {
                    Cell sideX = cells[4 + dx];
                    Cell sideZ = cells[(dz + 1) * 3 + 1];
                    if (!sideX.valid || !sideZ.valid) {
                        continue;
                    }
                    ortho1 = transitions(from, state, sideX, mode);
                    ortho2 = transitions(from, state, sideZ, mode);
                    if (ortho1 == 0 || ortho2 == 0) {
                        continue;
                    }
                }
                float stepCost = diagonal ? DIAGONAL : 1.0f;
                int nlx = lx + dx;
                int nlz = lz + dz;
                int baseKey = (nlz * boxW + nlx) * 2;
                while (mask != 0) {
                    int bit = Integer.numberOfTrailingZeros(mask);
                    int flag = 1 << bit;
                    mask &= mask - 1;
                    if (diagonal && ((ortho1 & flag) == 0 || (ortho2 & flag) == 0)) {
                        continue;
                    }
                    int newState = bitPhase(bit, state);
                    int newKey = baseKey + newState;
                    if (closed.contains(newKey)) {
                        continue;
                    }
                    float ng = poppedG + stepCost * bitMult(bit, to, mode) + bitPenalty(bit);
                    if (gMap.putIfSmaller(newKey, ng)) {
                        parentMap.put(newKey, key);
                        heap.push(ng + heuristic(nx, nz, tx, tz) * heuristicWeight(mode), ng, newKey);
                    }
                }
            }
        }

        if (endKey < 0) {
            return empty(Route.Status.NOT_FOUND, expanded);
        }
        return reconstruct(src, parentMap, endKey, boxW, minX, minZ, mode, endStatus,
                endStatus == Route.Status.PARTIAL, expanded, simplify);
    }

    /** Finds a column passable on foot or snaps to the nearest known one within 8 blocks. */
    /**
     * Where the search may start or end. A boat route may start or end on the water itself, and anyone may start from the
     * water they are in (sitting in a boat, swimming); only otherwise does the point move to the nearest dry column.
     */
    private static int[] snap(SurfaceSource src, int x, int z, Mode mode, boolean start) {
        byte s = src.surface(x, z);
        int f = src.floor(x, z);
        boolean water = !isUnknown(s, f) && Surface.kind(s) == Surface.WATER;
        if (isUnknown(s, f) || isWalkKnown(s) || (mode == Mode.BOAT && isBoatKnown(s)) || (start && water)) {
            return new int[] {x, z};
        }
        int bestX = 0;
        int bestZ = 0;
        int bestDist = Integer.MAX_VALUE;
        boolean found = false;
        for (int r = 1; r <= MAX_SNAP; r++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    int cx = x + dx;
                    int cz = z + dz;
                    byte cs = src.surface(cx, cz);
                    int cf = src.floor(cx, cz);
                    if (isUnknown(cs, cf) || !isWalkKnown(cs)) {
                        continue;
                    }
                    int d = dx * dx + dz * dz;
                    if (d < bestDist) {
                        bestDist = d;
                        bestX = cx;
                        bestZ = cz;
                        found = true;
                    }
                }
            }
            if (found) {
                return new int[] {bestX, bestZ};
            }
        }
        return null;
    }

    private static int transitions(Cell from, int state, Cell to, Mode mode) {
        if (!to.valid) {
            return 0;
        }
        if (to.unknown) {
            return T_UNKNOWN;
        }
        boolean skipHeight = from.unknown;
        int dy = to.floor - from.floor;
        if (mode == Mode.HORSE) {
            if (state == 1 && Surface.kind(to.surface) == Surface.WATER && !to.walkKnown) {
                return skipHeight || Math.abs(dy) <= 1 ? T_SWIM : 0;
            }
            if (!to.walkKnown) {
                return 0;
            }
            if (state == 1 && !skipHeight && !heightBoard(dy)) {
                return 0;
            }
            if (!skipHeight && !heightWalk(dy)) {
                return 0;
            }
            return T_RIDE;
        }
        int mask = 0;
        if (state == 0) {
            if (to.walkKnown && (skipHeight || heightWalk(dy))) {
                mask |= T_FOOT;
            }
            if (to.boatKnown && (skipHeight || heightBoard(dy))) {
                mask |= T_BOARD;
            }
        } else {
            if (to.boatKnown && (skipHeight || heightBoat(dy))) {
                mask |= T_BOAT;
            }
            if (to.walkKnown && (skipHeight || heightBoard(dy))) {
                mask |= T_LEAVE;
            }
        }
        return mask;
    }

    private static int bitPhase(int bit, int currentState) {
        switch (bit) {
            case 0:
                return 0;
            case 1:
                return 1;
            case 2:
                return 1;
            case 3:
                return 0;
            case 4:
                return 0;
            case 5:
                return currentState;
            case 6:
                return 1;
            default:
                return currentState;
        }
    }

    private static Leg bitLeg(int bit) {
        switch (bit) {
            case 0:
                return Leg.WALK;
            case 1:
                return Leg.BOAT;
            case 2:
                return Leg.BOAT;
            case 3:
                return Leg.WALK;
            case 4:
                return Leg.RIDE;
            case 5:
                return Leg.UNEXPLORED;
            case 6:
                return Leg.RIDE;
            default:
                return Leg.WALK;
        }
    }

    private static float bitMult(int bit, Cell to, Mode mode) {
        switch (bit) {
            case 0:
                return to.shallowKnown ? 6.0f : 2.0f;
            case 1:
            case 2:
                return 1.0f;
            case 3:
                return 2.0f;
            case 4:
                return to.shallowKnown ? 3.0f : 1.0f;
            case 5:
                return 4.0f;
            case 6:
                return 3.0f;
            default:
                return 1.0f;
        }
    }

    private static float bitPenalty(int bit) {
        switch (bit) {
            case 1:
            case 3:
                return BOARD_PENALTY;
            default:
                return 0.0f;
        }
    }

    private static boolean isUnknown(byte s, int f) {
        return Surface.kind(s) == Surface.UNKNOWN || f == Short.MIN_VALUE;
    }

    private static boolean isShallowKnown(byte s) {
        return !Surface.blocked(s) && Surface.kind(s) == Surface.WATER && Surface.waterDepth(s) == 1;
    }

    private static boolean isWalkKnown(byte s) {
        if (Surface.blocked(s)) {
            return false;
        }
        int kind = Surface.kind(s);
        return kind == Surface.LAND || kind == Surface.ICE || (kind == Surface.WATER && Surface.waterDepth(s) == 1);
    }

    private static boolean isWaterKnown(byte s) {
        return !Surface.blocked(s) && Surface.kind(s) == Surface.WATER && Surface.waterDepth(s) >= 1;
    }

    private static boolean isBoatKnown(byte s) {
        if (Surface.blocked(s)) {
            return false;
        }
        int kind = Surface.kind(s);
        return (kind == Surface.WATER && Surface.waterDepth(s) >= 1) || kind == Surface.ICE;
    }

    private static boolean isLandKnown(byte s) {
        return !Surface.blocked(s) && Surface.kind(s) == Surface.LAND;
    }

    private static boolean heightWalk(int dy) {
        return dy <= 1 && dy >= -3;
    }

    private static boolean heightBoat(int dy) {
        return dy <= 0 && dy >= -1;
    }

    private static boolean heightBoard(int dy) {
        return dy >= -1 && dy <= 1;
    }

    /**
     * How much the straight-line estimate is trusted. Boat routes may alternate between walking and boating, and a purely
     * admissible 1 floods open land with walked cells; 1.2 keeps a boat route within a fifth of the shortest one and is
     * many times faster.
     */
    private static float heuristicWeight(Mode mode) {
        return mode == Mode.BOAT ? 1.2f : 1.0f;
    }

    private static float heuristic(int x, int z, int targetX, int targetZ) {
        int dx = Math.abs(targetX - x);
        int dz = Math.abs(targetZ - z);
        int max = Math.max(dx, dz);
        int min = Math.min(dx, dz);
        double octile = max + (DIAGONAL_D - 1.0) * min;
        return (float) (octile * HEURISTIC_SCALE);
    }

    private static Route empty(Route.Status status, int expanded) {
        return new Route(status, List.of(), 0.0, false, expanded);
    }

    private static Route reconstruct(SurfaceSource src, IntIntMap parents, int endKey, int boxW,
            int minX, int minZ, Mode mode, Route.Status status, boolean partial, int expanded, boolean simplify) {
        int count = 0;
        for (int k = endKey; k != -1; k = parents.get(k)) {
            count++;
        }
        int[] keys = new int[count];
        int index = count - 1;
        for (int k = endKey; k != -1; k = parents.get(k)) {
            keys[index--] = k;
        }
        int[] xs = new int[count];
        int[] zs = new int[count];
        int[] floors = new int[count];
        int[] phases = new int[count];
        boolean[] unknown = new boolean[count];
        for (int i = 0; i < count; i++) {
            int key = keys[i];
            phases[i] = key % 2;
            int cellIndex = key / 2;
            int lz = cellIndex / boxW;
            int lx = cellIndex - lz * boxW;
            int x = minX + lx;
            int z = minZ + lz;
            xs[i] = x;
            zs[i] = z;
            byte s = src.surface(x, z);
            int f = src.floor(x, z);
            unknown[i] = isUnknown(s, f);
            floors[i] = f;
        }
        int[] ys = new int[count];
        int previousKnown = 0;
        boolean haveKnown = false;
        for (int i = 0; i < count; i++) {
            if (!unknown[i]) {
                ys[i] = floors[i];
                previousKnown = floors[i];
                haveKnown = true;
            } else {
                ys[i] = haveKnown ? previousKnown : 0;
            }
        }
        if (count > 0 && unknown[0]) {
            int nextKnownY = 0;
            for (int i = 0; i < count; i++) {
                if (!unknown[i]) {
                    nextKnownY = floors[i];
                    break;
                }
            }
            for (int i = 0; i < count && unknown[i]; i++) {
                ys[i] = nextKnownY;
            }
        }

        List<RoutePoint> raw = new ArrayList<>(count);
        Leg defaultLeg = mode == Mode.HORSE ? Leg.RIDE : Leg.WALK;
        for (int i = 0; i < count; i++) {
            Leg leg;
            if (i == 0) {
                leg = defaultLeg;
            } else if (unknown[i]) {
                leg = Leg.UNEXPLORED;
            } else if (mode == Mode.HORSE) {
                leg = Leg.RIDE;
            } else {
                leg = phases[i] == 1 ? Leg.BOAT : Leg.WALK;
            }
            raw.add(new RoutePoint(xs[i], ys[i], zs[i], leg));
        }
        if (count > 1) {
            raw.set(0, new RoutePoint(xs[0], ys[0], zs[0], raw.get(1).leg()));
        }
        List<RoutePoint> points = simplify ? simplify(raw, src) : raw;
        double length = 0.0;
        for (int i = 1; i < points.size(); i++) {
            RoutePoint a = points.get(i - 1);
            RoutePoint b = points.get(i);
            double dx = b.x() - a.x();
            double dz = b.z() - a.z();
            length += Math.sqrt(dx * dx + dz * dz);
        }
        return new Route(status, List.copyOf(points), length, partial, expanded);
    }

    private static List<RoutePoint> simplify(List<RoutePoint> raw, SurfaceSource src) {
        int n = raw.size();
        if (n == 0) {
            return List.of();
        }
        List<Integer> kept = new ArrayList<>();
        kept.add(0);
        int i = 0;
        while (i < n - 1) {
            Leg leg = raw.get(i + 1).leg();
            int runEnd = i + 1;
            while (runEnd + 1 < n && raw.get(runEnd + 1).leg() == leg) {
                runEnd++;
            }
            int chosen = -1;
            for (int j = runEnd; j > i; j--) {
                if (lineOk(raw.get(i), raw.get(j), leg, src)) {
                    chosen = j;
                    break;
                }
            }
            if (chosen < 0) {
                chosen = i + 1;
            }
            kept.add(chosen);
            i = chosen;
        }
        List<RoutePoint> out = new ArrayList<>(kept.size());
        Leg firstLeg = kept.size() > 1 ? raw.get(kept.get(1)).leg() : raw.get(0).leg();
        for (int r = 0; r < kept.size(); r++) {
            RoutePoint p = raw.get(kept.get(r));
            Leg leg = r == 0 ? firstLeg : raw.get(kept.get(r)).leg();
            out.add(new RoutePoint(p.x(), p.y(), p.z(), leg));
        }
        return out;
    }

    private static boolean lineOk(RoutePoint a, RoutePoint b, Leg leg, SurfaceSource src) {
        int x0 = a.x();
        int z0 = a.z();
        int x1 = b.x();
        int z1 = b.z();
        int dx = Math.abs(x1 - x0);
        int dz = Math.abs(z1 - z0);
        int sx = x1 >= x0 ? 1 : -1;
        int sz = z1 >= z0 ? 1 : -1;
        int err = dx - dz;
        int x = x0;
        int z = z0;
        int prevFloor = 0;
        boolean havePrev = false;
        while (true) {
            byte s = src.surface(x, z);
            int f = src.floor(x, z);
            if (!cellPassableForLeg(s, f, leg)) {
                return false;
            }
            if (leg != Leg.UNEXPLORED) {
                if (havePrev) {
                    int dy = f - prevFloor;
                    boolean ok = leg == Leg.BOAT ? heightBoat(dy) : heightWalk(dy);
                    if (!ok) {
                        return false;
                    }
                }
                prevFloor = f;
                havePrev = true;
            }
            if (x == x1 && z == z1) {
                break;
            }
            int e2 = err * 2;
            if (e2 > -dz) {
                err -= dz;
                x += sx;
            }
            if (e2 < dx) {
                err += dx;
                z += sz;
            }
        }
        return true;
    }

    private static boolean cellPassableForLeg(byte s, int f, Leg leg) {
        boolean unknown = isUnknown(s, f);
        if (leg == Leg.UNEXPLORED) {
            return unknown;
        }
        if (unknown) {
            return false;
        }
        switch (leg) {
            case WALK:
            case RIDE:
                return isWalkKnown(s);
            case BOAT:
                return isBoatKnown(s);
            default:
                return false;
        }
    }

    private static final class Cell {
        byte surface;
        int floor;
        boolean unknown;
        boolean valid;
        boolean walkKnown;
        boolean boatKnown;
        boolean shallowKnown;

        void load(SurfaceSource src, int x, int z) {
            surface = src.surface(x, z);
            floor = src.floor(x, z);
            unknown = isUnknown(surface, floor);
            walkKnown = isWalkKnown(surface);
            boatKnown = isBoatKnown(surface);
            shallowKnown = isShallowKnown(surface);
        }
    }

    private static int mix(int key) {
        int h = key * 0x9E3779B9;
        return h ^ (h >>> 16);
    }

    /** Open-addressing int -> float map with -1 as the empty key marker. */
    private static final class FloatHashMap {
        private int[] keys;
        private float[] values;
        private int mask;
        private int size;

        FloatHashMap(int initialCapacity) {
            int cap = 1;
            while (cap < initialCapacity) {
                cap <<= 1;
            }
            keys = new int[cap];
            Arrays.fill(keys, -1);
            values = new float[cap];
            mask = cap - 1;
        }

        float get(int key, float missing) {
            int i = mix(key) & mask;
            while (true) {
                int k = keys[i];
                if (k == key) {
                    return values[i];
                }
                if (k == -1) {
                    return missing;
                }
                i = (i + 1) & mask;
            }
        }

        void put(int key, float value) {
            if ((size + 1) * 10 >= keys.length * 7) {
                rehash();
            }
            int i = mix(key) & mask;
            while (true) {
                int k = keys[i];
                if (k == key) {
                    values[i] = value;
                    return;
                }
                if (k == -1) {
                    keys[i] = key;
                    values[i] = value;
                    size++;
                    return;
                }
                i = (i + 1) & mask;
            }
        }

        boolean putIfSmaller(int key, float value) {
            if ((size + 1) * 10 >= keys.length * 7) {
                rehash();
            }
            int i = mix(key) & mask;
            while (true) {
                int k = keys[i];
                if (k == key) {
                    if (value < values[i]) {
                        values[i] = value;
                        return true;
                    }
                    return false;
                }
                if (k == -1) {
                    keys[i] = key;
                    values[i] = value;
                    size++;
                    return true;
                }
                i = (i + 1) & mask;
            }
        }

        private void rehash() {
            int[] oldKeys = keys;
            float[] oldValues = values;
            int cap = oldKeys.length << 1;
            keys = new int[cap];
            Arrays.fill(keys, -1);
            values = new float[cap];
            mask = cap - 1;
            size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                int k = oldKeys[i];
                if (k != -1) {
                    int j = mix(k) & mask;
                    while (keys[j] != -1) {
                        j = (j + 1) & mask;
                    }
                    keys[j] = k;
                    values[j] = oldValues[i];
                    size++;
                }
            }
        }
    }

    /** Open-addressing int -> int map with -1 as the empty key marker. */
    private static final class IntIntMap {
        private int[] keys;
        private int[] values;
        private int mask;
        private int size;

        IntIntMap(int initialCapacity) {
            int cap = 1;
            while (cap < initialCapacity) {
                cap <<= 1;
            }
            keys = new int[cap];
            Arrays.fill(keys, -1);
            values = new int[cap];
            mask = cap - 1;
        }

        int get(int key) {
            int i = mix(key) & mask;
            while (true) {
                int k = keys[i];
                if (k == key) {
                    return values[i];
                }
                if (k == -1) {
                    return Integer.MIN_VALUE;
                }
                i = (i + 1) & mask;
            }
        }

        void put(int key, int value) {
            if ((size + 1) * 10 >= keys.length * 7) {
                rehash();
            }
            int i = mix(key) & mask;
            while (true) {
                int k = keys[i];
                if (k == key) {
                    values[i] = value;
                    return;
                }
                if (k == -1) {
                    keys[i] = key;
                    values[i] = value;
                    size++;
                    return;
                }
                i = (i + 1) & mask;
            }
        }

        private void rehash() {
            int[] oldKeys = keys;
            int[] oldValues = values;
            int cap = oldKeys.length << 1;
            keys = new int[cap];
            Arrays.fill(keys, -1);
            values = new int[cap];
            mask = cap - 1;
            size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                int k = oldKeys[i];
                if (k != -1) {
                    int j = mix(k) & mask;
                    while (keys[j] != -1) {
                        j = (j + 1) & mask;
                    }
                    keys[j] = k;
                    values[j] = oldValues[i];
                    size++;
                }
            }
        }
    }

    /** Open-addressing set of ints with -1 as the empty key marker. */
    private static final class IntSet {
        private int[] keys;
        private int mask;
        private int size;

        IntSet(int initialCapacity) {
            int cap = 1;
            while (cap < initialCapacity) {
                cap <<= 1;
            }
            keys = new int[cap];
            Arrays.fill(keys, -1);
            mask = cap - 1;
        }

        boolean contains(int key) {
            int i = mix(key) & mask;
            while (true) {
                int k = keys[i];
                if (k == key) {
                    return true;
                }
                if (k == -1) {
                    return false;
                }
                i = (i + 1) & mask;
            }
        }

        boolean add(int key) {
            if ((size + 1) * 10 >= keys.length * 7) {
                rehash();
            }
            int i = mix(key) & mask;
            while (true) {
                int k = keys[i];
                if (k == key) {
                    return false;
                }
                if (k == -1) {
                    keys[i] = key;
                    size++;
                    return true;
                }
                i = (i + 1) & mask;
            }
        }

        private void rehash() {
            int[] oldKeys = keys;
            int cap = oldKeys.length << 1;
            keys = new int[cap];
            Arrays.fill(keys, -1);
            mask = cap - 1;
            size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                int k = oldKeys[i];
                if (k != -1) {
                    int j = mix(k) & mask;
                    while (keys[j] != -1) {
                        j = (j + 1) & mask;
                    }
                    keys[j] = k;
                    size++;
                }
            }
        }
    }

    /** Binary heap of (f, g, key), smallest f first and, on equal f, larger g first. */
    private static final class Heap {
        private float[] fs;
        private float[] gs;
        private int[] keys;
        private int size;
        float poppedF;
        float poppedG;
        int poppedKey;

        Heap(int initialCapacity) {
            int cap = 1;
            while (cap < initialCapacity) {
                cap <<= 1;
            }
            fs = new float[cap];
            gs = new float[cap];
            keys = new int[cap];
        }

        boolean isEmpty() {
            return size == 0;
        }

        private static boolean before(float f1, float g1, int k1, float f2, float g2, int k2) {
            if (f1 != f2) {
                return f1 < f2;
            }
            if (g1 != g2) {
                return g1 > g2;
            }
            return k1 < k2;
        }

        void push(float f, float g, int key) {
            if (size == keys.length) {
                int cap = keys.length << 1;
                fs = Arrays.copyOf(fs, cap);
                gs = Arrays.copyOf(gs, cap);
                keys = Arrays.copyOf(keys, cap);
            }
            int i = size++;
            while (i > 0) {
                int parent = (i - 1) >>> 1;
                if (!before(f, g, key, fs[parent], gs[parent], keys[parent])) {
                    break;
                }
                fs[i] = fs[parent];
                gs[i] = gs[parent];
                keys[i] = keys[parent];
                i = parent;
            }
            fs[i] = f;
            gs[i] = g;
            keys[i] = key;
        }

        void pop() {
            poppedF = fs[0];
            poppedG = gs[0];
            poppedKey = keys[0];
            int newSize = --size;
            if (newSize == 0) {
                return;
            }
            float lastF = fs[newSize];
            float lastG = gs[newSize];
            int lastKey = keys[newSize];
            int i = 0;
            int half = newSize >>> 1;
            while (i < half) {
                int left = (i << 1) + 1;
                int right = left + 1;
                int child = left;
                if (right < newSize && before(fs[right], gs[right], keys[right], fs[left], gs[left], keys[left])) {
                    child = right;
                }
                if (!before(fs[child], gs[child], keys[child], lastF, lastG, lastKey)) {
                    break;
                }
                fs[i] = fs[child];
                gs[i] = gs[child];
                keys[i] = keys[child];
                i = child;
            }
            fs[i] = lastF;
            gs[i] = lastG;
            keys[i] = lastKey;
        }
    }
}
