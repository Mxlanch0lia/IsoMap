package dev.isomap.client.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.isomap.client.nav.Route;
import dev.isomap.client.nav.RouteManager;
import dev.isomap.client.nav.RoutePoint;
import dev.isomap.client.nav.RouteProgress;
import dev.isomap.config.IsoMapConfig;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Vector3f;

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
    private static final float TEXT_SCALE = 0.025f;
    private static final int FULL_BRIGHT = 0xF000F0;

    /** True if the hologram was drawn in the last frame; read by the QA harness. */
    public static boolean lastDrawn;

    private RouteWorldRenderer() {}

    /** Called once per frame after the level is drawn, with the matrix it was drawn with. */
    public static void render(Camera camera, Matrix4f modelView) {
        lastDrawn = false;
        Minecraft mc = Minecraft.getInstance();
        if (!IsoMapConfig.ROUTE_HOLOGRAM.getAsBoolean() || mc.options.hideGui || mc.player == null) {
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
        Vec3 eye = camera.getPosition();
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

        Matrix4fStack stack = RenderSystem.getModelViewStack();
        stack.pushMatrix();
        stack.identity();
        stack.mul(modelView);
        RenderSystem.applyModelViewMatrix();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        BufferBuilder out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        drawHologram(out, anchor, camera, rgb, scale, alpha, now);
        MeshData mesh = out.build();
        if (mesh != null) {
            BufferUploader.drawWithShader(mesh);
            lastDrawn = true;
        }

        String text = Component.translatable("isomap.route.next_turn", Math.round(distance)).getString();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        drawLabel(mc, buffers, text, camera, anchor, rgb, scale, alpha);
        buffers.endBatch();

        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        stack.popMatrix();
        RenderSystem.applyModelViewMatrix();
    }

    /** Nothing of the hologram may be left when the anchor is right at the camera, or it would fill the screen. */
    private static float nearCameraFade(Vec3 anchor) {
        return (float) Math.max(0.0, Math.min(1.0, (anchor.length() - 1.5) / 2.0));
    }

    private static void drawHologram(BufferBuilder out, Vec3 anchor, Camera camera, int rgb, float scale, float alpha, long now) {
        Vector3f left = new Vector3f(camera.getLeftVector());
        Vector3f up = new Vector3f(camera.getUpVector());
        float ax = (float) anchor.x;
        float ay = (float) anchor.y;
        float az = (float) anchor.z;
        float bob = (float) Math.sin((now % (long) BOB_PERIOD_MS) / BOB_PERIOD_MS * Math.PI * 2.0) * BOB_AMPLITUDE;
        flatRing(out, ax, ay + 0.03f, az, RING_RADIUS * scale, RING_THICKNESS * scale, argb(rgb, 0.8f * alpha));
        float cy = ay + DIAMOND_HEIGHT * scale + bob;
        faceDiamond(out, ax, cy, az, left, up, (DIAMOND_RADIUS + 0.09f) * scale, argb(0x000000, 0.45f * alpha));
        faceDiamond(out, ax, cy, az, left, up, DIAMOND_RADIUS * scale, argb(rgb, alpha));
    }

    private static void faceDiamond(BufferBuilder out, float x, float y, float z, Vector3f left, Vector3f up, float radius, int color) {
        facePoint(out, x, y, z, left, up, 0f, radius, color);
        facePoint(out, x, y, z, left, up, radius, 0f, color);
        facePoint(out, x, y, z, left, up, 0f, -radius, color);
        facePoint(out, x, y, z, left, up, -radius, 0f, color);
    }

    private static void facePoint(BufferBuilder out, float x, float y, float z, Vector3f left, Vector3f up, float dx, float dy, int color) {
        out.addVertex(x + left.x * dx + up.x * dy, y + left.y * dx + up.y * dy, z + left.z * dx + up.z * dy).setColor(color);
    }

    private static void flatRing(BufferBuilder out, float x, float y, float z, float radius, float thickness, int color) {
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

    private static void drawLabel(Minecraft mc, MultiBufferSource.BufferSource buffers, String text, Camera camera, Vec3 anchor, int rgb, float scale, float alpha) {
        PoseStack pose = new PoseStack();
        float size = DIAMOND_RADIUS * scale;
        pose.translate(anchor.x, anchor.y + (DIAMOND_HEIGHT * scale) + size + 0.35f * scale, anchor.z);
        pose.mulPose(camera.rotation());
        float textScale = TEXT_SCALE * size * 5f;
        pose.scale(textScale, -textScale, textScale);
        Matrix4f matrix = pose.last().pose();
        Font font = mc.font;
        // With no depth test the backing plate lands on top of its own text, so the text goes over it once more.
        font.drawInBatch(text, -font.width(text) / 2f, 0f, argb(rgb, alpha), false, matrix, buffers, Font.DisplayMode.SEE_THROUGH, argb(0x000000, 0.5f * alpha), FULL_BRIGHT);
        buffers.endBatch();
        font.drawInBatch(text, -font.width(text) / 2f, 0f, argb(rgb, alpha), false, matrix, buffers, Font.DisplayMode.SEE_THROUGH, 0, FULL_BRIGHT);
    }

    private static int argb(int rgb, float alpha) {
        return ((int) (Math.max(0f, Math.min(1f, alpha)) * 255f) << 24) | (rgb & 0xFFFFFF);
    }
}
