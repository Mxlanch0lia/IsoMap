package dev.isomap.client.ping;

import dev.isomap.client.Compat;
import dev.isomap.client.ui.Theme;
import dev.isomap.client.waypoint.Dimensions;
import dev.isomap.config.IsoMapConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

/**
 * A short notice on the HUD when someone pings you: the world hologram of a ping on your own player would sit in your
 * eyes, so it is hidden in first person and this small line tells you who did it instead.
 */
public final class PingNotice {
    private static final long SHOW_MS = 5000L;
    private static final long FADE_MS = 1000L;
    private static final int DIAMOND = 8;
    private static final int GAP = 5;
    private static final int TOP = 28;
    private static final int PADDING = 3;

    private PingNotice() {}

    /** Drawn from the HUD callback, independent of whether the minimap is enabled or visible. */
    public static void render(GuiGraphicsExtractor g) {
        Minecraft mc = Minecraft.getInstance();
        if (!IsoMapConfig.PINGS_ENABLED.getAsBoolean() || mc.player == null || Compat.hudHidden(mc)) {
            return;
        }
        String dimension = Dimensions.current(mc);
        long now = System.currentTimeMillis();
        Ping newest = null;
        for (Ping ping : PingManager.active()) {
            if (ping.entityId != mc.player.getId() || !ping.dimension.equals(dimension)) {
                continue;
            }
            if (now - ping.createdAt >= SHOW_MS) {
                continue;
            }
            if (newest == null || ping.createdAt > newest.createdAt) {
                newest = ping;
            }
        }
        if (newest == null) {
            return;
        }
        long age = now - newest.createdAt;
        float alpha = Math.min(1f, (SHOW_MS - age) / (float) FADE_MS);
        // The font draws a nearly transparent colour as a solid one, so the last instant of the fade is skipped.
        if (alpha <= 0.05f) {
            return;
        }
        Font font = mc.font;
        String text = Component.translatable("isomap.ping.on_you", newest.senderName).getString();
        int width = font.width(text);
        int total = DIAMOND + GAP + width;
        int left = (mc.getWindow().getGuiScaledWidth() - total) / 2;
        int rgb = 0xFF000000 | newest.color;
        g.fill(left - PADDING, TOP - PADDING, left + total + PADDING, TOP + 11, Theme.withAlpha(0xA0000000, alpha));
        var pose = g.pose();
        pose.pushMatrix();
        pose.translate(left + DIAMOND / 2f, TOP + DIAMOND / 2f);
        pose.rotate((float) Math.toRadians(45.0));
        g.fill(-DIAMOND / 2, -DIAMOND / 2, DIAMOND / 2, DIAMOND / 2, Theme.withAlpha(rgb, alpha));
        pose.popMatrix();
        g.text(font, text, left + DIAMOND + GAP, TOP, Theme.withAlpha(rgb, alpha), false);
    }
}
