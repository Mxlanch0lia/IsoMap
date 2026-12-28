package dev.isomap.client.render;

import dev.isomap.client.gpu.GuiAccess;
import dev.isomap.client.map.ChunkSnapshot;
import dev.isomap.client.nav.Leg;
import dev.isomap.client.nav.Route;
import dev.isomap.client.nav.RouteManager;
import dev.isomap.client.nav.RoutePlanner;
import dev.isomap.client.nav.RoutePoint;
import dev.isomap.client.nav.RouteProgress;
import dev.isomap.client.ui.Theme;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

/** The active route drawn over the map: a solid line along the terrain, a target at the end, a dashed hint for the rest. */
public final class RouteRenderer {
    private static final int BOAT_COLOR = 0x3FA9F5;
    private static final int WALK_COLOR = 0x7BD35A;
    private static final int RIDE_COLOR = 0xE0B040;
    private static final int UNEXPLORED_COLOR = 0xB0B0B0;
    private static final float LINE_WIDTH = 3f;
    private static final float OUTLINE_WIDTH = 5f;
    private static final float DASH_ON = 6f;
    private static final float DASH_OFF = 4f;
    private static final double SAMPLE_STEP = 2.0;
    private static final double TARGET_EPSILON = 1.0e-3;
    private static final int SMOOTH_RADIUS = 2;
    private static final Vector3f POINT = new Vector3f();

    /** Segments drawn in the last call to {@link #draw}; read by the QA harness. */
    public static int lastDotCount;
    /** The line last written under the minimap, or null when there was none; read by the QA harness. */
    @Nullable
    public static String lastRouteLine;

    @Nullable
    private static Route cachedRoute;
    @Nullable
    private static Geometry cachedGeometry;
    @Nullable
    private static Geometry debugGeometry;
    private static final BatchSet outlineBatch = new BatchSet();
    private static final BatchSet colorBatch = new BatchSet();
    private static final BatchSet partialBatch = new BatchSet();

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

