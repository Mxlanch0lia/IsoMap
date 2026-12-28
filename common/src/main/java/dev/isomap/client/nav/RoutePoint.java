package dev.isomap.client.nav;

/** One point of a route; {@code leg} describes the stretch from the previous point to this one. */
public record RoutePoint(int x, int y, int z, Leg leg) {}
