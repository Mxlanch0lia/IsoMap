package dev.isomap.client.nav;

import java.util.List;

/**
 * Result of a route search. {@code length} is the sum of horizontal distances between the points. {@code partial} marks a
 * route that ends at the best point toward a target beyond the piece limit.
 */
public record Route(Status status, List<RoutePoint> points, double length, boolean partial, int expanded) {
    public enum Status { FOUND, PARTIAL, NOT_FOUND, TIMEOUT, CANCELLED }
}
