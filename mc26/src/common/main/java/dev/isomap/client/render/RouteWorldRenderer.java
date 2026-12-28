package dev.isomap.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.isomap.client.Compat;
import dev.isomap.client.gpu.WorldOverlay;
import dev.isomap.client.nav.Route;
import dev.isomap.client.nav.RouteManager;
import dev.isomap.client.nav.RoutePoint;
import dev.isomap.client.nav.RouteProgress;
import dev.isomap.config.IsoMapConfig;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * The route as a hologram in the world: a camera-facing diamond over the next turn, a ring on the ground and a label
 * with the distance to it. It switches off by default and is enabled in the settings.
 */
public final class RouteWorldRenderer {
    private static final double MAX_DRAW_DISTANCE = 64.0;
    private static final float DIAMOND_RADIUS = 0.45f;
    private static final float RING_RADIUS = 0.8f;
    private static final float RING_THICKNESS = 0.16f;
    private static final float DIAMOND_HEIGHT = 0.9f;
    private static final float BOB_AMPLITUDE = 0.15f;
    private static final float BOB_PERIOD_MS = 1600f;
    /** Labels found while drawing the hologram, in GUI units; the HUD draws them, since text cannot go into the world here. */
    private static final List<Label> LABELS = new ArrayList<>();

    private record Label(String text, int color, int background, float x, float y) {}

    /** True if the hologram was drawn in the last frame; read by the QA harness. */
    public static boolean lastDrawn;

    private RouteWorldRenderer() {}

    /** Called once per frame after the level is drawn, with the matrix it was drawn with. */
    public static void render(Camera camera, Matrix4f modelView) {
        lastDrawn = false;
        LABELS.clear();
        Minecraft mc = Minecraft.getInstance();
        if (!IsoMapConfig.ROUTE_HOLOGRAM.getAsBoolean() || Compat.hudHidden(mc) || mc.player == null) {
            return;
        }
        Route route = RouteManager.route();
        if (route == null || route.points().size() < 2) {
            return;
        }
        LocalPlayer player = mc.player;
        List<RoutePoint> points = route.points();
        RouteProgress.Progress progress = RouteProgress.of(points, player.getX(), player.getZ());
        int index = RouteProgress.nextTurn(points, progress, player.getX(), player.getZ());
        RoutePoint turn = points.get(index);
        int rgb = RouteRenderer.legColor(turn.leg()) & 0xFFFFFF;
        Vec3 eye = camera.position();
        double tx = turn.x() + 0.5;
        double ty = turn.y() + 1.0;
        double tz = turn.z() + 0.5;
        Vec3 offset = new Vec3(tx - eye.x, ty - eye.y, tz - eye.z);
        double distance = offset.length();
        Vec3 anchor = distance > MAX_DRAW_DISTANCE ? offset.scale(MAX_DRAW_DISTANCE / distance) : offset;
        float alpha = nearCameraFade(anchor);
        if (alpha <= 0f) {
            return;
        }
        double clamped = Math.min(distance, MAX_DRAW_DISTANCE);
        float scale = Math.max(1f, (float) (clamped / 16.0));
        long now = System.currentTimeMillis();

        WorldOverlay.quads(modelView, out -> drawHologram(out, anchor, camera, rgb, scale, alpha, now));
        lastDrawn = true;
        Matrix4f toScreen = new Matrix4f(Compat.cameraProjection(mc)).mul(modelView);
        String text = Component.translatable("isomap.route.next_turn", Math.round(distance)).getString();
        placeLabel(mc, toScreen, text, anchor, rgb, scale, alpha);
    }

    /** Nothing of the hologram may be left when the anchor is right at the camera, or it would fill the screen. */
    private static float nearCameraFade(Vec3 anchor) {
        return (float) Math.max(0.0, Math.min(1.0, (anchor.length() - 1.5) / 2.0));
    }

