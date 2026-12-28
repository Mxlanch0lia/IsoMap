package dev.isomap.client.nav;

import dev.isomap.client.map.Surface;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Synthetic maps exercising the route finder without Minecraft; {@link #main} exits 1 on failure. */
public final class PathFinderSelfCheck {
    private PathFinderSelfCheck() {}

    public static List<String> run() {
        List<String> failures = new ArrayList<>();
        lake(failures);
        fromWater(failures);
        cliff(failures);
        lavaWall(failures);
        enclosedTarget(failures);
        longRoutePiece(failures);
        unknownBand(failures);
        noWaterBoat(failures);
        twoLakes(failures);
        riverIsland(failures);
        routeProgress(failures);
        routeFollower(failures);
        performance(failures);
        return failures;
    }

    public static void main(String[] args) {
        List<String> failures = run();
        for (String failure : failures) {
            System.out.println("FAIL " + failure);
        }
        if (!failures.isEmpty()) {
            System.exit(1);
        }
    }

    /** Starting in the middle of a lake (in a boat, swimming, flying over it) and a target out on the water. */
    private static void fromWater(List<String> failures) {
        char[][] grid = grid(100, 60, '.');
        border(grid, '#');
        rect(grid, 20, 10, 79, 49, '~');
        GridSource src = new GridSource(rows(grid));
        Route boat = PathFinder.find(src, 50, 30, 95, 30, Mode.BOAT, PathFinder.Limits.DEFAULT, null);
        expect(failures, boat.status() == Route.Status.FOUND, "from water: boat from mid-lake status is " + boat.status());
        expect(failures, !boat.points().isEmpty() && boat.points().get(1).leg() == Leg.BOAT,
                "from water: boat from mid-lake does not start in the boat");
        Route horse = PathFinder.find(src, 50, 30, 95, 30, Mode.HORSE, PathFinder.Limits.DEFAULT, null);
        expect(failures, horse.status() == Route.Status.FOUND, "from water: horse from mid-lake status is " + horse.status());
        Route toWater = PathFinder.find(src, 5, 30, 50, 30, Mode.BOAT, PathFinder.Limits.DEFAULT, null);
        expect(failures, toWater.status() == Route.Status.FOUND, "from water: boat to mid-lake status is " + toWater.status());
        expect(failures, !toWater.points().isEmpty() && toWater.points().get(toWater.points().size() - 1).x() == 50,
                "from water: boat to mid-lake does not end on the water target");
        System.out.println(String.format(Locale.ROOT, "pathfinder from water: boat %.1f, horse %.1f, to water %.1f",
                boat.length(), horse.length(), toWater.length()));
    }

    private static void lake(List<String> failures) {
        char[][] grid = grid(100, 60, '.');
        border(grid, '#');
        rect(grid, 30, 10, 69, 49, '~');
        GridSource src = new GridSource(rows(grid));
        int ax = 10;
        int az = 30;
        int bx = 90;
        int bz = 30;
        Route boat = PathFinder.find(src, ax, az, bx, bz, Mode.BOAT, PathFinder.Limits.DEFAULT, null);
        Route horse = PathFinder.find(src, ax, az, bx, bz, Mode.HORSE, PathFinder.Limits.DEFAULT, null);

        expect(failures, boat.status() == Route.Status.FOUND, "lake: boat status is " + boat.status());
        int firstBoat = -1;
        int lastBoat = -1;
        boolean boatInLake = false;
        for (int i = 0; i < boat.points().size(); i++) {
            RoutePoint p = boat.points().get(i);
            if (p.leg() == Leg.BOAT) {
                if (firstBoat < 0) {
                    firstBoat = i;
                }
                lastBoat = i;
                if (p.x() >= 30 && p.x() <= 69 && p.z() >= 10 && p.z() <= 49) {
                    boatInLake = true;
                }
            }
        }
        expect(failures, firstBoat > 0, "lake: boat route has no BOAT stretch after land");
        expect(failures, boatInLake, "lake: boat route does not cross the lake in a boat");
        boolean walkBefore = false;
        boolean walkAfter = false;
        for (int i = 0; i < firstBoat; i++) {
            if (boat.points().get(i).leg() == Leg.WALK) {
                walkBefore = true;
            }
        }
        for (int i = lastBoat + 1; i < boat.points().size(); i++) {
            if (boat.points().get(i).leg() == Leg.WALK) {
                walkAfter = true;
            }
        }
        expect(failures, walkBefore, "lake: boat route has no WALK stretch before the water");
        expect(failures, walkAfter, "lake: boat route has no WALK stretch after the water");

        expect(failures, horse.status() == Route.Status.FOUND, "lake: horse status is " + horse.status());
        boolean horseInLake = false;
        for (RoutePoint p : horse.points()) {
            if (p.x() >= 30 && p.x() <= 69 && p.z() >= 10 && p.z() <= 49) {
                horseInLake = true;
                break;
            }
        }
        expect(failures, !horseInLake, "lake: horse route enters the lake");
        expect(failures, horse.length() > 80.0, "lake: horse route is no longer than the straight line (" + horse.length() + ")");
        expect(failures, boat.length() < horse.length(), "lake: boat route is not shorter than horse route");
        System.out.println(String.format(Locale.ROOT, "pathfinder lake: boat %.1f (%d expanded), horse %.1f (%d expanded)",
                boat.length(), boat.expanded(), horse.length(), horse.expanded()));
    }

    private static void cliff(List<String> failures) {
        char[][] grid = grid(50, 60, '.');
        border(grid, '#');
        rect(grid, 15, 1, 48, 58, '5');
        for (int z = 50; z <= 53; z++) {
            grid[z][15] = '1';
            grid[z][16] = '2';
            grid[z][17] = '3';
            grid[z][18] = '4';
        }
        GridSource src = new GridSource(rows(grid));
        Route raw = PathFinder.findRaw(src, 5, 30, 40, 30, Mode.HORSE, PathFinder.Limits.DEFAULT, null);
        expect(failures, raw.status() == Route.Status.FOUND, "cliff: raw horse status is " + raw.status());
        boolean onRamp = false;
        boolean knownPath = true;
        boolean heightsOk = true;
        for (int i = 0; i < raw.points().size(); i++) {
            RoutePoint p = raw.points().get(i);
            byte s = src.surface(p.x(), p.z());
            int f = src.floor(p.x(), p.z());
            if (Surface.kind(s) == Surface.UNKNOWN || f == Short.MIN_VALUE) {
                knownPath = false;
            }
            if (p.x() >= 15 && p.x() <= 18 && p.z() >= 50 && p.z() <= 53 && p.y() >= 65 && p.y() <= 68) {
                onRamp = true;
            }
            if (i > 0) {
                int dy = p.y() - raw.points().get(i - 1).y();
                if (dy > 1 || dy < -3) {
                    heightsOk = false;
                }
            }
        }
        expect(failures, knownPath, "cliff: raw route passes through unknown cells");
        expect(failures, onRamp, "cliff: horse route does not use the ramp");
        expect(failures, heightsOk, "cliff: raw route has a step higher than 1 up or 3 down");
        Route route = PathFinder.find(src, 5, 30, 40, 30, Mode.HORSE, PathFinder.Limits.DEFAULT, null);
        expect(failures, route.status() == Route.Status.FOUND, "cliff: simplified horse status is " + route.status());
    }

    private static void lavaWall(List<String> failures) {
        char[][] grid = grid(50, 40, '.');
        border(grid, '#');
        rect(grid, 25, 1, 25, 38, 'L');
        grid[30][25] = '.';
        GridSource src = new GridSource(rows(grid));
        Route raw = PathFinder.findRaw(src, 5, 10, 45, 10, Mode.HORSE, PathFinder.Limits.DEFAULT, null);
        expect(failures, raw.status() == Route.Status.FOUND, "lava wall: horse status is " + raw.status());
        boolean crossedGap = false;
        boolean crossedLava = false;
        for (RoutePoint p : raw.points()) {
            if (p.x() == 25) {
                if (p.z() == 30) {
                    crossedGap = true;
                } else {
                    crossedLava = true;
                }
            }
        }
        expect(failures, crossedGap, "lava wall: horse route does not pass through the gap");
        expect(failures, !crossedLava, "lava wall: horse route crosses lava");
    }

    private static void enclosedTarget(List<String> failures) {
        char[][] grid = grid(40, 30, '.');
        border(grid, '#');
        rect(grid, 23, 13, 27, 17, '#');
        rect(grid, 24, 14, 26, 16, '.');
        GridSource src = new GridSource(rows(grid));
        Route horse = PathFinder.find(src, 5, 15, 25, 15, Mode.HORSE, PathFinder.Limits.DEFAULT, null);
        expect(failures, horse.status() == Route.Status.NOT_FOUND, "enclosed: horse status is " + horse.status());
        expect(failures, horse.expanded() > 0 && horse.expanded() <= PathFinder.Limits.DEFAULT.maxExpanded(),
                "enclosed: horse expanded " + horse.expanded());
        Route boat = PathFinder.find(src, 5, 15, 25, 15, Mode.BOAT, PathFinder.Limits.DEFAULT, null);
        expect(failures, boat.status() == Route.Status.NOT_FOUND, "enclosed: boat status is " + boat.status());
    }

    private static void longRoutePiece(List<String> failures) {
        SurfaceSource openLand = new SurfaceSource() {
            @Override
            public byte surface(int x, int z) {
                return Surface.pack(Surface.LAND, false, 0);
            }

            @Override
            public int floor(int x, int z) {
                return 64;
            }
        };
        int startX = 0;
        int startZ = 0;
        int targetX = 3000;
        int targetZ = 0;
        Route first = PathFinder.find(openLand, startX, startZ, targetX, targetZ, Mode.HORSE,
                PathFinder.Limits.DEFAULT, null);
        expect(failures, first.status() == Route.Status.PARTIAL, "long route: first status is " + first.status());
        expect(failures, first.partial(), "long route: first route is not marked partial");
        expect(failures, !first.points().isEmpty(), "long route: first route has no points");
        if (!first.points().isEmpty()) {
            RoutePoint last = first.points().get(first.points().size() - 1);
            double dx = last.x() - startX;
            double dz = last.z() - startZ;
            double distance = Math.sqrt(dx * dx + dz * dz);
            expect(failures, distance >= 1950.0 - 1.0e-6 && distance <= 2000.0 + 1.0e-6,
                    "long route: piece ends at distance " + distance);
            Route second = PathFinder.find(openLand, last.x(), last.z(), targetX, targetZ, Mode.HORSE,
                    PathFinder.Limits.DEFAULT, null);
            expect(failures, second.status() == Route.Status.FOUND, "long route: second status is " + second.status());
            expect(failures, !second.partial(), "long route: second route is partial");
            if (second.status() == Route.Status.FOUND && !second.points().isEmpty()) {
                RoutePoint end = second.points().get(second.points().size() - 1);
                expect(failures, end.x() == targetX && end.z() == targetZ,
                        "long route: second route ends at " + end.x() + "," + end.z());
            }
            System.out.println(String.format(Locale.ROOT,
                    "pathfinder piece: last=(%d,%d) dist=%.1f first=%d expanded, second=%d expanded",
                    last.x(), last.z(), distance, first.expanded(), second.expanded()));
        }
    }

    private static void unknownBand(List<String> failures) {
        char[][] grid = grid(50, 30, '.');
        border(grid, '#');
        rect(grid, 20, 1, 24, 28, '?');
        GridSource src = new GridSource(rows(grid));
        Route route = PathFinder.find(src, 5, 15, 45, 15, Mode.HORSE, PathFinder.Limits.DEFAULT, null);
        expect(failures, route.status() == Route.Status.FOUND, "unknown band: status is " + route.status());
        boolean hasUnexplored = false;
        for (RoutePoint p : route.points()) {
            if (p.leg() == Leg.UNEXPLORED) {
                hasUnexplored = true;
                break;
            }
        }
        expect(failures, hasUnexplored, "unknown band: route has no UNEXPLORED leg");
    }

    private static void noWaterBoat(List<String> failures) {
        char[][] grid = grid(40, 20, '.');
        border(grid, '#');
        GridSource src = new GridSource(rows(grid));
        Route route = PathFinder.find(src, 5, 5, 35, 15, Mode.BOAT, PathFinder.Limits.DEFAULT, null);
        expect(failures, route.status() == Route.Status.FOUND, "no water: boat mode status is " + route.status());
        expect(failures, !route.points().isEmpty(), "no water: route has no points");
        boolean allWalk = true;
        for (RoutePoint p : route.points()) {
            if (p.leg() != Leg.WALK) {
                allWalk = false;
            }
        }
        expect(failures, allWalk, "no water: route has a leg other than WALK");
    }

    private static void twoLakes(List<String> failures) {
        char[][] grid = grid(140, 260, '.');
        border(grid, '#');
        rect(grid, 25, 30, 59, 229, '~');
        rect(grid, 66, 30, 100, 229, '~');
        GridSource src = new GridSource(rows(grid));
        long start = System.nanoTime();
        Route route = PathFinder.find(src, 20, 130, 106, 130, Mode.BOAT, PathFinder.Limits.DEFAULT, null);
        long elapsed = System.nanoTime() - start;
        double millis = elapsed / 1_000_000.0;
        expect(failures, route.status() == Route.Status.FOUND, "two lakes: status is " + route.status());
        List<Leg> runs = new ArrayList<>();
        List<Double> lengths = new ArrayList<>();
        collectRuns(route, runs, lengths);
        boolean order = runs.size() == 5 && runs.get(0) == Leg.WALK && runs.get(1) == Leg.BOAT
                && runs.get(2) == Leg.WALK && runs.get(3) == Leg.BOAT && runs.get(4) == Leg.WALK;
        expect(failures, order, "two lakes: leg runs are " + runs);
        double middleWalk = runs.size() >= 3 && runs.get(2) == Leg.WALK ? lengths.get(2) : -1.0;
        expect(failures, middleWalk <= 8.0, "two lakes: middle walk is " + middleWalk + " blocks");
        System.out.println(String.format(Locale.ROOT,
                "pathfinder two lakes: %.1f ms, %.1f blocks, expanded %d, runs %s, middle walk %.1f",
                millis, route.length(), route.expanded(), runs, middleWalk));
    }

    private static void riverIsland(List<String> failures) {
        char[][] grid = grid(84, 90, '.');
        border(grid, '#');
        rect(grid, 30, 5, 50, 84, '~');
        rect(grid, 38, 43, 42, 47, '.');
        GridSource src = new GridSource(rows(grid));
        long start = System.nanoTime();
        Route route = PathFinder.find(src, 10, 45, 70, 45, Mode.BOAT, PathFinder.Limits.DEFAULT, null);
        long elapsed = System.nanoTime() - start;
        double millis = elapsed / 1_000_000.0;
        expect(failures, route.status() == Route.Status.FOUND, "river island: status is " + route.status());
        List<Leg> runs = new ArrayList<>();
        List<Double> lengths = new ArrayList<>();
        collectRuns(route, runs, lengths);
        boolean order = runs.equals(List.of(Leg.WALK, Leg.BOAT, Leg.WALK));
        expect(failures, order, "river island: leg runs are " + runs);
        boolean aroundIsland = false;
        for (RoutePoint p : route.points()) {
            if (p.leg() == Leg.BOAT && p.x() >= 38 && p.x() <= 42 && (p.z() < 43 || p.z() > 47)) {
                aroundIsland = true;
            }
        }
        expect(failures, aroundIsland, "river island: boat does not pass beside the island");
        System.out.println(String.format(Locale.ROOT,
                "pathfinder river island: %.1f ms, %.1f blocks, expanded %d, runs %s",
                millis, route.length(), route.expanded(), runs));
    }

    private static void collectRuns(Route route, List<Leg> runs, List<Double> lengths) {
        List<RoutePoint> points = route.points();
        for (int i = 1; i < points.size(); i++) {
            RoutePoint a = points.get(i - 1);
            RoutePoint b = points.get(i);
            Leg leg = b.leg();
            double dx = b.x() - a.x();
            double dz = b.z() - a.z();
            double length = Math.sqrt(dx * dx + dz * dz);
            if (!runs.isEmpty() && runs.get(runs.size() - 1) == leg) {
                lengths.set(lengths.size() - 1, lengths.get(lengths.size() - 1) + length);
            } else {
                runs.add(leg);
                lengths.add(length);
            }
        }
    }

    private static void routeProgress(List<String> failures) {
        List<RoutePoint> straight = List.of(
                new RoutePoint(0, 64, 0, Leg.WALK),
                new RoutePoint(10, 64, 0, Leg.WALK));
        RouteProgress.Progress line = RouteProgress.of(straight, 4.0, 3.0);
        expect(failures, line.segment() == 0, "route progress straight: segment is " + line.segment());
        expect(failures, Math.abs(line.alongX() - 4.0) < 1.0e-6 && Math.abs(line.alongZ()) < 1.0e-6,
                "route progress straight: along is " + line.alongX() + "," + line.alongZ());
        expect(failures, Math.abs(line.remaining() - 6.0) < 1.0e-6, "route progress straight: remaining is " + line.remaining());
        expect(failures, Math.abs(line.offRoute() - 3.0) < 1.0e-6, "route progress straight: offRoute is " + line.offRoute());

        List<RoutePoint> corner = List.of(
                new RoutePoint(0, 64, 0, Leg.WALK),
                new RoutePoint(10, 64, 0, Leg.RIDE),
                new RoutePoint(10, 64, 10, Leg.RIDE));
        RouteProgress.Progress lShape = RouteProgress.of(corner, 5.0, 1.0);
        expect(failures, lShape.segment() == 0, "route progress L: segment is " + lShape.segment());
        expect(failures, Math.abs(lShape.alongX() - 5.0) < 1.0e-6 && Math.abs(lShape.alongZ()) < 1.0e-6,
                "route progress L: along is " + lShape.alongX() + "," + lShape.alongZ());
        expect(failures, Math.abs(lShape.remaining() - 15.0) < 1.0e-6, "route progress L: remaining is " + lShape.remaining());
        expect(failures, Math.abs(lShape.offRoute() - 1.0) < 1.0e-6, "route progress L: offRoute is " + lShape.offRoute());
        expect(failures, RouteProgress.nextTurn(corner, lShape, 5.0, 1.0) == 1,
                "route progress L: next turn is " + RouteProgress.nextTurn(corner, lShape, 5.0, 1.0));
        RouteProgress.Progress lEnd = RouteProgress.of(corner, 10.0, 7.0);
        expect(failures, lEnd.segment() == 1, "route progress L end: segment is " + lEnd.segment());
        expect(failures, Math.abs(lEnd.remaining() - 3.0) < 1.0e-6, "route progress L end: remaining is " + lEnd.remaining());
        expect(failures, RouteProgress.nextTurn(corner, lEnd, 10.0, 7.0) == 2,
                "route progress L end: next turn is " + RouteProgress.nextTurn(corner, lEnd, 10.0, 7.0));

        RouteProgress.Progress before = RouteProgress.of(straight, -5.0, 0.0);
        expect(failures, before.segment() == 0, "route progress before start: segment is " + before.segment());
        expect(failures, Math.abs(before.alongX()) < 1.0e-6 && Math.abs(before.alongZ()) < 1.0e-6,
                "route progress before start: along is " + before.alongX() + "," + before.alongZ());
        expect(failures, Math.abs(before.remaining() - 10.0) < 1.0e-6, "route progress before start: remaining is " + before.remaining());
        expect(failures, Math.abs(before.offRoute() - 5.0) < 1.0e-6, "route progress before start: offRoute is " + before.offRoute());

        RouteProgress.Progress past = RouteProgress.of(straight, 15.0, 0.0);
        expect(failures, past.segment() == 0, "route progress past end: segment is " + past.segment());
        expect(failures, Math.abs(past.alongX() - 10.0) < 1.0e-6 && Math.abs(past.alongZ()) < 1.0e-6,
                "route progress past end: along is " + past.alongX() + "," + past.alongZ());
        expect(failures, Math.abs(past.remaining()) < 1.0e-6, "route progress past end: remaining is " + past.remaining());
        expect(failures, Math.abs(past.offRoute() - 5.0) < 1.0e-6, "route progress past end: offRoute is " + past.offRoute());

        List<RoutePoint> single = List.of(new RoutePoint(3, 70, 4, Leg.WALK));
        RouteProgress.Progress one = RouteProgress.of(single, 3.0, 4.0);
        expect(failures, one.segment() == 0 && one.remaining() == 0.0 && one.offRoute() == 0.0,
                "route progress single point: " + one);
    }

    private static void routeFollower(List<String> failures) {
        List<RoutePoint> straight = List.of(
                new RoutePoint(0, 64, 0, Leg.WALK),
                new RoutePoint(100, 64, 0, Leg.WALK));
        Route full = new Route(Route.Status.FOUND, straight, 100.0, false, 0);
        long now = 100_000L;
        expect(failures, RouteFollower.decide(full, 100, 0, 50.0, 0.0, now, 0L) == RouteFollower.Action.NONE,
                "follower on route: not NONE");
        expect(failures,
                RouteFollower.decide(full, 100, 0, 50.0, 20.0, now, 0L) == RouteFollower.Action.REROUTE,
                "follower 20 off route: not REROUTE");
        expect(failures,
                RouteFollower.decide(full, 100, 0, 50.0, 20.0, now, now - 2000L) == RouteFollower.Action.NONE,
                "follower off route within 3 s: not NONE");
        List<RoutePoint> partialPoints = List.of(
                new RoutePoint(0, 64, 0, Leg.WALK),
                new RoutePoint(400, 64, 0, Leg.WALK));
        Route partial = new Route(Route.Status.PARTIAL, partialPoints, 400.0, true, 0);
        expect(failures, RouteFollower.decide(partial, 1000, 0, 250.0, 0.0, now, 0L) == RouteFollower.Action.NEXT_PIECE,
                "follower partial route 150 from end: not NEXT_PIECE");
        expect(failures, RouteFollower.decide(full, 100, 0, 97.0, 0.0, now, 0L) == RouteFollower.Action.ARRIVED,
                "follower 3 from target: not ARRIVED");
        expect(failures, RouteFollower.decide(null, 100, 0, 97.0, 0.0, now, now) == RouteFollower.Action.ARRIVED,
                "follower 3 from target without route: not ARRIVED");
        List<RoutePoint> unexploredPoints = List.of(
                new RoutePoint(0, 64, 0, Leg.WALK),
                new RoutePoint(100, 64, 0, Leg.WALK),
                new RoutePoint(300, 64, 0, Leg.UNEXPLORED));
        Route unexplored = new Route(Route.Status.FOUND, unexploredPoints, 300.0, false, 0);
        expect(failures, RouteFollower.decide(unexplored, 300, 0, 0.0, 0.0, now, now - 16000L) == RouteFollower.Action.REFRESH,
                "follower unexplored leg 100 ahead after 16 s: not REFRESH");
        expect(failures, RouteFollower.decide(unexplored, 300, 0, 0.0, 0.0, now, now - 10000L) == RouteFollower.Action.NONE,
                "follower unexplored leg 100 ahead after 10 s: not NONE");
        expect(failures, RouteFollower.decide(full, 100, 0, 50.0, 0.0, now, now - 16000L) == RouteFollower.Action.NONE,
                "follower explored route after 16 s: not NONE");
    }

    private static void performance(List<String> failures) {
        final int size = 2000;
        final byte[] surfaces = new byte[size * size];
        final short[] floors = new short[size * size];
        byte land = Surface.pack(Surface.LAND, false, 0);
        for (int i = 0; i < surfaces.length; i++) {
            surfaces[i] = land;
            floors[i] = 64;
        }
        Random random = new Random(20261227L);
        int startX = 100;
        int startZ = 1000;
        int targetX = 1300;
        int targetZ = 1000;
        for (int i = 0; i < 1200; i++) {
            int ox = random.nextInt(size - 6);
            int oz = random.nextInt(size - 6);
            int w = 2 + random.nextInt(4);
            int h = 2 + random.nextInt(4);
            if (startX >= ox - 4 && startX <= ox + w + 4 && startZ >= oz - 4 && startZ <= oz + h + 4) {
                continue;
            }
            if (targetX >= ox - 4 && targetX <= ox + w + 4 && targetZ >= oz - 4 && targetZ <= oz + h + 4) {
                continue;
            }
            char c;
            switch (random.nextInt(5)) {
                case 0:
                case 1:
                    c = '#';
                    break;
                case 2:
                    c = 'L';
                    break;
                case 3:
                    c = 'x';
                    break;
                default:
                    c = '~';
                    break;
            }
            byte packed = packOf(c);
            short floor = (short) floorOf(c);
            for (int dz = 0; dz < h; dz++) {
                for (int dx = 0; dx < w; dx++) {
                    int idx = (oz + dz) * size + (ox + dx);
                    surfaces[idx] = packed;
                    floors[idx] = floor;
                }
            }
        }
        SurfaceSource src = new SurfaceSource() {
            @Override
            public byte surface(int x, int z) {
                if (x < 0 || x >= size || z < 0 || z >= size) {
                    return (byte) Surface.UNKNOWN;
                }
                return surfaces[z * size + x];
            }

            @Override
            public int floor(int x, int z) {
                if (x < 0 || x >= size || z < 0 || z >= size) {
                    return Short.MIN_VALUE;
                }
                return floors[z * size + x];
            }
        };
        for (Mode mode : new Mode[] {Mode.HORSE, Mode.BOAT}) {
            long start = System.nanoTime();
            Route route = PathFinder.find(src, startX, startZ, targetX, targetZ, mode, PathFinder.Limits.DEFAULT, null);
            long elapsed = System.nanoTime() - start;
            double millis = elapsed / 1_000_000.0;
            System.out.println(String.format(Locale.ROOT, "pathfinder perf %s: %.1f ms, expanded %d, status %s",
                    mode, millis, route.expanded(), route.status()));
            expect(failures, route.status() == Route.Status.FOUND, "perf " + mode + ": status is " + route.status());
            expect(failures, elapsed < 1_500_000_000L, "perf " + mode + ": took " + millis + " ms");
        }
    }

    private static void expect(List<String> failures, boolean ok, String message) {
        if (!ok) {
            failures.add(message);
        }
    }

    private static char[][] grid(int width, int height, char fill) {
        char[][] grid = new char[height][width];
        for (int z = 0; z < height; z++) {
            java.util.Arrays.fill(grid[z], fill);
        }
        return grid;
    }

    private static void border(char[][] grid, char c) {
        int height = grid.length;
        int width = grid[0].length;
        for (int x = 0; x < width; x++) {
            grid[0][x] = c;
            grid[height - 1][x] = c;
        }
        for (int z = 0; z < height; z++) {
            grid[z][0] = c;
            grid[z][width - 1] = c;
        }
    }

    private static void rect(char[][] grid, int x0, int z0, int x1, int z1, char c) {
        int height = grid.length;
        int width = grid[0].length;
        for (int z = Math.max(0, z0); z <= Math.min(height - 1, z1); z++) {
            for (int x = Math.max(0, x0); x <= Math.min(width - 1, x1); x++) {
                grid[z][x] = c;
            }
        }
    }

    private static String[] rows(char[][] grid) {
        String[] rows = new String[grid.length];
        for (int z = 0; z < grid.length; z++) {
            rows[z] = new String(grid[z]);
        }
        return rows;
    }

    private static byte packOf(char c) {
        switch (c) {
            case '.':
                return Surface.pack(Surface.LAND, false, 0);
            case '~':
                return Surface.pack(Surface.WATER, false, 3);
            case 's':
                return Surface.pack(Surface.WATER, false, 1);
            case '#':
                return Surface.pack(Surface.LAND, true, 0);
            case 'L':
                return Surface.pack(Surface.LAVA, false, 0);
            case 'x':
                return Surface.pack(Surface.HAZARD, false, 0);
            case 'I':
                return Surface.pack(Surface.ICE, false, 0);
            case '?':
                return Surface.pack(Surface.UNKNOWN, false, 0);
            default:
                if (c >= '0' && c <= '9') {
                    return Surface.pack(Surface.LAND, false, 0);
                }
                return Surface.pack(Surface.UNKNOWN, false, 0);
        }
    }

    private static int floorOf(char c) {
        switch (c) {
            case '~':
                return 63;
            case 's':
                return 64;
            case '?':
                return Short.MIN_VALUE;
            default:
                if (c >= '0' && c <= '9') {
                    return 64 + (c - '0');
                }
                return 64;
        }
    }

    private static final class GridSource implements SurfaceSource {
        private final int width;
        private final int height;
        private final byte[] surfaces;
        private final int[] floors;

        GridSource(String[] rows) {
            height = rows.length;
            int w = 0;
            for (String row : rows) {
                w = Math.max(w, row.length());
            }
            width = w;
            surfaces = new byte[width * height];
            floors = new int[width * height];
            for (int i = 0; i < floors.length; i++) {
                floors[i] = Short.MIN_VALUE;
            }
            for (int z = 0; z < height; z++) {
                String row = rows[z];
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    surfaces[z * width + x] = packOf(c);
                    floors[z * width + x] = floorOf(c);
                }
            }
        }

        @Override
        public byte surface(int x, int z) {
            if (x < 0 || x >= width || z < 0 || z >= height) {
                return (byte) Surface.UNKNOWN;
            }
            return surfaces[z * width + x];
        }

        @Override
        public int floor(int x, int z) {
            if (x < 0 || x >= width || z < 0 || z >= height) {
                return Short.MIN_VALUE;
            }
            return floors[z * width + x];
        }
    }
}
