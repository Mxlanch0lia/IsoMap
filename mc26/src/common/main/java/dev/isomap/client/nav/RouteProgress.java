package dev.isomap.client.nav;

import java.util.List;

/** Where a player is along a route and where the next turn is. Pure geometry, no Minecraft classes. */
public final class RouteProgress {
    private static final double TURN_DISTANCE = 4.0;

    /**
     * @param segment index of the segment points[i] to points[i+1] nearest to the player
     * @param alongX,alongZ the nearest point on that segment
     * @param remaining distance from that point to the end of the route along the polyline
     * @param offRoute distance from the player to that point
     */
    public record Progress(int segment, double alongX, double alongZ, double remaining, double offRoute) {}

    private RouteProgress() {}

    public static Progress of(List<RoutePoint> points, double px, double pz) {
        int n = points.size();
        if (n == 0) {
            return new Progress(0, px, pz, 0.0, 0.0);
        }
        if (n == 1) {
            RoutePoint only = points.get(0);
            double dx = px - only.x();
            double dz = pz - only.z();
            return new Progress(0, only.x(), only.z(), 0.0, Math.sqrt(dx * dx + dz * dz));
        }
        int bestSegment = 0;
        double bestX = 0.0;
        double bestZ = 0.0;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n - 1; i++) {
            RoutePoint a = points.get(i);
            RoutePoint b = points.get(i + 1);
            double ax = a.x();
            double az = a.z();
            double dx = b.x() - ax;
            double dz = b.z() - az;
            double lenSq = dx * dx + dz * dz;
            double t = lenSq == 0.0 ? 0.0 : ((px - ax) * dx + (pz - az) * dz) / lenSq;
            if (t < 0.0) {
                t = 0.0;
            } else if (t > 1.0) {
                t = 1.0;
            }
            double x = ax + dx * t;
            double z = az + dz * t;
            double ex = px - x;
            double ez = pz - z;
            double distSq = ex * ex + ez * ez;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                bestSegment = i;
                bestX = x;
                bestZ = z;
            }
        }
        RoutePoint endOfSegment = points.get(bestSegment + 1);
        double remaining = distance(bestX, bestZ, endOfSegment.x(), endOfSegment.z());
        for (int i = bestSegment + 1; i < n - 1; i++) {
            RoutePoint a = points.get(i);
            RoutePoint b = points.get(i + 1);
            remaining += distance(a.x(), a.z(), b.x(), b.z());
        }
        return new Progress(bestSegment, bestX, bestZ, remaining, Math.sqrt(bestDistSq));
    }

    /** Index of the first point after the current segment's start that is farther than 4 blocks from the player, or the last point. */
    public static int nextTurn(List<RoutePoint> points, Progress progress, double px, double pz) {
        int n = points.size();
        if (n <= 1) {
            return 0;
        }
        int start = Math.max(0, Math.min(progress.segment(), n - 2));
        for (int i = start + 1; i < n; i++) {
            RoutePoint point = points.get(i);
            double dx = point.x() - px;
            double dz = point.z() - pz;
            if (Math.sqrt(dx * dx + dz * dz) > TURN_DISTANCE) {
                return i;
            }
        }
        return n - 1;
    }

    private static double distance(double ax, double az, double bx, double bz) {
        double dx = bx - ax;
        double dz = bz - az;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