    /** Projected screen position (relative to the map centre) of a cached sample from the last draw; QA only. */
    public static boolean debugSample(int index, Vector3f out) {
        Geometry geo = debugGeometry;
        if (geo == null || index < 0 || index >= geo.x.length) {
            return false;
        }
        out.set(geo.screenX[index], geo.screenY[index], 0f);
        return true;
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

    public static void draw(GuiGraphicsExtractor g, MapView view, int cx, int cy, int halfW, int halfH, float alpha, float partialTick) {
        lastDotCount = 0;
        Route route = RouteManager.route();
        if (route == null || route.points().size() < 2) {
            cachedRoute = null;
            cachedGeometry = null;
            debugGeometry = null;
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            debugGeometry = null;
            return;
        }
        List<RoutePoint> points = route.points();
        Geometry geo = geometryFor(route, points);
        int sampleCount = geo.x.length;
        if (sampleCount == 0) {
            debugGeometry = null;
            return;
        }

        // Project the cached world-space samples once per frame; the terrain is never read here.
        for (int k = 0; k < sampleCount; k++) {
            view.project(geo.x[k] + 0.5, MarkerRenderer.limitToCut(geo.y[k]), geo.z[k] + 0.5, POINT);
            geo.screenX[k] = POINT.x;
            geo.screenY[k] = POINT.y;
            if (k == 0) {
                geo.cumulative[k] = 0.0;
            } else {
                geo.cumulative[k] = geo.cumulative[k - 1]
                        + Math.hypot(geo.screenX[k] - geo.screenX[k - 1], geo.screenY[k] - geo.screenY[k - 1]);
            }
        }
        debugGeometry = geo;

        double px = Mth.lerp(partialTick, player.xOld, player.getX());
        double pz = Mth.lerp(partialTick, player.zOld, player.getZ());
        RouteProgress.Progress progress = RouteProgress.of(points, px, pz);
        int seg = Math.max(0, Math.min(progress.segment(), points.size() - 2));
        RoutePoint segA = points.get(seg);
        RoutePoint segB = points.get(seg + 1);
        double segDx = segB.x() - segA.x();
        double segDz = segB.z() - segA.z();
        double segLen = geo.segLen[seg];
        double dAlong = 0.0;
        if (segLen > 1.0e-9) {
            dAlong = ((progress.alongX() - segA.x()) * segDx + (progress.alongZ() - segA.z()) * segDz) / segLen;
            if (dAlong < 0.0) {
                dAlong = 0.0;
            } else if (dAlong > segLen) {
                dAlong = segLen;
            }
        }
        int kStart = geo.segStart[seg];
        int kEnd = geo.segEnd[seg];
        int prevIdx = kStart;
        double prevOff = 0.0;
        int hiIdx = -1;
        double hiOff = segLen;
        for (int k = kStart; k <= kEnd; k++) {
            double off = 0.0;
            if (segLen > 1.0e-9) {
                off = ((geo.x[k] - segA.x()) * segDx + (geo.z[k] - segA.z()) * segDz) / segLen;
                if (off < 0.0) {
                    off = 0.0;
                } else if (off > segLen) {
                    off = segLen;
                }
            }
            if (off <= dAlong + 1.0e-9) {
                prevIdx = k;
                prevOff = off;
            } else {
                hiIdx = k;
                hiOff = off;
                break;
            }
        }
        double yAlong;
        if (hiIdx >= 0 && hiOff > prevOff + 1.0e-12) {
            double f = (dAlong - prevOff) / (hiOff - prevOff);
            if (f < 0.0) {
                f = 0.0;
            } else if (f > 1.0) {
                f = 1.0;
            }
            yAlong = geo.y[prevIdx] + (geo.y[hiIdx] - geo.y[prevIdx]) * f;
        } else {
            yAlong = geo.y[prevIdx];
        }
        int nextIdx = hiIdx >= 0 ? hiIdx : kEnd;
        Leg startLeg = segB.leg();

        view.project(progress.alongX() + 0.5, MarkerRenderer.limitToCut(yAlong), progress.alongZ() + 0.5, POINT);
        float startX = POINT.x;
        float startY = POINT.y;
        double baseDistance = geo.cumulative[prevIdx]
                + Math.hypot(startX - geo.screenX[prevIdx], startY - geo.screenY[prevIdx]);

        int vertexCount = 0;
        geo.vertexX[vertexCount] = startX;
        geo.vertexY[vertexCount] = startY;
        geo.vertexLeg[vertexCount] = startLeg;
        vertexCount++;
        for (int k = nextIdx; k < sampleCount; k++) {
            geo.vertexX[vertexCount] = geo.screenX[k];
            geo.vertexY[vertexCount] = geo.screenY[k];
            geo.vertexLeg[vertexCount] = geo.leg[k];
            vertexCount++;
        }

        double lastX = geo.screenX[sampleCount - 1];
        double lastY = geo.screenY[sampleCount - 1];
        int targetX = Math.round(cx + (float) lastX);
        int targetY = Math.round(cy + (float) lastY);
        boolean targetInside = Math.abs(targetX - cx) <= halfW && Math.abs(targetY - cy) <= halfH;
        Leg targetLeg = geo.leg[sampleCount - 1];

        outlineBatch.clear();
        emitLinePass(outlineBatch, geo, vertexCount, baseDistance, cx, cy, halfW, halfH, alpha, true);
        outlineBatch.flush(g, cx, cy, halfW, halfH);
        colorBatch.clear();
        int drawn = emitLinePass(colorBatch, geo, vertexCount, baseDistance, cx, cy, halfW, halfH, alpha, false);
        colorBatch.flush(g, cx, cy, halfW, halfH);

        if (targetInside) {
            int rgb = legColor(targetLeg) & 0xFFFFFF;
            g.fill(targetX - 3, targetY - 3, targetX + 3, targetY + 3, argb(0x000000, alpha * 0.6f));
            g.fill(targetX - 2, targetY - 2, targetX + 2, targetY + 2, argb(rgb, alpha));
            g.fill(targetX - 1, targetY - 1, targetX + 1, targetY + 1, argb(0xFFFFFF, alpha));
        }

        if (route.partial()) {
            RouteManager.Target realTarget = RouteManager.target();
            if (realTarget != null) {
                RoutePoint last = points.get(points.size() - 1);
                double dx = realTarget.x() - last.x();
                double dz = realTarget.z() - last.z();
                if (dx * dx + dz * dz > TARGET_EPSILON) {
                    double endY = MarkerRenderer.limitToCut(geo.y[sampleCount - 1]);
                    view.project(realTarget.x() + 0.5, endY, realTarget.z() + 0.5, POINT);
                    float bx = POINT.x;
                    float by = POINT.y;
                    double length = Math.hypot(bx - (float) lastX, by - (float) lastY);
                    if (length > 1.0e-4) {
                        partialBatch.clear();
                        emitDashed(partialBatch, (float) lastX, (float) lastY, bx, by, length, 0.0,
                                2f, argb(UNEXPLORED_COLOR, alpha), cx, cy, halfW, halfH);
                        partialBatch.flush(g, cx, cy, halfW, halfH);
                    }
                }
            }
        }
        lastDotCount = drawn;
    }

    private static Geometry geometryFor(Route route, List<RoutePoint> points) {
        if (route == cachedRoute && cachedGeometry != null) {
            return cachedGeometry;
        }
        cachedRoute = route;
        cachedGeometry = buildGeometry(route, points);
        return cachedGeometry;
    }

    private static Geometry buildGeometry(Route route, List<RoutePoint> points) {
        int segCount = points.size() - 1;
        int[] segStart = new int[segCount];
        int[] segEnd = new int[segCount];
        double[] segLen = new double[segCount];
        ArrayList<RawSample> raw = new ArrayList<>();
        for (int i = 0; i < segCount; i++) {
            RoutePoint a = points.get(i);
            RoutePoint b = points.get(i + 1);
            double ax = a.x();
            double az = a.z();
            double bx = b.x();
            double bz = b.z();
            double dx = bx - ax;
            double dz = bz - az;
            double len = Math.sqrt(dx * dx + dz * dz);
            segLen[i] = len;
            Leg leg = b.leg();
            int startIdx;
            int last = raw.size() - 1;
            if (last >= 0 && Math.abs(raw.get(last).x - ax) < 1.0e-9 && Math.abs(raw.get(last).z - az) < 1.0e-9) {
                startIdx = last;
                raw.get(last).leg = leg;
            } else {
                startIdx = raw.size();
                addRawSample(raw, ax, az, a.y(), leg);
            }
            segStart[i] = startIdx;
            if (len > 1.0e-9) {
                double d = SAMPLE_STEP;
                while (d < len - 1.0e-9) {
                    double t = d / len;
                    addRawSample(raw, ax + dx * t, az + dz * t, a.y() + (b.y() - a.y()) * t, leg);
                    d += SAMPLE_STEP;
                }
                addRawSample(raw, bx, bz, b.y(), leg);
                segEnd[i] = raw.size() - 1;
            } else {
                segEnd[i] = startIdx;
            }
        }
        int count = raw.size();
        double[] rawY = new double[count];
        for (int i = 0; i < count; i++) {
            rawY[i] = raw.get(i).y;
        }
        double[] xs = new double[count];
        double[] ys = new double[count];
        double[] zs = new double[count];
        Leg[] legs = new Leg[count];
        for (int i = 0; i < count; i++) {
            int lo = Math.max(0, i - SMOOTH_RADIUS);
            int hi = Math.min(count - 1, i + SMOOTH_RADIUS);
            double sum = 0.0;
            for (int j = lo; j <= hi; j++) {
                sum += rawY[j];
            }
            RawSample s = raw.get(i);
            xs[i] = s.x;
            ys[i] = sum / (hi - lo + 1);
            zs[i] = s.z;
            legs[i] = s.leg;
        }
        return new Geometry(route, xs, ys, zs, legs, segStart, segEnd, segLen);
    }

    private static void addRawSample(ArrayList<RawSample> out, double x, double z, double fallbackY, Leg leg) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        double y = fallbackY;
        int floor = MapRuntime.terrain().floorAt(bx, bz);
        if (floor != ChunkSnapshot.NO_DATA) {
            y = floor + 1.0;
        } else {
            int height = MapRuntime.terrain().heightAt(bx, bz);
            if (height != ChunkSnapshot.NO_DATA) {
                y = height + 1.0;
            }
        }
        RawSample s = new RawSample();
        s.x = x;
        s.y = y;
        s.z = z;
        s.leg = leg;
        out.add(s);
    }