    private static void drawHologram(VertexConsumer out, Vec3 anchor, Camera camera, int rgb, float scale, float alpha, long now) {
        Vector3f left = new Vector3f(camera.leftVector());
        Vector3f up = new Vector3f(camera.upVector());
        float ax = (float) anchor.x;
        float ay = (float) anchor.y;
        float az = (float) anchor.z;
        float bob = (float) Math.sin((now % (long) BOB_PERIOD_MS) / BOB_PERIOD_MS * Math.PI * 2.0) * BOB_AMPLITUDE;
        flatRing(out, ax, ay + 0.03f, az, RING_RADIUS * scale, RING_THICKNESS * scale, argb(rgb, 0.8f * alpha));
        float cy = ay + DIAMOND_HEIGHT * scale + bob;
        faceDiamond(out, ax, cy, az, left, up, (DIAMOND_RADIUS + 0.09f) * scale, argb(0x000000, 0.45f * alpha));
        faceDiamond(out, ax, cy, az, left, up, DIAMOND_RADIUS * scale, argb(rgb, alpha));
    }

    private static void faceDiamond(VertexConsumer out, float x, float y, float z, Vector3f left, Vector3f up, float radius, int color) {
        facePoint(out, x, y, z, left, up, 0f, radius, color);
        facePoint(out, x, y, z, left, up, radius, 0f, color);
        facePoint(out, x, y, z, left, up, 0f, -radius, color);
        facePoint(out, x, y, z, left, up, -radius, 0f, color);
    }

    private static void facePoint(VertexConsumer out, float x, float y, float z, Vector3f left, Vector3f up, float dx, float dy, int color) {
        out.addVertex(x + left.x * dx + up.x * dy, y + left.y * dx + up.y * dy, z + left.z * dx + up.z * dy).setColor(color);
    }

    private static void flatRing(VertexConsumer out, float x, float y, float z, float radius, float thickness, int color) {
        float rIn = Math.max(0f, radius - thickness);
        float[][] corners = {{0f, 1f}, {1f, 0f}, {0f, -1f}, {-1f, 0f}};
        for (int i = 0; i < 4; i++) {
            float[] a = corners[i];
            float[] b = corners[(i + 1) % 4];
            out.addVertex(x + a[0] * radius, y, z + a[1] * radius).setColor(color);
            out.addVertex(x + b[0] * radius, y, z + b[1] * radius).setColor(color);
            out.addVertex(x + b[0] * rIn, y, z + b[1] * rIn).setColor(color);
            out.addVertex(x + a[0] * rIn, y, z + a[1] * rIn).setColor(color);
        }
    }

    /** Projects the point above the diamond onto the screen and keeps the label for {@link #drawLabels}. */
    private static void placeLabel(Minecraft mc, Matrix4f toScreen, String text, Vec3 anchor, int rgb, float scale, float alpha) {
        float size = DIAMOND_RADIUS * scale;
        float labelY = (float) anchor.y + DIAMOND_HEIGHT * scale + size + 0.35f * scale;
        Vector4f clip = toScreen.transform(new Vector4f((float) anchor.x, labelY, (float) anchor.z, 1f));
        if (clip.w <= 0.05f) {
            return;
        }
        float x = (clip.x / clip.w * 0.5f + 0.5f) * mc.getWindow().getGuiScaledWidth();
        float y = (0.5f - clip.y / clip.w * 0.5f) * mc.getWindow().getGuiScaledHeight();
        LABELS.add(new Label(text, argb(rgb, alpha), argb(0x000000, 0.5f * alpha), x, y));
    }

    /** The labels of the hologram drawn this frame, over everything in the world. */
    public static void drawLabels(GuiGraphicsExtractor g) {
        Font font = Minecraft.getInstance().font;
        for (Label label : LABELS) {
            int width = font.width(label.text());
            int left = Math.round(label.x() - width / 2f);
            int top = Math.round(label.y()) - 9;
            g.fill(left - 2, top - 1, left + width + 2, top + 9, label.background());
            g.text(font, label.text(), left, top, label.color(), false);
        }
    }

    private static int argb(int rgb, float alpha) {
        return ((int) (Math.max(0f, Math.min(1f, alpha)) * 255f) << 24) | (rgb & 0xFFFFFF);
    }
}
