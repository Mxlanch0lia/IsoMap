package dev.isomap.client.render;

import dev.isomap.client.map.ChunkSnapshot;
import dev.isomap.client.nav.Leg;
import dev.isomap.client.nav.Route;
import dev.isomap.client.nav.RouteManager;
import dev.isomap.client.nav.RoutePlanner;
import dev.isomap.client.nav.RoutePoint;
import dev.isomap.client.nav.RouteProgress;
import dev.isomap.client.ui.Theme;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import org.joml.Vector3f;

/** The active route drawn over the map: dotted along the terrain, a target at the end, a dashed hint for the rest. */
public final class RouteRenderer {
    private static final int BOAT_COLOR = 0x3FA9F5;
    private static final int WALK_COLOR = 0x7BD35A;
    private static final int RIDE_COLOR = 0xE0B040;
    private static final int UNEXPLORED_COLOR = 0xB0B0B0;
    private static final int DOT_SPACING = 4;
    private static final int SPARSE_SPACING = 8;
    private static final double SAMPLE_STEP = 2.0;
    private static final double TARGET_EPSILON = 1.0e-3;
    private static final Vector3f POINT = new Vector3f();

    /** Dots drawn in the last call to {@link #draw}; read by the QA harness. */
    public static int lastDotCount;
    /** The line last written under the minimap, or null when there was none; read by the QA harness. */
    @Nullable
    public static String lastRouteLine;

    /** The text and colour of the info line under the minimap for the current route, or null if there is none. */
    public record RouteLine(String text, int rgb) {}

    private RouteRenderer() {}

    public static int legColor(Leg leg) {
        return switch (leg) {
            case BOAT -> BOAT_COLOR;
            case WALK -> WALK_COLOR;
            case RIDE -> RIDE_COLOR;
            case UNEXPLORED -> UNEXPLORED_COLOR;
        };
    }