    private static int emitLinePass(BatchSet writer, Geometry geo, int vertexCount, double baseDistance,
            int cx, int cy, int halfW, int halfH, float alpha, boolean outline) {
        double pathDistance = baseDistance;
        int drawn = 0;
        int outlineColor = argb(0x000000, alpha * 0.55f);
        for (int i = 0; i + 1 < vertexCount; i++) {
            float ax = geo.vertexX[i];
            float ay = geo.vertexY[i];
            float bx = geo.vertexX[i + 1];
            float by = geo.vertexY[i + 1];
            Leg leg = geo.vertexLeg[i];
            double length = Math.hypot(bx - ax, by - ay);
            if (length > 1.0e-5) {
                boolean bothFar = farOutside(ax, ay, halfW, halfH) && farOutside(bx, by, halfW, halfH);
                if (!bothFar) {
                    int color = outline ? outlineColor : argb(legColor(leg) & 0xFFFFFF, alpha);
                    float width = outline ? OUTLINE_WIDTH : LINE_WIDTH;
                    if (leg == Leg.UNEXPLORED) {
                        boolean emitted = emitDashed(writer, ax, ay, bx, by, length, pathDistance, width, color,
                                cx, cy, halfW, halfH);
                        if (emitted && !outline) {
                            drawn++;
                        }
                    } else {
                        emitQuad(writer, ax, ay, bx, by, width, color, cx, cy);
                        if (!outline) {
                            drawn++;
                        }
                    }
                }
            }
            pathDistance += length;
        }
        for (int i = 0; i < vertexCount; i++) {
            float ax = geo.vertexX[i];
            float ay = geo.vertexY[i];
            if (farOutside(ax, ay, halfW, halfH)) {
                continue;
            }
            Leg leg = i + 1 < vertexCount ? geo.vertexLeg[i] : (i > 0 ? geo.vertexLeg[i - 1] : Leg.WALK);
            int color = outline ? outlineColor : argb(legColor(leg) & 0xFFFFFF, alpha);
            emitJoint(writer, ax, ay, outline ? OUTLINE_WIDTH : LINE_WIDTH, color, cx, cy);
        }
        return drawn;
    }

