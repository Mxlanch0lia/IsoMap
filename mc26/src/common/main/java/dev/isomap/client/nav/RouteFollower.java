package dev.isomap.client.nav;

import java.util.List;

/** Decides what to do with the active route while the player travels. Pure geometry and time, no game classes. */
public final class RouteFollower {
    public enum Action { NONE, REROUTE, NEXT_PIECE, REFRESH, ARRIVED }

    /** Distance to the target at which the player has arrived. */
    public static final double ARRIVE_DISTANCE = 5.0;
    /** Shortest gap between route requests. */
    public static final long MIN_REQUEST_INTERVAL_MS = 3000L;
    /** Distance from the route beyond which a new search starts. */
    public static final double OFF_ROUTE_DISTANCE = 12.0;
    /** Remaining length of a partial route at which the next piece is built. */
    public static final double NEXT_PIECE_REMAINING = 200.0;
    /** How far ahead along the route an unexplored leg triggers a refresh. */
    public static final double REFRESH_LOOKAHEAD = 300.0;
    /** Minimum age of a request before an unexplored leg ahead triggers a refresh. */
    public static final long REFRESH_INTERVAL_MS = 15000L;

    private RouteFollower() {}

    public static Action decide(Route route, int targetX, int targetZ, double px, double pz, long nowMs,
            long lastRequestMs) {
        double tx = targetX - px;
        double tz = targetZ - pz;
        if (Math.sqrt(tx * tx + tz * tz) <= ARRIVE_DISTANCE) {
            return Action.ARRIVED;
        }
        if (route == null || route.points().size() < 2) {
            return Action.NONE;
        }
        long sinceRequest = nowMs - lastRequestMs;
        if (sinceRequest < MIN_REQUEST_INTERVAL_MS) {
            return Action.NONE;
        }
        List<RoutePoint> points = route.points();
        RouteProgress.Progress progress = RouteProgress.of(points, px, pz);
        if (progress.offRoute() > OFF_ROUTE_DISTANCE) {
            return Action.REROUTE;
        }
        if (route.partial() && progress.remaining() <= NEXT_PIECE_REMAINING) {
            return Action.NEXT_PIECE;
        }
        if (sinceRequest >= REFRESH_INTERVAL_MS && hasUnexploredAhead(points, progress)) {
            return Action.REFRESH;
        }
        return Action.NONE;
    }

    /** True when an unexplored leg belongs to a segment that starts within the lookahead along the route ahead. */
    private static boolean hasUnexploredAhead(List<RoutePoint> points, RouteProgress.Progress progress) {
        int n = points.size();
        // Offset from the player's projection to the start of the current segment; negative when it starts behind.
        double offset = -distance(progress.alongX(), progress.alongZ(), points.get(progress.segment()).x(),
                points.get(progress.segment()).z());
        for (int i = progress.segment(); i < n - 1; i++) {
            if (offset >= 0.0 && offset <= REFRESH_LOOKAHEAD && points.get(i + 1).leg() == Leg.UNEXPLORED) {
                return true;
            }
            if (offset > REFRESH_LOOKAHEAD) {
                return false;
            }
            if (i == progress.segment()) {
                offset = distance(progress.alongX(), progress.alongZ(), points.get(i + 1).x(), points.get(i + 1).z());
            } else {
                RoutePoint end = points.get(i + 1);
                offset += distance(points.get(i).x(), points.get(i).z(), end.x(), end.z());
            }
        }
        return false;
    }

    private static double distance(double ax, double az, double bx, double bz) {
        double dx = bx - ax;
        double dz = bz - az;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