    @Nullable
    public static RouteLine routeLine() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            return null;
        }
        RouteManager.Target target = RouteManager.target();
        if (target != null && RoutePlanner.busy()) {
            return new RouteLine(Component.translatable("isomap.route.hud_searching").getString(), Theme.TEXT_DIM & 0xFFFFFF);
        }
        Route route = RouteManager.route();
        if (route == null || route.points().isEmpty()) {
            return null;
        }
        List<RoutePoint> points = route.points();
        RouteProgress.Progress progress = RouteProgress.of(points, player.getX(), player.getZ());
        int segment = Math.max(0, Math.min(progress.segment(), Math.max(0, points.size() - 2)));
        Leg leg = points.size() >= 2 ? points.get(segment + 1).leg() : points.get(0).leg();
        String text;
        if (route.partial()) {
            text = Component.translatable("isomap.route.hud_partial", Math.round(progress.remaining())).getString();
        } else {
            text = Component.translatable("isomap.route.hud", Math.round(progress.remaining()), Math.round(route.length())).getString();
        }
        return new RouteLine(text, legColor(leg) & 0xFFFFFF);
    }

    public static void draw(GuiGraphicsExtractor g, MapView view, int cx, int cy, int halfW, int halfH, float alpha) {
        lastDotCount = 0;
        Route route = RouteManager.route();
        if (route == null || route.points().size() < 2) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        List<RoutePoint> points = route.points();
        RouteProgress.Progress progress = RouteProgress.of(points, player.getX(), player.getZ());
        int segment = Math.max(0, Math.min(progress.segment(), points.size() - 2));
        RoutePoint from = points.get(segment);
        RoutePoint to = points.get(segment + 1);
        double startY = interpolateY(from, to, progress.alongX(), progress.alongZ());
        Drawer drawer = new Drawer(g, view, cx, cy, halfW, halfH, alpha);
        drawer.walkSegment(progress.alongX(), startY, progress.alongZ(), to.x(), to.y(), to.z(), to.leg());
        for (int i = segment + 1; i < points.size() - 1; i++) {
            RoutePoint a = points.get(i);
            RoutePoint b = points.get(i + 1);
            drawer.walkSegment(a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), b.leg());
        }

        RoutePoint last = points.get(points.size() - 1);
        double lastY = drawer.sampleY(last.x(), last.z(), last.y());
        view.project(last.x() + 0.5, lastY, last.z() + 0.5, POINT);
        int targetX = Math.round(cx + POINT.x);
        int targetY = Math.round(cy + POINT.y);
        boolean targetInside = Math.abs(targetX - cx) <= halfW && Math.abs(targetY - cy) <= halfH;
        if (targetInside) {
            int rgb = legColor(last.leg()) & 0xFFFFFF;
            g.fill(targetX - 3, targetY - 3, targetX + 3, targetY + 3, argb(0x000000, alpha * 0.6f));
            g.fill(targetX - 2, targetY - 2, targetX + 2, targetY + 2, argb(rgb, alpha));
            g.fill(targetX - 1, targetY - 1, targetX + 1, targetY + 1, argb(0xFFFFFF, alpha));
        }

        if (route.partial()) {
            RouteManager.Target realTarget = RouteManager.target();
            if (realTarget != null) {
                double dx = realTarget.x() - last.x();
                double dz = realTarget.z() - last.z();
                if (dx * dx + dz * dz > TARGET_EPSILON) {
                    view.project(last.x() + 0.5, lastY, last.z() + 0.5, POINT);
                    float ax = POINT.x;
                    float ay = POINT.y;
                    view.project(realTarget.x() + 0.5, lastY, realTarget.z() + 0.5, POINT);
                    float bx = POINT.x;
                    float by = POINT.y;
                    double length = Math.hypot(bx - ax, by - ay);
                    for (double d = SPARSE_SPACING; d <= length + 1.0e-6; d += SPARSE_SPACING) {
                        double t = d / length;
                        drawer.placeRawDot((float) (ax + (bx - ax) * t), (float) (ay + (by - ay) * t), UNEXPLORED_COLOR);
                    }
                }
            }
        }
        lastDotCount = drawer.dots;
    }

    private static double interpolateY(RoutePoint a, RoutePoint b, double x, double z) {
        double dx = b.x() - a.x();
        double dz = b.z() - a.z();
        double lenSq = dx * dx + dz * dz;
        if (lenSq == 0.0) {
            return a.y();
        }
        double t = ((x - a.x()) * dx + (z - a.z()) * dz) / lenSq;
        if (t < 0.0) {
            t = 0.0;
        } else if (t > 1.0) {
            t = 1.0;
        }
        return a.y() + (b.y() - a.y()) * t;
    }

    private static int argb(int rgb, float alpha) {
        int a = (int) (Math.max(0f, Math.min(1f, alpha)) * 255f);
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    private static final class Drawer {
        private final GuiGraphicsExtractor g;
        private final MapView view;
        private final int cx;
        private final int cy;
        private final int halfW;
        private final int halfH;
        private final float alpha;
        private double pathDistance;
        private double nextDot;
        private int dots;
        private Leg dashLeg;
        private boolean dashDraw = true;

        Drawer(GuiGraphicsExtractor g, MapView view, int cx, int cy, int halfW, int halfH, float alpha) {
            this.g = g;
            this.view = view;
            this.cx = cx;
            this.cy = cy;
            this.halfW = halfW;
            this.halfH = halfH;
            this.alpha = alpha;
        }

        double sampleY(int blockX, int blockZ, double fallback) {
            int floor = MapRuntime.terrain().floorAt(blockX, blockZ);
            if (floor != ChunkSnapshot.NO_DATA) {
                return MarkerRenderer.limitToCut(floor + 1.0);
            }
            int height = MapRuntime.terrain().heightAt(blockX, blockZ);
            if (height != ChunkSnapshot.NO_DATA) {
                return MarkerRenderer.limitToCut(height + 1.0);
            }
            return MarkerRenderer.limitToCut(fallback);
        }

        void walkSegment(double ax, double ay, double az, double bx, double by, double bz, Leg leg) {
            double dx = bx - ax;
            double dz = bz - az;
            double length = Math.sqrt(dx * dx + dz * dz);
            int steps = Math.max(1, (int) Math.ceil(length / SAMPLE_STEP));
            float prevX = 0f;
            float prevY = 0f;
            boolean havePrev = false;
            for (int s = 0; s <= steps; s++) {
                double t = (double) s / steps;
                double wx = ax + dx * t;
                double wz = az + dz * t;
                double wy = ay + (by - ay) * t;
                double y = sampleY((int) Math.floor(wx), (int) Math.floor(wz), wy);
                view.project(wx + 0.5, y, wz + 0.5, POINT);
                float sx = POINT.x;
                float sy = POINT.y;
                if (havePrev) {
                    double screenLength = Math.hypot(sx - prevX, sy - prevY);
                    if (screenLength > 1.0e-4) {
                        while (nextDot <= pathDistance + screenLength) {
                            double f = (nextDot - pathDistance) / screenLength;
                            if (f < 0.0) {
                                f = 0.0;
                            } else if (f > 1.0) {
                                f = 1.0;
                            }
                            placeCandidate((float) (prevX + (sx - prevX) * f), (float) (prevY + (sy - prevY) * f), leg);
                            nextDot += DOT_SPACING;
                        }
                        pathDistance += screenLength;
                    }
                }
                prevX = sx;
                prevY = sy;
                havePrev = true;
            }
        }

        private void placeCandidate(float relX, float relY, Leg leg) {
            if (leg == Leg.UNEXPLORED) {
                if (dashLeg != Leg.UNEXPLORED) {
                    dashLeg = Leg.UNEXPLORED;
                    dashDraw = true;
                }
                boolean draw = dashDraw;
                dashDraw = !dashDraw;
                if (!draw) {
                    return;
                }
            } else {
                dashLeg = leg;
                dashDraw = true;
            }
            placeRawDot(relX, relY, legColor(leg) & 0xFFFFFF);
        }

        void placeRawDot(float relX, float relY, int rgb) {
            int x = Math.round(cx + relX);
            int y = Math.round(cy + relY);
            if (Math.abs(x - cx) > halfW || Math.abs(y - cy) > halfH) {
                return;
            }
            g.fill(x - 2, y - 2, x + 2, y + 2, argb(0x000000, alpha * 0.6f));
            g.fill(x - 1, y - 1, x + 1, y + 1, argb(rgb, alpha));
            dots++;
        }
    }
}