    private static boolean emitDashed(BatchSet writer, float ax, float ay, float bx, float by, double length,
            double baseDistance, float width, int color, int cx, int cy, int halfW, int halfH) {
        double period = DASH_ON + DASH_OFF;
        double pos = 0.0;
        boolean emitted = false;
        while (pos < length - 1.0e-7) {
            double phase = (baseDistance + pos) % period;
            if (phase < 0.0) {
                phase += period;
            }
            if (phase < DASH_ON - 1.0e-9) {
                double run = Math.min(DASH_ON - phase, length - pos);
                if (run <= 1.0e-9) {
                    run = Math.min(1.0e-7, length - pos);
                }
                float t0 = (float) (pos / length);
                float t1 = (float) ((pos + run) / length);
                float x0 = ax + (bx - ax) * t0;
                float y0 = ay + (by - ay) * t0;
                float x1 = ax + (bx - ax) * t1;
                float y1 = ay + (by - ay) * t1;
                if (!(farOutside(x0, y0, halfW, halfH) && farOutside(x1, y1, halfW, halfH))) {
                    emitQuad(writer, x0, y0, x1, y1, width, color, cx, cy);
                    emitted = true;
                }
                pos += run;
            } else {
                double skip = Math.min(period - phase, length - pos);
                if (skip <= 1.0e-9) {
                    skip = Math.min(1.0e-7, length - pos);
                }
                pos += skip;
            }
        }
        return emitted;
    }

    private static void emitQuad(BatchSet writer, float ax, float ay, float bx, float by, float width, int color,
            int cx, int cy) {
        double dx = bx - ax;
        double dy = by - ay;
        double length = Math.hypot(dx, dy);
        if (length < 1.0e-5) {
            return;
        }
        double half = width * 0.5 / length;
        float nx = (float) (-dy * half);
        float ny = (float) (dx * half);
        float x = cx;
        float y = cy;
        writer.quad(x + ax + nx, y + ay + ny, x + bx + nx, y + by + ny,
                x + bx - nx, y + by - ny, x + ax - nx, y + ay - ny, color);
    }

    private static void emitJoint(BatchSet writer, float ax, float ay, float width, int color, int cx, int cy) {
        float h = width * 0.5f;
        float x = cx + ax;
        float y = cy + ay;
        writer.quad(x - h, y - h, x + h, y - h, x + h, y + h, x - h, y + h, color);
    }

    private static boolean farOutside(float relX, float relY, int halfW, int halfH) {
        return relX < -halfW - 8f || relX > halfW + 8f || relY < -halfH - 8f || relY > halfH + 8f;
    }

    private static int argb(int rgb, float alpha) {
        int a = (int) (Math.max(0f, Math.min(1f, alpha)) * 255f);
        return (a << 24) | (rgb & 0xFFFFFF);
    }

    private static final class RawSample {
        double x;
        double y;
        double z;
        Leg leg;
    }

    private static final class Geometry {
        final Route route;
        final double[] x;
        final double[] y;
        final double[] z;
        final Leg[] leg;
        final int[] segStart;
        final int[] segEnd;
        final double[] segLen;
        final float[] screenX;
        final float[] screenY;
        final double[] cumulative;
        final float[] vertexX;
        final float[] vertexY;
        final Leg[] vertexLeg;

        Geometry(Route route, double[] x, double[] y, double[] z, Leg[] leg, int[] segStart, int[] segEnd, double[] segLen) {
            this.route = route;
            this.x = x;
            this.y = y;
            this.z = z;
            this.leg = leg;
            this.segStart = segStart;
            this.segEnd = segEnd;
            this.segLen = segLen;
            this.screenX = new float[x.length];
            this.screenY = new float[x.length];
            this.cumulative = new double[x.length];
            this.vertexX = new float[x.length + 1];
            this.vertexY = new float[x.length + 1];
            this.vertexLeg = new Leg[x.length + 1];
        }
    }

    private static final class BatchSet {
        private final int[] colors = new int[8];
        private final float[][] data = new float[8][];
        private final int[] sizes = new int[8];
        private int batchCount;

        void clear() {
            batchCount = 0;
        }

        void quad(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, int color) {
            int batch = -1;
            for (int i = 0; i < batchCount; i++) {
                if (colors[i] == color) {
                    batch = i;
                    break;
                }
            }
            if (batch < 0) {
                batch = batchCount++;
                colors[batch] = color;
                if (data[batch] == null) {
                    data[batch] = new float[64];
                }
                sizes[batch] = 0;
            }
            float[] values = data[batch];
            int size = sizes[batch];
            if (size + 8 > values.length) {
                values = Arrays.copyOf(values, values.length * 2);
                data[batch] = values;
            }
            values[size] = x1;
            values[size + 1] = y1;
            values[size + 2] = x2;
            values[size + 3] = y2;
            values[size + 4] = x3;
            values[size + 5] = y3;
            values[size + 6] = x4;
            values[size + 7] = y4;
            sizes[batch] = size + 8;
        }

        void flush(GuiGraphicsExtractor g, int cx, int cy, int halfW, int halfH) {
            for (int i = 0; i < batchCount; i++) {
                if (sizes[i] > 0) {
                    GuiAccess.quads(g, Arrays.copyOf(data[i], sizes[i]), colors[i], cx - halfW, cy - halfH, 2 * halfW, 2 * halfH);
                }
            }
        }
    }
}
